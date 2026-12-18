package com.thomaswcode.decrastination.notify

/**
 * The check-in reminder and Claude's alerts share a daily ceiling of [CEILING] (LR-07, D-194).
 * The next morning's briefing posts the rest. Felix's messages are never held.
 */
object NotifyRules {
    val CEILINGED = setOf(Channels.WEEKLY, Channels.MODEL)
    const val CEILING = 4

    /** The most held at once: the oldest go past it. */
    const val MAX_HELD = 20

    /** Whether one on [channel] goes now, with [sentToday] of the ceilinged gone today. */
    fun goesNow(channel: String, sentToday: Int): Boolean =
        channel !in CEILINGED || sentToday < CEILING

    /** [counts] with one more on [date]: only today's is kept. */
    fun counted(counts: Map<String, Int>, date: String): Map<String, Int> = mapOf(date to (counts[date] ?: 0) + 1)
}
