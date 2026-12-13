package com.thomaswcode.decrastination.core

import java.time.Instant
import java.time.ZoneId

/**
 * When a job for your PC runs (D-190), asked for while the PC may be off: the owner's word of 13 Dec, "if before midnight, runs
 * automatically when it comes online. if within 48 hours, asks whether I still want it run. after 48 hours, drops it and alerts me."
 * Pure.
 */
object PcJobs {
    enum class Fate {
        /** Asked for today: it runs as the PC takes it. */
        Run,

        /** Asked for before today, within [KEPT_MS]: you're asked whether it still runs, and it waits for your yes. */
        Ask,

        /** Asked for longer ago than [KEPT_MS]: let go, and you're told. */
        Drop,
    }

    /** How long a job waits for the PC at most. */
    const val KEPT_MS = 48 * 3_600_000L

    /** The job asked for at [asked], at [now], days by [zone]. */
    fun fate(asked: Long, now: Long, zone: ZoneId): Fate = when {
        now - asked >= KEPT_MS -> Fate.Drop
        dayOf(asked, zone) == dayOf(now, zone) -> Fate.Run
        else -> Fate.Ask
    }

    private fun dayOf(at: Long, zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** The most of a brief a job carries, and of your words with it: a few lines are what's meant. */
    const val MAX_BRIEF = 2_000
    const val MAX_SAID = 4_000
}
