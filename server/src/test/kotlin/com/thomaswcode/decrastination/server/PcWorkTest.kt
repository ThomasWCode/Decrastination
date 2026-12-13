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
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
            said += text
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
        assertTrue(said.single().startsWith("dropped the job for your pc"), said.toString())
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
        assertTrue(said.single().startsWith("the job on your pc didn't finish"))
        assertNull(queue.takeForPc("pc", clock.now()))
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
