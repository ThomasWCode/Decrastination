package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.EmptyTimetable
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.PpClass
import com.thomaswcode.decrastination.core.PpSchedule
import com.thomaswcode.decrastination.core.Rule
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.Timetable
import com.thomaswcode.decrastination.data.Reset
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.protocol.AnswerTimetable
import com.thomaswcode.decrastination.sync.protocol.ChangeSettings
import com.thomaswcode.decrastination.sync.protocol.ClearChat
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.AnswerPcAsk
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.Commands
import com.thomaswcode.decrastination.sync.protocol.FinishOwnTask
import com.thomaswcode.decrastination.sync.protocol.ForgetCalibration
import com.thomaswcode.decrastination.sync.protocol.MarkAnswered
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.Owners
import com.thomaswcode.decrastination.sync.protocol.RateMessage
import com.thomaswcode.decrastination.sync.protocol.RecordCheckIn
import com.thomaswcode.decrastination.sync.protocol.ReplyFromNotification
import com.thomaswcode.decrastination.sync.protocol.ResetData
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.sync.protocol.SendMessage
import com.thomaswcode.decrastination.sync.protocol.StartTimer
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.sync.protocol.StopTimer
import com.thomaswcode.decrastination.sync.protocol.UndoTidy
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/** Commands on the server (docs/spec/server.md): each through its owner, all of it or none of it, once however often it's sent. */
class CommandApplierTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val dir: File = Files.createTempDirectory("commands").toFile()
    private val db = Database(File(dir, "test.db").path).apply { setMeta("mode", ServerGraph.COMMANDS) }
    private val graph = ServerGraph(db, dir, Plain, "test")
    private val at = System.currentTimeMillis() - 86_400_000L

    @AfterTest
    fun cleanUp() {
        db.close()
        dir.deleteRecursively()
    }

    private fun own(title: String) = SaveOwnTask("s-$title", OwnTask(title = title))

    private suspend fun send(command: Command): Outcome = graph.applier.apply(CommandBatch(listOf(command)), "phone").single()

    @Test
    fun `a phone's earlier timestamp cannot authorise a step after the server deadline`() = runBlocking {
        suspend fun ask(until: Long) = graph.owners.conversation.askPc(PcAsk("job", PcAsk.Kind.Step, "example", "Tool", until = until))
        fun state(id: String) = graph.stores.chat.value.messages.single { it.id == id }.ask!!.state
        val late = ask(at + 100)
        val refused = send(Command("late", at, AnswerPcAsk(late, true)))
        assertEquals(Outcome.REFUSED, refused.state)
        assertEquals(PcAsk.State.Unanswered, state(late))
        val timely = ask(graph.clock.now() + PcAsk.STEP_MS)
        val allow = Command("in-time", at, AnswerPcAsk(timely, true))
        assertEquals(Outcome.APPLIED, send(allow).state)
        assertEquals(PcAsk.State.Allowed, state(timely))
        assertEquals(Outcome.APPLIED, send(allow).state)
        assertEquals(PcAsk.State.Allowed, state(timely))
    }

    private fun rows() = db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM commands").use { it.next(); it.getInt(1) } } }

    @Test
    fun `the previous commands table gains receipts before the first tidy and can be reopened twice`() = runBlocking {
        val old = File(dir, "old.db").path
        DriverManager.getConnection("jdbc:sqlite:$old").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("""CREATE TABLE commands(
                    id TEXT PRIMARY KEY, device TEXT NOT NULL, protocol INTEGER NOT NULL, payload TEXT NOT NULL,
                    received_at INTEGER NOT NULL, at INTEGER NOT NULL, outcome TEXT NOT NULL, why TEXT, revision INTEGER NOT NULL)""")
                statement.execute("INSERT INTO commands VALUES('sent', 'phone', 1, '{}', 1, 1, 'applied', NULL, 11)")
            }
        }
        repeat(2) {
            Database(old).use { upgraded ->
                val server = ServerGraph(upgraded, dir, Plain, "test")
                server.backend.trimCommands(2)
                val duplicate = CommandBatch(listOf(Command("sent", at, own("Duplicate"))))
                assertEquals(Outcome("sent", Outcome.APPLIED, revision = 11), server.applier.apply(duplicate, "phone").single())
                assertTrue(server.stores.tasks.value.tasks.isEmpty())
            }
        }
    }

    @Test
    fun `a failed receipt rolls the change back so it can be tried again`() = runBlocking {
        val command = Command("once", at, own("Once"))
        db.transaction { c ->
            c.createStatement().use { it.execute("CREATE TRIGGER refuse BEFORE INSERT ON command_receipts BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        }
        assertFailsWith<SQLException> { send(command) }
        assertEquals(0, rows())
        assertTrue(graph.stores.tasks.value.tasks.isEmpty())
        db.transaction { c -> c.createStatement().use { it.execute("DROP TRIGGER refuse") } }
        assertEquals(Outcome.APPLIED, send(command).state)
    }

    @Test
    fun `an expired Undo is not made again, and a reset removes the tidy answer`() = runBlocking {
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("q", Speaker.Felix, "A question", at))) }
        val command = Command("mark", at, MarkAnswered(listOf("q")))
        val first = send(command)
        assertNotNull(first.undo)
        db.transaction { c -> c.createStatement().use { it.execute("UPDATE commands SET received_at = $at") } }
        assertEquals(first.copy(undo = null), send(command))
        val undo = Command("tidy", at, UndoTidy(at))
        val done = send(undo)
        assertNotNull(done.said)
        graph.backend.letGoOfCopies { it == "memory.json" }
        assertEquals(done.copy(said = null), send(undo))
    }

    @Test
    fun `a lost reset answer is still on record once the command itself is gone, even across a restart`() = runBlocking {
        val reset = Command("reset", at, ResetData(Reset.Chat))
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("old", Speaker.Felix, "Before", at))) }
        val done = send(reset)
        assertEquals(Outcome.APPLIED, done.state, done.why)
        assertTrue(graph.stores.chat.value.messages.isEmpty())
        val new = ChatMessage("new", Speaker.Felix, "After", at + 1)
        graph.stores.chat.update { it.copy(messages = listOf(new)) }
        val received = db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT received_at FROM commands").use { it.next(); it.getLong(1) } } }
        graph.backend.trimCommands(received)
        assertEquals(done, send(reset))
        graph.backend.trimCommands(received + 1)
        assertEquals(0, rows())
        Database(File(dir, "test.db").path).use { reopened ->
            val next = ServerGraph(reopened, dir, Plain, "test")
            assertEquals(done.copy(said = null), next.applier.apply(CommandBatch(listOf(reset)), "phone").single())
            assertEquals(listOf(new), next.stores.chat.value.messages)
        }
    }

    @Test
    fun `a repeated Mark answered keeps its Undo only for the original window, and never after a clear`() = runBlocking {
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("q", Speaker.Felix, "A question", at))) }
        val command = Command("mark", System.currentTimeMillis(), MarkAnswered(listOf("q")))
        val marked = assertNotNull(send(command).undo)
        val retry = send(command)
        assertEquals(marked, retry.undo)
        assertTrue(assertNotNull(retry.undoForMs) in 1L..6_000L)
        send(Command("gone", at, ClearChat))
        assertNull(send(command).undo)
        val undo = Command("tidy", at, UndoTidy(at))
        assertEquals("That tidy is no longer on record.", send(undo).said)
        assertEquals("That tidy is no longer on record.", send(undo).said)
    }

    @Test
    fun `a command goes through its owner, at its own moment, as one revision`() = runBlocking {
        val outcome = send(Command("one", at, own("Essay")))
        assertEquals(Outcome.APPLIED, outcome.state)
        assertEquals(1L, outcome.revision)
        val task = graph.stores.tasks.value.tasks.single()
        assertEquals("Essay", task.title)
        assertEquals(at, task.firstSeenAt, "the moment it was done, not the moment it landed")
        assertEquals(listOf("tasks.json"), graph.state(0).stores.map { it.name })
    }

    @Test
    fun `an answer to an empty timetable held back goes through to the tasks, the last one kept or the empty one taken`() = runBlocking {
        val lessons = Timetable("2026-08-24T00:00:00", listOf(PpClass("german", "German", listOf(PpSchedule("2026-09-05T09:50:00", "2026-09-05T10:45:00", 3, 1)))))
        val held = EmptyTimetable(Timetable(null, emptyList()), at)
        graph.stores.tasks.update { it.copy(timetable = lessons, emptyTimetable = held) }
        assertEquals(Outcome.APPLIED, send(Command("keep", at, AnswerTimetable(keep = true))).state)
        assertEquals(lessons, graph.stores.tasks.value.timetable)
        assertEquals(held.copy(kept = true), graph.stores.tasks.value.emptyTimetable)
        assertEquals(Outcome.APPLIED, send(Command("take", at, AnswerTimetable(keep = false))).state)
        assertEquals(held.read, graph.stores.tasks.value.timetable)
        assertNull(graph.stores.tasks.value.emptyTimetable)
    }

    @Test
    fun `a repeat of an id answers as the first time, and applies nothing`() = runBlocking {
        val first = send(Command("one", at, own("Essay")))
        val again = send(Command("one", at, own("Essay")))
        assertEquals(first, again)
        assertEquals(1, graph.stores.tasks.value.tasks.size)
        assertEquals(1L, db.currentRevision())
        assertEquals(1, rows())
    }

    @Test
    fun `a retry racing its first send applies nothing twice, and gets the same answer`() = runBlocking {
        val command = Command("one", at, own("Essay"))
        val answers = (1..8).map { async(Dispatchers.IO) { send(command) } }.awaitAll()
        assertEquals(1, answers.toSet().size, "every send heard the one outcome")
        assertEquals(Outcome.APPLIED, answers.first().state)
        assertEquals(1, rows())
        assertEquals(1L, db.currentRevision())
    }

    @Test
    fun `a repeat says no revision, as the stream only goes forward`() = runBlocking {
        val said = mutableListOf<Long>()
        val watching = launch(Dispatchers.Unconfined) { graph.revisions.collect { said += it } }
        send(Command("one", at, own("Essay")))
        send(Command("two", at, own("Maths")))
        send(Command("one", at, own("Essay")))
        watching.cancel()
        assertEquals(listOf(1L, 2L), said)
    }

    @Test
    fun `a batch goes in order, and a later one sees what an earlier one did`() = runBlocking {
        val task = "own:s-Essay"
        val outcomes = graph.applier.apply(CommandBatch(listOf(Command("one", at, own("Essay")), Command("two", at + 1, FinishOwnTask(task)))), "phone")
        assertEquals(listOf(Outcome.APPLIED, Outcome.APPLIED), outcomes.map { it.state })
        assertTrue(!graph.stores.tasks.value.tasks.single().isOpen)
    }

    @Test
    fun `a command on a task that's gone is dropped, says why, and is on record`() = runBlocking {
        val outcome = send(Command("one", at, FinishOwnTask("own:gone")))
        assertEquals(Outcome.DROPPED, outcome.state)
        assertEquals("That task had gone", outcome.why)
        assertEquals(0L, db.currentRevision())
        assertEquals(1, rows())
        assertEquals(outcome, send(Command("one", at, FinishOwnTask("own:gone"))))
    }

    @Test
    fun `the shown timer is matched at the owner through late commands and retries`() = runBlocking<Unit> {
        send(Command("task-a", at, own("A")))
        send(Command("task-b", at, own("B")))
        val first = Command("first", at, StartSession("own:s-A", null, null, null))
        assertEquals(Outcome.APPLIED, send(first).state)
        val a = assertNotNull(graph.stores.session.value.timer)
        val move = Command("move", at, StartSession("own:s-B", null, a.sessionId, null))
        assertEquals(Outcome.APPLIED, send(move).state)
        val b = assertNotNull(graph.stores.session.value.timer)
        assertEquals(Outcome.DROPPED, send(Command("late-stop", at, StopSession(a.sessionId))).state)
        assertEquals(Outcome.DROPPED, send(Command("late-start", at, first.action)).state)
        assertEquals(Outcome.APPLIED, send(first).state)
        assertEquals(b, graph.stores.session.value.timer)
        val stop = Command("stop", at, StopSession(b.sessionId))
        assertEquals(Outcome.APPLIED, send(stop).state)
        assertEquals(Outcome.APPLIED, send(Command("again", at, StartSession(b.taskId, null, null, null))).state)
        val again = assertNotNull(graph.stores.session.value.timer)
        assertTrue(again.running && again.sessionId != b.sessionId)
        assertEquals(Outcome.APPLIED, send(stop).state)
        assertEquals(Outcome.DROPPED, send(Command("second-stop", at, stop.action)).state)
        assertEquals(again, graph.stores.session.value.timer)
    }

    @Test
    fun `a timer that can't start or stop says so`() = runBlocking<Unit> {
        send(Command("task", at, own("Essay")))
        assertEquals(Outcome.DROPPED, send(Command("nothing", at, StopSession("missing"))).state)
        graph.stores.tasks.update { state -> state.copy(tasks = state.tasks.map { it.copy(status = Status.Done) }) }
        val start = send(Command("closed", at, StartSession("own:s-Essay", null, null, null)))
        assertEquals(Outcome.REFUSED, start.state)
        assertNotNull(start.why)
    }

    @Test
    fun `older queued timer commands can't prove their target and are dropped with a reason`() = runBlocking<Unit> {
        send(Command("task-a", at, own("A")))
        send(Command("task-b", at, own("B")))
        send(Command("session", at, StartSession("own:s-A", null, null, null)))
        val timer = assertNotNull(graph.stores.session.value.timer)
        val earlier = listOf(Command("old-start", at, StartTimer("own:s-B")), Command("old-stop", at, StopTimer))
        for (command in earlier) {
            val answer = send(command)
            assertEquals(Outcome.DROPPED, answer.state)
            assertTrue(assertNotNull(answer.why).contains("Check the timer"))
            assertEquals(timer, graph.stores.session.value.timer)
            assertEquals(answer, send(command))
        }
    }

    @Test
    fun `a check-in a backup couldn't hold isn't taken, and a second for its week says so`() = runBlocking<Unit> {
        val week = "2026-10-26"
        val checkIn = CheckIn(week, at, 3, "", "", "", "")
        assertEquals(Outcome.DROPPED, send(Command("feel", at, RecordCheckIn(checkIn.copy(feel = 9), at))).state)
        assertEquals(Outcome.DROPPED, send(Command("week", at, RecordCheckIn(checkIn.copy(weekOf = "not a week"), at))).state)
        assertTrue(graph.stores.log.value.checkIns.isEmpty())
        assertEquals(Outcome.APPLIED, send(Command("first", at, RecordCheckIn(checkIn, at))).state)
        val second = send(Command("second", at, RecordCheckIn(checkIn, at)))
        assertEquals(listOf(checkIn), graph.stores.log.value.checkIns)
        assertTrue(graph.stores.log.value.reviews.isEmpty())
        assertTrue(graph.stores.chat.value.messages.isEmpty())
        assertEquals(Outcome.REFUSED, second.state)
        assertEquals("That week's check-in is done", second.why)
    }

    @Test
    fun `what's forgotten is what it's learned`() = runBlocking {
        assertEquals("That's nothing it's learned now", send(Command("forget", at, ForgetCalibration("Homework|Nothing"))).why)
    }

    @Test
    fun `a reset of the log takes the check-in's words off the record, and a command's kept till it's old`() = runBlocking {
        send(Command("week", at, RecordCheckIn(CheckIn("2026-10-26", at, 3, "what I avoided", "", "", ""), at)))
        send(Command("task", at, own("Essay")))
        graph.backend.letGoOfCopies { it == "log.json" }
        val left = db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT group_concat(payload) FROM commands").use { it.next(); it.getString(1) } } }
        assertFalse("what I avoided" in left, left)
        assertTrue("Essay" in left)
        assertEquals(2, rows())
        // Kept past the history's 30 days: the tidy lets them go only at their own 90.
        db.transactionless { c -> c.createStatement().use { it.execute("UPDATE commands SET received_at = ${System.currentTimeMillis() - 40 * 24 * 3_600_000L}") } }
        graph.tidy()
        assertEquals(2, rows())
        graph.backend.trimCommands(System.currentTimeMillis() + 1_000)
        assertEquals(0, rows())
    }

    /** [body] on one thread, as a small box's requests are, which it then blocks, as a request that writes does. */
    private fun onOneThread(body: suspend CoroutineScope.() -> Unit) {
        val request = Executors.newSingleThreadExecutor()
        try {
            runBlocking(request.asCoroutineDispatcher(), body)
        } finally {
            request.shutdownNow()
        }
    }

    @Test(timeout = 15_000)
    fun `a command doesn't need the thread that's waiting for it`() = onOneThread {
        val command = launch(start = CoroutineStart.UNDISPATCHED) { graph.applier.apply(CommandBatch(listOf(Command("alone", at, own("Essay")))), "phone") }
        db.setMeta("made-up", "1")
        command.join()
        assertEquals(1, rows())
    }

    @Test(timeout = 15_000)
    fun `nor does what's too wide for a command`() = onOneThread {
        val inside = CompletableDeferred<Unit>()
        val command = launch {
            graph.applier.alone("test", Client.WEBSITE, Unit) {
                inside.complete(Unit)
                delay(200)
                graph.stores.memory.update { it.copy(rules = listOf(Rule("A made-up rule", 1L))) }
            }
        }
        inside.await()
        db.setMeta("made-up", "1")
        command.join()
        assertEquals(1, graph.stores.memory.value.rules.size)
    }

    @Test(timeout = 15_000)
    fun `who's asking is told with a command open, as every request asks`() = runBlocking<Unit> {
        val sessions = Sessions(db, 1L)
        val session = sessions.start()
        val code = graph.devices.pair().code
        val phone = assertNotNull(graph.devices.claim(DeviceClaim(code, "A made-up phone")))
        val inside = CompletableDeferred<Unit>()
        val letGo = CompletableDeferred<Unit>()
        val command = launch(Dispatchers.IO) {
            graph.applier.alone("test", Client.WEBSITE, Unit) {
                inside.complete(Unit)
                letGo.await()
            }
        }
        inside.await()
        val told = sessions.check(session) to graph.devices.check(phone.token)?.id
        letGo.complete(Unit)
        command.join()
        assertEquals(true to phone.id, told)
    }

    @Test
    fun `what's too wide for a command is all of it or none, as one is`() = runBlocking {
        val before = db.currentRevision()
        val answer = graph.applier.alone("test", Client.WEBSITE, "It didn't go") {
            graph.stores.memory.update { it.copy(rules = listOf(Rule("A made-up rule", 1L))) }
            graph.stores.runtime.update { it.copy(lastBackupAt = 5L) }
            graph.calendarRead.update { it.copy(events = listOf(CalendarEvent(1, "Made up", 0, 1, allDay = false))) }
            error("made up")
        }
        assertEquals("It didn't go", answer)
        assertTrue(graph.stores.memory.value.rules.isEmpty(), "nothing of it stays in memory")
        assertNull(graph.stores.runtime.value.lastBackupAt, "a store that isn't mirrored as much as one that is")
        assertTrue(graph.calendarRead.value.events.isEmpty())
        assertEquals(before, db.currentRevision(), "nor on record")
        assertEquals("It went", graph.applier.alone("test", Client.WEBSITE, "It didn't go") { "It went" })
    }

    @Test
    fun `the tidy lets go of the commands kept past their use, and keeps the rest`() = runBlocking {
        send(Command("old", at, own("Essay")))
        send(Command("new", at, own("Maths")))
        db.transaction { c ->
            c.prepareStatement("UPDATE commands SET received_at = 1 WHERE id = 'old'").use { it.executeUpdate() }
        }
        graph.tidy()
        assertEquals(1, rows())
        assertEquals(Outcome.APPLIED, send(Command("new", at, own("Maths"))).state)
        assertEquals(1, rows(), "and a repeat of one kept still answers from the record")
    }

    @Test
    fun `an answer that takes back what it did says what does`() = runBlocking {
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("q", Speaker.Felix, "A question", at))) }
        val marked = send(Command("one", at, MarkAnswered(listOf("q"))))
        assertNotNull(graph.stores.chat.value.messages.single().answeredAt)
        val undo = assertNotNull(marked.undo)
        assertEquals(Outcome.APPLIED, send(Command("two", at, undo)).state)
        assertNull(graph.stores.chat.value.messages.single().answeredAt)
        assertNull(send(Command("three", at, MarkAnswered(listOf("nothing")))).undo, "with nothing marked, there's nothing to take back")
    }

    @Test
    fun `clearing the chat leaves none of its words on record, and what isn't its stays`() = runBlocking {
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("q", Speaker.Felix, "A question", at))) }
        send(Command("said", at, SendMessage("the words of the chat", id = "m")))
        send(Command("told", at, ReplyFromNotification("the words of a reply", "q")))
        send(Command("rated", at, RateMessage("q", true, "what I thought of it")))
        send(Command("task", at, own("Essay")))
        assertEquals(Outcome.APPLIED, send(Command("gone", at, ClearChat)).state)
        val left = db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT group_concat(payload) FROM commands").use { it.next(); it.getString(1) } } }
        for (words in listOf("the words of the chat", "the words of a reply", "what I thought of it")) assertFalse(words in left, words)
        assertTrue("Essay" in left)
        assertEquals(5, rows(), "each stays on record, so a repeat still answers as it did")
        assertEquals(Outcome.APPLIED, send(Command("said", at, SendMessage("the words of the chat", id = "m"))).state)
        assertTrue(graph.stores.chat.value.messages.isEmpty(), "and makes nothing")
    }

    @Test
    fun `only the chat's copies going takes its words off the record`() = runBlocking {
        send(Command("said", at, SendMessage("the words of the chat", id = "m")))
        graph.backend.letGoOfCopies { it == "tasks.json" }
        val left = db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT group_concat(payload) FROM commands").use { it.next(); it.getString(1) } } }
        assertTrue("the words of the chat" in left)
    }

    @Test
    fun `a task the form wouldn't take is dropped, saying why, and nothing's made`() = runBlocking {
        val outcome = send(Command("one", at, SaveOwnTask("s", OwnTask(title = " "))))
        assertEquals(Outcome.DROPPED, outcome.state)
        assertEquals("It needs a name", outcome.why)
        assertTrue(graph.stores.tasks.value.tasks.isEmpty())
    }

    @Test
    fun `a website's moment is the server's, whatever the browser says`() = runBlocking {
        val before = System.currentTimeMillis()
        for ((id, moment) in listOf("early" to 1L, "late" to System.currentTimeMillis() + 86_400_000L)) {
            val command = Command(id, moment, SaveOwnTask(id, OwnTask(title = id)))
            graph.applier.apply(CommandBatch(listOf(command)), Client.WEBSITE, unknownBefore = before - SqliteBackend.COMMANDS_MS)
            assertTrue(graph.stores.tasks.value.tasks.single { it.title == id }.firstSeenAt in before..System.currentTimeMillis(), id)
        }
    }

    @Test
    fun `a phone's moment may be earlier, as one made offline is, but never later`() = runBlocking {
        send(Command("early", at, own("Earlier")))
        assertEquals(at, graph.stores.tasks.value.tasks.single { it.title == "Earlier" }.firstSeenAt)
        send(Command("late", System.currentTimeMillis() + 86_400_000L, own("Later")))
        assertTrue(graph.stores.tasks.value.tasks.single { it.title == "Later" }.firstSeenAt <= System.currentTimeMillis())
    }

    @Test
    fun `settings are held to what the screen would take`() = runBlocking {
        val check = graph.stores.settings.value.felixDefaultCheckMin
        assertEquals("That's out of range: when Felix checks again", send(Command("low", at, ChangeSettings(mapOf("felixDefaultCheckMin" to JsonPrimitive(-1))))).why)
        assertEquals("That isn't a value it can have", send(Command("words", at, ChangeSettings(mapOf("felixDefaultCheckMin" to JsonPrimitive("long"))))).why)
        assertEquals("That can't be changed", send(Command("shape", at, ChangeSettings(mapOf("version" to JsonPrimitive(1))))).why)
        assertEquals(check, graph.stores.settings.value.felixDefaultCheckMin)
        assertEquals(Outcome.APPLIED, send(Command("fine", at, ChangeSettings(mapOf("felixDefaultCheckMin" to JsonPrimitive(45))))).state)
        assertEquals(45, graph.stores.settings.value.felixDefaultCheckMin)
    }

    @Test
    fun `one that fails leaves nothing, in the database or in memory, and the next goes on`() = runBlocking {
        send(Command("one", at, own("Essay")))
        val before = graph.stores.settings.value
        // Its one good field written, then a value no setting can be read as.
        val outcome = send(Command("two", at, ChangeSettings(mapOf("felixDefaultCheckMin" to JsonPrimitive(55), "briefingWeekendMin" to JsonPrimitive("not a number")))))
        assertEquals(Outcome.DROPPED, outcome.state)
        assertNotNull(outcome.why)
        assertEquals(before, graph.stores.settings.value)
        assertEquals(1L, db.currentRevision())
        assertEquals(Outcome.APPLIED, send(Command("three", at, own("Maths"))).state)
        assertEquals(setOf("Essay", "Maths"), graph.stores.tasks.value.tasks.map { it.title }.toSet())
    }

    /** Another connection holding the write lock, as a checkpoint can: writes here are told the database is busy, at once. */
    private fun locked(): Connection {
        db.transactionless { c -> c.createStatement().use { it.execute("PRAGMA busy_timeout=20") } }
        return DriverManager.getConnection("jdbc:sqlite:${File(dir, "test.db").path}").apply { createStatement().use { it.execute("BEGIN IMMEDIATE") } }
    }

    /** The lock let go, as a brief fault passes. */
    private fun Connection.letGo() {
        createStatement().use { it.execute("ROLLBACK") }
        close()
    }

    /**
     * An applier on which the fault in [lock] passes as a failed command's put right: a brief one, gone by the moment it could be
     * given up on. While one lasts, nothing could go on record anyway.
     */
    private fun passing(lock: () -> Connection?) = CommandApplier(db, graph.backend, Commands(graph.owners, graph.clock), graph.owners, graph.clock, reload = {
        lock()?.letGo()
        graph.stores.tasks.reload()
    }) { _, _ -> }

    private fun rowsOf(state: String) = db.read { c ->
        c.prepareStatement("SELECT COUNT(*) FROM commands WHERE outcome = ?").use { q ->
            q.setString(1, state)
            q.executeQuery().use { it.next(); it.getInt(1) }
        }
    }

    @Test
    fun `a fault of the box leaves a command to go again, nothing of it on record, and its retry is applied`() = runBlocking {
        val command = Command("one", at, own("Essay"))
        var lock: Connection? = locked()
        val applier = passing { lock.also { lock = null } }
        assertFailsWith<SQLException> { applier.apply(CommandBatch(listOf(command)), "phone") }
        assertEquals(0, rows(), "so it can't be answered as gone")
        assertTrue(graph.stores.tasks.value.tasks.isEmpty(), "and nothing of it's left in memory")
        assertEquals(Outcome.APPLIED, send(command).state)
        assertEquals(listOf("Essay"), graph.stores.tasks.value.tasks.map { it.title })
        assertEquals(1, rowsOf(Outcome.APPLIED))
    }

    @Test
    fun `a batch stops at a fault, and sent again goes in order, what went through answering as it did`() = runBlocking {
        val batch = CommandBatch(listOf(Command("one", at, own("Essay")), Command("two", at, FinishOwnTask("own:s-Essay")), Command("three", at, own("Maths"))))
        var lock: Connection? = null
        var taken = false
        // The lock taken as the first has gone through.
        val applier = CommandApplier(db, graph.backend, Commands(graph.owners, graph.clock), graph.owners, graph.clock, reload = {
            lock?.letGo()
            lock = null
            graph.stores.tasks.reload()
        }) { _, _ ->
            if (!taken) lock = locked()
            taken = true
        }
        assertFailsWith<SQLException> { applier.apply(batch, "phone") }
        assertEquals(setOf("Essay"), graph.stores.tasks.value.tasks.map { it.title }.toSet(), "nothing goes ahead of the one that failed")
        assertTrue(graph.stores.tasks.value.tasks.single().isOpen)
        assertEquals(1, rows())
        val first = 1L
        val answers = applier.apply(batch, "phone")
        assertEquals(listOf(Outcome.APPLIED, Outcome.APPLIED, Outcome.APPLIED), answers.map { it.state })
        assertEquals(first, answers.first().revision, "the first answers as it did, and isn't applied twice")
        assertEquals(setOf("Essay", "Maths"), graph.stores.tasks.value.tasks.map { it.title }.toSet())
        assertFalse(graph.stores.tasks.value.tasks.single { it.title == "Essay" }.isOpen)
    }

    @Test
    fun `a bug in a release loses nothing, as a failure's no answer, and the release that mends it applies what's waited`() = runBlocking {
        var broken = true
        val owners = object : Owners by graph.owners {
            override val ownTasks get() = if (broken) error("A made-up bug") else graph.owners.ownTasks
        }
        val applier = CommandApplier(db, graph.backend, Commands(owners, graph.clock), owners, graph.clock, reload = { graph.stores.tasks.reload() }) { _, _ -> }
        val batch = CommandBatch(listOf(Command("one", at, own("Essay")), Command("two", at, own("Maths"))))
        assertFailsWith<IllegalStateException> { applier.apply(batch, "phone") }
        assertEquals(0, rows(), "nothing that says it's been dealt with")
        assertTrue(graph.stores.tasks.value.tasks.isEmpty())
        broken = false
        assertEquals(listOf(Outcome.APPLIED, Outcome.APPLIED), applier.apply(batch, "phone").map { it.state })
        assertEquals(setOf("Essay", "Maths"), graph.stores.tasks.value.tasks.map { it.title }.toSet())
    }

    @Test
    fun `what the box does with a database that's lost a table isn't taken out on the command`() = runBlocking {
        send(Command("one", at, own("Essay")))
        // A release gone wrong: every command would fail, and none of them is at fault.
        db.transaction { c -> c.createStatement().use { it.execute("ALTER TABLE store_history RENAME TO store_history_gone") } }
        assertFailsWith<SQLException> { send(Command("two", at, own("Maths"))) }
        assertEquals(0, rowsOf(Outcome.DROPPED))
        db.transaction { c -> c.createStatement().use { it.execute("ALTER TABLE store_history_gone RENAME TO store_history") } }
        assertEquals(Outcome.APPLIED, send(Command("two", at, own("Maths"))).state)
    }

    @Test
    fun `a command waiting behind one that fails part-way builds on nothing it left in memory`() = runBlocking {
        send(Command("one", at, own("Essay")))
        // Only the tasks can be written: finishing one writes them, and fails at the next store it reaches.
        db.transaction { c ->
            c.createStatement().use { it.execute("CREATE TRIGGER only_tasks BEFORE INSERT ON store_history WHEN NEW.name <> 'tasks.json' BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        }
        val free = CompletableDeferred<Unit>()
        val holding = launch(Dispatchers.IO) { db.command { free.await() } }
        delay(100)
        val failing = async(Dispatchers.IO) { runCatching { send(Command("two", at, FinishOwnTask("own:s-Essay"))) } }
        delay(100)
        val next = async(Dispatchers.IO) { send(Command("three", at, own("Maths"))) }
        delay(100)
        free.complete(Unit)
        holding.join()
        assertTrue(failing.await().exceptionOrNull() is SQLException)
        assertEquals(Outcome.APPLIED, next.await().state)
        val open = { graph.stores.tasks.value.tasks.filter { it.isOpen }.map { it.title }.toSet() }
        assertEquals(setOf("Essay", "Maths"), open())
        graph.stores.tasks.reload()
        assertEquals(setOf("Essay", "Maths"), open(), "and nothing of it reached the database")
    }

    @Test
    fun `a revision taken in putting a failed command right is heard, as any other is`() = runBlocking {
        send(Command("one", at, own("Essay")))
        // Only the tasks can be written: finishing one writes them, and fails at the next store it reaches.
        db.transaction { c ->
            c.createStatement().use { it.execute("CREATE TRIGGER only_tasks BEFORE INSERT ON store_history WHEN NEW.name <> 'tasks.json' BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        }
        val heard = mutableListOf<Long>()
        var first = true
        // A job's write as the stores are read again: held, as the command's still being put right, and made afresh.
        val reload: suspend () -> Unit = {
            if (first) {
                first = false
                CoroutineScope(Dispatchers.IO).async { graph.stores.tasks.update { state -> state.copy(tasks = state.tasks.map { it.copy(detail = "A job's") }) } }.await()
            }
        }
        val applier = CommandApplier(db, graph.backend, Commands(graph.owners, graph.clock), graph.owners, graph.clock, reload) { revision, _ -> heard += revision }
        val before = db.currentRevision()
        assertFailsWith<SQLException> { applier.apply(CommandBatch(listOf(Command("two", at, FinishOwnTask("own:s-Essay")))), "phone") }
        assertTrue(db.currentRevision() > before, "the job's write took one")
        assertEquals(listOf(db.currentRevision()), heard)
    }

    @Test
    fun `a command changing thread on the way is still one transaction, and a read sees it only once it's done`() = runBlocking {
        db.setMeta("probe", "before")
        val during = db.command {
            withContext(Dispatchers.IO) { db.setMeta("probe", "during") }
            db.read { c -> c.prepareStatement("SELECT value FROM meta WHERE key = 'probe'").use { q -> q.executeQuery().use { it.next(); it.getString(1) } } }
        }
        assertEquals("before", during)
        assertEquals("during", db.meta("probe"))
    }

    @Test
    fun `what can't be taken back comes after the commit, in its order, and now with no command open`() = runBlocking<Unit> {
        val told = mutableListOf<String>()
        db.afterCommit { told += "with none open" }
        assertEquals(listOf("with none open"), told)
        db.command {
            db.setMeta("probe", "written")
            db.afterCommit { told += db.read { c -> c.prepareStatement("SELECT value FROM meta WHERE key = 'probe'").use { q -> q.executeQuery().use { it.next(); it.getString(1) } } } }
            db.afterCommit { told += "second" }
            assertEquals(listOf("with none open"), told)
        }
        assertEquals(listOf("with none open", "written", "second"), told)
        db.command { db.setMeta("probe", "the next") }
        assertEquals(listOf("with none open", "written", "second"), told, "once")
    }

    @Test
    fun `what can't be taken back never comes for a command rolled back, nor at the next one`() = runBlocking<Unit> {
        val told = mutableListOf<String>()
        assertTrue(runCatching { db.command { db.afterCommit { told += "rolled back" }; error("no") } }.isFailure)
        db.command { db.afterCommit { told += "the next" } }
        assertEquals(listOf("the next"), told)
    }

    @Test
    fun `what comes after a commit can't fail what's committed, nor stop what comes after it`() = runBlocking<Unit> {
        val told = mutableListOf<String>()
        val answer = db.command {
            db.setMeta("probe", "written")
            db.afterCommit { error("made up") }
            db.afterCommit { told += "the rest" }
            "committed"
        }
        assertEquals("committed", answer)
        assertEquals(listOf("the rest"), told)
        assertEquals("written", db.meta("probe"))
    }

    @Test
    fun `one that throws in a command is gone`() = runBlocking {
        db.setMeta("probe", "before")
        val failed = runCatching {
            db.command {
                withContext(Dispatchers.IO) { db.setMeta("probe", "during") }
                error("no")
            }
        }
        assertTrue(failed.isFailure)
        assertEquals("before", db.meta("probe"))
        assertNull(failed.getOrNull())
    }
}
