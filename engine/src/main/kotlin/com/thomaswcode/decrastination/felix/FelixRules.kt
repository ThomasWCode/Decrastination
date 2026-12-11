package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.block.QuietHours
import com.thomaswcode.decrastination.core.AssessLater
import com.thomaswcode.decrastination.core.ChatHistory
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.FelixQuestion
import com.thomaswcode.decrastination.core.FelixState
import com.thomaswcode.decrastination.felix.FelixPrompts.Reason
import java.time.Instant
import java.time.ZoneId

/**
 * When Felix writes unasked (LR-03), beside the morning, your reminders and the week's check-in: a reading's question,
 * and in the evening how the day's completions went; never in quiet hours or a busy event, and otherwise at the pace he
 * sets himself (Q-31). Pure: his state and what's waiting in; the reason to write, if there's one, out.
 */
object FelixRules {
    /** What a message would be about: the completions it asks about, or the question it puts. */
    data class Trigger(
        val reason: Reason,
        val asks: List<AssessLater> = emptyList(),
        val question: FelixQuestion? = null,
    ) {
        val taskId: String? get() = question?.taskId
    }

    /** One of his messages as his rules count it: why he wrote it, and when. */
    data class Sent(val reason: String, val at: Long)

    /** What he's sent since [since], as his rules count it: his own messages in [messages], the silent ones (he chose not to write) too. */
    fun sent(messages: List<ChatMessage>, since: Long): List<Sent> =
        ChatHistory.his(messages).filter { it.at >= since }.map { Sent(it.kind.name, it.at) }

    /** The evening's question about the day's completions comes from this minute of the day (LR-05). */
    const val COMPLETIONS_FROM_MIN = 19 * 60

    /**
     * The reason to write now, if any: nothing in quiet hours or a busy event, nor before the check he set; else a
     * reading's question waiting (AI-10), the oldest first; else, from [COMPLETIONS_FROM_MIN], the completions waiting
     * to be asked about ([toAsk], LR-05), once an evening ([sent]: his messages today, the silent ones too).
     */
    fun due(state: FelixState, sent: List<Sent>, now: Long, quiet: Boolean, busyNow: Boolean, toAsk: List<AssessLater> = emptyList(), zone: ZoneId = ZoneId.systemDefault()): Trigger? {
        if (quiet || busyNow) return null
        if (state.nextCheckAt?.let { now < it } == true) return null
        // One whose call didn't come back waits to be tried again.
        fun waiting(reason: Reason) = state.retry?.let { it.reason == reason.name && now < it.notBefore } == true
        state.questions.firstOrNull()?.takeUnless { waiting(Reason.Question) }?.let { return Trigger(Reason.Question, question = it) }
        if (toAsk.isNotEmpty() && QuietHours.minuteOfDay(now, zone) >= COMPLETIONS_FROM_MIN && sent.none { it.reason == Reason.Completions.name } && !waiting(Reason.Completions)) {
            return Trigger(Reason.Completions, asks = toAsk)
        }
        return null
    }

    /**
     * How soon a message whose call didn't come back (held, failed) is tried again: while it's still
     * to say, no oftener, as one due goes through the model's rests.
     */
    const val RETRY_MS = 5 * 60_000L

    /** How far ahead a reminder's words are written (AC-10). */
    const val AHEAD_MS = 10 * 60_000L

    /**
     * When to look again (LR-03): the check he set, while there's a question or completions waiting; the evening's
     * question's next minute, with completions waiting; when a message whose call didn't come back is tried again; and
     * [heldUntil], when what holds him back now (quiet hours, a busy event) lifts, with something he'd say now but for it:
     * a question, or the evening's completions not yet asked about today ([sent]). Null with nothing ahead.
     */
    fun next(state: FelixState, now: Long, zone: ZoneId, toAsk: List<AssessLater> = state.assessLater, sent: List<Sent> = emptyList(), heldUntil: Long? = null): Long? {
        val waiting = state.questions.isNotEmpty() || toAsk.isNotEmpty()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val evening = listOf(today, today.plusDays(1)).map { it.atStartOfDay(zone).plusMinutes(COMPLETIONS_FROM_MIN.toLong()).toInstant().toEpochMilli() }
            .first { it > now }.takeIf { toAsk.isNotEmpty() }
        val sayable = state.questions.isNotEmpty() ||
            (toAsk.isNotEmpty() && QuietHours.minuteOfDay(now, zone) >= COMPLETIONS_FROM_MIN && sent.none { it.reason == Reason.Completions.name })
        return listOfNotNull(state.nextCheckAt?.takeIf { waiting }, evening, state.retry?.notBefore, heldUntil?.takeIf { sayable }).filter { it > now }.minOrNull()
    }
}
