package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.core.Settings
import java.time.Instant
import java.time.ZoneId

/** Sleep (Q6): the quiet hours, when Felix keeps quiet, Teams isn't synced by itself, and nothing is blocked. Pure. */
object QuietHours {
    /** Whether [now] is in the quiet hours where you are. */
    fun isQuiet(now: Long, zone: ZoneId, settings: Settings): Boolean = minuteOfDay(now, zone) in settings.quietHours

    /** When the quiet hours [now] is in end, where you are; null where it isn't in them. */
    fun endsAt(now: Long, zone: ZoneId, settings: Settings): Long? {
        if (!isQuiet(now, zone, settings)) return null
        val end = settings.quietHours.endMin
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // Past the end's minute today, the hours run past midnight: they end tomorrow.
        val day = if (minuteOfDay(now, zone) >= end) today.plusDays(1) else today
        return day.atStartOfDay(zone).plusMinutes(end.toLong()).toInstant().toEpochMilli()
    }

    /** [now]'s minute of the day where you are. */
    fun minuteOfDay(now: Long, zone: ZoneId): Int = Instant.ofEpochMilli(now).atZone(zone).let { it.hour * 60 + it.minute }
}
