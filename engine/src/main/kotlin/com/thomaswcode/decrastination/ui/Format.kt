package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.Invite
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How times read on screen. Pure, for the tests. */
object Format {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val WEEKDAY = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)
    private val DATE = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.UK)
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val WEEKDAY_ALONE = DateTimeFormatter.ofPattern("EEE", Locale.UK)

    /** A file's size (D-191): whole kilobytes, or megabytes to one place past a thousand of them, as an attachment's is said. */
    fun bytes(size: Long): String {
        val kb = maxOf(1L, (size + 512) / 1024)
        return if (kb < 1024) "$kb KB" else "%.1f MB".format(Locale.UK, size / (1024.0 * 1024.0))
    }

    /** A slot's time on its day (PL-12): "17:00–17:30". */
    fun span(start: Long, end: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(start).atZone(zone).format(TIME) + "–" + Instant.ofEpochMilli(end).atZone(zone).format(TIME)

    /**
     * An invite's time and place (DX-02): "Fri 16 Oct 18:00–20:00, Main Hall"; over days, from one to
     * the other; a day's, "Mon 26 Oct, all day"; days', "Mon 26 Oct to Fri 30 Oct".
     */
    fun invite(invite: Invite, zone: ZoneId): String {
        val start = Instant.ofEpochMilli(invite.start).atZone(zone)
        val end = Instant.ofEpochMilli(invite.end).atZone(zone)
        val days = invite.dayRange(zone)
        val time = when {
            days != null && days.second == days.first.plusDays(1) -> days.first.format(DAY) + ", all day"
            days != null -> days.first.format(DAY) + " to " + days.second.minusDays(1).format(DAY)
            start.toLocalDate() == end.toLocalDate() -> start.format(DATE) + "–" + end.format(TIME)
            else -> start.format(DATE) + " to " + end.format(DATE)
        }
        return listOfNotNull(time, invite.location?.takeIf { it.isNotBlank() }).joinToString(", ")
    }

    /** "today 23:59", "tomorrow 08:30", "Fri 09:00" within a week, else "Mon 12 Oct 11:00". */
    fun at(time: Long, now: Long, zone: ZoneId): String {
        val then = Instant.ofEpochMilli(time).atZone(zone)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), then.toLocalDate())
        return when (days) {
            0L -> "today ${then.format(TIME)}"
            1L -> "tomorrow ${then.format(TIME)}"
            -1L -> "yesterday ${then.format(TIME)}"
            in 2L..6L -> then.format(WEEKDAY)
            else -> then.format(DATE)
        }
    }

    /**
     * "Due today 23:59", or "Overdue: due yesterday 21:00". Only a [hard] deadline is overdue
     * (PL-14): a date the app or Claude set that has gone by was a plan, and the work is planned again.
     */
    fun due(dueAt: Long?, hard: Boolean, now: Long, zone: ZoneId): String = when {
        dueAt == null -> "No deadline"
        dueAt < now && hard -> "Overdue: due ${at(dueAt, now, zone)}"
        dueAt < now -> "Planned again: its date was ${at(dueAt, now, zone)}"
        else -> "Due ${at(dueAt, now, zone)}"
    }

    /** Work done in its lesson and still ahead (D-196), where a deadline would be said: "In class today", "In class Thu". */
    fun inClass(dueAt: Long, now: Long, zone: ZoneId): String = "In class " + day(Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate(), now, zone)

    /** A day near [now]: "today", "tomorrow", "yesterday", "Thu" within a week either way, else "Mon 4 Jan". */
    fun day(day: LocalDate, now: Long, zone: ZoneId): String = when (ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day)) {
        0L -> "today"
        1L -> "tomorrow"
        -1L -> "yesterday"
        in -6L..6L -> day.format(WEEKDAY_ALONE)
        else -> day.format(DAY)
    }

    /** A task's start-by day (D-173) as Work shows it: "Start today", "Start by Thu", or "Start-by day was Tue" once it's gone by. */
    fun startBy(day: LocalDate, now: Long, zone: ZoneId): String {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when {
            day == today -> "Start today"
            day > today -> "Start by ${day(day, now, zone)}"
            else -> "Start-by day was ${day(day, now, zone)}"
        }
    }

    /** A minute of the day as "16:45". */
    fun clock(minute: Int): String = "%02d:%02d".format(Locale.UK, minute / 60, minute % 60)

    /** A moment's time of day, as under a chat message: "16:45". */
    fun time(time: Long, zone: ZoneId): String = Instant.ofEpochMilli(time).atZone(zone).format(TIME)

    /** "45 min", "1 h 30 min". */
    fun minutes(minutes: Int): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }

    /** A day's load: "1 h planned, 4 h 15 min free", or "7 h planned, 1 h 45 min over". */
    fun load(plannedMin: Int, capacityMin: Int): String {
        val left = capacityMin - plannedMin
        return "${minutes(plannedMin)} planned, " + if (left >= 0) "${minutes(left)} free" else "${minutes(-left)} over"
    }

    /** "just now", "5 min ago", "3 h ago", "2 days ago". */
    fun ago(time: Long, now: Long): String {
        val elapsed = Duration.ofMillis((now - time).coerceAtLeast(0))
        return when {
            elapsed.toMinutes() < 1 -> "just now"
            elapsed.toMinutes() < 60 -> "${elapsed.toMinutes()} min ago"
            elapsed.toHours() < 48 -> "${elapsed.toHours()} h ago"
            else -> "${elapsed.toDays()} days ago"
        }
    }
}
