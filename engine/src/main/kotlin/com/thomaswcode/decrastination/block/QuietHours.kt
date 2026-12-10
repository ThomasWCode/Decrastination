package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.core.Settings
import java.time.Instant
import java.time.ZoneId

/** Sleep (Q6): the quiet hours, when Felix keeps quiet, Teams isn't synced by itself, and nothing is blocked. Pure. */
object QuietHours {
    /** Whether [now] is in the quiet hours where you are. */
    fun isQuiet(now: Long, zone: ZoneId, settings: Settings): Boolean = minuteOfDay(now, zone) in settings.quietHours

    /** [now]'s minute of the day where you are. */
    fun minuteOfDay(now: Long, zone: ZoneId): Int = Instant.ofEpochMilli(now).atZone(zone).let { it.hour * 60 + it.minute }
}
