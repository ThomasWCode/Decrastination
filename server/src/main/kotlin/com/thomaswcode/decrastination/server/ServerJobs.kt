package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.ports.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Something the server does by itself: when it's due, given when it last ran, how long after a failure it's tried again, whether it's
 * the box's own and so runs in mirror mode too, and the work.
 */
class ServerJob(val name: String, val due: (last: Long?, now: Long) -> Boolean, val retryMs: Long = RETRY_MS, val inMirror: Boolean = false, val whileAsleep: Boolean = false, val work: suspend () -> Unit) {
    companion object {
        /** A failed job's wait: one that reaches Claude or a source isn't to go round every minute. */
        const val RETRY_MS = 15 * 60_000L

        /** Due [everyMs] after it last ran, or failed, and at once if it never has. */
        fun every(name: String, everyMs: Long, inMirror: Boolean = false, whileAsleep: Boolean = false, work: suspend () -> Unit) =
            ServerJob(name, { last, now -> last == null || now - last >= everyMs }, everyMs, inMirror, whileAsleep, work)
    }
}

/**
 * What runs with nobody asking (docs/spec/server.md §Jobs): each minute, whatever's due, one at a time, each's last run kept
 * in `meta` so a restart neither repeats it nor misses it. Only once the server applies commands: in mirror mode the phone
 * does all of this, but for what's the box's own ([ServerJob.inMirror]). A job that fails is on the log and tried again after
 * its wait; it stops neither the others nor the loop.
 */
class ServerJobs(
    private val db: Database,
    private val clock: WallClock,
    private val running: () -> Boolean,
    private val jobs: List<ServerJob>,
    /** Whether the box is asleep (Q211): only what runs [ServerJob.whileAsleep], its heartbeat, does. */
    private val asleep: () -> Boolean = { false },
) {
    /** When each last failed: in memory, as a restart may as well try again. */
    private val failedAt = HashMap<String, Long>()

    /** Delay after this turn. A persistent scheduling fault backs off, bounded so recovery is automatic. */
    internal var waitMs = TURN_MS
        private set

    /** Guard the scheduler itself too. A failed metadata read mustn't terminate its only coroutine. */
    suspend fun tick() {
        try {
            runDue()
            db.setMeta("scheduler-turn", clock.now().toString())
            waitMs = TURN_MS
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            waitMs = minOf(waitMs * 2, 5 * TURN_MS)
            Log.w(Log.TAG, "Scheduler turn failed: ${failed::class.simpleName}. Retrying in ${waitMs / 1000}s.")
        }
    }

    private suspend fun runDue() {
        val applying = running()
        for (job in jobs) {
            if (!applying && !job.inMirror) continue
            // Read at each, so one put to sleep while a job before it ran starts nothing more.
            if (asleep() && !job.whileAsleep) continue
            val key = "job:${job.name}"
            val now = clock.now()
            if (failedAt[job.name]?.let { now - it < job.retryMs } == true) continue
            if (!job.due(db.meta(key)?.toLongOrNull(), now)) continue
            try {
                job.work()
                db.setMeta(key, now.toString())
                failedAt.remove(job.name)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                failedAt[job.name] = now
                Log.w(Log.TAG, "The job ${job.name} failed: ${failed::class.simpleName} at ${failed.stackTrace.firstOrNull { it.className.startsWith("com.thomaswcode") }}")
            }
        }
    }

    /**
     * Each job [runs] names, its last run put on record at that moment, nothing of it done, where none's on record since: until the
     * switch the phone ran them itself, so the next comes at its time as if they'd run here.
     */
    fun ranAt(runs: Map<String, Long>) {
        for (job in jobs) {
            val at = runs[job.name] ?: continue
            val key = "job:${job.name}"
            if ((db.meta(key)?.toLongOrNull() ?: Long.MIN_VALUE) < at) db.setMeta(key, at.toString())
        }
    }

    /** The loop, on threads that can wait: a job's writes wait for an open command, and the default pool is as small as the box. */
    fun start(scope: CoroutineScope): Job = scope.launch(Dispatchers.IO) {
        while (isActive) {
            tick()
            delay(waitMs)
        }
    }

    private companion object {
        const val TURN_MS = 60_000L
    }
}
