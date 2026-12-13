package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Each dated task's deadline as all-day events in the calendar you picked (D-174; A-4 of docs/plan_assistant): one two days
 * before it's due, one the day before and one on the day, each on a day of its own, so its title never changes as the days
 * go by. And an event of your own, told to Felix or added here, at its own time (D-187). Pure: what's wanted ([desired]) and what
 * it takes to get there from what's in the calendar ([diff]).
 */
object DeadlineEvents {
    /** The URIs of the deadlines' events: the task's id, then the event's day. */
    const val URI_PREFIX = "decrastination://due/"

    /** What an event's URI ends in, in place of a deadline's day ([isEvent]). */
    private const val EVENT = "event"

    /** How long an event of yours is in the calendar where it gives no minutes. */
    const val EVENT_MIN = 60

    /** A deadline at or past this minute of its day is at the day's end, and its time isn't in the titles. */
    private const val DAY_END_MIN = 23 * 60 + 59

    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /** One event as it's wanted, with its [day]. */
    data class Event(val day: LocalDate, val desired: AppEvents.Desired)

    /**
     * The events wanted for [tasks] at [now]: three for every open task with a date, on the list, but an event; and for an event of
     * your own, which happens at a time, one at that time, kept once it's over as any in a calendar is.
     */
    fun desired(tasks: List<TaskItem>, now: Long, zone: ZoneId): List<Event> = tasks
        .filter { !it.hidden }
        .flatMap { task ->
            if (task.kind == Kind.Event) return@flatMap if (task.source == Source.Own) listOfNotNull(happening(task, zone)) else emptyList()
            if (!task.isOpen) return@flatMap emptyList()
            val due = (task.deadlineAt(now) ?: task.dueAt)?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return@flatMap emptyList()
            // Work done in its lesson (D-196): nothing in the days before, and on its day what it is.
            if (task.lessonAhead(now)) return@flatMap listOf(event(task, due, 0, lesson = true))
            (2 downTo 0).map { before -> event(task, due, before) }
        }
        .sortedBy { it.desired.uri }

    /** [task], an event of yours, at its own time and as long as its minutes say. */
    private fun happening(task: TaskItem, zone: ZoneId): Event? {
        val start = task.dueAt ?: return null
        val at = Instant.ofEpochMilli(start).atZone(zone)
        val minutes = task.extra[OwnTaskRules.EXTRA_LENGTH]?.toIntOrNull()?.takeIf { it > 0 } ?: task.effortMin.takeIf { it > 0 } ?: EVENT_MIN
        val words = "${task.source.label}. ${at.format(DAY)} ${at.format(TIME)}, told to Felix or added in Decrastination."
        return Event(at.toLocalDate(), AppEvents.Desired("$URI_PREFIX${task.id}/$EVENT", task.title, words, start, start + minutes * 60_000L, busy = true))
    }

    /** Whether [uri] is an event of yours at its time, not a deadline's. */
    private fun isEvent(uri: String): Boolean = uri.startsWith(URI_PREFIX) && uri.endsWith("/$EVENT")

    private fun event(task: TaskItem, due: ZonedDateTime, before: Int, lesson: Boolean = false): Event {
        val day = due.toLocalDate().minusDays(before.toLong())
        val start = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val time = due.toLocalTime().takeIf { it.hour * 60 + it.minute < DAY_END_MIN }
        if (lesson) return Event(day, AppEvents.Desired(uri(task.id, day), lessonTitle(task.title), "${task.source.label}. Done in the lesson on ${due.format(DAY)}.", start, end, allDay = true))
        return Event(day, AppEvents.Desired(uri(task.id, day), title(task.title, before, time?.format(TIME)), description(task, due, time != null), start, end, allDay = true))
    }

    /** An event's URI: the task's and its day's. */
    fun uri(taskId: String, day: LocalDate): String = "$URI_PREFIX$taskId/$day"

    /** The one event of work done in its lesson (D-196), on its day: "IN LESSON TODAY: Cover work". */
    fun lessonTitle(title: String): String = "IN LESSON TODAY: $title"

    /** "DUE 2 DAYS: ", "DUE TOMORROW: " or "DUE TODAY: " and the task's title, with the deadline's [time] where it isn't the day's end ("DUE TODAY 08:30: "). */
    fun title(title: String, before: Int, time: String?): String {
        val head = when (before) {
            0 -> "DUE TODAY"
            1 -> "DUE TOMORROW"
            else -> "DUE $before DAYS"
        }
        return head + time?.let { " $it" }.orEmpty() + ": " + title
    }

    /** Its source first, as the app's events are worded ([AppEvents.looksWritten]): "Teams. Due Fri 11 Dec 08:30." */
    private fun description(task: TaskItem, due: ZonedDateTime, timed: Boolean): String =
        "${task.source.label}. Due ${due.format(DAY)}${if (timed) " " + due.format(TIME) else ""}."

    /** What a write does: the events to insert, those to change (by id), and those to delete (by id). */
    data class Diff(val inserts: List<AppEvents.Desired>, val updates: List<Pair<Long, AppEvents.Desired>>, val deletes: List<Long>) {
        val empty: Boolean get() = inserts.isEmpty() && updates.isEmpty() && deletes.isEmpty()
    }

    /**
     * From the app's events in the calendar ([existing]) to [desired] on [today]: one no longer wanted deleted, those of days
     * gone by too (its task done, deleted or given another date); one changed made as wanted (its task renamed); a second of
     * the same deleted; one missing written, but only on a day from [today] on, so a task seen late has only its days to come,
     * and nothing's written once its due day has gone by. An event of yours that's over by [now] stays, though its task has left
     * the list since, as a finished one does in time: it happened.
     */
    fun diff(desired: List<Event>, existing: List<AppEvents.Existing>, today: LocalDate, now: Long = Long.MIN_VALUE): Diff {
        val wanted = desired.associateBy { it.desired.uri }
        val byUri = existing.groupBy { it.uri }
        val updates = mutableListOf<Pair<Long, AppEvents.Desired>>()
        val deletes = mutableListOf<Long>()
        for ((uri, events) in byUri) {
            val want = wanted[uri]?.desired
            if (want == null) {
                deletes += events.filterNot { isEvent(uri) && it.end < now }.map { it.id }
                continue
            }
            val kept = events.first()
            deletes += events.drop(1).map { it.id }
            if (kept.title != want.title || kept.description != want.description || kept.start != want.start || kept.end != want.end) updates += kept.id to want
        }
        val inserts = desired.filter { it.desired.uri !in byUri && it.day >= today }.map { it.desired }
        return Diff(inserts, updates, deletes)
    }
}
