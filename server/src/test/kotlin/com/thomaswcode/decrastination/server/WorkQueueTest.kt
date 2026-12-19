package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.needs.NeedsPrompts
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The queue of jobs (docs/spec/server.md §The queue, D-177): who takes which, what's given back, and what's given up. */
class WorkQueueTest {
    private val db = Database(":memory:")
    private val queue = WorkQueue(db)
    private val min = 60_000L

    @Test
    fun `unreadable expiry history cannot grant a step and wake preserves the uncertain deadlines`() {
        assertFalse(queue.expiredDuringSleep(10))
        db.setMeta("worker-expired-steps", "not a list")
        assertTrue(queue.expiredDuringSleep(10))
        queue.slept(20)
        queue.woke(40, listOf(10, 30, 50))
        assertTrue(queue.expiredDuringSleep(10))
        assertTrue(queue.expiredDuringSleep(30))
        assertFalse(queue.expiredDuringSleep(50))
    }

    @AfterTest
    fun close() = db.close()

    private fun payload(minutes: Int = 5) = WorkPayload("the instructions", "what goes with them", "the question", MailWork.schema(NeedsPrompts.DRAFT_SCHEMA), minutes = minutes, about = mapOf("key" to "gmail:1"))

    @Test
    fun `jobs are taken oldest first, one at a time, the PC's any and the server's only what it can run`() {
        val school = queue.add("school-mail", payload(), needsPc = true, keys = emptyList(), now = 1)
        val triage = queue.add("mail-triage", payload(), needsPc = false, keys = listOf("gmail:1", "gmail:2"), now = 2)
        assertEquals(setOf("gmail:1", "gmail:2"), queue.pending("mail-triage"))
        assertTrue(queue.any("school-mail"))
        assertEquals(1, queue.waitingForPc())
        // The server passes over what needs the PC.
        val mine = assertNotNull(queue.takeForServer(10))
        assertEquals(triage, mine.id)
        assertEquals(WorkQueue.TAKEN, mine.state)
        assertEquals("the question", mine.payload.prompt)
        assertEquals(mapOf("key" to "gmail:1"), mine.payload.about)
        assertNull(queue.takeForServer(10))
        val pcs = assertNotNull(queue.takeForPc("pc", 10))
        assertEquals(school, pcs.id)
        assertNull(queue.takeForPc("pc", 10))
        // Taken, it's still to finish, and only its taker's to answer.
        assertEquals(setOf("gmail:1", "gmail:2"), queue.pending("mail-triage"))
        assertNotNull(queue.taken(school, "pc"))
        assertNull(queue.taken(school, "another"))
        assertNull(queue.taken(triage, "pc"))
        queue.done(triage, "used", 20)
        assertTrue(queue.pending("mail-triage").isEmpty())
        assertNull(queue.taken(triage, WorkQueue.SERVER))
    }

