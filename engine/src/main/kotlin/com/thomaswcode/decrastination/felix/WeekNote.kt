package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.StartBy
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.left
import com.thomaswcode.decrastination.ui.Format
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** The tasks and messages Felix mentions in the morning or as they come (D-173, D-184). */
object WeekNote {
    private const val MOST = 12

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val DUE = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK)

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
}
