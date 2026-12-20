package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.DayKind
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.SchoolDays
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.data.DailyRetry
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The app's own times of day: the morning briefing (07:00 on a school day, 08:30 on any
 * other, D-74), and silent Sunday maintenance.
 */
object Daily {
    /** [now]'s minute of the day where you are. */
    fun minuteOfDay(now: Long, zone: ZoneId): Int = Instant.ofEpochMilli(now).atZone(zone).let { it.hour * 60 + it.minute }

    const val ACTION_BRIEFING = "com.thomaswcode.decrastination.action.BRIEFING"
    const val ACTION_MAINTENANCE = "com.thomaswcode.decrastination.action.MAINTENANCE"
    const val MAINTENANCE_MIN = 21 * 60

    /**
     * The next morning briefing after [now]: at the school days' time on a school day by [school]'s
     * calendar, and at the weekends' on any other, a weekday off
     * included (D-74).
     */
    fun nextBriefing(now: Long, zone: ZoneId, settings: Settings, school: SchoolCalendar): Long {
        var day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        while (true) {
            val minute = if (SchoolDays.kindOf(day, school) == DayKind.Weekday) settings.briefingWeekdayMin else settings.briefingWeekendMin
            val at = day.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()
            if (at > now) return at
            day = day.plusDays(1)
        }
    }

    /** The next Sunday at [minuteOfDay], strictly after [now]. */
    fun nextSunday(now: Long, zone: ZoneId, minuteOfDay: Int): Long {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val sunday = today.with(DayOfWeek.SUNDAY).atStartOfDay().plusMinutes(minuteOfDay.toLong()).atZone(zone)
        return (if (sunday.toInstant().toEpochMilli() > now) sunday else sunday.plusWeeks(1)).toInstant().toEpochMilli()
    }

    /** A late job still updates the week that ended on Sunday. */
    fun maintenanceWeek(now: Long, zone: ZoneId): LocalDate {
        val next = Instant.ofEpochMilli(nextSunday(now, zone, MAINTENANCE_MIN)).atZone(zone)
        return next.toLocalDate().minusWeeks(1).with(DayOfWeek.MONDAY)
    }

    /** Tries after a failed run, [RETRY_MS] apart, before it's left to its next occurrence. */
    const val RETRIES = 3
    private const val RETRY_MS = 10 * 60_000L

    /** [retries] once [action]'s run failed at [now]: tried again in [RETRY_MS], up to [RETRIES] times. */
    fun failed(retries: Map<String, DailyRetry>, action: String, now: Long): Map<String, DailyRetry> {
        val tries = (retries[action]?.tries ?: 0) + 1
        return if (tries > RETRIES) retries - action else retries + (action to DailyRetry(now + RETRY_MS, tries))
    }

    /** Only a briefing already sent counts at the switch. Weekly maintenance checks the totals in the log. */
    fun ranBeforeSwitch(morningAt: Long?): Map<String, Long> = morningAt?.let { mapOf("morning" to it) }.orEmpty()

    /**
     * Where to look for an alarm's next time from: a little before [now], so an alarm Android is
     * still to deliver (inexact ones get ten minutes) keeps its time; after it last ran ([ranAt]);
     * and, if that was today, after today: one that ran today stands for today, even with its
     * time moved later since.
     */
    fun from(ranAt: Long?, now: Long, zone: ZoneId): Long {
        if (ranAt == null) return now - LATE_MS
        val endOfItsDay = Instant.ofEpochMilli(ranAt).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return maxOf(now - LATE_MS, ranAt, if (endOfItsDay >= now) endOfItsDay else Long.MIN_VALUE)
    }

    /** How late an inexact alarm can come: its window, and a little more. */
    private const val LATE_MS = 15 * 60_000L
}
