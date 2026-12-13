package com.thomaswcode.decrastination.learn

import java.time.Instant
import java.time.ZoneId

/** How far the phone's calendar is read (Q7, DX-14): its events as far as [readUntil], for Felix to be told of. */
object CalendarTime {
    const val DAY_MS = 24 * 3_600_000L
    /** How far ahead the calendar is read (DX-14), in days, each whole. */
    const val HORIZON_DAYS = 90L

    /** The end of the last day the calendar is read to (DX-14): today + [HORIZON_DAYS], to that day's midnight, where you are. */
    fun readUntil(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(HORIZON_DAYS + 1).atStartOfDay(zone).toInstant().toEpochMilli()
}
