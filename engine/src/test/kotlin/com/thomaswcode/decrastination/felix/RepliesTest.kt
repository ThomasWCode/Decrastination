package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.AssessLater
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.learn.Calibrator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Where a reply goes, by the kind of message it answers (docs/spec/felix.md §Notifications and replies). */
class RepliesTest {
    private fun his(kind: MessageKind, about: About = About(), asks: List<AssessLater> = emptyList(), answeredAt: Long? = null) =
        ChatMessage("h", Speaker.Felix, "A question", 1, about, kind = kind, byApp = true, asks = asks, answeredAt = answeredAt)

    @Test
    fun `a reminder's Done and snoozes, whatever their case, are on it with no call, and any other words a turn of the chat`() {
        val reminder = ChatMessage("m", Speaker.Felix, "reminder: call gran", 1, kind = MessageKind.Reminder, byApp = true, reminderId = "r1", suggestedReplies = FelixWords.REMINDER_REPLIES)
        assertEquals(Replies.Route.Reminder("r1", null), Replies.route(reminder, "done"))
        assertEquals(Replies.Route.Reminder("r1", 15), Replies.route(reminder, FelixWords.REMINDER_SNOOZE))
        assertEquals(Replies.Route.Reminder("r1", 60), Replies.route(reminder, " Snooze 1 h "))
        assertEquals(Replies.Route.Chat, Replies.route(reminder, "done it already, and the essay"))
        // Answered already, or with no reminder: the chat's.
        assertEquals(Replies.Route.Chat, Replies.route(reminder.copy(answeredAt = 2), "Done"))
        assertEquals(Replies.Route.Chat, Replies.route(reminder.copy(reminderId = null), "Done"))
        // A nudge, not a question: it waits for your answer as nudges do, its day out (D-99).
        assertFalse(Replies.waiting(reminder))
        assertEquals(setOf("m"), Replies.awaitingIds(listOf(reminder), now = 2, zone = LONDON))
        // Two about one task each wait for their own answer, the older still once the newer's answered.
        val other = reminder.copy(id = "m2", reminderId = "r2", at = 2, about = About(taskId = "teams:t"))
        val first = reminder.copy(about = About(taskId = "teams:t"))
        assertEquals(setOf("m", "m2"), Replies.awaitingIds(listOf(first, other), now = 3, zone = LONDON))
        assertEquals(setOf("m"), Replies.awaitingIds(listOf(first, other.copy(answeredAt = 3)), now = 4, zone = LONDON))
    }

    @Test
    fun `old check-ins and weekly notes cannot take the reply box or notify again`() {
        for (kind in listOf(MessageKind.CheckIn, MessageKind.Week)) {
            val old = his(kind).copy(suggestedReplies = listOf("4"))
            val turn = Replies.turn(listOf(old), 2, LONDON)
            assertEquals(null, turn.pending)
            assertEquals(null, turn.last)
            assertFalse(Outbox.unread(old, 0))
        }
        val thanks = his(MessageKind.CheckIn)
        assertFalse(Replies.waiting(thanks))
        assertEquals(Replies.Route.Chat, Replies.route(thanks, "and next week?"))
        // Nor one answered, nor a nudge, nor yours.
        assertFalse(Replies.waiting(his(MessageKind.CheckIn, answeredAt = 2)))
        assertFalse(Replies.waiting(his(MessageKind.Note)))
        assertFalse(Replies.waiting(ChatMessage("y", Speaker.You, "mine", 1, kind = MessageKind.CheckIn)))
        assertFalse(Replies.waiting(null))
    }