    @Test
    fun `two simultaneous claims for one worker take only one job and a stop stays outstanding`() {
        val first = queue.add("mail", payload(), needsPc = true, keys = emptyList(), now = 1)
        queue.add("mail", payload(), needsPc = true, keys = emptyList(), now = 2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val jobs = pool.invokeAll(List(2) { Callable { queue.takeForPc("worker", 3) } }).mapNotNull { it.get() }
            assertEquals(first, jobs.single().id)
            assertEquals(WorkQueue.TAKEN, jobs.single().state)
            val claim = assertNotNull(queue.claim("worker"))
            queue.stopOnPc()
            val restarted = WorkQueue(db)
            assertEquals(first, restarted.takenByPc(stopping = true).single().id)
            assertNull(restarted.takeForPc("worker", 4))
            assertNull(restarted.taken(first, "worker"))
            assertEquals(WorkQueue.STOPPING, restarted.taken(first, "worker", includeStopping = true)?.state)
            assertTrue(restarted.overdue(20 * min).isEmpty())
            assertFalse(restarted.releaseStopped(first, "other"))
            assertTrue(restarted.releaseStopped(first, "worker"))
            assertEquals(first, restarted.takeForPc("worker", 5)?.id)
            assertFalse(claim == restarted.claim("worker"))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `a job that fails waits again once, then is given up`() {
        val id = queue.add("mail-draft", payload(), needsPc = false, keys = listOf("gmail:1"), now = 1)
        queue.takeForPc("pc", 2)
        assertFalse(queue.failed(id, "no", 3))
        assertEquals(1, assertNotNull(queue.takeForServer(4)).attempts)
        assertTrue(queue.failed(id, "no again", 5))
        assertNull(queue.takeForServer(6))
        assertFalse(queue.any("mail-draft"))
        // Given back with nothing against it (Claude resting), it's as it was.
        val other = queue.add("mail-draft", payload(), needsPc = false, keys = listOf("gmail:2"), now = 7)
        queue.takeForServer(8)
        queue.release(other)
        assertNull(queue.taken(other, WorkQueue.SERVER))
        assertEquals(WorkQueue.WAITING, queue.waitingSince("mail-draft", before = 9).single().state)
        assertEquals(0, assertNotNull(queue.takeForServer(9)).attempts)
        // One that's finished isn't given back by a release that comes late.
        queue.done(other, "used", 10)
        queue.release(other)
        assertFalse(queue.any("mail-draft"))
    }

    @Test
    fun `what the PC took and never answered goes back after its time, and a restart gives back the server's own`() {
        val id = queue.add("school-draft", payload(minutes = 15), needsPc = true, keys = listOf("school:a"), now = 0)
        queue.takeForPc("pc", 0)
        assertEquals(WorkQueue.TAKEN, queue.taken(id, "pc")?.state)
        assertTrue(queue.overdue(17 * min).isEmpty())
        assertEquals(0, assertNotNull(queue.taken(id, "pc"), "within its minutes and the grace it's still the PC's").attempts)
        // Past its minutes and the grace: failed once, so waiting again, and nothing to tell yet.
        assertEquals(WorkQueue.TAKEN, queue.late("school-draft", 19 * min).single().state)
        assertTrue(queue.overdue(19 * min).isEmpty())
        assertEquals(WorkQueue.WAITING, queue.list("school-draft", WorkQueue.WAITING).single().state)
        assertNull(queue.taken(id, "pc"))
        queue.takeForPc("pc", 20 * min)
        // A second time: given up, and what it was for is told.
        val failed = queue.overdue(40 * min).single()
        assertEquals(id, failed.id)
        assertEquals(WorkQueue.FAILED, failed.state)
        assertFalse(queue.any("school-draft"))
        // The server's own run isn't the PC's to be late with; a restart finds it taken by nobody running.
        val own = queue.add("mail-triage", payload(), needsPc = false, keys = emptyList(), now = 0)
        queue.takeForServer(0)
        assertTrue(queue.overdue(60 * min).isEmpty())
        queue.releaseServers()
        val again = assertNotNull(queue.takeForPc("pc", 61 * min))
        assertEquals(own, again.id)
        assertEquals(0, again.attempts, "nothing was counted against the server's own")
    }

    @Test
    fun `a finished job lets go of what it held, and is let go itself in time`() {
        val id = queue.add("mail-triage", payload(), needsPc = false, keys = listOf("gmail:1"), now = 1)
        queue.takeForServer(2)
        queue.done(id, "used", 3)
        val held = db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT payload, keys, state, outcome FROM work").use { r -> r.next(); listOf(r.getString(1), r.getString(2), r.getString(3), r.getString(4)) } } }
        assertEquals(listOf("", "", "done", "used"), held)
        queue.tidy(before = 3)
        assertEquals(1, db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM work").use { r -> r.next(); r.getInt(1) } } })
        queue.tidy(before = 4)
        assertEquals(0, db.read { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM work").use { r -> r.next(); r.getInt(1) } } })
    }
}
