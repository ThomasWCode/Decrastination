package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.block.QuietHours
import com.thomaswcode.decrastination.core.AssessLater
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.FelixQuestion
import com.thomaswcode.decrastination.core.FelixRetry
import com.thomaswcode.decrastination.core.FelixState
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.felix.FelixPrompts.Reason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** When Felix writes unasked (LR-03): a reading's question, and in the evening how the day's completions went. */
class FelixRulesTest {
    private val afternoon = Fixtures.at("2026-10-20T17:00")
    private val evening = Fixtures.at("2026-10-20T19:30")
    private val question = FelixQuestion("teams:sheet", "Is it questions 1 to 6, or all of them?", afternoon - 60_000)
    private val ask = AssessLater("teams:essay", "Essay", afternoon - 3_600_000)

    private fun due(state: FelixState = FelixState(), now: Long = afternoon, sent: List<FelixRules.Sent> = emptyList(), toAsk: List<AssessLater> = emptyList(), quiet: Boolean = false, busy: Boolean = false) =
        FelixRules.due(state, sent, now, quiet, busy, toAsk, LONDON)

    @Test
    fun `a reading's question is put when he's free to, the oldest first`() {
        assertEquals(Reason.Question, due(FelixState(questions = listOf(question)))?.reason)
        assertEquals(question, due(FelixState(questions = listOf(question, question.copy(taskId = "teams:other"))))?.question)
        assertNull(due())
    }

    @Test
    fun `nothing in quiet hours, in a busy event, or before the check he set`() {
        val state = FelixState(questions = listOf(question))
        assertNull(due(state, quiet = true))
        assertNull(due(state, busy = true))
        assertNull(due(state.copy(nextCheckAt = afternoon + 60_000)))
        assertEquals(Reason.Question, due(state.copy(nextCheckAt = afternoon - 60_000))?.reason)
    }

    @Test
    fun `the completions are asked about from the evening, once an evening`() {
        assertNull(due(toAsk = listOf(ask)))
        assertEquals(listOf(ask), due(now = evening, toAsk = listOf(ask))?.asks)
        assertNull(due(now = evening, toAsk = listOf(ask), sent = listOf(FelixRules.Sent(Reason.Completions.name, evening - 60_000))))
    }

    @Test
    fun `one whose call didn't come back waits for its retry, the rest going on`() {
        val retry = FelixRetry(Reason.Question.name, null, afternoon + 60_000)
        assertNull(due(FelixState(questions = listOf(question), retry = retry)))
        assertEquals(Reason.Completions, due(FelixState(questions = listOf(question), retry = retry.copy(notBefore = evening + 60_000)), now = evening, toAsk = listOf(ask))?.reason)
        assertEquals(Reason.Question, due(FelixState(questions = listOf(question), retry = retry.copy(notBefore = afternoon - 1)))?.reason)
    }

    @Test
    fun `quiet hours end the next morning from before midnight, that morning after it, and not at all outside them`() {
        val settings = Settings()
        assertEquals(Fixtures.at("2026-10-21T07:00"), QuietHours.endsAt(Fixtures.at("2026-10-20T23:00"), LONDON, settings))
        assertEquals(Fixtures.at("2026-10-21T07:00"), QuietHours.endsAt(Fixtures.at("2026-10-21T03:00"), LONDON, settings))
        assertNull(QuietHours.endsAt(afternoon, LONDON, settings))
    }

    @Test
    fun `he looks again at his check while something waits, at the evening's minute with completions waiting, at a retry, and as what holds him back lifts`() {
        // Held by quiet hours or a busy event, his check gone by: a look as it lifts, not none.
        val lifts = afternoon + 3_600_000
        assertEquals(lifts, FelixRules.next(FelixState(nextCheckAt = afternoon - 1, questions = listOf(question)), afternoon, LONDON, heldUntil = lifts))
        assertNull(FelixRules.next(FelixState(nextCheckAt = afternoon - 1, questions = listOf(question)), afternoon, LONDON))
        assertEquals(evening + 3_600_000, FelixRules.next(FelixState(assessLater = listOf(ask)), evening, LONDON, heldUntil = evening + 3_600_000))
        // The evening's completions asked about today: nothing to say now, so the next evening's minute, not the lifting.
        val asked = listOf(FelixRules.Sent(Reason.Completions.name, evening - 60_000))
        assertEquals(Fixtures.at("2026-10-21T19:00"), FelixRules.next(FelixState(assessLater = listOf(ask)), evening, LONDON, sent = asked, heldUntil = evening + 3_600_000))
        assertNull(FelixRules.next(FelixState(nextCheckAt = afternoon + 600_000), afternoon, LONDON))
        assertEquals(afternoon + 600_000, FelixRules.next(FelixState(nextCheckAt = afternoon + 600_000, questions = listOf(question)), afternoon, LONDON))
        assertEquals(Fixtures.at("2026-10-20T19:00"), FelixRules.next(FelixState(assessLater = listOf(ask)), afternoon, LONDON))
        assertEquals(afternoon + 300_000, FelixRules.next(FelixState(retry = FelixRetry(Reason.Question.name, null, afternoon + 300_000)), afternoon, LONDON))
    }

    @Test
    fun `what he's sent is his own messages, written unasked, his silences too`() {
        val messages = listOf(
            ChatMessage("q", Speaker.Felix, "which questions?", afternoon, kind = MessageKind.Question),
            ChatMessage("c", Speaker.Felix, "", afternoon + 1, kind = MessageKind.Completions),
            ChatMessage("y", Speaker.You, "all of them", afternoon + 2),
            ChatMessage("a", Speaker.Felix, "ok", afternoon + 3),
            ChatMessage("old", Speaker.Felix, "yesterday's", afternoon - 86_400_000, kind = MessageKind.Question),
        )
        assertEquals(listOf(Reason.Question.name, Reason.Completions.name), FelixRules.sent(messages, afternoon - 60_000).map { it.reason })
    }
}
