package com.thomaswcode.decrastination.server

import java.sql.ResultSet
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * A job as the queue holds it (D-177): the words it's run from ([system], what goes with them, [prompt], the [schema] of its answer),
 * the same whoever runs it; whether it drives the browser, which only the PC can ([chrome]); and what the server needs to take
 * its answer in ([about]). A job holds other people's words, so its payload is let go as it's done.
 */
@Serializable
data class WorkPayload(
    val system: String,
    val second: String = "",
    val prompt: String,
    val schema: JsonObject,
    val chrome: Boolean = false,
    /** The PC gives the job this many turns at most. Older payloads asking for fewer than three get three. */
    val maxTurns: Int = 3,
    val minutes: Int = 5,
    val about: Map<String, String> = emptyMap(),
)

/** A queued job with its state at the end of the operation that returned it. */
class Work(val id: String, val kind: String, val payload: WorkPayload, val createdAt: Long, val attempts: Int, val state: String)

/** A job as the PC's worker is given it: what to run, never what it's about. */
@Serializable
data class WorkJob(val id: String, val kind: String, val system: String, val second: String, val prompt: String, val schema: JsonObject, val chrome: Boolean, val maxTurns: Int, val minutes: Int, val claim: String? = null)

/**
 * The queue of jobs (docs/spec/server.md §The queue, D-177): what needs thought, run by the PC's worker while it's there, under
 * Claude Code, and by the server itself otherwise, through the API, so nothing waits for the PC but what only it can do (the
 * school's mail). A table of the server's own, not a store: neither the phone nor a backup has any use for it. One job is taken
 * at a time by each; one the PC took and didn't finish in its time goes back to waiting; one that fails twice is given up.
 */