    @Test
    fun `the box answers the newest question still waiting since your last turn, and with several asked together the one before it next`() {
        fun asked(id: String, at: Long) = ChatMessage(id, Speaker.Felix, "How did it go?", at, kind = MessageKind.Completions, byApp = true, asks = listOf(AssessLater("t$id", "A task", at)))
        val turn = ChatMessage("y", Speaker.You, "what's left?", 1, answeredAt = 2)
        val answer = ChatMessage("a", Speaker.Felix, "The worksheet.", 2)
        val (one, two) = asked("1", 3) to asked("2", 4)
        assertEquals("2", Replies.pending(listOf(turn, answer, one, two), now = 7, zone = LONDON)?.id)
        // The second answered with no call (its kind its question's): the first is next.
        val done = two.copy(answeredAt = 5)
        val harder = ChatMessage("h", Speaker.You, "Harder", 5, kind = MessageKind.Completions, replyTo = "2", answeredAt = 5)
        assertEquals("1", Replies.pending(listOf(turn, answer, one, done, harder), now = 7, zone = LONDON)?.id)
        // A turn of the chat since: none, the conversation's moved on.
        val talk = ChatMessage("t", Speaker.You, "anyway, what's tomorrow?", 6)
        assertEquals(null, Replies.pending(listOf(turn, answer, one, done, harder, talk), now = 7, zone = LONDON))
    }

    /** Felix's [kind] message about [task] at [time] on 19 Oct, with replies of its own. */
    private fun nudge(id: String, time: String, task: String?, kind: MessageKind = MessageKind.Note) =
        ChatMessage(id, Speaker.Felix, "Still on?", Fixtures.at("2026-10-19T$time"), About(taskId = task), kind = kind, suggestedReplies = listOf("Yes", "Later"))

    private val evening = Fixtures.at("2026-10-19T19:00")

    @Test
    fun `his newest nudge takes the box over an older question, which waits, shown so, the box's again once the nudge is let go`() {
        val turn = ChatMessage("y", Speaker.You, "what's left?", Fixtures.at("2026-10-19T11:00"), answeredAt = 2)
        val trip = ChatMessage("e", Speaker.Felix, "Is it questions 1 to 6, or all of them?", Fixtures.at("2026-10-19T17:00"), About(taskId = "t2"), kind = MessageKind.Question, byApp = true)
        val start = nudge("s", "17:40", "t1", MessageKind.Note)
        val slipped = nudge("n", "17:55", "t1")
        val chat = listOf(turn, trip, start, slipped)
        assertEquals("n", Replies.pending(chat, now = evening, zone = LONDON)?.id)
        // Waiting, shown so: the question, and the nudge; the one before it about the same task has had its moment.
        assertEquals(setOf("e", "n"), Replies.awaitingIds(chat, now = evening, zone = LONDON))
        // The nudge marked answered: the question's the box's again.
        val marked = listOf(turn, trip, start, slipped.copy(answeredAt = evening))
        assertEquals("e", Replies.pending(marked, now = evening, zone = LONDON)?.id)
        // A turn of the chat since: the box has moved on with the conversation, and the question still waits, shown.
        val talked = marked + ChatMessage("r", Speaker.You, "the email", evening + 1)
        assertEquals(null, Replies.pending(talked, now = evening + 2, zone = LONDON))
        assertEquals(setOf("e"), Replies.awaitingIds(talked, now = evening + 2, zone = LONDON))
    }

    @Test
    fun `a nudge waits till you reply to it, a newer message of his is about its task, or its day is over`() {
        val email = nudge("a", "17:55", "t1")
        val other = nudge("b", "18:30", "t2")
        // Of two tasks, each waits: the newer about another task doesn't settle the older.
        assertEquals(setOf("a", "b"), Replies.awaitingIds(listOf(email, other), now = evening, zone = LONDON))
        // His newer one about the first task does; so does a reply of yours to it, the box's or a swipe's.
        val again = nudge("c", "18:45", "t1", MessageKind.Note)
        assertEquals(setOf("b", "c"), Replies.awaitingIds(listOf(email, other, again), now = evening, zone = LONDON))
        val reply = ChatMessage("y", Speaker.You, "the email", evening, replyTo = "b")
        assertEquals(setOf("c"), Replies.awaitingIds(listOf(email, other, again, reply), now = evening + 1, zone = LONDON))
        // Your words replying to nothing, or yours to another, answer none (the box sends its nudge's as a reply to it).
        val words = ChatMessage("w", Speaker.You, "anyway", evening, replyTo = null)
        assertEquals(setOf("a", "b"), Replies.awaitingIds(listOf(email, other, words), now = evening + 1, zone = LONDON))
        // The next day, none: their slots have gone.
        assertEquals(emptySet(), Replies.awaitingIds(listOf(email, other), now = Fixtures.at("2026-10-20T07:00"), zone = LONDON))
        // About no task: the newer of its kind settles it.
        val morning = nudge("m1", "07:00", null, MessageKind.Morning)
        assertEquals(setOf("m2"), Replies.awaitingIds(listOf(morning, morning.copy(id = "m2", at = Fixtures.at("2026-10-19T08:00"))), now = evening, zone = LONDON))
    }

