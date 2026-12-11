package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.CheckInDraft
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.learn.CheckIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The Sunday check-in as Felix asks it (LR-02): the form's five questions, one a message, each reply
 * its answer; the first's replies 1 to 5, the second's what the week shows was put off. Pure.
 */
object CheckInFlow {
    /** The most of the week's put-off work offered as replies to the second question. */
    private const val MAX_CHIPS = 3

    /** [draft]'s question to ask now. */
    fun question(draft: CheckInDraft): String = FelixWords.CHECK_IN[draft.step]

    /**
     * The replies offered to [draft]'s question: 1 to 5 for the first; for the second, what the week
     * shows was put off ([avoided]); none for the rest, said in words.
     */
    fun replies(draft: CheckInDraft, log: ActivityLog, zone: ZoneId): List<String> = when (draft.step) {
        0 -> (1..5).map(Int::toString)
        1 -> avoided(log, LocalDate.parse(draft.week), zone)
        else -> emptyList()
    }

    /** What the week from [monday] shows was put off: its work finished after its real deadline, a few. */
    fun avoided(log: ActivityLog, monday: LocalDate, zone: ZoneId): List<String> {
        fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val late = log.completions.filter { c -> day(c.doneAt).let { it >= monday && it < monday.plusDays(7) } && c.hardDeadline && c.dueAt?.let { c.doneAt > it } == true }
        return late.map { "${it.title.take(40)}, late" }.distinct().take(MAX_CHIPS)
    }

    /**
     * [draft] with [text] as its question's answer, the next one to ask: null where it can't be (the
     * first wants a number from 1 to 5, and nothing else).
     */
    fun answered(draft: CheckInDraft, text: String): CheckInDraft? {
        val words = text.trim()
        return when (draft.step) {
            // "4", "4/5", "4 out of 5": the number's what's kept.
            0 -> FEEL.matchEntire(words.lowercase())?.groupValues?.get(1)?.toInt()?.let { draft.copy(step = 1, feel = it) }
            1 -> draft.copy(step = 2, avoided = words)
            2 -> draft.copy(step = 3, inTheWay = words)
            3 -> draft.copy(step = 4, change = words)
            4 -> draft.copy(step = 5, energy = words)
            else -> null
        }
    }

    /** The first question's answer: a number from 1 to 5, alone or out of 5 ("4", "4/5", "4 out of 5"). */
    private val FEEL = Regex("""([1-5])\s*(?:/\s*5|out of 5)?""")

    /** Whether all five have their answers. */
    fun done(draft: CheckInDraft): Boolean = draft.step >= FelixWords.CHECK_IN.size

    /** [draft], all answered, as the week's check-in made at [at]. */
    fun checkIn(draft: CheckInDraft, at: Long): CheckIn = CheckIn(draft.week, at, draft.feel, draft.avoided, draft.inTheWay, draft.change, draft.energy)
}
