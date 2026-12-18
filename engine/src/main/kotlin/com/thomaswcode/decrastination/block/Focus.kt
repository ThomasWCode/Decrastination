package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.core.AnkiRules
import com.thomaswcode.decrastination.core.Blocklist
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.core.left
import com.thomaswcode.decrastination.core.unspentMin
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LearningState
import com.thomaswcode.decrastination.data.SessionRecord
import com.thomaswcode.decrastination.data.SessionState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.TaskTimer
import kotlin.math.roundToInt

/**
 * What the blocker covers (its lists) and when: only while a focus session runs, which is the timer on a task or a step
 * (D-175, D-112); and the bookkeeping that follows from work being done: steps ticked, completions recorded, and the timer's
 * minutes counted on its task.
 */
class Focus(
    private val tasks: JsonStore<TaskState>,
    private val settings: JsonStore<Settings>,
    private val session: JsonStore<SessionState>,
    /** What's learned of your pace (read): the calibration's. */
    private val learning: JsonStore<LearningState>,
    private val log: JsonStore<ActivityLog>,
    private val clock: WallClock,
    /** A task's work moved on by a step ticked by hand: an email's all done is finished in Gmail. */
    private val onWorked: suspend (String) -> Unit = {},
    /** A tick of a task's taken back: an email's finish with it. */
    private val onUnworked: suspend (String) -> Unit = {},
) {
    /** What the blocker covers. */
    sealed interface Target {
        val name: String

        data class App(override val name: String) : Target
        data class Browser(override val name: String) : Target
        data class Site(override val name: String, val browser: String) : Target
    }

    /** [pkg] as something the blocker covers outright (an app, or a browser whose sites can't be read). */
    fun target(pkg: String): Target? {
        val s = settings.value
        return when (pkg) {
            in s.blockedApps -> Target.App(pkg)
            in s.blockedBrowsers -> Target.Browser(pkg)
            else -> null
        }
    }

    fun isCheckedBrowser(pkg: String): Boolean = pkg in settings.value.checkedBrowsers

    /**
     * Of [browsers] whose address bar can't be read, those that leaves uncovered: read for sites, and
     * not covered outright.
     */
    fun uncovered(browsers: Set<String>): List<String> = browsers.filter { isCheckedBrowser(it) && target(it) == null }

    /** The blocked site a checked browser's address bar shows, if any. */
    fun siteTarget(browser: String, addressBar: String?): Target.Site? {
        val address = addressBar?.let(Blocklist::address) ?: return null
        return Blocklist.blockedSite(address, settings.value.blockedSites)?.let { Target.Site(it, browser) }
    }

    /**
     * The step of [taskId] at [index] you've done, ticked off (still [title], so a list changed meanwhile ticks nothing), on
     * any task whose steps can be ([tickable]). Marked as ticked by hand. Says whether it was ticked.
     */
    suspend fun tickBlock(taskId: String, index: Int, title: String): Boolean {
        // The timer still running on that step stopped first, its minutes counted, so the tick keeps them as the step's own
        // rather than leaving them to be counted again as untimed work.
        val step = tasks.value.tasks.firstOrNull { it.id == taskId && tickable(it) && it.isOpen }?.subSteps?.getOrNull(index)
        if (step != null && !step.done && step.title == title) {
            session.value.timer?.takeIf { it.running && it.taskId == taskId && it.stepIndex == index && it.step == title }?.let { stopTimer() }
        }
        // A timer running on the whole task: what it's run so far, as its count will have it.
        val onTask = session.value.timer?.takeIf { it.running && it.taskId == taskId && it.stepIndex == null }?.let { minOf(it.ranMin(clock.now()), 2 * it.minutes) } ?: 0
        var ticked = false
        tasks.update { state ->
            state.copy(
                tasks = state.tasks.map { t ->
                    if (t.id != taskId || !tickable(t) || !t.isOpen) return@map t
                    val step = t.subSteps.getOrNull(index)
                    if (step == null || step.done || step.title != title) return@map t
                    ticked = true
                    // Its own timer's minutes, counted on it as they ran, are all its, over its length too. To them, the
                    // task's timed minutes not yet taken up by its other steps (a timer on the whole task, stopped, or still
                    // running and counted on it later), up to its length: they were worked on this one, so they aren't taken
                    // off the next step as well, nor counted again as the step's own.
                    val multiplier = learning.value.calibration.stepMultiplierFor(t)
                    val spare = (t.unspentMin(multiplier) + onTask).roundToInt()
                    val kept = step.timedMin + minOf(spare, ((step.minutes * multiplier).roundToInt() - step.timedMin).coerceAtLeast(0))
                    t.copy(subSteps = t.subSteps.mapIndexed { j, s -> if (j == index) s.copy(done = true, byHand = true, timedMin = kept) else s })
                },
            )
        }
        if (ticked) {
            // The timer on that step ended: it's done.
            settleTimer()
            onWorked(taskId)
        }
        return ticked
    }

    /**
     * The step of [taskId] at [index], still [title], to do again (Felix unticks it, or undoes his tick), keeping the minutes
     * timed on it ([com.thomaswcode.decrastination.core.SubStep.timedMin]), so they aren't shared out to the steps after it
     * and are its own again at its next tick. With [reopen], one of your own, or one done by its tick (NF-06), that its tick
     * finished is open again with it to do, in the one write, so it isn't finished again at once. Says whether it was.
     */
    suspend fun untickBlock(taskId: String, index: Int, title: String, reopen: Boolean = false): Boolean {
        var unticked = false
        tasks.update { state ->
            state.copy(
                tasks = state.tasks.map { t ->
                    if (t.id != taskId || t.subSteps.getOrNull(index)?.let { it.done && it.title == title } != true) return@map t
                    val opens = reopen && !t.isOpen && (t.source == Source.Own || t.tickDone) && t.status == Status.Done
                    if (!t.isOpen && !opens) return@map t
                    unticked = true
                    val steps = t.subSteps.mapIndexed { j, s -> if (j == index) s.copy(done = false, byHand = false) else s }
                    if (opens) t.copy(status = Status.Open, doneAt = null, subSteps = steps) else t.copy(subSteps = steps)
                },
            )
        }
        if (unticked) onUnworked(taskId)
        return unticked
    }

    /**
     * Records the completions syncs confirmed ([TaskState.unrewarded]), hands them to [then] (which asks how each went),
     * and only then clears them. Stopped before that, it's all done again next time (after the next sync, or when the app
     * starts): [onCompleted] records each only once, and [then] must be safe to repeat.
     */
    suspend fun recordCompletions(then: suspend (List<TaskItem>) -> Unit = {}) {
        val waiting = tasks.value.unrewarded
        if (waiting.isEmpty()) return
        onCompleted(waiting)
        then(waiting)
        tasks.update { state -> state.copy(unrewarded = state.unrewarded.filterNot { t -> waiting.any { it.id == t.id && it.doneAt == t.doneAt } }) }
    }

    /** Work a source confirmed done: a record in the log, once per completion however often it's offered. */
    suspend fun onCompleted(completed: List<TaskItem>) {
        if (completed.isEmpty()) return
        // A timer still running on one of them stopped first, its minutes counted to the close, so the record has them.
        session.value.timer?.takeIf { t -> t.running && completed.any { it.id == t.taskId } }?.let { stopTimer() }
        val now = clock.now()
        // What was worked on it: as stored, where it's still this completion; once it has reopened (its minutes
        // started again), as the completion had it.
        fun worked(task: TaskItem): Int = tasks.value.tasks.firstOrNull { it.id == task.id && it.doneAt == task.doneAt }?.workedMin ?: task.workedMin
        // Its vocabulary steps its decks hold: their work is the decks', and learned from theirs.
        val decks = AnkiRules.heldDecks(tasks.value.tasks, settings.value.ankiTextbook, missed = true)
        fun deckMinutes(task: TaskItem): Int = task.subSteps
            .filter { step -> step.ankiSections.isNotEmpty() && step.ankiSections.all { decks[task.id]?.containsKey(it) == true } }
            .sumOf { it.minutes }
        // Blocks you ticked off by hand: done, but not timed.
        fun handMinutes(task: TaskItem): Int = tasks.value.tasks.firstOrNull { it.id == task.id && it.doneAt == task.doneAt }?.handMin ?: task.handMin
        log.update { state ->
            val unrecorded = completed.filter { it.status == Status.Done }
                .filter { task -> state.completions.none { it.taskId == task.id && it.doneAt == (task.doneAt ?: now) } }
            state.copy(
                completions = state.completions + unrecorded.map { task ->
                    CompletionRecord(
                        taskId = task.id,
                        title = task.title,
                        source = task.source,
                        kind = task.kind,
                        className = task.className,
                        // What was left of it when first seen: progress it already had isn't work done here,
                        // nor is vocabulary its decks hold (their own records learn from it). A total Felix
                        // worked out at your pace, against the app's estimate it came from.
                        estimateMin = ((if (task.pacedTeaches) task.mine.minutes?.paced?.from ?: task.appEffortMin else task.effortMin) * (1 - task.sourceProgress.coerceIn(0.0, 1.0)) - deckMinutes(task)).roundToInt().coerceAtLeast(1),
                        workedMin = worked(task),
                        // The deadline in force when it was done (a plan's gone by gives way to the real one
                        // behind it); one split into dated blocks with none of its own, its last block's.
                        dueAt = task.deadlineAt(task.doneAt ?: now) ?: task.subSteps.mapNotNull { it.dueAt }.maxOrNull(),
                        // A step's date, or any the app or Claude set, is a plan's, never a deadline to meet.
                        hardDeadline = task.hardAt(task.doneAt ?: now),
                        firstSeenAt = task.firstSeenAt,
                        doneAt = task.doneAt ?: now,
                        byHand = handMinutes(task) > 0,
                        // Your own reckoning teaches the app's estimates nothing; a total at your pace, of the
                        // task as it was when paced, still does.
                        yourEstimate = task.yourMinutes && !task.pacedTeaches,
                    )
                },
            ).trimmed(now)
        }
        // A timer on one of them ended: its task is done.
        settleTimer()
    }

    /** The timer on a task or a step (D-112): running, or stopped by hand and kept till the next Start; none once what it's on is done. */
    val timer: TaskTimer? get() = session.value.timer

    /**
     * The focus session that blocks now (D-175): the timer while it runs, past its zero too, till it's stopped or what it's on
     * is done. Null while none runs, when nothing is blocked (D-171).
     */
    fun blocking(): TaskTimer? = session.value.timer?.takeIf { it.running }

    /**
     * A timer started on [taskId], or on its step [stepIndex] (D-112): for a step its own minutes as its sheet shows them,
     * for a task its minutes left at the pace learned ([remaining]), at least one. It replaces whatever timer there was,
     * running or stopped, one running counted first; one already running on that task or step stands, so a second tap
     * restarts nothing. Null where the task isn't open, or the step isn't there to do.
     */
    suspend fun startTimer(
        taskId: String,
        stepIndex: Int?,
        now: Long = clock.now(),
        expected: String? = blocking()?.sessionId,
        stepKey: String? = null,
    ): TaskTimer? {
        val id = Ids.next()
        var started: TaskTimer? = null
        var replaced: TaskTimer? = null
        // Match and replace in one write. A delayed Start can't replace a session it never saw.
        session.update { state ->
            started = null
            replaced = null
            val was = state.timer?.takeIf { it.running }
            if (was?.sessionId != expected) return@update state
            val task = tasks.value.tasks.firstOrNull { it.id == taskId } ?: return@update state
            if (!canTime(task, stepIndex)) return@update state
            if (stepKey != null && stepKey != timerStepKey(task, stepIndex)) return@update state
            if (was?.taskId == taskId && was.stepIndex == stepIndex) {
                started = was
                return@update state
            }
            val step = stepIndex?.let { task.subSteps[it] }
            val pace = learning.value.calibration
            val minutes = stepIndex?.let { task.plannedStepMinutes(pace.stepMultiplierFor(task))[it] }
                ?: task.left(pace.multiplierFor(task), pace.stepMultiplierFor(task)).roundToInt()
            started = TaskTimer(
                taskId = taskId,
                stepIndex = stepIndex,
                step = step?.title,
                label = step?.let { "${task.title}: ${it.title}" } ?: task.title,
                minutes = minutes.coerceAtLeast(1),
                startedAt = now,
                sessionId = id,
            )
            replaced = was
            state.copy(timer = started)
        }
        replaced?.let { count(it, now) }
        return started
    }

    /** The running timer stopped by hand at [now], its minutes counted on its task, kept with its stop till the next Start; false where none runs. */
    suspend fun stopTimer(now: Long = clock.now(), expected: String? = blocking()?.sessionId): Boolean {
        // Claimed in the write that stops it, then counted, so a settle or a Start at the same moment can't count it too.
        var stopped: TaskTimer? = null
        session.update { state ->
            stopped = state.timer?.takeIf { it.running && it.sessionId == expected }
            stopped?.let { state.copy(timer = it.copy(stoppedAt = now)) } ?: state
        }
        count(stopped ?: return false, now)
        return true
    }

    /** The running timer's zero reached by [now] and not yet told: marked told, once, so its "time's up" is posted once. */
    suspend fun timerOver(now: Long = clock.now()): Boolean {
        var told = false
        session.update { state -> state.timer?.takeIf { it.running && !it.told && it.endsAt <= now }?.let { state.copy(timer = it.copy(told = true)).also { told = true } } ?: state }
        return told
    }

    /**
     * The timer ended where what it's on is done, running or stopped by hand ([timerDone]): cleared, a running one's
     * minutes counted first. Whether it ended one.
     */
    suspend fun settleTimer(): Boolean {
        // Claimed in the write that clears it, then a running one counted, so a stop at the same moment can't count it too.
        var ended: TaskTimer? = null
        session.update { state -> state.timer?.takeIf(::timerDone)?.let { ended = it; state.copy(timer = null) } ?: state.also { ended = null } }
        val done = ended ?: return false
        if (done.running) count(done, clock.now())
        return true
    }

    /**
     * The minutes [t] ran by [end] counted on its task (weekly work's are counted so, D-124), at most twice its own, so one
     * left running overnight doesn't count the night. A task closed while it ran (finished with the timer going) has them
     * up to its close, for its completion ([onCompleted]); one closed before it started is left as it was. On a step still to
     * do, they're the step's own too ([SubStep.timedMin]). A session's minutes are on record in the log as well ([SessionRecord]).
     */
    private suspend fun count(t: TaskTimer, end: Long) {
        var counted: SessionRecord? = null
        tasks.update { state ->
            state.copy(
                tasks = state.tasks.map { task ->
                    if (task.id != t.taskId) return@map task
                    val until = if (task.isOpen) end else task.doneAt?.takeIf { it >= t.startedAt }?.let { minOf(it, end) } ?: return@map task
                    val ran = minOf(t.ranMin(until), 2 * t.minutes)
                    if (ran <= 0) return@map task
                    // On a step still to do, as it was named: kept on the step too, as its own, so its tick keeps them all.
                    val steps = t.stepIndex?.let { i ->
                        task.subSteps.getOrNull(i)?.takeIf { !it.done && it.title == t.step }?.let { s -> task.subSteps.mapIndexed { j, o -> if (j == i) s.copy(timedMin = s.timedMin + ran) else o } }
                    } ?: task.subSteps
                    counted = SessionRecord(task.id, task.title, task.kind, task.className, t.startedAt, ran)
                    task.copy(workedMin = task.workedMin + ran, subSteps = steps)
                },
            )
        }
        // The session's minutes on record too, for Stats' minutes by subject (D-175).
        counted?.let { record -> log.update { it.copy(sessions = it.sessions + record) } }
    }

    /** Whether what [t] is on is done: its task gone, closed or hidden (not a task, the same as another); its step gone, renamed or ticked. */
    private fun timerDone(t: TaskTimer): Boolean {
        val task = tasks.value.tasks.firstOrNull { it.id == t.taskId }
        if (task == null || !task.isOpen || task.hidden) return true
        val step = t.stepIndex ?: return false
        return task.subSteps.getOrNull(step)?.let { it.title != t.step || it.done } != false
    }

    companion object {
        /** Every place offering Start uses the same rule as the timer owner. Stop depends only on its running session. */
        fun canTime(task: TaskItem, step: Int?): Boolean =
            task.isOpen && !task.hidden && (step == null || task.subSteps.getOrNull(step)?.done == false)

        /** A step keeps its identity through a move. Older steps without an ID still have their title. */
        fun timerStepKey(task: TaskItem, step: Int?): String? =
            step?.let { task.subSteps.getOrNull(it) }?.let { it.id.ifEmpty { it.title } }

        /** Explicit totals are shared across steps. Learned pace changes the timer, never the estimate shown on the sheet. */
        fun stepEstimates(task: TaskItem): List<Int> = task.plannedStepMinutes(1.0)

        /**
         * Whether [task]'s steps can be ticked off by hand: any task's but Anki's, whose steps are its cards and are done when
         * AnkiDroid says. Ticking a source's task's last step finishes it only where it's yours to say (an email's, one of your own).
         */
        fun tickable(task: TaskItem): Boolean = task.source != Source.Anki && !task.derived
    }
}
