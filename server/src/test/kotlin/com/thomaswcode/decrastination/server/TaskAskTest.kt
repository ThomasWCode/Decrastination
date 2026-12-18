package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.CheckInDraft
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.enrich.AiUsage
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.sync.protocol.SESSION_CHANGED
import com.thomaswcode.decrastination.views.CheckInAsk
import com.thomaswcode.decrastination.views.TaskAsk
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.sql.SQLException
import java.time.Instant
import java.util.zip.ZipInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What the website asks of a task (docs/spec/website.md): made the commands the phone's sheet would make, by the phone's rules. */
class TaskAskTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val dir: File = Files.createTempDirectory("asks").toFile()
    private val db = Database(File(dir, "test.db").path).apply { setMeta("mode", ServerGraph.COMMANDS) }
    private val graph = ServerGraph(db, dir, Plain, "test")
    private val own = "own:s"
    private val teams = "teams:t"

    @AfterTest
    fun cleanUp() {
        db.close()
        dir.deleteRecursively()
    }

    private suspend fun withTasks() {
        graph.applier.apply(CommandBatch(listOf(Command("own", System.currentTimeMillis(), SaveOwnTask("s", OwnTask(title = "Essay", minutes = 30))))), Client.WEBSITE)
        val now = System.currentTimeMillis()
        graph.stores.tasks.update { it.copy(tasks = it.tasks + TaskItem(teams, Source.Teams, "t", "Worksheet", kind = Kind.Homework, sourceEffortMin = 30, firstSeenAt = now, lastSeenAt = now)) }
    }

    private fun task(id: String) = graph.stores.tasks.value.tasks.single { it.id == id }

    private fun day(plus: Long) = Instant.now().atZone(graph.clock.zone()).toLocalDate().plusDays(plus).toString()

    @Test
    fun `a due date on yours changes it, on a source's it's a change of yours`() = runBlocking<Unit> {
        withTasks()
        val at = System.currentTimeMillis() + 7 * 86_400_000L
        assertTrue(graph.ask(own, TaskAsk(TaskAsk.DUE, at = at)).done)
        assertEquals(at / 60_000, assertNotNull(task(own).dueAt) / 60_000)
        assertTrue(graph.stores.instructions.value.applied.isEmpty(), "yours is changed itself")
        assertTrue(graph.ask(teams, TaskAsk(TaskAsk.DUE, at = at)).done)
        assertEquals(1, graph.stores.instructions.value.applied.size)
        assertNotNull(task(teams).mine.dueAt?.value)
    }

    @Test
    fun `minutes are held to what the task can take`() = runBlocking<Unit> {
        withTasks()
        assertTrue(graph.ask(own, TaskAsk(TaskAsk.MINUTES, minutes = 45)).done)
        assertEquals(45, task(own).sourceEffortMin)
        val refused = graph.ask(own, TaskAsk(TaskAsk.MINUTES, minutes = 0))
        assertFalse(refused.done)
        assertEquals("Its minutes must be from 1 to 3600", refused.said)
    }

    @Test
    fun `a start is a day, and yours keeps what the form would take`() = runBlocking<Unit> {
        withTasks()
        assertTrue(graph.ask(own, TaskAsk(TaskAsk.START, date = day(2))).done)
        assertNotNull(task(own).notBefore)
        val late = System.currentTimeMillis() + 86_400_000L
        val refused = graph.ask(own, TaskAsk(TaskAsk.DUE, at = late))
        assertFalse(refused.done, "it can't be due before it can start")
        assertEquals("It can't start after it's due", refused.said)
    }

    @Test
    fun `what's asked of a task that's gone is said, and what isn't understood`() = runBlocking<Unit> {
        assertEquals("That task had gone", graph.ask("own:nothing", TaskAsk(TaskAsk.DUE, at = 1)).said)
        withTasks()
        assertEquals("That can't be asked", graph.ask(own, TaskAsk("something else")).said)
        assertEquals("That needs a date and a time", graph.ask(own, TaskAsk(TaskAsk.DUE)).said)
        assertEquals("That needs a date", graph.ask(own, TaskAsk(TaskAsk.START, date = "not a date")).said)
    }

    @Test
    fun `each Clear takes off its own, not what another put back from when the page was drawn`() = runBlocking<Unit> {
        withTasks()
        assertTrue(graph.ask(own, TaskAsk(TaskAsk.DUE, at = System.currentTimeMillis() + 7 * 86_400_000L)).done)
        assertTrue(graph.ask(own, TaskAsk(TaskAsk.START, date = day(2))).done)
        val drawn = assertNotNull(graph.task(own)).fields.mapNotNull { it.undo?.ask }
        assertEquals(listOf(TaskAsk.CLEAR_DUE, TaskAsk.CLEAR_START), drawn.map { it.kind })
        drawn.forEach { assertTrue(graph.ask(own, it).done) }
        assertNull(task(own).dueAt)
        assertNull(task(own).notBefore)
    }

    @Test
    fun `Home only leaves what's changed since the page was drawn, and Anywhere takes it back`() = runBlocking<Unit> {
        withTasks()
        val home = assertNotNull(assertNotNull(graph.task(own)).actions.single { it.label == "Home only" }.ask)
        assertTrue(graph.ask(own, TaskAsk(TaskAsk.MINUTES, minutes = 45)).done)
        assertTrue(graph.ask(own, home).done)
        assertEquals("home", OwnTaskRules.draftOf(task(own)).where)
        assertEquals(45, task(own).sourceEffortMin)
        val anywhere = assertNotNull(assertNotNull(graph.task(own)).actions.single { it.label == "Anywhere" }.ask)
        assertTrue(graph.ask(own, anywhere).done)
        assertEquals("anywhere", OwnTaskRules.draftOf(task(own)).where)
    }

    @Test
    fun `what's only for your own isn't made of a source's task`() = runBlocking<Unit> {
        withTasks()
        for (kind in listOf(TaskAsk.CLEAR_DUE, TaskAsk.CLEAR_START, TaskAsk.HOME, TaskAsk.ANYWHERE)) {
            assertEquals("That can't be changed on it", graph.ask(teams, TaskAsk(kind)).said, kind)
        }
        assertTrue(graph.stores.instructions.value.applied.isEmpty())
    }

    @Test
    fun `one photo is read at a time, and the next can go once it's done`() = runBlocking<Unit> {
        val reading = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        val first = async(Dispatchers.Default) {
            graph.readPhoto(jpeg) {
                started.complete(Unit)
                reading.await()
                null to "Read"
            }
        }
        started.await()
        assertNull(graph.readPhoto(jpeg) { null to "A second call" }, "turned away, with no call made")
        reading.complete(Unit)
        assertEquals("Read", first.await()?.why)
        assertEquals("Next", graph.readPhoto(jpeg) { null to "Next" }?.why)
    }

    @Test
    fun `a reading that fails doesn't hold the next up`() = runBlocking<Unit> {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        assertFailsWith<IOException> { graph.readPhoto(jpeg) { throw IOException("The call failed") } }
        assertEquals("Next", graph.readPhoto(jpeg) { null to "Next" }?.why)
    }

    @Test
    fun `a timer's started on the task the page shows, as something done on it`() = runBlocking<Unit> {
        withTasks()
        val start = assertNotNull(assertNotNull(graph.task(own)).actions.first { it.label == "Start" }.ask)
        assertTrue(graph.ask(own, start).done)
        val timer = assertNotNull(graph.stores.session.value.timer)
        assertEquals(own to null, timer.taskId to timer.stepIndex)
        assertTrue(timer.running)
        assertTrue(graph.stores.chat.value.felix.activity.containsKey(own), "something done on it")
        assertTrue(assertNotNull(graph.task(own)).actions.any { it.label.startsWith("Stop") })
    }

    @Test
    fun `a timer on a task that's gone says so`() = runBlocking<Unit> {
        withTasks()
        graph.stores.tasks.update { state -> state.copy(tasks = state.tasks.map { if (it.id == own) it.copy(status = Status.Done) else it }) }
        assertEquals(SESSION_CHANGED, graph.ask(own, TaskAsk(TaskAsk.SESSION)).said)
        assertEquals("Refresh the task before starting a timer.", graph.ask(own, TaskAsk(TaskAsk.TIMER)).said)
    }

    @Test
    fun `the week's check-in is kept as the phone's form keeps it, trimmed, once, and sets off the review`() = runBlocking<Unit> {
        val week = graph.week().week
        val kept = graph.checkIn(CheckInAsk(week, 4, avoided = "  the essay  ", energy = "evenings"))
        assertTrue(kept.done, kept.said)
        val checkIn = graph.stores.log.value.checkIns.single()
        assertEquals("the essay", checkIn.avoided)
        assertEquals("evenings", checkIn.energy)
        assertEquals(4, checkIn.feel)
        assertTrue(graph.week().done)
        withTimeout(10_000) { graph.stores.log.state.first { it.reviews.isNotEmpty() } }
        val again = graph.checkIn(CheckInAsk(week, 2))
        assertFalse(again.done)
        assertEquals("That week's check-in is done", again.said)
        assertEquals(4, graph.stores.log.value.checkIns.single().feel)
    }

    @Test
    fun `a check-in finished in the chat sets off the review too`() = runBlocking<Unit> {
        graph.owners.ports.review()
        withTimeout(10_000) { graph.stores.log.state.first { it.reviews.isNotEmpty() } }
    }

    @Test
    fun `a check-in ends Felix's questions, should he have begun them`() = runBlocking<Unit> {
        graph.stores.chat.update { it.copy(felix = it.felix.copy(checkInDraft = CheckInDraft(graph.week().week))) }
        assertTrue(graph.checkIn(CheckInAsk(graph.week().week, 3)).done)
        assertNull(graph.stores.chat.value.felix.checkInDraft)
    }

    /** Store [name] can't be written, as with a bug: what writes it fails, and what's gone before it stands. */
    private fun noWriting(name: String) = db.transaction { c ->
        c.createStatement().use { it.execute("CREATE TRIGGER no_writing BEFORE INSERT ON store_history WHEN NEW.name = '$name' BEGIN SELECT RAISE(ABORT, 'made up'); END") }
    }

    private fun writing() = db.transaction { c -> c.createStatement().use { it.execute("DROP TRIGGER no_writing") } }

    @Test
    fun `a check-in kept is said to be, whatever comes of what follows it, and its review is set off all the same`() = runBlocking<Unit> {
        graph.stores.chat.update { it.copy(felix = it.felix.copy(checkInDraft = CheckInDraft(graph.week().week))) }
        noWriting("chat.json")
        val kept = graph.checkIn(CheckInAsk(graph.week().week, 3))
        writing()
        assertTrue(kept.done, kept.said)
        assertEquals(1, graph.stores.log.value.checkIns.size)
        assertEquals(graph.week().week, graph.stores.chat.value.felix.checkInDraft?.week, "what failed is put right, not half done")
        withTimeout(10_000) { graph.stores.log.state.first { it.reviews.isNotEmpty() } }
    }

    @Test
    fun `a step failing after one that stood says part of it went through, not that nothing did`() = runBlocking<Unit> {
        withTasks()
        noWriting("chat.json")
        val started = graph.ask(own, TaskAsk(TaskAsk.SESSION))
        writing()
        assertFalse(started.done)
        assertEquals("Only part of that went through", started.said)
        assertEquals(true, graph.stores.session.value.timer?.running, "the first stands")
    }

    @Test
    fun `the first step failing is thrown, as nothing's happened, and the page can say so`() = runBlocking<Unit> {
        withTasks()
        noWriting("session.json")
        assertFailsWith<SQLException> { graph.ask(own, TaskAsk(TaskAsk.SESSION)) }
        writing()
        assertNull(graph.stores.session.value.timer)
    }

    @Test
    fun `a feeling off the scale isn't kept, and nothing follows it`() = runBlocking<Unit> {
        graph.stores.chat.update { it.copy(felix = it.felix.copy(checkInDraft = CheckInDraft(graph.week().week))) }
        assertEquals("How the week felt is from 1 to 5", graph.checkIn(CheckInAsk(graph.week().week, 0)).said)
        assertTrue(graph.stores.log.value.checkIns.isEmpty())
        assertNotNull(graph.stores.chat.value.felix.checkInDraft)
    }

    @Test
    fun `the record's a zip of its tables`() = runBlocking<Unit> {
        withTasks()
        val names = ZipInputStream(graph.record().inputStream()).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() }
        assertTrue("completions.csv" in names, names.toString())
    }

    @Test
    fun `Claude's off on Stats while there's no key and nothing's been spent`() = runBlocking<Unit> {
        fun claude() = graph.stats(null).tiles.single { it.label == "Claude this month" }
        assertEquals("Off", claude().value)
        graph.stores.model.update { it.copy(aiUsage = AiUsage(AiUsage.monthOf(System.currentTimeMillis(), graph.clock.zone()), 0.5, 3)) }
        assertEquals("$0.50", claude().value, "what's been spent is said, whoever's key it was")
    }

    @Test
    fun `a photo's offered only with Claude's key on the box and tasks that can be saved`() = runBlocking<Unit> {
        assertNull(graph.work().photoSide, "no key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        assertNull(graph.work().photoSide, "Claude on, and still no key")
        val keyed = ServerGraph(db, dir, Plain, "test", claudeKey = "a made-up key")
        assertNotNull(keyed.work().photoSide)
        keyed.stores.settings.update { it.copy(aiEnabled = false) }
        assertNull(keyed.work().photoSide, "Claude's off")
    }

    @Test
    fun `with no key, a photo says so and calls nothing`() = runBlocking<Unit> {
        val read = assertNotNull(graph.readPhoto(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertTrue(read.tasks.isEmpty())
        assertNotNull(read.why)
    }

    @Test
    fun `Work says whether anything can be changed`() = runBlocking<Unit> {
        withTasks()
        assertTrue(graph.work().canChange)
        graph.modeForATest("mirror")
        assertFalse(graph.work().canChange)
    }
}
