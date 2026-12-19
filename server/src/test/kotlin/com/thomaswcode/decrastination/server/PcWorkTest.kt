package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.ChatState
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.PcStep
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.felix.PcJob
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Jobs on your PC as the server keeps them (D-190): run today as the PC comes on, asked about past midnight, dropped after two days
 * (your word); one the PC took and never answered over, never run again; its asks answered, or not in time.
 */
class PcWorkTest {
    private val london = ZoneId.of("Europe/London")
    private val clock = FixedClock(at("2026-12-13T10:00"), london)
    private val db = Database(":memory:")
    private val queue = WorkQueue(db, once = setOf(PcWork.PC))
    private val dir = Files.createTempDirectory("pcwork").toFile()
    private val files = FileStore(dir, clock)
    private var messages = listOf<ChatMessage>()
    private var there = false
    private val said = mutableListOf<String>()
    private val records = mutableListOf<String>()
    private var history = emptyList<PcStep>()
    private var failDelivery = false

    private val felix = object : PcWork.Felix {
        override suspend fun ask(ask: PcAsk): String {
            val id = "ask-${messages.size}"
            messages = messages + ChatMessage(id, Speaker.Felix, "asking", clock.now(), kind = MessageKind.Ask, byApp = true, ask = ask)
            return id
        }

        override suspend fun settle(id: String, state: PcAsk.State): Boolean {
            messages = messages.map { if (it.id == id) it.copy(ask = it.ask?.copy(state = state, answeredAt = clock.now())) else it }
            return true
        }

        override suspend fun done(text: String, files: List<ChatFile>, steps: List<PcStep>) {
            if (failDelivery) throw IOException("interrupted")
            said += text
            history = steps
        }

        override suspend fun note(line: String) {
            said += line
        }
    }

    private val pc = PcWork(queue, files, clock, { ChatState(messages = messages) }, felix, { there }, { "about them" }, { _, _, outcome -> records += outcome })

    @AfterTest
    fun close() {
        db.close()
        dir.deleteRecursively()
    }

    private fun at(text: String) = LocalDateTime.parse(text).atZone(london).toInstant().toEpochMilli()

    private fun job(id: String = "m1") = runBlocking { assertNull(pc.queue(PcJob("tidy the desktop", "tidy my desktop", emptyList(), id))) }

    private fun sleepFor(ms: Long) {
        Switches(db, dir).sleep(true) { pc.sleepChanged(true) }
        clock.time += ms
        val restarted = Switches(db, dir)
        assertTrue(restarted.asleep)
        restarted.sleep(false) { pc.sleepChanged(false) }
    }