class WorkQueue(
    private val db: Database,
    /** The kinds that are never tried again, nor given back late by [overdue]: a job on your PC, which may have done some of it (D-190). */
    private val once: Set<String> = emptySet(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun ResultSet.work(state: String): Work = Work(
        getString("id"), getString("kind"), json.decodeFromString(WorkPayload.serializer(), getString("payload")),
        getLong("created_at"), getInt("attempts"), state,
    )

    /** A job of [kind] added, about [keys] (the conversations it reads, so none is queued twice): its id. */
    fun add(kind: String, payload: WorkPayload, needsPc: Boolean, keys: Collection<String>, now: Long): String {
        val id = UUID.randomUUID().toString()
        db.transaction { c ->
            c.prepareStatement("INSERT INTO work(id, kind, payload, keys, needs_pc, created_at, state, attempts) VALUES(?, ?, ?, ?, ?, ?, '$WAITING', 0)").use {
                it.setString(1, id)
                it.setString(2, kind)
                it.setString(3, json.encodeToString(WorkPayload.serializer(), payload))
                it.setString(4, keys.joinToString("\n"))
                it.setInt(5, if (needsPc) 1 else 0)
                it.setLong(6, now)
                it.executeUpdate()
            }
        }
        return id
    }

    /** What the jobs of [kind] still to finish are about, held ones too: nothing of these is queued again. */
    fun pending(kind: String): Set<String> = db.transactionless { c ->
        c.prepareStatement("SELECT keys FROM work WHERE kind = ? AND state IN ('$WAITING', '$TAKEN', '$HELD', '$STOPPING', '$DELIVERING')").use { q ->
            q.setString(1, kind)
            q.executeQuery().use { r -> buildSet { while (r.next()) addAll(r.getString(1).split('\n').filter { it.isNotEmpty() }) } }
        }
    }

    /** The jobs of [kind] in [state], the oldest first. */
    fun list(kind: String, state: String): List<Work> = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, payload, created_at, attempts FROM work WHERE kind = ? AND state = ? ORDER BY created_at, id").use { q ->
            q.setString(1, kind)
            q.setString(2, state)
            q.executeQuery().use { r -> buildList { while (r.next()) add(r.work(state)) } }
        }
    }

    /** Job [id] from [from] to [to], where it's still [from]: held for your yes, or given out once it's said (D-190). */
    fun move(id: String, from: String, to: String) {
        db.transaction { c ->
            c.prepareStatement("UPDATE work SET state = ? WHERE id = ? AND state = ?").use {
                it.setString(1, to)
                it.setString(2, id)
                it.setString(3, from)
                it.executeUpdate()
            }
        }
    }

    /** Whether a job of [kind] is still to finish. */
    fun any(kind: String): Boolean = count("kind = ? AND state IN ('$WAITING', '$TAKEN', '$STOPPING')", kind) > 0

    /** The oldest job waiting, taken by the PC's worker [worker]: any kind, as it can run them all. */
    fun takeForPc(worker: String, now: Long): Work? = db.transaction { c ->
        c.prepareStatement("SELECT 1 FROM work WHERE taken_by = ? AND state IN ('$TAKEN', '$STOPPING') LIMIT 1").use { q ->
            q.setString(1, worker)
            q.executeQuery().use { if (it.next()) return@transaction null }
        }
        take("1 = 1", worker, now)?.also { db.setMeta("claim:$worker", UUID.randomUUID().toString()) }
    }

    /** A retry of an ordinary job has the same id but a different claim. */
    fun claim(worker: String): String? = db.meta("claim:$worker")

    /** The oldest job waiting that the server can run itself, queued by [queuedBy], taken by it. */
    fun takeForServer(now: Long, queuedBy: Long = now): Work? = take("needs_pc = 0 AND created_at <= $queuedBy", SERVER, now)

    private fun take(where: String, by: String, now: Long): Work? = db.transaction { c ->
        val work = c.prepareStatement("SELECT id, kind, payload, created_at, attempts FROM work WHERE state = '$WAITING' AND $where ORDER BY created_at, id LIMIT 1").use { q ->
            q.executeQuery().use { r -> if (r.next()) r.work(TAKEN) else null }
        } ?: return@transaction null
        c.prepareStatement("UPDATE work SET state = '$TAKEN', taken_by = ?, taken_at = ? WHERE id = ?").use {
            it.setString(1, by)
            it.setLong(2, now)
            it.setString(3, work.id)
            it.executeUpdate()
        }
        work
    }

    /** Job [id] as [by] took it, if it's still theirs: an answer for one given back or given up is nobody's. */
    fun taken(id: String, by: String, includeStopping: Boolean = false): Work? = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, payload, created_at, attempts, state FROM work WHERE id = ? AND state IN ('$TAKEN', ?) AND taken_by = ?").use { q ->
            q.setString(1, id)
            q.setString(2, if (includeStopping) STOPPING else TAKEN)
            q.setString(3, by)
            q.executeQuery().use { r -> if (r.next()) r.work(r.getString("state")) else null }
        }
    }

    /** Job [id] done, [outcome] how it went: its payload let go, as it holds what the mail said. */
    fun done(id: String, outcome: String, now: Long) = finish(id, DONE, outcome, now)

    /**
     * Job [id] failed, [why]: back to waiting, to be tried once more, or given up where it's failed before. Whether it was given
     * up: what it was for is then said to have failed.
     */
    fun failed(id: String, why: String, now: Long): Boolean = db.transaction { c ->
        val (attempts, kind) = c.prepareStatement("SELECT attempts, kind FROM work WHERE id = ?").use { q ->
            q.setString(1, id)
            q.executeQuery().use { r -> if (r.next()) r.getInt(1) to r.getString(2) else return@transaction true }
        }
        if (attempts + 1 >= MAX_ATTEMPTS || kind in once) {
            finish(id, FAILED, why, now)
            true
        } else {
            c.prepareStatement("UPDATE work SET state = '$WAITING', taken_by = NULL, taken_at = NULL, attempts = attempts + 1 WHERE id = ?").use {
                it.setString(1, id)
                it.executeUpdate()
            }
            false
        }
    }

    /** Job [id] back to waiting with nothing counted against it: the server couldn't ask Claude just now. */
    fun release(id: String) {
        db.transaction { c ->
            c.prepareStatement("UPDATE work SET state = '$WAITING', taken_by = NULL, taken_at = NULL WHERE id = ? AND state = '$TAKEN'").use {
                it.setString(1, id)
                it.executeUpdate()
            }
        }
    }

    /**
     * The jobs the PC took and hasn't answered within their minutes and a few more (its lid closed, its run stopped), each
     * failed once ([failed]): those given up, for what they were for to be told.
     */
    fun overdue(now: Long): List<Work> = db.transaction {
        pastTime(now).filter { it.kind !in once }.filter { failed(it.id, "The PC didn't answer in time", now) }
            .map { Work(it.id, it.kind, it.payload, it.createdAt, it.attempts, FAILED) }
    }

    /** The jobs of [kind] the PC took and hasn't answered within their minutes and a few more: for whoever runs them to settle, as [once] kinds aren't by [overdue]. */
    fun late(kind: String, now: Long): List<Work> = pastTime(now).filter { it.kind == kind }

    /** Recorded with the switch. Restarting asleep must keep the original start of the interval. */
    fun slept(now: Long) = db.setMeta("worker-sleep", now.toString())

    /** A missing history predates the first sleep. An unreadable one cannot vouch for any old approval. */
    private fun expiredSteps(): Set<Long>? {
        val stored = db.meta("worker-expired-steps") ?: return emptySet()
        return try {
            json.decodeFromString<Set<Long>>(stored)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun expiredDuringSleep(until: Long): Boolean = expiredSteps()?.contains(until) ?: true

    /**
     * Give a worker with a deferred result time to reconnect. Keep only deadlines of steps still in chat,
     * including any missed in an earlier sleep. An upgrade while asleep may have no recorded start.
     */
    fun woke(now: Long, deadlines: List<Long>) {
        val start = db.meta("worker-sleep")?.toLongOrNull() ?: Long.MIN_VALUE
        val expired = expiredSteps()
        val missed = deadlines.filter { if (expired == null) it <= now else it in start..now || it in expired }.toSet()
        db.setMeta("worker-expired-steps", json.encodeToString(missed))
        db.setMeta("worker-wake", now.toString())
    }

    /** The jobs a PC's worker took and hasn't answered within their minutes and a few more. */
    private fun pastTime(now: Long): List<Work> {
        if (reconnecting(now, GRACE_MIN * MINUTE_MS)) return emptyList()
        return db.transactionless { c ->
            c.prepareStatement("SELECT id, kind, payload, created_at, attempts, taken_at FROM work WHERE state = '$TAKEN' AND taken_by != '$SERVER'").use { q ->
                q.executeQuery().use { r ->
                    buildList {
                        while (r.next()) {
                            val work = r.work(TAKEN)
                            if (r.getLong("taken_at") < now - (work.payload.minutes + GRACE_MIN) * MINUTE_MS) add(work)
                        }
                    }
                }
            }
        }
    }

    /** Wake is recorded with the switch. A restart neither loses nor extends the worker's chance to return. */
    internal fun reconnecting(now: Long, graceMs: Long): Boolean =
        db.meta("worker-wake")?.toLongOrNull()?.let { now - it in 0 until graceMs } == true

    /** What a restart left taken by the server, back to waiting: nothing here is running it any more. */
    fun releaseServers() {
        db.transaction { c -> c.createStatement().use { it.executeUpdate("UPDATE work SET state = '$WAITING', taken_by = NULL, taken_at = NULL WHERE state = '$TAKEN' AND taken_by = '$SERVER'") } }
    }

    /** A job a PC's worker has taken and not answered: what's running there (D-189). */
    data class Taken(val id: String, val kind: String, val by: String, val at: Long)

    /** The jobs a PC's worker has taken and not yet answered (D-189), the oldest first. */
    fun takenByPc(stopping: Boolean = false): List<Taken> = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, taken_by, taken_at FROM work WHERE state = ? AND taken_by != '$SERVER' ORDER BY taken_at").use { q ->
            q.setString(1, if (stopping) STOPPING else TAKEN)
            q.executeQuery().use { r -> buildList { while (r.next()) add(Taken(r.getString(1), r.getString(2), r.getString(3), r.getLong(4))) } }
        }
    }

    /** Neither released nor finished until the worker confirms that the process has ended. Survives a restart. */
    fun stopOnPc(accepting: Set<String> = emptySet()) {
        db.transaction { c ->
            c.prepareStatement("UPDATE work SET state = '$STOPPING' WHERE id = ? AND state = '$TAKEN'").use { q ->
                for (job in takenByPc()) {
                    if (job.id in accepting) continue
                    q.setString(1, job.id)
                    q.executeUpdate()
                }
            }
        }
    }

    fun releaseStopped(id: String, worker: String): Boolean = db.transaction { c ->
        c.prepareStatement("UPDATE work SET state = '$WAITING', taken_by = NULL, taken_at = NULL WHERE id = ? AND taken_by = ? AND state = '$STOPPING' AND kind != ?").use {
            it.setString(1, id)
            it.setString(2, worker)
            it.setString(3, PcWork.PC)
            it.executeUpdate() == 1
        }
    }

    /** One commit ends execution and replaces the prompt with the bounded result. Only its delivery can be retried. */
    fun completed(work: Work, result: String): Boolean = db.transaction { c ->
        check(work.kind == PcWork.PC && work.state in setOf(TAKEN, STOPPING))
        c.prepareStatement("UPDATE work SET state = '$DELIVERING', payload = ? WHERE id = ? AND state = ?").use {
            it.setString(1, result)
            it.setString(2, work.id)
            it.setString(3, work.state)
            it.executeUpdate() == 1
        }
    }

    fun pendingResults(): List<String> = db.transactionless { c ->
        c.createStatement().use { statement ->
            statement.executeQuery("SELECT id FROM work WHERE state = '$DELIVERING' ORDER BY taken_at").use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
    }

    fun completedBy(id: String, worker: String): Boolean = db.transactionless { c ->
        c.prepareStatement("SELECT 1 FROM work WHERE id = ? AND kind = ? AND taken_by = ? AND state IN ('$DELIVERING', '$DONE')").use { q ->
            q.setString(1, id)
            q.setString(2, PcWork.PC)
            q.setString(3, worker)
            q.executeQuery().use { it.next() }
        }
    }

    fun result(id: String): String? = db.transactionless { c ->
        c.prepareStatement("SELECT payload FROM work WHERE id = ? AND state = '$DELIVERING'").use { q ->
            q.setString(1, id)
            q.executeQuery().use { if (it.next()) it.getString(1) else null }
        }
    }

    /** The jobs of [kind] waiting since before [before]: nothing's taken them. */
    fun waitingSince(kind: String, before: Long): List<Work> = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, payload, created_at, attempts FROM work WHERE kind = ? AND state = '$WAITING' AND created_at < ?").use { q ->
            q.setString(1, kind)
            q.setLong(2, before)
            q.executeQuery().use { r -> buildList { while (r.next()) add(r.work(WAITING)) } }
        }
    }

    /** How many jobs wait that only the PC can run. */
    internal fun waitingForPc(): Int = count("needs_pc = 1 AND state = '$WAITING'", null)

    /** The jobs finished before [before] let go. */
    fun tidy(before: Long) {
        db.transaction { c ->
            c.prepareStatement("DELETE FROM work WHERE state IN ('$DONE', '$FAILED') AND done_at < ?").use {
                it.setLong(1, before)
                it.executeUpdate()
            }
        }
    }

    private fun finish(id: String, state: String, outcome: String, now: Long) {
        db.transaction { c ->
            c.prepareStatement("UPDATE work SET state = ?, outcome = ?, done_at = ?, payload = '', keys = '' WHERE id = ?").use {
                it.setString(1, state)
                it.setString(2, outcome.take(MAX_OUTCOME))
                it.setLong(3, now)
                it.setString(4, id)
                it.executeUpdate()
            }
        }
    }

    private fun count(where: String, kind: String?): Int = db.transactionless { c ->
        c.prepareStatement("SELECT COUNT(*) FROM work WHERE $where").use { q ->
            kind?.let { q.setString(1, it) }
            q.executeQuery().use { r -> if (r.next()) r.getInt(1) else 0 }
        }
    }

    companion object {
        /** Who a job the server runs itself is taken by. */
        const val SERVER = "server"
        const val WAITING = "waiting"
        const val TAKEN = "taken"
        const val STOPPING = "stopping"
        const val DELIVERING = "delivering"
        const val DONE = "done"
        const val FAILED = "failed"

        /** A job on your PC asked for before today, held till you say it still runs (D-190). */
        const val HELD = "held"

        /** A job that fails is tried once more, by whoever takes it next. */
        const val MAX_ATTEMPTS = 2
        private const val MAX_OUTCOME = 200
        private const val MINUTE_MS = 60_000L

        /** How long past its minutes the PC's answer is waited for: its start, and the answer's way here. */
        private const val GRACE_MIN = 3
    }
}
