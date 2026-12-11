package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.ChatHistory
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.learn.CheckIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What Felix is told of the day and the week as a person would know it (D-120): today's story, in order, with what
 * was said and his notes on how he felt; and his diary, a line a day for the last week of what was finished, the week
 * before in a line, and the week's check-in in their words. From the stores the app keeps, with no call. Pure.
 */
object Story {
    /** Today's story, the newest so many lines of it. */
    const val LINES = 24

    /** A message's words in the story, at most: its point, not all of it. */
    const val TEXT = 300

    /** The days the diary has a line each for, before today. */
    const val DAYS = 7

    /** A check-in from before the start of the day this many days back isn't this week's: Sunday's is told him till the next Sunday's, a day's slack beside it. */
    private const val CHECK_IN_DAYS = 8L

    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /**
     * Today's story from [since] (the day's start): each task finished, when, from [finished], and each message with words
     * in [messages], his as he texted it, theirs as a reply, an answer or something said in the chat; [chat] leaves
     * the chat's own exchanges out, which its turns carry. Oldest first, the newest [LINES] of it.
     */
    fun today(finished: List<CompletionRecord>, messages: List<ChatMessage>, since: Long, zone: ZoneId, chat: Boolean = false): List<String> {
        fun clock(at: Long) = Instant.ofEpochMilli(at).atZone(zone).format(CLOCK)
        val done = finished.filter { it.doneAt >= since }.map { it.doneAt to "${clock(it.doneAt)} ${it.title}: finished" }
        val said = messages.filter { it.at >= since && it.says && !(chat && it.kind == MessageKind.Chat) }
        val words = said.map { m ->
            // A photo of theirs said as such, with his line of it (6.8.0).
            val text = "“" + cut(m.said) + "”"
            m.at to "${clock(m.at)}, " + when {
                m.from == Speaker.Felix && m.byApp -> "the app texted them for you: $text"
                m.from == Speaker.Felix && m.kind == MessageKind.Chat -> "you answered in the chat: $text"
                m.from == Speaker.Felix -> "you texted" + (m.about.taskTitle?.let { " about $it" } ?: "") + ": $text"
                m.replyTo != null || said.any { his -> his.from == Speaker.Felix && ChatHistory.replyOf(his, said)?.id == m.id } -> "they replied: $text"
                m.kind == MessageKind.Chat -> "they said in the chat: $text"
                else -> "they answered: $text"
            }
        }
        return (done + words).sortedBy { it.first }.map { it.second }.takeLast(LINES)
    }

    /**
     * His diary as of [today]: a line for each of the [DAYS] days before it with work finished in [finished], what was
     * finished; the week before in a line; and the newest of [checkIns] from the week, in their words. Facts, for him to
     * say his way or not at all.
     */
    fun diary(finished: List<CompletionRecord>, checkIns: List<CheckIn>, today: LocalDate, zone: ZoneId): List<String> {
        fun dayOf(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val lines = mutableListOf<String>()
        for (back in DAYS downTo 1) {
            val day = today.minusDays(back.toLong())
            finished.filter { dayOf(it.doneAt) == day }.map { it.title }.distinct().takeIf { it.isNotEmpty() }
                ?.let { lines += "${day.format(DAY).lowercase(Locale.UK)}: finished: " + it.joinToString(", ") }
        }
        val before = finished.count { dayOf(it.doneAt) >= today.minusDays(2L * DAYS) && dayOf(it.doneAt) < today.minusDays(DAYS.toLong()) }
        if (before > 0) lines += "the week before: $before finished"
        val from = today.minusDays(CHECK_IN_DAYS).atStartOfDay(zone).toInstant().toEpochMilli()
        checkIns.filter { it.at >= from }.maxByOrNull { it.at }?.let { c ->
            val said = listOfNotNull(
                "the week felt ${c.feel} of 5".takeIf { c.feel in 1..5 },
                c.avoided.trim().takeIf { it.isNotEmpty() }?.let { "put off: “${cut(it)}”" },
                c.inTheWay.trim().takeIf { it.isNotEmpty() }?.let { "in the way: “${cut(it)}”" },
                c.change.trim().takeIf { it.isNotEmpty() }?.let { "to change: “${cut(it)}”" },
                c.energy.trim().takeIf { it.isNotEmpty() }?.let { "energy: “${cut(it)}”" },
            )
            if (said.isNotEmpty()) lines += "their check-in, ${Instant.ofEpochMilli(c.at).atZone(zone).format(DAY).lowercase(Locale.UK)}, in their words: " + said.joinToString("; ")
        }
        return lines
    }

    /** [text] on one line, at most [TEXT] characters, cut at a word with an ellipsis. */
    private fun cut(text: String): String {
        val line = text.trim().replace(Regex("""\s*\n\s*"""), " / ")
        if (line.length <= TEXT) return line
        val room = line.take(TEXT - 1)
        return room.substringBeforeLast(' ', room).trimEnd(' ', ',', ';', ':') + "…"
    }
}
