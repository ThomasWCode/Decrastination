package com.thomaswcode.decrastination.sync.protocol

import com.thomaswcode.decrastination.block.AnkiWatch
import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.Fetched
import com.thomaswcode.decrastination.core.Given
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskPhoto
import com.thomaswcode.decrastination.core.HalfDay
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.Replay
import com.thomaswcode.decrastination.core.ReplayClock
import com.thomaswcode.decrastination.core.Rule
import com.thomaswcode.decrastination.core.newStepId
import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.OutboxState
import com.thomaswcode.decrastination.data.Reset
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.felix.Conversation
import com.thomaswcode.decrastination.felix.Looks
import com.thomaswcode.decrastination.learn.AnkiReading
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.learn.DeckCount
import com.thomaswcode.decrastination.learn.Learning
import com.thomaswcode.decrastination.needs.Needs
import com.thomaswcode.decrastination.sources.SourceRead
import com.thomaswcode.decrastination.sync.GmailFinishes
import com.thomaswcode.decrastination.settings.Preferences
import com.thomaswcode.decrastination.sync.Syncer
import com.thomaswcode.decrastination.tasks.Instructions
import com.thomaswcode.decrastination.tasks.OwnTasks
import com.thomaswcode.decrastination.tasks.TaskEdit
import com.thomaswcode.decrastination.tasks.TasksHarness
import java.nio.file.Files
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A screen's change as data (D-140): every action goes and comes back whole, and a command's time and ids are its own on either side. */
class CommandsTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** One of each action there is: a new one fails [everyActionIsHere] till it's added. */
    private val samples: List<Action> = listOf(
        SaveOwnTask("s", OwnTask(title = "t", steps = listOf(OwnStep("a", 10))), fromForm = true, wasIndexes = listOf(0)),
        FinishOwnTask("t"), ReopenOwnTask("t"), DeleteOwnTask("t"),
        AddOwnChange("i", "words", About(taskId = "t"), Change(ChangeType.StartFrom, taskId = "t", time = 5L)),
        TakeBackQuick("t", ChangeType.DueBy), ApplyInstruction("i"), DeleteInstruction("i"), RereadInstruction("i", "words"), NotSame("a", "b"), AnswerTimetable(keep = true),
        AddNoSchool(NoSchool("2026-11-02", "2026-11-03", "a break")), AddHalfDay(HalfDay("2026-11-02", 780)), DeleteNoSchool(NoSchool("2026-11-02", "2026-11-03")), DeleteHalfDay(HalfDay("2026-11-02", 780)),
        TickBlock("t", 1, "a step"), StartTimer("t", 1), StopTimer, NoteActivity(listOf("t")),
        StartSession("t", 1, "previous", "step"), StopSession("session"),
        SendMessage("hello", About(taskId = "t"), "m", "r", false), SendMessage("", id = "m", files = listOf(ChatFile("0a1b2c3d4e5f6a7b8c9d", "notes.pdf", 5L, "application/pdf"))), AnswerPcAsk("m", true), ReplyFromNotification("hello", "m"), WithdrawQuestion("m"), CancelAnswer, MarkAnswered(listOf("m")), UnmarkAnswered(Conversation.Marked(setOf("m"), 5L)),
        RateMessage("m", true, "good", "this one"), ReadChat(5L), ClearChat, ApplyProposal("m", "p", OwnTask(title = "t")), UndoProposal("m", "p"), DiscardProposal("m", "p", false), UndoAct("m", 1), UndoMemory("m", 1), EndCheckInFlow,
        Remember(listOf(Given(text = "a rule", kind = Given.RULE))), DeleteRule(Rule("a rule", 5L)), DeleteFact(Fact("topic", "a fact", 5L)), AddNote("t", "a note"), DeleteNote("n"),
        ChangeSettings(mapOf("felixDefaultCheckMin" to JsonPrimitive(30))),
        RecordCheckIn(CheckIn("2026-W44", 5L, 3, "", "", "", ""), 5L), ForgetCalibration("k"), ResetData(Reset.Chat), UndoTidy(5L),
        ObserveSources(listOf(SourceObserved(Source.Teams, 5L, SourceRead(listOf(Fetched("a", "an essay", Kind.Homework, subSteps = listOf(SubStep("plan", 10)))), dataAsOf = 4L, note = "a note")), SourceObserved(Source.Anki, 5L, failed = "no answer"), SourceObserved(Source.Teams, 6L))),
        NoteSource(Source.Teams, "a note"), ObserveCalendar(CalendarRead(events = listOf(CalendarEvent(1, "an event", 5L, 6L, allDay = false)))),
        AnkiCame(5L, AnkiReading(5L, mapOf(1L to DeckCount(1, 2, 3)), entering = true)), AnkiWent(6L), AnkiReset, TimerOver,
        AttachPhoto("t", TaskPhoto("photos/t.jpg", "abcd", 5L)),
        FinishGmail("t"), UnfinishGmail("t", "w"), SortGmail("t"), ConfirmGmail(confirmed = false),
        DismissNeed("gmail:1"), ReopenNeed("gmail:1"), AskDraft("gmail:1"), ReadSchoolMail,
    )

    @Test
    fun `every action is here`() {
        val kinds = Action.serializer().descriptor.getElementDescriptor(1).elementNames.toSet()
        val samples = samples.map { sample -> json.parseToJsonElement(json.encodeToString(Action.serializer(), sample)).let { (it as JsonObject).getValue("type").toString().trim('"') } }.toSet()
        assertEquals(kinds, samples)
    }

    @Test
    fun `every command goes and comes back whole`() {
        for (action in samples) {
            val command = Command("id", 5L, action)
            assertEquals(command, json.decodeFromString(Command.serializer(), json.encodeToString(Command.serializer(), command)), action.toString())
        }
    }

    @Test
    fun `a saved own task's steps keep which each was through the wire`() {
        val made = OwnTask(title = "t", steps = listOf(OwnStep("renamed", 10, wasIndex = 2), OwnStep("new", 5)), fromForm = true)
        val action = SaveOwnTask.of("s", made)
        val back = json.decodeFromString(Action.serializer(), json.encodeToString(Action.serializer(), action)) as SaveOwnTask
        assertTrue(back.fromForm)
        assertEquals(listOf(2, null), back.wasIndexes)
    }

    @Test
    fun `a command's ids are the same each time it's applied, and differ from another's`() {
        fun drawn(seed: String): List<String> {
            val replay = Replay(5L, seed)
            Replay.current.set(replay)
            try {
                return listOf(Ids.next(), Ids.next(), newStepId())
            } finally {
                Replay.current.remove()
            }
        }
        assertEquals(drawn("a"), drawn("a"))
        assertNotEquals(drawn("a"), drawn("b"))
        assertEquals(3, drawn("a").toSet().size)
    }

    @Test
    fun `outside a command, ids are random and the clock's the real one`() {
        assertNull(Replay.current.get())
        assertNotEquals(Ids.next(), Ids.next())
        assertEquals(7L, ReplayClock(FixedClock(7L)).now())
    }

    @Test
    fun `a command's moment and ids stay with it across threads`() = runBlocking {
        val clock = ReplayClock(FixedClock(7L))
        val first = withContext(Replay.current.asContextElement(Replay(5L, "a"))) {
            withContext(Dispatchers.IO) {
                assertEquals(7L, clock.liveNow(), "a replay cannot extend a live approval deadline")
                clock.now() to Ids.next()
            }
        }
        val again = withContext(Replay.current.asContextElement(Replay(5L, "a"))) { withContext(Dispatchers.Default) { clock.now() to Ids.next() } }
        assertEquals(5L, first.first)
        assertEquals(first, again)
        assertEquals(7L, clock.now())
    }

    @Test
    fun `a reset says what it came to, and one that didn't happen is refused`() {
        val reset = ResetData(Reset.Chat)
        assertEquals("Chat: reset.", reset.said("Chat: reset."))
        assertNull(reset.refused("Chat: reset."))
        assertEquals("${BackupService.NOTHING_RESET}: made up", reset.refused("${BackupService.NOTHING_RESET}: made up"))
    }

    @Test
    fun `settings changes that overlap, each building on the last, lose none`() = runBlocking {
        val dir = Files.createTempDirectory("settings").toFile()
        try {
            val clock = FixedClock(1_000L)
            val stores = Stores(dir, Plain)
            val made = Preferences(stores.settings)
            val owners = object : Owners {
                override val tasks = stores.tasks
                override val ownTasks: OwnTasks get() = error("not here")
                override val instructions: Instructions get() = error("not here")
                override val focus: Focus get() = error("not here")
                override val conversation: Conversation get() = error("not here")
                override val looks: Looks get() = error("not here")
                override val preferences = made
                override val learning: Learning get() = error("not here")
                override val backups: BackupService get() = error("not here")
                override val sources: Syncer get() = error("not here")
                override val ankiWatch: AnkiWatch get() = error("not here")
                override val photos: Photos get() = error("not here")
                override val gmail: GmailFinishes get() = error("not here")
                override val needs: Needs get() = error("not here")

                override suspend fun calendarSeen(read: CalendarRead) = error("not here")
            }
            val commands = Commands(owners, clock)
            (1..30).map { i -> async(Dispatchers.Default) { commands.changeSettings { it.copy(hintsSeen = it.hintsSeen + "hint $i") } } }.awaitAll()
            assertEquals(30, stores.settings.value.hintsSeen.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A calendar read of one event named [name]: a command told apart by it. */
    private fun named(name: String) = CalendarRead(events = listOf(CalendarEvent(1, name, 0, 1, allDay = false)))

    @Test
    fun `a form overtaken by a pull never reaches disk even briefly`() = runBlocking {
        TasksHarness().use { h ->
            val writes = mutableListOf<OutboxState>()
            val outbox = JsonStore(h.dir.resolve("watched.json"), OutboxState.serializer(), ::OutboxState,
                onWrite = { writes += it; it }, migrations = h.stores.outbox.migrations)
            val commands = Commands(h, h.clock, outbox, queuing = { true })
            assertTrue(h.ownTasks.saveOwnTask("example", OwnTask("Original")))
            val edit = SaveOwnTask.of("example", OwnTask("Draft"), TaskEdit.fingerprint(h.stores.tasks.value.tasks.single()))
            val finishPull = CompletableDeferred<Unit>()
            val pulling = async(start = CoroutineStart.UNDISPATCHED) {
                commands.replacing {
                    finishPull.await()
                    h.ownTasks.saveOwnTask("example", OwnTask("Newer"))
                }
            }
            val saving = async(start = CoroutineStart.UNDISPATCHED) { commands.act(edit) }
            val sending = async(start = CoroutineStart.UNDISPATCHED) { commands.sending() }
            finishPull.complete(Unit)
            withTimeout(5_000) {
                assertTrue(pulling.await())
                assertFalse(saving.await())
                assertTrue(sending.await().isEmpty())
            }
            commands.send(edit)
            assertTrue(writes.isEmpty())
            assertEquals("Newer", h.stores.tasks.value.tasks.single().title)
            assertTrue(commands.act(SaveOwnTask("other", OwnTask("New task"))))
            assertEquals(1, writes.single().commands.size)
        }
    }

    @Test
    fun `a command begun as the switch lets those under way finish waits for it and is queued, one made inside those going on`() = runBlocking {
        val dir = Files.createTempDirectory("switching").toFile()
        try {
            val stores = Stores(dir, Plain)
            val held = CompletableDeferred<Unit>()
            val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
            var queued = false
            lateinit var commands: Commands
            val owners = object : Owners {
                override val tasks = stores.tasks
                override val ownTasks: OwnTasks get() = error("not here")
                override val instructions: Instructions get() = error("not here")
                override val focus: Focus get() = error("not here")
                override val conversation: Conversation get() = error("not here")
                override val looks: Looks get() = error("not here")
                override val preferences: Preferences get() = error("not here")
                override val learning: Learning get() = error("not here")
                override val backups: BackupService get() = error("not here")
                override val sources: Syncer get() = error("not here")
                override val ankiWatch: AnkiWatch get() = error("not here")
                override val photos: Photos get() = error("not here")
                override val gmail: GmailFinishes get() = error("not here")
                override val needs: Needs get() = error("not here")

                // The one under way as the switch begins is held there, then makes another inside it.
                override suspend fun calendarSeen(read: CalendarRead) {
                    val name = read.events.single().title
                    if (name == "under way") {
                        held.await()
                        commands.act(ObserveCalendar(named("inside it")))
                    }
                    seen += name
                }
            }
            commands = Commands(owners, FixedClock(1_000L), stores.outbox, queuing = { queued })
            withTimeout(10_000) {
                // Each begun at once, in turn, so each has gone as far as it can before the next begins.
                val under = async(start = CoroutineStart.UNDISPATCHED) { commands.act(ObserveCalendar(named("under way"))) }
                val switch = async(start = CoroutineStart.UNDISPATCHED) { commands.switching(over = { queued = true }, read = { seen.toList() }) }
                val begun = async(start = CoroutineStart.UNDISPATCHED) { commands.act(ObserveCalendar(named("begun as it drains"))) }
                assertEquals(emptyList(), seen.toList(), "none made unqueued as it drains")
                held.complete(Unit)
                assertEquals(listOf("inside it", "under way"), switch.await(), "the seed has those made before it")
                under.await()
                begun.await()
                assertEquals(listOf("inside it", "under way", "begun as it drains"), seen.toList())
                assertEquals(listOf("begun as it drains"), stores.outbox.value.commands.map { (it.action as ObserveCalendar).read.events.single().title }, "queued, as made after it")
                // Mirroring again, as after a switch refused: one made then is made unqueued, as before it.
                queued = false
                commands.act(ObserveCalendar(named("mirroring again")))
                assertEquals("mirroring again", seen.last())
                assertEquals(1, stores.outbox.value.commands.size)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `two sides applying one command end the same`() = runBlocking {
        fun harness() = TasksHarness()
        val phone = harness()
        val server = harness()
        try {
            val task = OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 40)))
            val command = Command("the-id", phone.clock.now() + 60_000, SaveOwnTask.of("e", task))
            // An hour apart: only the command's own moment can make the two the same.
            server.clock.time += 3_600_000
            for (side in listOf(phone, server)) side.commands.apply(command)
            assertEquals(phone.stores.tasks.text(), server.stores.tasks.text())
            assertEquals(command.at, phone.stores.tasks.value.tasks.single().firstSeenAt)
            assertTrue(phone.stores.tasks.value.tasks.single().subSteps.all { it.id.isNotEmpty() })
        } finally {
            phone.close()
            server.close()
        }
    }
}
