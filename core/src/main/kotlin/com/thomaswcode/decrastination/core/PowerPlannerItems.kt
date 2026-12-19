package com.thomaswcode.decrastination.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** One lesson in the timetable: its class's name ("Study Period" for a free one), and when it is. */
data class Lesson(val className: String, val start: LocalTime, val end: LocalTime)

/**
 * Power Planner's agenda items as tasks, pure (docs/spec/sources.md).
 *
 * An item's `Date` is local time, and its seconds carry the time option (the web app's
 * `viewItems.ts`, `timeOption`). A task with a class: `:00` start of class, `:01` before class,
 * `:02` during class, `:03` end of class, `:04` a set time, anything else all day. A task with no
 * class, whose `UpperIdentifier` is the semester's id: `:04` a set time, else all day. Class times
 * come from the class's slot that day in the two-week timetable, counted from `WeekOneStartsOn`.
 * An event (an exam, or "Call with a friend") is all day when its `EndTime` ends in `:59`.
 */
object PowerPlannerItems {
    /** `MegaItemType`: a task of a class, and one of the semester's own. */
    const val HOMEWORK = 0
    const val TASK = 3

    /** `MegaItemType`: an event of a class, and one of the semester's own. */
    const val EXAM = 1
    const val EVENT = 4

    /** Power Planner's "no due date" (`DateValues.NO_DUE_DATE`). */
    private val NO_DUE_DATE = LocalDate.of(1999, 12, 31)

    const val EXTRA_CLASS_ID = "classId"
    const val EXTRA_ALL_DAY = "allDay"
    const val EXTRA_END_AT = "endAt"
    private const val SLOT = "classTime"
    private const val WITHOUT_LESSON = "withoutLesson"

    /**
     * Whether [item] is on the agenda on [today], as the web app shows one (`viewItems.ts`, `isOld`): a task
     * until it's complete and its day has passed, an event until its day has. The API gives every item of
     * the semester, and one that has left the agenda is taken as done (docs/spec/sources.md).
     */
    fun onAgenda(item: PpItem, today: LocalDate): Boolean {
        val past = item.date?.let(::parse)?.toLocalDate()?.let { it < today } ?: false
        return if (isEvent(item)) !past else !(past && item.percentComplete >= 1.0)
    }

    private fun isEvent(item: PpItem) = item.itemType == EXAM || item.itemType == EVENT

    fun fetched(item: PpItem, semesterId: String, timetable: Timetable, zone: ZoneId): Fetched? {
        val isEvent = isEvent(item)
        if (item.itemType != HOMEWORK && item.itemType != TASK && !isEvent) return null
        val hasClass = item.classIdentifier != null && item.classIdentifier != semesterId
        val klass = timetable.classes.firstOrNull { it.identifier == item.classIdentifier }?.takeIf { hasClass }
        val date = item.date?.let(::parse)
        val due = date?.takeUnless { it.toLocalDate() <= NO_DUE_DATE }?.let { due(item, it, klass, timetable) }
        return Fetched(
            sourceId = item.identifier,
            title = item.name.ifBlank { "Untitled" },
            kind = when {
                isEvent -> Kind.Event
                hasClass -> Kind.Homework
                else -> Kind.Admin
            },
            detail = item.details.orEmpty(),
            className = klass?.name,
            dueAt = due?.time?.atZone(zone)?.toInstant()?.toEpochMilli(),
            sourceProgress = item.percentComplete.coerceIn(0.0, 1.0),
            done = item.percentComplete >= 1.0,
            extra = buildMap {
                if (hasClass) item.classIdentifier?.let { put(EXTRA_CLASS_ID, it) }
                if (due?.allDay == true) put(EXTRA_ALL_DAY, "true")
                // Only a class-relative time may be resolved again against a held timetable. An explicit all-day
                // event has an end, so it stays all day even where this class meets that day.
                if (hasClass && due?.allDay == true && !timetable.hasLessons) {
                    when {
                        isEvent && (item.endTime?.let(::parse)?.year ?: 0) <= 1970 -> put(SLOT, "event")
                        !isEvent && date != null && date.second in 0..2 -> put(SLOT, "start")
                        !isEvent && date?.second == 3 -> put(SLOT, "end")
                    }
                }
                due?.endsAt?.let { put(EXTRA_END_AT, it.atZone(zone).toInstant().toEpochMilli().toString()) }
            },
        )
    }

    data class Due(val time: LocalDateTime, val allDay: Boolean = false, val endsAt: LocalDateTime? = null)

    /** Resolve a missing schedule at merge time, when the answer about keeping it is known. Match by class id alone. */
    fun withLessons(item: Fetched, kept: Timetable?, zone: ZoneId): Fetched {
        val option = item.extra[SLOT] ?: return item
        val raw = item.copy(extra = item.extra - SLOT)
        val fallback = raw.dueAt ?: return raw
        val klass = kept?.classes?.firstOrNull { it.identifier == raw.extra[EXTRA_CLASS_ID] } ?: return raw
        val day = Instant.ofEpochMilli(fallback).atZone(zone).toLocalDate()
        val (start, end) = slot(klass, day, kept) ?: return raw
        fun at(time: LocalTime) = day.atTime(time).atZone(zone).toInstant().toEpochMilli()
        val fields = (raw.extra - EXTRA_ALL_DAY).toMutableMap()
        fields[WITHOUT_LESSON] = fallback.toString()
        if (option == "event") fields[EXTRA_END_AT] = at(end).toString()
        return raw.copy(className = klass.name, dueAt = at(if (option == "end") end else start), extra = fields)
    }

