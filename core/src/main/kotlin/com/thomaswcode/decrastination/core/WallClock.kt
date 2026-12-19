package com.thomaswcode.decrastination.core

import java.time.ZoneId
import java.time.ZonedDateTime

/** The time and time zone used by the app and its tests. */
interface WallClock {
    fun now(): Long

    /** Deadlines on approvals run until the answer is accepted, even while replaying an offline action. */
    fun liveNow(): Long = now()

    /** Read each time: the zone can change while the app runs. */
    fun zone(): ZoneId
}

object SystemWallClock : WallClock {
    override fun now(): Long = System.currentTimeMillis()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

/** A clock that says what it's told, for the tests. */
class FixedClock(var time: Long, private val zone: ZoneId = ZoneId.of("Europe/London")) : WallClock {
    override fun now(): Long = time
    override fun zone(): ZoneId = zone

    companion object {
        fun at(iso: String, zone: ZoneId = ZoneId.of("Europe/London")): FixedClock =
            FixedClock(ZonedDateTime.parse(iso).toInstant().toEpochMilli(), zone)
    }
}
