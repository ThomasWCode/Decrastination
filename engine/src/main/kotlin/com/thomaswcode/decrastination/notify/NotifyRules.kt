package com.thomaswcode.decrastination.notify

/**
 * A ceiling on the routine notifications (LR-07): a calendar move put back, the check-in's reminder and
 * Claude's go at most [CEILING] a day, at any hour (D-194); those held back go at the next morning's
 * briefing. Felix and protection aren't held. Pure.
 */
object NotifyRules {
    val CEILINGED = setOf(Channels.CALENDAR, Channels.WEEKLY, Channels.MODEL)
    const val CEILING = 4

    /** The most held at once: the oldest go past it. */
    const val MAX_HELD = 20

    /** Whether one on [channel] goes now, with [sentToday] of the ceilinged gone today. */
    fun goesNow(channel: String, sentToday: Int): Boolean =
        channel !in CEILINGED || sentToday < CEILING

    /** [counts] with one more on [date]: only today's is kept. */
    fun counted(counts: Map<String, Int>, date: String): Map<String, Int> = mapOf(date to (counts[date] ?: 0) + 1)
}