    /** The empty timetable accepted. Keep the original local day's fallback even if the phone has since changed time zone. */
    fun withoutLessons(task: TaskItem, accepted: Timetable): TaskItem {
        if (task.source != Source.PowerPlanner || !task.isOpen) return task
        val fallback = task.extra[WITHOUT_LESSON]?.toLongOrNull() ?: return task
        val klass = accepted.classes.firstOrNull { it.identifier == task.extra[EXTRA_CLASS_ID] }
        return task.copy(
            dueAt = fallback, sourceValues = task.sourceValues?.copy(dueAt = fallback), className = klass?.name,
            extra = task.extra - WITHOUT_LESSON - EXTRA_END_AT + (EXTRA_ALL_DAY to "true"),
        ).enriched()
    }

    private fun due(item: PpItem, date: LocalDateTime, klass: PpClass?, timetable: Timetable): Due {
        val day = date.toLocalDate()
        val atSetTime = date.withSecond(0).withNano(0)
        // All-day tasks are due by the end of their day; an all-day event fills it.
        val allDayTask = Due(day.atTime(LocalTime.of(23, 59)), allDay = true)
        if (isEvent(item)) {
            val end = item.endTime?.let(::parse)
            return when {
                end == null || end.year <= 1970 -> slot(klass, day, timetable)?.let { Due(day.atTime(it.first), endsAt = day.atTime(it.second)) }
                    ?: Due(day.atStartOfDay(), allDay = true)
                end.second == 59 -> Due(day.atStartOfDay(), allDay = true)
                else -> Due(atSetTime, endsAt = end.withSecond(0).withNano(0))
            }
        }
        val option = date.second
        if (klass == null) return if (option == 4) Due(atSetTime) else allDayTask
        if (option == 4) return Due(atSetTime)
        val slot = slot(klass, day, timetable) ?: return allDayTask
        return when (option) {
            0, 1, 2 -> Due(day.atTime(slot.first))
            3 -> Due(day.atTime(slot.second))
            else -> allDayTask
        }
    }

    /** The class's first slot on [day] in the two-week timetable, as (start, end), or null if it has none. */
    fun slot(klass: PpClass?, day: LocalDate, timetable: Timetable): Pair<LocalTime, LocalTime>? {
        klass ?: return null
        return schedulesOn(klass, day, timetable).map { timeOf(it.startTime) to timeOf(it.endTime) }.minByOrNull { it.first }
    }

    /** The class's slots on [day] in the two-week timetable: those of its week, and those of both. */
    fun schedulesOn(klass: PpClass, day: LocalDate, timetable: Timetable): List<PpSchedule> {
        val week = scheduleWeek(day, timetable.weekOneStartsOn?.let(::parse)?.toLocalDate())
        return klass.schedules.orEmpty()
            .filter { dotNetDay(it.dayOfWeek) == day.dayOfWeek && (it.scheduleWeek == BOTH_WEEKS || week == null || it.scheduleWeek == week) }
    }

    /** A timetable time ("2026-09-05T12:20:00": its date means nothing) as the time of day it gives. */
    fun timeOf(text: String): LocalTime = parse(text).toLocalTime()

    /**
     * Every lesson on [day], by its start (DX-09): what the school day's windows are read from. With
     * the timetable's week unknown (no week one given), only the lessons of both weeks are sure.
     */
    fun lessonsOn(timetable: Timetable, day: LocalDate): List<Lesson> {
        val known = timetable.weekOneStartsOn?.let(::parse) != null
        return timetable.classes.flatMap { klass ->
            schedulesOn(klass, day, timetable).filter { known || it.scheduleWeek == BOTH_WEEKS }.map { Lesson(klass.name, timeOf(it.startTime), timeOf(it.endTime)) }
        }.sortedBy { it.start }
    }

    /** 1 or 2: weeks alternate from the week holding [weekOne]. Null when there's no rotation. */
    fun scheduleWeek(day: LocalDate, weekOne: LocalDate?): Int? {
        weekOne ?: return null
        val weeks = Math.floorDiv(ChronoUnit.DAYS.between(weekOne, day), 7L)
        return if (Math.floorMod(weeks, 2L) == 0L) 1 else 2
    }

    private const val BOTH_WEEKS = 3

    /** .NET counts Sunday as 0. */
    private fun dotNetDay(value: Int): DayOfWeek = if (value == 0) DayOfWeek.SUNDAY else DayOfWeek.of(value.coerceIn(1, 6))

    /** Power Planner's local times, with or without fractions of a second: "2026-09-23T09:46:46.98". */
    fun parse(text: String): LocalDateTime = LocalDateTime.parse(text.removeSuffix("Z"))
}

/**
 * One of the semester's items. `MegaItemType` 0 (Homework in the API) and 3 are tasks, 1 (Exam) and 4 events;
 * `UpperIdentifier` is its class's id, or the semester's for one with no class.
 */
@Serializable
data class PpItem(
    @SerialName("Identifier") val identifier: String,
    @SerialName("Name") val name: String = "",
    @SerialName("ShortDetails") val details: String? = null,
    @SerialName("Date") val date: String? = null,
    @SerialName("EndTime") val endTime: String? = null,
    @SerialName("UpperIdentifier") val classIdentifier: String? = null,
    @SerialName("MegaItemType") val itemType: Int = -1,
    @SerialName("PercentComplete") val percentComplete: Double = 0.0,
)
