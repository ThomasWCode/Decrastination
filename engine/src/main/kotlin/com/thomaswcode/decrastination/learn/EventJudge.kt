package com.thomaswcode.decrastination.learn

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** One event from the phone's calendar, as read. */
@Serializable
data class CalendarEvent(
    val id: Long,
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    /** Where it is, and what it says of itself (DX-12): its description, cut short. */
    val location: String = "",
    val description: String = "",
    /** Its colour as the calendar app shows it (ARGB): its own, else its calendar's; null where the provider gives none. */
    val colour: Int? = null,
)

/**
 * The phone's calendar as the app knows it (Q7): its events as read, each named by a key, for Felix to be told of
 * and to name. Nothing is judged of them: an event takes none of your time from the app, and Felix isn't kept quiet
 * by one (D-193).
 */
object EventJudge {

    /**
     * The key an event is named by, in the chat and Felix's context: its name, so a weekly lesson is one; one with
     * no name, its own event, so untitled events aren't all one.
     */
    fun key(event: CalendarEvent): String = event.title.trim().lowercase().ifEmpty { "#${event.id}" }

    /**
     * The calendar's [events] as last read; [read] from when to when that read ran (null where the calendar's never been
     * read), as a failed read keeps the one before.
     */
    data class Time(val events: List<CalendarEvent> = emptyList(), val read: Pair<Long, Long>? = null)

    /**
     * The days an event covers. All-day events are stored from midnight UTC to midnight UTC, so
     * their dates are read in UTC; timed ones in [zone].
     */
    fun days(event: CalendarEvent, zone: ZoneId): List<LocalDate> {
        val z = if (event.allDay) ZoneId.of("UTC") else zone
        val first = Instant.ofEpochMilli(event.start).atZone(z).toLocalDate()
        val last = Instant.ofEpochMilli((event.end - 1).coerceAtLeast(event.start)).atZone(z).toLocalDate()
        return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()
    }
}
