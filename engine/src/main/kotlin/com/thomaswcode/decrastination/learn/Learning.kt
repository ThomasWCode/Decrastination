package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LearningState
import com.thomaswcode.decrastination.data.MemoryTidyRecord
import com.thomaswcode.decrastination.data.PaceWord
import com.thomaswcode.decrastination.data.WeeklyReview
import com.thomaswcode.decrastination.enrich.Called
import com.thomaswcode.decrastination.enrich.MemoryTidier
import com.thomaswcode.decrastination.enrich.MemoryTidy
import com.thomaswcode.decrastination.enrich.ModelCalls
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Profile
import com.thomaswcode.decrastination.ports.Log
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the app learns from the log (docs/spec/learning.md): the week's record ([review]: the pace learned afresh from
 * your answers, what's remembered tidied, the week's totals); a figure forgotten ([forgetCalibration]); a tidy put back
 * ([undoTidy]); and the week's check-in and a completion's answer on record ([recordCheckIn], [recordAssessment]),
 * whoever asked them. Built like [com.thomaswcode.decrastination.block.Focus]: its stores, the clock, the gateway and
 * small callbacks; the pure parts are [Review]'s, [Calibrator]'s and [Stats]'.
 */
class Learning(
    private val log: JsonStore<ActivityLog>,
    private val learning: JsonStore<LearningState>,
    private val settings: JsonStore<Settings>,
    private val memory: JsonStore<MemoryState>,
    private val clock: WallClock,
    private val gateway: ModelGateway,
    /** How many resets of the record there have been ([com.thomaswcode.decrastination.data.BackupService.resets]): one while a record's made lets what it makes go (LR-08). */
    private val resets: () -> Int,
    /** Who the student is at a time, with what's remembered, as each call sends it (AI-05). */
    private val profile: (now: Long, remembered: MemoryState) -> Profile.Block,
    /** What's run out of what's remembered let go of ([com.thomaswcode.decrastination.felix.Conversation.forgetExpired]). */
    private val forgetExpired: suspend (now: Long) -> Unit,
    /** Whether the server makes the week's record, the phone keeping in step by commands (D-142). */
    private val byServer: () -> Boolean = { false },
    /** Felix's note on the week, once its record is kept (D-176, [com.thomaswcode.decrastination.felix.Looks.week]). */
    private val noteWeek: suspend (week: LocalDate, now: Long) -> Unit = { _, _ -> },
) {
    /** Held through a week's record, whoever started it: what's said to have had one is only known at its end, and the tidy is a paid call. */
    private val reviewing = Mutex()

    /**
     * The week's record (docs/spec/learning.md), unless [ifDue] and the week has had it: on Sunday evening, after the
     * check-in (or without it), the pace is learned afresh from the log, what's run out of what's remembered is let go
     * of, and the facts with neither an until nor a task are tidied once they're past 70 % of the room the rest leave them
     * (AI-21, [MemoryTidy.due]); then Felix's note on the week ([noteWeek], D-176). It changes no setting (D-170). One at a
     * time: a second waits, and then finds the week has had it.
     */
    suspend fun review(ifDue: Boolean) {
        // The server's, the phone keeping in step by commands (D-142): its record reaches the phone as it pulls. Looked at again
        // under the lock, as the switch holds it ([quiet]), and one that waited for it finds the server's making it.
        if (byServer()) return
        reviewing.withLock { if (!byServer()) makeReview(ifDue) }
    }

    /**
     * [block] with no record being made, and none begun till it's done: the switch reads the stores whole meanwhile (D-141), with
     * what one under way writes in them, and one that waited for it finds it the server's to make.
     */
    suspend fun <T> quiet(block: suspend () -> T): T = reviewing.withLock { block() }

    private suspend fun makeReview(ifDue: Boolean) {
        val now = clock.now()
        // Once a week: the check-in runs it at once, and the evening's alarm finds it done since
        // Sunday's check-in time. The latest Sunday at or before now, so an alarm after midnight still finds Sunday's.
        val zone = clock.zone()
        val week = Daily.checkInWeek(now, zone, settings.value.checkInMin)
        if (ifDue && Review.reviewed(log.value.reviews, week, Daily.lastCheckIn(now, zone, settings.value.checkInMin), zone)) return
        // A reset of the record while this is out (LR-08) lets what it makes go.
        val generation = resets()
        val learned = Calibrator.learn(log.value, learning.value.calibration)
        learning.update { it.copy(calibration = learned.calibration) }
        val tidy = runCatching { tidyMemory(now) }
            .onFailure { Log.w(Log.TAG, "Tidying what's remembered failed; it's left as it was", it) }
            .getOrNull()
        val review = WeeklyReview(now, learned.changes.ifEmpty { listOf("Nothing to change this week: the estimates held.") } + listOfNotNull(tidy?.let(Review::tidyLine)), week = week, memoryTidy = tidy)
        // The week's totals (PL-10), kept past its days; those of the weeks before it the log still
        // holds whole made again with them, so what came in after their records is in them.
        val rollup = Stats.rollup(log.value, LocalDate.parse(week), zone)
        var kept = false
        log.update { l ->
            if (resets() != generation) l
            else l.copy(reviews = l.reviews + review, weeks = Stats.refreshedWeeks(l, now, zone).filterNot { w -> w.week == week } + rollup).trimmed(now).also { kept = true }
        }
        if (!kept) {
            Log.i(Log.TAG, "The record was reset while the week's record was made: it isn't kept")
            return
        }
        // His note on it (D-176): changes no setting and learns nothing.
        runCatching { noteWeek(LocalDate.parse(week), now) }.onFailure { Log.w(Log.TAG, "Felix's note on the week failed", it) }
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
        learning.update { it.copy(calibration = Calibrator.learn(log.value, it.calibration).calibration) }
    }

    /** The tidy of what's remembered by the week's record made at [reviewAt] undone (LR-01): its facts as they were, while they're still as it left them. What happened, in words. */
    suspend fun undoTidy(reviewAt: Long): String {
        val tidy = log.value.reviews.firstOrNull { it.at == reviewAt }?.memoryTidy ?: return "That review tidied nothing."
        var done = false
        memory.update { state -> if (state.facts == tidy.after) state.copy(facts = tidy.before).also { done = true } else state }
        return if (done) "What's remembered is back as it was before the tidy." else "What's remembered has changed since: left as it is."
    }

    /**
     * [checkIn], the week's (from Felix's five questions in the chat, or the check-in's form), kept once a
     * week: one for a week that has its check-in already (a second tap, another screen) is let go. Whether
     * it was kept. Trimmed at [now], never past this moment: what's older than the log keeps would go for good.
     */
    suspend fun recordCheckIn(checkIn: CheckIn, now: Long = clock.now()): Boolean {
        val at = minOf(now, clock.now())
        var added = false
        log.update { l -> withCheckIn(l, checkIn, at)?.also { added = true } ?: l }
        return added
    }

    /** Whether what's been learned about [key] can be forgotten: it's shown with its Forget. */
    fun canForget(key: String): Boolean = Stats.calibrationRows(learning.value.calibration).any { it.forget == key }

    /** Records [answer] (and [note]) on the completion of [taskId] done at [doneAt] (0: its latest, for older questions). */
    suspend fun recordAssessment(taskId: String, doneAt: Long, answer: String, note: String? = null) {
        log.update { Assessment.answered(it, taskId, doneAt, answer, note) }
    }

    companion object {
        /** [log] with [checkIn] kept, trimmed at [now]; or null where its week has its check-in already. Pure. */
        fun withCheckIn(log: ActivityLog, checkIn: CheckIn, now: Long): ActivityLog? =
            if (log.checkIns.any { it.weekOf == checkIn.weekOf }) null else log.copy(checkIns = log.checkIns + checkIn).trimmed(now)
    }
}