    @Test
    fun `a job asked for today waits for the PC, and once taken is the PC's alone`() = runBlocking<Unit> {
        job()
        job()
        assertEquals(1, queue.list(PcWork.PC, WorkQueue.WAITING).size, "one job a message")
        pc.gate()
        assertNull(queue.takeForServer(clock.now()), "never run here")
        assertNotNull(queue.takeForPc("pc", clock.now()))
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `one from before midnight is held and asked about once the PC's there, run at your yes`() = runBlocking<Unit> {
        job()
        clock.time = at("2026-12-14T08:00")
        pc.gate()
        assertTrue(messages.isEmpty(), "not asked while the PC's away")
        there = true
        pc.gate()
        pc.gate()
        val ask = messages.single().ask!!
        assertEquals(PcAsk.Kind.Run, ask.kind)
        assertEquals("tidy the desktop", ask.what)
        assertNull(queue.takeForPc("pc", clock.now()), "held till you say")
        job()
        assertTrue(queue.list(PcWork.PC, WorkQueue.WAITING).isEmpty() && queue.list(PcWork.PC, WorkQueue.HELD).size == 1, "a held job isn't queued again")
        felix.settle(messages.single().id, PcAsk.State.Allowed)
        pc.gate()
        assertNotNull(queue.takeForPc("pc", clock.now()))
    }

    @Test
    fun `one you say no to isn't run, and one two days old is dropped and said`() = runBlocking<Unit> {
        job("m1")
        clock.time = at("2026-12-14T08:00")
        there = true
        pc.gate()
        felix.settle(messages.single().id, PcAsk.State.Denied)
        pc.gate()
        assertNull(queue.takeForPc("pc", clock.now()))
        job("m2")
        clock.time = at("2026-12-16T10:00")
        pc.gate()
        assertTrue(said.single().startsWith("The job for your PC, “"), said.toString())
        assertNull(queue.takeForPc("pc", clock.now()))
    }

    @Test
    fun `one the PC took and never answered is over, its asks let go, never run again`() = runBlocking<Unit> {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        val ask = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "rm a.txt")))
        assertNull(pc.ask("another", WorkerAsk(work.id, "Bash", "rm a.txt")), "only its worker's")
        assertEquals("waiting", pc.asked("pc", ask))
        clock.time += (PcWork.MINUTES + 30) * 60_000L
        pc.gate()
        assertEquals(PcAsk.State.Unanswered, messages.single { it.id == ask }.ask!!.state)
        assertEquals(listOf("late"), records)
        assertTrue(said.single().startsWith("The job on your PC didn't finish"))
        assertNull(queue.takeForPc("pc", clock.now()))
        assertEquals(PcWork.UNANSWERED, pc.asked("pc", ask))
    }

    @Test
    fun `an approval shows everything or is refused before a card is made`() = runBlocking<Unit> {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        val tool = "a".repeat(40)
        val detail = "x".repeat(4_000)
        assertNotNull(pc.ask("pc", WorkerAsk(work.id, tool, detail)))
        for (tail in listOf("a", "b")) {
            assertNull(pc.ask("pc", WorkerAsk(work.id, tool, detail + tail)))
            assertNull(pc.ask("pc", WorkerAsk(work.id, tool + tail, detail)))
        }
        assertNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "")))
        assertNull(pc.ask("pc", WorkerAsk(work.id, "WebFetch", "{".padEnd(2_000, 'a'))))
        assertEquals(detail, messages.single().ask!!.what)
        assertEquals(tool, messages.single().ask!!.tool)
        assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Read", "{draft}.txt")))
        assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Glob", "{src,test}/**/*.kt")))
        assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Glob", "{src,test}".padEnd(2_000, 'a'), jsonDetail = false)))
        assertNull(pc.ask("pc", WorkerAsk(work.id, "Tool", "{", jsonDetail = true)))
        assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Tool", """{"ok":true}""", jsonDetail = true)))
    }

    @Test
    fun `the answer says when the worker or server shortened the history`() = runBlocking {
        val step = """{"tool":"Bash","what":"list","how":"Ran"}"""
        val long = step.replace("list", "x".repeat(3_999) + "🌍")
        for ((index, answer) in listOf(
            """{"steps":[${List(201) { step }.joinToString()}]}""",
            """{"steps":[$long]}""",
            """{"steps":[$step],"shortened":true}""",
        ).withIndex()) {
            job("m$index")
            val work = assertNotNull(queue.takeForPc("pc", clock.now()))
            pc.answered(work, WorkAnswer(true, answer))
            assertTrue("shortened" in said.last())
            assertEquals(if (index == 0) 200 else 1, history.size)
            assertTrue(history.all { it.what.length <= 4_000 && !it.what.last().isHighSurrogate() })
        }
    }

    @Test
    fun `a legacy fallback at the old cutoff might be incomplete`() = runBlocking {
        val step = """{"tool":"Other","what":"{${"x".repeat(499)}","how":"Ran"}"""
        for ((index, flag) in listOf("", ""","shortened":false""").withIndex()) {
            job("legacy$index")
            val work = assertNotNull(queue.takeForPc("pc", clock.now()))
            pc.answered(work, WorkAnswer(true, """{"steps":[$step]$flag}"""))
            assertEquals(index == 0, "may be incomplete" in said.last())
        }
    }

    @Test
    fun `the worker still hears a timely answer when its poll arrives after expiry`() = runBlocking<Unit> {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        val ask = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Tool", "one step")))
        clock.time += PcAsk.STEP_MS - 1
        felix.settle(ask, PcAsk.State.Allowed)
        clock.time += 2
        assertEquals("allowed", pc.asked("pc", ask))
        // A subsequent sleep cannot turn a decision whose deadline already passed into a missed step.
        sleepFor(10)
        assertEquals("allowed", pc.asked("pc", ask))
    }

    @Test
    fun `after a crash the pending result reaches chat once without executing again`() = runBlocking {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        failDelivery = true
        val result = WorkAnswer(true, """{"said":"complete"}""")
        assertTrue(runCatching { pc.answered(work, result) }.exceptionOrNull() is IOException)
        assertEquals(listOf(work.id), queue.pendingResults())
        assertNull(queue.takeForPc("pc", clock.now()))
        failDelivery = false
        val again = PcWork(queue, files, clock, { ChatState(messages = messages) }, felix, { there }, { "" }, { _, _, outcome -> records += outcome })
        again.gate()
        again.gate()
        again.answered(work, result)
        assertEquals(listOf("complete"), said)
        assertEquals(listOf("done"), records)
        assertTrue(queue.pendingResults().isEmpty())
    }

    @Test
    fun `expiry on wake settles a waiting step and an earlier yes cannot run late`() = runBlocking<Unit> {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        val first = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "first")))
        felix.settle(first, PcAsk.State.Allowed)
        val next = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "next")))
        sleepFor(PcAsk.STEP_MS)
        pc.gate()
        assertEquals(PcWork.UNANSWERED, pc.asked("pc", first))
        assertEquals(PcAsk.State.Unanswered, messages.single { it.id == next }.ask!!.state)
        val later = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "later")))
        felix.settle(later, PcAsk.State.Allowed)
        clock.time++
        sleepFor(10)
        assertEquals(PcWork.UNANSWERED, pc.asked("pc", first))
        assertEquals("allowed", pc.asked("pc", later))
        clock.time += PcAsk.STEP_MS
        assertEquals("allowed", pc.asked("pc", later))
    }

    @Test
    fun `interrupted sleep leaves no timing and an older sleeping box has no known start`() = runBlocking<Unit> {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        val ask = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "one step")))
        felix.settle(ask, PcAsk.State.Allowed)
        val switches = Switches(db, dir)
        assertFailsWith<IOException> {
            switches.sleep(true) {
                pc.sleepChanged(true)
                throw IOException("interrupted")
            }
        }
        assertNull(db.meta("worker-sleep"))
        assertTrue(!switches.asleep)
        switches.sleep(true) // As on a version with no sleep timing.
        clock.time += PcAsk.STEP_MS
        Switches(db, dir).sleep(false) { pc.sleepChanged(false) }
        assertEquals(PcWork.UNANSWERED, pc.asked("pc", ask))
    }

    @Test
    fun `an ask unanswered in five minutes is denied`() = runBlocking<Unit> {
        job()
        val work = assertNotNull(queue.takeForPc("pc", clock.now()))
        val ask = assertNotNull(pc.ask("pc", WorkerAsk(work.id, "Bash", "printenv", keys = true)))
        assertTrue(messages.single().ask!!.keys)
        clock.time += PcAsk.STEP_MS
        assertEquals(PcWork.UNANSWERED, pc.asked("pc", ask))
        assertEquals(PcAsk.State.Unanswered, messages.single().ask!!.state)
    }
}
