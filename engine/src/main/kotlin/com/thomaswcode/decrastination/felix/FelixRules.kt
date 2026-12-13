package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.block.QuietHours
import com.thomaswcode.decrastination.core.AssessLater
import com.thomaswcode.decrastination.core.ChatHistory
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.FelixEvent
import com.thomaswcode.decrastination.core.FelixQuestion
import com.thomaswcode.decrastination.core.FelixState
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.felix.FelixPrompts.Reason
import java.time.Instant
import java.time.ZoneId

/**
 * When Felix writes unasked (LR-03), beside the morning, your reminders and the week's check-in: work whose day to start it has
 * come, a reading's question, a deadline its source moved, something new that needs you (D-184), and in the evening how the day's
 * completions went; never in quiet hours or a busy event, and otherwise at the pace he
 * sets himself (Q-31). Pure: his state and what's waiting in; the reason to write, if there's one, out.
 */
object FelixRules {
    /** What a message would be about: the completions it asks about, the question it puts, the work to start ([starts]), or what's come ([events]). */
    data class Trigger(
        val reason: Reason,
        val asks: List<AssessLater> = emptyList(),
        val question: FelixQuestion? = null,
        val starts: List<TaskItem> = emptyList(),
        val events: List<FelixEvent> = emptyList(),
    ) {
        /** The one task it's about, where there's one. */
        val taskId: String? get() = question?.taskId ?: starts.singleOrNull()?.id ?: events.singleOrNull()?.takeIf { it.kind == FelixEvent.Kind.Moved }?.ref
    }

    /**
     * What's come that he may speak up about (D-184), as it stands now: the work whose day to start it is today, nothing of it done
     * ([starts]), said from [startFrom], a minute of the day; and what's still so of what's come ([events]). None of the three while a
     * timer's [working]: you're at it already.
     */
    data class Come(val starts: List<TaskItem> = emptyList(), val startFrom: Int = START_OTHER_MIN, val events: List<FelixEvent> = emptyList(), val working: Boolean = false)

    /** When the day's work to start is said (Q209): 18:15 on a school day, 11:00 on any other. */
    const val START_SCHOOL_MIN = 18 * 60 + 15
    const val START_OTHER_MIN = 11 * 60

    /** One of his messages as his rules count it: why he wrote it, and when. */
    data class Sent(val reason: String, val at: Long)

    /** What he's sent since [since], as his rules count it: his own messages in [messages], the silent ones (he chose not to write) too. */
    fun sent(messages: List<ChatMessage>, since: Long): List<Sent> =
        ChatHistory.his(messages).filter { it.at >= since }.map { Sent(it.kind.name, it.at) }

    /** The evening's question about the day's completions comes from this minute of the day (LR-05). */
    const val COMPLETIONS_FROM_MIN = 19 * 60

    /**
     * The reason to write now, if any: nothing in quiet hours or a busy event. The work whose day to start it is today first, all of
     * it in one message, once a day, from the time you gave it, whatever check he set. Then nothing before that check; else a
     * reading's question waiting (AI-10), the oldest first; else the deadlines moved, then what's new that needs you, each kind all in
     * one message ([come], D-184); else, from [COMPLETIONS_FROM_MIN], the completions waiting
     * to be asked about ([toAsk], LR-05), once an evening ([sent]: his messages today, the silent ones too).
     */
    fun due(state: FelixState, sent: List<Sent>, now: Long, quiet: Boolean, busyNow: Boolean, toAsk: List<AssessLater> = emptyList(), zone: ZoneId = ZoneId.systemDefault(), come: Come = Come()): Trigger? {
        if (quiet || busyNow) return null
        // One whose call didn't come back waits to be tried again.
        fun waiting(reason: Reason) = state.retry?.let { it.reason == reason.name && now < it.notBefore } == true
        if (come.starts.isNotEmpty() && !come.working && QuietHours.minuteOfDay(now, zone) >= come.startFrom && sent.none { it.reason == Reason.Start.name } && !waiting(Reason.Start)) {
            return Trigger(Reason.Start, starts = come.starts)
        }
        if (state.nextCheckAt?.let { now < it } == true) return null
        state.questions.firstOrNull()?.takeUnless { waiting(Reason.Question) }?.let { return Trigger(Reason.Question, question = it) }
        if (!come.working) for ((kind, reason) in listOf(FelixEvent.Kind.Moved to Reason.Moved, FelixEvent.Kind.Needs to Reason.Needs)) {
            come.events.filter { it.kind == kind }.takeIf { it.isNotEmpty() && !waiting(reason) }?.let { return Trigger(reason, events = it) }
        }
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
     * When to look again (LR-03): the check he set, while there's a question, something that's come or completions waiting; the evening's
     * question's next minute, with completions waiting; when today's work to start is said, with any ([come]); when a message whose call didn't come back is tried again; and
     * [heldUntil], when what holds him back now (quiet hours, a busy event) lifts, with something he'd say now but for it:
     * a question, something that's come, or the evening's completions not yet asked about today ([sent]). Null with nothing ahead.
     */
    fun next(state: FelixState, now: Long, zone: ZoneId, toAsk: List<AssessLater> = state.assessLater, sent: List<Sent> = emptyList(), heldUntil: Long? = null, come: Come = Come()): Long? {
        val starting = come.starts.isNotEmpty() && sent.none { it.reason == Reason.Start.name }
        val waiting = state.questions.isNotEmpty() || toAsk.isNotEmpty() || come.events.isNotEmpty()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val evening = listOf(today, today.plusDays(1)).map { it.atStartOfDay(zone).plusMinutes(COMPLETIONS_FROM_MIN.toLong()).toInstant().toEpochMilli() }
            .first { it > now }.takeIf { toAsk.isNotEmpty() }
        val start = today.atStartOfDay(zone).plusMinutes(come.startFrom.toLong()).toInstant().toEpochMilli().takeIf { starting }
        val sayable = state.questions.isNotEmpty() || come.events.isNotEmpty() || starting ||
            (toAsk.isNotEmpty() && QuietHours.minuteOfDay(now, zone) >= COMPLETIONS_FROM_MIN && sent.none { it.reason == Reason.Completions.name })
        return listOfNotNull(state.nextCheckAt?.takeIf { waiting }, evening, start, state.retry?.notBefore, heldUntil?.takeIf { sayable }).filter { it > now }.minOrNull()
    }
}
