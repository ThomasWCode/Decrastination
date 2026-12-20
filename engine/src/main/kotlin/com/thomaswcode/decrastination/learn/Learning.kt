package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LearningState
import com.thomaswcode.decrastination.data.MemoryTidyRecord
import com.thomaswcode.decrastination.data.PaceWord
import com.thomaswcode.decrastination.data.RecordedTidy
import com.thomaswcode.decrastination.enrich.Called
import com.thomaswcode.decrastination.enrich.MemoryTidier
import com.thomaswcode.decrastination.enrich.MemoryTidy
import com.thomaswcode.decrastination.enrich.ModelCalls
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Profile
import com.thomaswcode.decrastination.ports.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Pace, completion answers, weekly totals and memory maintenance (docs/spec/learning.md). */
class Learning(
    private val log: JsonStore<ActivityLog>,
    private val learning: JsonStore<LearningState>,
    private val memory: JsonStore<MemoryState>,
    private val clock: WallClock,
    private val gateway: ModelGateway,
    /** How many resets of the record there have been ([com.thomaswcode.decrastination.data.BackupService.resets]): one while a record's made lets what it makes go (LR-08). */
    private val resets: () -> Int,
    /** Who the student is at a time, with what's remembered, as each call sends it (AI-05). */
    private val profile: (now: Long, remembered: MemoryState) -> Profile.Block,
    /** What's run out of what's remembered let go of ([com.thomaswcode.decrastination.felix.Conversation.forgetExpired]). */
    private val forgetExpired: suspend (now: Long) -> Unit,
    /** The server handles maintenance when the phone sends commands (D-142). */
    private val byServer: () -> Boolean = { false },
) {
    private val maintenance = Mutex()

    /** No maintenance during the switch to commands. */
    suspend fun <T> quiet(block: suspend () -> T): T = maintenance.withLock { block() }

    /** Update the figures and tidy facts if needed, without asking questions or writing a review (D-203). */
    suspend fun maintain() = maintenance.withLock {
        if (byServer()) return@withLock
        val now = clock.now()
        val zone = clock.zone()
        val monday = Daily.maintenanceWeek(now, zone)
        if (log.value.weeks.any { it.week == monday.toString() }) return@withLock
        val generation = resets()
        relearn()
        val tidy = runCatching { tidyMemory(now) }
            .onFailure { Log.w(Log.TAG, "Tidying what's remembered failed", it) }
            .getOrNull()
        log.update { l ->
            // A reset while the tidy was out must not bring the old record back.
            if (resets() != generation) l else l.copy(
                tidies = if (tidy == null) l.tidies else l.tidies + RecordedTidy(now, tidy),
                weeks = Stats.refreshedWeeks(l, now, zone).filterNot { it.week == monday.toString() } + Stats.rollup(l, monday, zone),
            ).trimmed(now)
        }
    }

    /**
     * What's remembered, what's run out let go of first and the facts with neither an until nor a task
     * tidied by the model once they're past [MemoryTidy.DUE_SHARE] of the room the rest leave them
     * ([MemoryTidy.due], AI-21), or when [force]d (a PC's `memory-tidy`): its own call. The
     * before and after, or null: not due, the model held or failed (recorded as any call is), an
     * answer that isn't a tidy, or the facts changed while it was out.
     */
    suspend fun tidyMemory(now: Long, force: Boolean = false): MemoryTidyRecord? {
        // What's run out let go of first: it'd count to the tidy's being due, and its going while the call's
        // out would throw the tidy away ([MemoryTidy.applied]).
        forgetExpired(now)
        val before = memory.value.facts
        if (before.isEmpty() || !(force || MemoryTidy.due(before))) return null
        // Only those with neither an until nor a task are tidied; the rest kept as they are.
        val plain = before.filter(MemoryTidy::tidied)
        if (plain.isEmpty()) return null
        // The profile without the facts, which it's given to tidy.
        val tidier = gateway.client(ModelEffort.Job.Tidy)?.let { MemoryTidier(it, profile = profile(clock.now(), memory.value.copy(facts = emptyList()))) } ?: return null
        val called = gateway.call(interactive = false, record = ModelCalls.OnRecord(ModelEffort.Job.Tidy, "what's remembered") { r: MemoryTidier.Result -> r.usage to ModelCalls.outcome(r.refused, r.answer == null) }, cost = { r: MemoryTidier.Result -> r.costUsd to r.refused }) { at -> tidier.tidy(plain, at, clock.zone()) }
        val answer = (called as? Called.Answered)?.value?.answer ?: return null
        val after = MemoryTidy.after(answer, plain, now)?.let { MemoryTidy.withExpiring(before, it) } ?: return null
        var applied = false
        memory.update { state -> MemoryTidy.applied(state, before, after)?.also { applied = true } ?: state }
        return if (applied) MemoryTidyRecord(before, after) else null
    }

    /**
     * What's been learned about [key] (`Kind|class`) forgotten (LR-06): its figure goes now, the
     * kind's standing for it, and its work so far teaches nothing at the weeks' records after.
     */
    suspend fun forgetCalibration(key: String) {
        val now = clock.now()
        learning.update { s -> s.calibration.let { c -> s.copy(calibration = c.copy(multipliers = c.multipliers - key, timed = c.timed - key, forgotten = c.forgotten + (key to now))) } }
    }

    /**
     * What you said of how long [task]'s work takes you (D-186): the pace of its kind and class moved [times], and learned at once, so
     * the app's estimates of work like it go by it from now. Its record, by whose id it's taken back ([takeBackPace]).
     */
    suspend fun sayPace(task: TaskItem, times: Double): PaceWord {
        val now = clock.now()
        val word = PaceWord(Ids.next(), task.id, task.title, task.kind, task.className, now, times.coerceIn(Calibrator.MIN_MULTIPLIER, Calibrator.MAX_MULTIPLIER))
        log.update { it.copy(paces = it.paces + word).trimmed(now) }
        relearn()
        return word
    }

    /** What you said of your pace, the record [id], taken back, and the pace as it'd be without it. Whether it was there. */
    suspend fun takeBackPace(id: String): Boolean {
        if (log.value.paces.none { it.id == id }) return false
        log.update { s -> s.copy(paces = s.paces.filterNot { it.id == id }) }
        relearn()
        return true
    }

    private suspend fun relearn() {
        learning.update { it.copy(calibration = Calibrator.learn(log.value, it.calibration)) }
    }

    /** Undo a memory tidy while the facts still match. */
    suspend fun undoTidy(reviewAt: Long): String {
        val tidy = log.value.memoryTidies().firstOrNull { it.at == reviewAt }?.tidy ?: return "That tidy is no longer on record."
        var done = false
        memory.update { state -> if (state.facts == tidy.after) state.copy(facts = tidy.before).also { done = true } else state }
        return if (done) "What's remembered is back as it was before the tidy." else "What's remembered has changed since: left as it is."
    }

    /** Keep a completed form still queued at upgrade, once per week, without prompting or generating a report. */
    suspend fun recordCheckIn(checkIn: CheckIn, now: Long): Boolean {
        val at = minOf(now, clock.now())
        var added = false
        log.update { l ->
            if (l.checkIns.any { it.weekOf == checkIn.weekOf }) l else {
                added = true
                l.copy(checkIns = l.checkIns + checkIn).trimmed(at)
            }
        }
        return added
    }

    /** Whether what's been learned about [key] can be forgotten: it's shown with its Forget. */
    fun canForget(key: String): Boolean = Stats.calibrationRows(learning.value.calibration).any { it.forget == key }

    /** Records [answer] (and [note]) on the completion of [taskId] done at [doneAt] (0: its latest, for older questions). */
    suspend fun recordAssessment(taskId: String, doneAt: Long, answer: String, note: String? = null) {
        log.update { Assessment.answered(it, taskId, doneAt, answer, note) }
    }
}
