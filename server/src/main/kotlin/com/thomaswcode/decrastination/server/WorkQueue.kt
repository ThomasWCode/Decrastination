package com.thomaswcode.decrastination.server

import java.util.UUID
import kotlinx.serialization.Serializable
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
    /** How many turns and minutes the PC gives it at most. */
    val maxTurns: Int = 1,
    val minutes: Int = 5,
    val about: Map<String, String> = emptyMap(),
)

/** A job waiting, or taken; or held, for your yes (D-190). */
class Work(val id: String, val kind: String, val payload: WorkPayload, val needsPc: Boolean, val createdAt: Long, val attempts: Int, val state: String = WorkQueue.WAITING)

/** A job as the PC's worker is given it: what to run, never what it's about. */
@Serializable
data class WorkJob(val id: String, val kind: String, val system: String, val second: String, val prompt: String, val schema: JsonObject, val chrome: Boolean, val maxTurns: Int, val minutes: Int)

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
        c.prepareStatement("SELECT keys FROM work WHERE kind = ? AND state IN ('$WAITING', '$TAKEN', '$HELD')").use { q ->
            q.setString(1, kind)
            q.executeQuery().use { r -> buildSet { while (r.next()) addAll(r.getString(1).split('\n').filter { it.isNotEmpty() }) } }
        }
    }

    /** The jobs of [kind] in [state], the oldest first. */
    fun list(kind: String, state: String): List<Work> = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, payload, needs_pc, created_at, attempts FROM work WHERE kind = ? AND state = ? ORDER BY created_at, id").use { q ->
            q.setString(1, kind)
            q.setString(2, state)
            q.executeQuery().use { r -> buildList { while (r.next()) add(Work(r.getString(1), r.getString(2), json.decodeFromString(WorkPayload.serializer(), r.getString(3)), r.getInt(4) == 1, r.getLong(5), r.getInt(6), state)) } }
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
    fun any(kind: String): Boolean = count("kind = ? AND state IN ('$WAITING', '$TAKEN')", kind) > 0

    /** The oldest job waiting, taken by the PC's worker [worker]: any kind, as it can run them all. */
    fun takeForPc(worker: String, now: Long): Work? = take("1 = 1", worker, now)

    /** The oldest job waiting that the server can run itself, queued by [queuedBy], taken by it. */
    fun takeForServer(now: Long, queuedBy: Long = now): Work? = take("needs_pc = 0 AND created_at <= $queuedBy", SERVER, now)

    private fun take(where: String, by: String, now: Long): Work? = db.transaction { c ->
        val work = c.prepareStatement("SELECT id, kind, payload, needs_pc, created_at, attempts FROM work WHERE state = '$WAITING' AND $where ORDER BY created_at, id LIMIT 1").use { q ->
            q.executeQuery().use { r -> if (r.next()) Work(r.getString(1), r.getString(2), json.decodeFromString(WorkPayload.serializer(), r.getString(3)), r.getInt(4) == 1, r.getLong(5), r.getInt(6)) else null }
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
    fun taken(id: String, by: String): Work? = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, payload, needs_pc, created_at, attempts FROM work WHERE id = ? AND state = '$TAKEN' AND taken_by = ?").use { q ->
            q.setString(1, id)
            q.setString(2, by)
            q.executeQuery().use { r -> if (r.next()) Work(r.getString(1), r.getString(2), json.decodeFromString(WorkPayload.serializer(), r.getString(3)), r.getInt(4) == 1, r.getLong(5), r.getInt(6)) else null }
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
    fun overdue(now: Long): List<Work> = pastTime(now).filter { it.kind !in once }.filter { failed(it.id, "The PC didn't answer in time", now) }

    /** The jobs of [kind] the PC took and hasn't answered within their minutes and a few more: for whoever runs them to settle, as [once] kinds aren't by [overdue]. */
    fun late(kind: String, now: Long): List<Work> = pastTime(now).filter { it.kind == kind }

    /** The jobs a PC's worker took and hasn't answered within their minutes and a few more. */
    private fun pastTime(now: Long): List<Work> {
        return db.transactionless { c ->
            c.prepareStatement("SELECT id, kind, payload, needs_pc, created_at, attempts, taken_at FROM work WHERE state = '$TAKEN' AND taken_by != '$SERVER'").use { q ->
                q.executeQuery().use { r ->
                    buildList {
                        while (r.next()) {
                            val work = Work(r.getString(1), r.getString(2), json.decodeFromString(WorkPayload.serializer(), r.getString(3)), r.getInt(4) == 1, r.getLong(5), r.getInt(6))
                            if (r.getLong(7) < now - (work.payload.minutes + GRACE_MIN) * MINUTE_MS) add(work)
                        }
                    }
                }
            }
        }
    }

    /** What a restart left taken by the server, back to waiting: nothing here is running it any more. */
    fun releaseServers() {
        db.transaction { c -> c.createStatement().use { it.executeUpdate("UPDATE work SET state = '$WAITING', taken_by = NULL, taken_at = NULL WHERE state = '$TAKEN' AND taken_by = '$SERVER'") } }
    }

    /** A job a PC's worker has taken and not answered: what's running there (D-189). */
    data class Taken(val id: String, val kind: String, val by: String, val at: Long)

    /** The jobs a PC's worker has taken and not yet answered (D-189), the oldest first. */
    fun takenByPc(): List<Taken> = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, taken_by, taken_at FROM work WHERE state = '$TAKEN' AND taken_by != '$SERVER' ORDER BY taken_at").use { q ->
            q.executeQuery().use { r -> buildList { while (r.next()) add(Taken(r.getString(1), r.getString(2), r.getString(3), r.getLong(4))) } }
        }
    }

    /** The jobs of [kind] waiting since before [before]: nothing's taken them. */
    fun waitingSince(kind: String, before: Long): List<Work> = db.transactionless { c ->
        c.prepareStatement("SELECT id, kind, payload, needs_pc, created_at, attempts FROM work WHERE kind = ? AND state = '$WAITING' AND created_at < ?").use { q ->
            q.setString(1, kind)
            q.setLong(2, before)
            q.executeQuery().use { r -> buildList { while (r.next()) add(Work(r.getString(1), r.getString(2), json.decodeFromString(WorkPayload.serializer(), r.getString(3)), r.getInt(4) == 1, r.getLong(5), r.getInt(6))) } }
        }
    }

    /** How many jobs wait that only the PC can run. */
    fun waitingForPc(): Int = count("needs_pc = 1 AND state = '$WAITING'", null)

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
