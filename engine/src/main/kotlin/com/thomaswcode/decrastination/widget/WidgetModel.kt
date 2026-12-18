package com.thomaswcode.decrastination.widget

import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.ui.Format
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the widget shows, worked out from the tasks: pure, so its wording is tested without a home screen. A list of deadlines
 * (stage 1 of docs/plan_assistant, Q182): the open tasks by their due day, the overdue first and in red, each with ▶ to start
 * the timer on it; ↻; a tap opens the task. The widget only lays it out.
 */
data class WidgetModel(
    /** "2 overdue · 3 today · 1 tomorrow"; "Nothing due today or tomorrow". */
    val summary: String,
    /** The tasks by due day, a heading before each day's. */
    val list: List<Row>,
    /** How many more open tasks there are than [list] holds: in the app. */
    val more: Int,
    /** What's wrong, worst first: a source that can't be read, Teams not synced for a day. */
    val warning: String?,
) {
    /** A row of the list: a day's heading, or a task. */
    sealed interface Row

    /** The day the tasks under it are due: "Overdue", "Today", "Tomorrow", "Wed 16 Dec", "No date". */
    data class Day(val text: String, val urgent: Boolean) : Row

    /**
     * A task: its name, when it's due that day ("16:00", or the day's end), its minutes left, [urgent] where it's overdue; the step
     * its ▶ times ([step], null for the task) and, where the timer runs on it, [timing] and its pill in the minutes' place.
     */
    data class Line(
        val text: String,
        val due: String,
        val minutes: String,
        val urgent: Boolean,
        val taskId: String,
        val step: Int?,
        val timing: Boolean = false,
        val timerPill: String? = null,
        /** What this button would stop or replace. Null means Start while idle. */
        val expected: String? = null,
        val stepKey: String? = null,
    ) : Row

    companion object {
        /** Teams data older than this is worth a warning: the widget syncs only when asked. */
        const val TEAMS_STALE_MS = 24 * 3_600_000L

        /** The most tasks listed: the rest are in the app. */
        private const val LIST_MAX = 30

        private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

        /** Where a row's time would be, for work done in today's lesson (D-196). */
        const val IN_CLASS = "in class"

        /** The widget at [now], of [state]'s open tasks; [timer] the one running, if any; [minutesLeft] each task's minutes to do. */
        fun from(state: TaskState, now: Long, zone: ZoneId, timer: TaskTimer? = null, minutesLeft: (TaskItem) -> Int = { it.effortMin }): WidgetModel {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            fun dayOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            // Shown as the lists show them: not one you said isn't a task or is the same as another, nor an event, which isn't work.
            val open = state.tasks.filter { it.isOpen && !it.hidden && it.kind != Kind.Event }
            // Work done in its lesson (D-196) isn't due before it: listed on its day alone, as what it is.
            val due = open.map { it to (it.deadlineAt(now) ?: it.dueAt) }.filterNot { (t, at) -> at != null && t.lessonAhead(now) && dayOf(at) > today }
            fun overdue(task: TaskItem, at: Long?) = at != null && at < now && task.hardAt(now)
            // The overdue first, then by their due moment, those with no date last.
            val sorted = due.sortedWith(compareBy<Pair<TaskItem, Long?>> { (t, at) -> !overdue(t, at) }.thenBy(nullsLast()) { it.second }.thenBy { it.first.title.lowercase(Locale.UK) })
            val shown = sorted.take(LIST_MAX)
            val rows = mutableListOf<Row>()
            var heading: String? = null
            for ((task, at) in shown) {
                val late = overdue(task, at)
                val day = when {
                    late -> "Overdue"
                    at == null -> "No date"
                    dayOf(at) <= today -> "Today"
                    dayOf(at) == today.plusDays(1) -> "Tomorrow"
                    else -> dayOf(at).format(DAY)
                }
                if (day != heading) {
                    rows += Day(day, late)
                    heading = day
                }
                val running = timer?.takeIf { it.running && it.taskId == task.id }
                val step = startStep(task)
                rows += Line(
                    text = task.title,
                    due = if (task.lessonAhead(now)) IN_CLASS else at?.let { if (late) Format.at(it, now, zone) else Format.time(it, zone) }.orEmpty(),
                    minutes = Format.minutes(minutesLeft(task).coerceAtLeast(0)),
                    urgent = late,
                    taskId = task.id,
                    step = step,
                    timing = running != null,
                    timerPill = running?.let { timerPill(it, now, zone) },
                    expected = timer?.takeIf { it.running }?.sessionId,
                    stepKey = Focus.timerStepKey(task, step),
                )
            }
            val late = due.count { (t, at) -> overdue(t, at) }
            val dueToday = due.count { (t, at) -> !overdue(t, at) && at != null && dayOf(at) <= today }
            val dueTomorrow = due.count { (_, at) -> at != null && dayOf(at) == today.plusDays(1) }
            return WidgetModel(
                summary = listOfNotNull(
                    late.takeIf { it > 0 }?.let { "$it overdue" },
                    dueToday.takeIf { it > 0 }?.let { "$it today" },
                    dueTomorrow.takeIf { it > 0 }?.let { "$it tomorrow" },
                ).joinToString(" · ").ifEmpty { "Nothing due today or tomorrow" },
                list = rows,
                more = (sorted.size - shown.size).coerceAtLeast(0),
                warning = warning(state, now),
            )
        }

        /** The step ▶ times on [task]: its first still to do, or none (the task) where it has no steps. */
        fun startStep(task: TaskItem): Int? = task.subSteps.indexOfFirst { !it.done }.takeIf { it >= 0 }

        /**
         * A running [timer]'s pill at [now]: "⏱ till 17:30" while it counts down, "⏱ over" after, words that don't go
         * stale between redraws (every 15 minutes at most); its notification's counter is the live one.
         */
        fun timerPill(timer: TaskTimer, now: Long, zone: ZoneId): String = if (now < timer.endsAt) "⏱ till ${Format.time(timer.endsAt, zone)}" else "⏱ over"

        private fun warning(state: TaskState, now: Long): String? {
            val failing = Source.SYNCED.firstOrNull { state.status(it).error != null }
            if (failing != null) return "Can't read ${failing.label}"
            return teamsWarning(state, now)
        }

        /** What's wrong with Teams' data, if anything: also Work's (IMP-P1-007). */
        fun teamsWarning(state: TaskState, now: Long): String? {
            // The Teams widget's own trouble (its sync service off, its last sync failed), which
            // also explains a ↻ that didn't sync Teams.
            state.status(Source.Teams).note?.let { return it }
            // Not read yet, or read but never synced by the Teams widget: nothing from Teams at all.
            val teamsAsOf = state.status(Source.Teams).dataAsOf ?: return "Teams hasn't synced yet"
            if (now - teamsAsOf > TEAMS_STALE_MS) return "Teams synced ${Format.ago(teamsAsOf, now)}"
            return null
        }
    }
}
