package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.WeeklyReview
import com.thomaswcode.decrastination.learn.CheckIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The check-in's form and the weeks' records (LR-01, LR-02), the same on the phone and on the website: their words and what can be undone. A screen draws them. */
object ReviewPage {
    const val CHECK_IN_DONE = "This week's check-in is done."
    const val FEEL = "How did the week feel?"
    const val FEEL_NOTE = "1 is badly, 5 is well."
    const val AVOIDED = "What did you avoid, and why?"
    const val IN_THE_WAY = "What got in the way?"
    const val CHANGE = "What would you change about how the week went?"
    const val ENERGY = "When in the day did you have most energy?"
    const val SAVE = "Save"
    const val NONE_YET = "No week's record yet: the first comes on Sunday evening, after the week's check-in."

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /** A week's record as a card. */
    data class Card(
        val review: WeeklyReview,
        val week: String,
        val lines: List<String>,
        val tidy: String?,
        val tidyUndoable: Boolean,
        val checkIn: String?,
    )

    /** The weeks' records in [log], newest first, as they stand by [memory]. */
    fun cards(log: ActivityLog, memory: MemoryState, zone: ZoneId): List<Card> =
        log.reviews.sortedByDescending { it.at }.map { review ->
            val monday = review.week?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: Instant.ofEpochMilli(review.at).atZone(zone).toLocalDate()
            Card(
                review,
                "Week of ${monday.format(DAY)}",
                review.lines,
                review.memoryTidy?.let { "What's remembered tidied: ${it.before.size} facts into ${it.after.size}" },
                review.memoryTidy?.let { memory.facts == it.after } == true,
                log.checkIns.filter { it.weekOf == review.week }.maxByOrNull { it.at }?.let(::checkInLine),
            )
        }

    /** A week's [checkIn] in a sentence. */
    fun checkInLine(checkIn: CheckIn): String {
        fun said(text: String) = text.ifBlank { "-" }
        return "The week felt ${checkIn.feel}/5. Avoided: ${said(checkIn.avoided)}. In the way: ${said(checkIn.inTheWay)}. Would change: ${said(checkIn.change)}. Most energy: ${said(checkIn.energy)}."
    }
}
