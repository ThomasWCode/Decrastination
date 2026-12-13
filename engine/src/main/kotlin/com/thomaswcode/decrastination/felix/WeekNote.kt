package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.StartBy
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.left
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.ui.Format
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What Felix's note on the week is made of (D-176): what was finished this week against its due day, and what's due next
 * week with the day to start each by (D-173); and the same in the app's words where he can't write it. It changes no
 * setting and learns nothing. The morning's line for work past its start-by day with nothing done is here too. Pure.
 */
object WeekNote {
    /** The most of each list he's told, and the app's words name: the soonest due, the latest finished. */
    const val MOST = 12

    /** The most lines the note has in the app's words. */
    const val LINES = 5

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val DUE = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK)

    /** The Monday of the week [now] is in. */
    fun monday(now: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** The work finished in the week from [monday], the latest [MOST]: each with its due day and whether it was in by it. */
    fun finished(completions: List<CompletionRecord>, monday: LocalDate, zone: ZoneId): List<String> =
        inWeek(completions, monday, zone).sortedBy { it.doneAt }.takeLast(MOST).map { c ->
            val done = Instant.ofEpochMilli(c.doneAt).atZone(zone).format(DAY)
            val due = c.dueAt
            c.title + when {
                due == null || !c.hardDeadline -> ", no deadline, done $done"
                c.doneAt <= due -> ", due ${Instant.ofEpochMilli(due).atZone(zone).format(DUE)}, done $done: on time"
                else -> ", due ${Instant.ofEpochMilli(due).atZone(zone).format(DUE)}, done $done: late"
            }
        }

    /** Of [completions], those of the week from [monday]: the week a record is of, whenever it's made (D-123). */
    private fun inWeek(completions: List<CompletionRecord>, monday: LocalDate, zone: ZoneId): List<CompletionRecord> {
        val from = monday.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = monday.plusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return completions.filter { it.doneAt in from until to }
    }

    /** The open work due the week after the one from [monday] (its Monday to its Sunday), the soonest [MOST]: each with when it's due and its start-by day. */
    fun ahead(tasks: List<TaskItem>, calibration: Calibration, monday: LocalDate, now: Long, zone: ZoneId): List<String> {
        val next = monday.plusWeeks(1)
        return tasks.filter { it.isOpen && !it.hidden }.mapNotNull { t -> (t.deadlineAt(now) ?: t.dueAt)?.let { t to it } }
            .filter { (_, due) -> Instant.ofEpochMilli(due).atZone(zone).toLocalDate().let { !it.isBefore(next) && it.isBefore(next.plusWeeks(1)) } }
            .sortedBy { it.second }.take(MOST)
            .map { (t, due) ->
                // Work done in its lesson (D-196): its day, and nothing to start.
                if (t.lessonAhead(now)) return@map t.title + ", done in its lesson on " + Instant.ofEpochMilli(due).atZone(zone).format(DAY) + ", not homework"
                t.title + ", due " + Instant.ofEpochMilli(due).atZone(zone).format(DUE) + StartBy.day(t, calibration, now, zone)?.let { ", start by ${it.format(DAY)}" }.orEmpty()
            }
    }

    /**
     * The open work past its start-by day with nothing of it done ([StartBy.late]), the soonest due [MOST]: "Essay, due Fri 11
     * Dec, 23:59, start by Tue 8 Dec". The one the morning names.
     */
    fun lateStarts(tasks: List<TaskItem>, calibration: Calibration, now: Long, zone: ZoneId): List<String> =
        tasks.filter { !it.hidden && StartBy.late(it, calibration, now, zone) }.sortedBy { it.deadlineAt(now) ?: it.dueAt }.take(MOST).map { t ->
            t.title + ", due " + Instant.ofEpochMilli(t.deadlineAt(now) ?: t.dueAt!!).atZone(zone).format(DUE) + ", start by " + StartBy.day(t, calibration, now, zone)!!.format(DAY)
        }

    /**
     * The open work whose day to start it is today, with nothing of it done and its deadline still ahead (D-184), the soonest due
     * [MOST]: what he says on the day, once.
     */
    fun startsToday(tasks: List<TaskItem>, calibration: Calibration, now: Long, zone: ZoneId): List<TaskItem> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return tasks.filter { t -> !t.hidden && (t.deadlineAt(now) ?: t.dueAt ?: 0) > now && StartBy.day(t, calibration, now, zone) == today && StartBy.untouched(t) }
            .sortedBy { it.deadlineAt(now) ?: it.dueAt }.take(MOST)
    }

    /** [task], whose day to start it is today, as he's told it: "Essay, due Fri 11 Dec, 23:59, about 2 h 10 min of it, first step: Plan it". */
    fun start(task: TaskItem, calibration: Calibration, now: Long, zone: ZoneId): String {
        val left = task.left(calibration.multiplierFor(task), calibration.stepMultiplierFor(task)).roundToInt()
        return task.title + ", due " + Instant.ofEpochMilli(task.deadlineAt(now) ?: task.dueAt!!).atZone(zone).format(DUE) + ", about ${Format.minutes(left)} of it" +
            task.subSteps.firstOrNull { !it.done }?.let { ", first step: ${it.title}" }.orEmpty()
    }

    /** [task], its deadline moved by its source from [was], as he's told it. */
    fun moved(task: TaskItem, was: Long, now: Long, zone: ZoneId): String {
        val due = task.deadlineAt(now) ?: task.dueAt
        return "${task.title}, due " + due?.let { Instant.ofEpochMilli(it).atZone(zone).format(DUE) } + " now, was ${Instant.ofEpochMilli(was).atZone(zone).format(DUE)}"
    }

    /** [need] as he's told it: "an email (Gmail) from Miss Hart, “Trip form”: Send the form back, wanted by Fri 18 Dec". */
    fun need(need: Need): String {
        val where = if (need.place == Place.WhatsApp) "a WhatsApp chat, ${need.who}" else "an email (${need.place.label}) from ${need.who}, “${need.subject}”"
        return "$where: ${need.what}" + need.by.takeIf(NeedRules::isDay)?.let { ", wanted by ${LocalDate.parse(it).format(DAY)}" }.orEmpty() + need.know.takeIf { it.isNotEmpty() }?.let { " (worth knowing: $it)" }.orEmpty()
    }

    /**
     * The note in the app's words where he can't write it (Claude off, no answer): the work finished in the week from [monday]
     * and how much of it was in by its deadline, then what's due the week after with its start-by days, [LINES] lines at most.
     */
    fun appWords(completions: List<CompletionRecord>, tasks: List<TaskItem>, calibration: Calibration, monday: LocalDate, now: Long, zone: ZoneId): String {
        val done = inWeek(completions, monday, zone)
        val dated = done.filter { it.dueAt != null && it.hardDeadline }
        val onTime = dated.count { it.doneAt <= it.dueAt!! }
        val head = "the week: ${done.size} finished" + if (dated.isNotEmpty()) ", $onTime of ${dated.size} by their deadline" else ""
        val ahead = ahead(tasks, calibration, monday, now, zone)
        if (ahead.isEmpty()) return "$head\nnothing due next week"
        // Its head and "due next week:", then what fits of the rest, the last line saying how many more there are where they don't.
        val room = LINES - 2
        val shown = if (ahead.size <= room) ahead else ahead.take(room - 1)
        val more = (ahead.size - shown.size).takeIf { it > 0 }?.let { "and $it more" }
        return (listOf(head, "due next week:") + shown.map { "- $it" } + listOfNotNull(more)).joinToString("\n")
    }
}