    @Test
    fun `his answers in the chat, his messages with no replies, yours and one answered aren't waiting`() {
        val start = nudge("n", "18:00", "t1", MessageKind.Note)
        assertEquals(setOf("n"), Replies.awaitingIds(listOf(start), now = evening, zone = LONDON))
        assertEquals(emptySet(), Replies.awaitingIds(listOf(start.copy(answeredAt = evening)), now = evening, zone = LONDON))
        assertEquals(emptySet(), Replies.awaitingIds(listOf(start.copy(suggestedReplies = emptyList())), now = evening, zone = LONDON))
        // His answer in the chat isn't an ask of his, whatever it offers.
        assertEquals(emptySet(), Replies.awaitingIds(listOf(start.copy(kind = MessageKind.Chat)), now = evening, zone = LONDON))
        assertEquals(emptySet(), Replies.awaitingIds(listOf(start.copy(from = Speaker.You)), now = evening, zone = LONDON))
        // One of his with no words, about the same task, isn't a message about it.
        assertEquals(setOf("n"), Replies.awaitingIds(listOf(start, start.copy(id = "x", text = "")), now = evening, zone = LONDON))
        // His reply to something isn't yours.
        assertEquals(setOf("n"), Replies.awaitingIds(listOf(start, ChatMessage("h", Speaker.Felix, "", evening, replyTo = "n")), now = evening, zone = LONDON))
        val asked = ChatMessage("c", Speaker.Felix, "How did the week feel?", evening, kind = MessageKind.CheckIn, byApp = true)
        assertEquals(emptySet(), Replies.awaitingIds(listOf(asked), now = evening, zone = LONDON))
    }

    @Test
    fun `a reading's question about a task takes any words, and one about none is the chat's`() {
        assertEquals(Replies.Route.Question, Replies.route(his(MessageKind.Question, About(taskId = "t1")), "about two hours"))
        assertEquals(Replies.Route.Chat, Replies.route(his(MessageKind.Question), "about two hours"))
    }

    @Test
    fun `how work went takes its three whatever their case, anything else is the chat's`() {
        val asked = his(MessageKind.Completions, asks = listOf(AssessLater("t1", "A task", 5)))
        assertEquals(Replies.Route.Completions(Calibrator.HARDER), Replies.route(asked, "Harder"))
        // His chips' words (D-57) and the app's, whatever their case.
        assertEquals(Replies.Route.Completions(Calibrator.AS_EXPECTED), Replies.route(asked, "about right"))
        assertEquals(Replies.Route.Completions(Calibrator.AS_EXPECTED), Replies.route(asked, "As expected"))
        assertEquals(Replies.Route.Completions(Calibrator.EASIER), Replies.route(asked, " EASIER "))
        assertEquals(Replies.Route.Completions(Calibrator.AS_EXPECTED), Replies.route(asked, " as expected "))
        assertEquals(Replies.Route.Completions(Calibrator.EASIER), Replies.route(asked, "EASIER"))
        assertEquals(Replies.Route.Chat, Replies.route(asked, "fine, but long"))
        // Nothing asked about on it: the chat's.
        assertEquals(Replies.Route.Chat, Replies.route(his(MessageKind.Completions), "Harder"))
    }

    @Test
    fun `a nudge, his answer, a question settled already, yours, or none is a turn of the chat`() {
        assertEquals(Replies.Route.Chat, Replies.route(his(MessageKind.Note), "on it"))
        assertEquals(Replies.Route.Chat, Replies.route(his(MessageKind.Chat), "thanks"))
        assertEquals(Replies.Route.Chat, Replies.route(his(MessageKind.CheckIn, answeredAt = 2), "4"))
        assertEquals(Replies.Route.Chat, Replies.route(ChatMessage("y", Speaker.You, "mine", 1), "and this"))
        assertEquals(Replies.Route.Chat, Replies.route(null, "hello"))
    }
}
