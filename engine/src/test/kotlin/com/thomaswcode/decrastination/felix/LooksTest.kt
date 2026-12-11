package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.core.AssessLater
import com.thomaswcode.decrastination.core.FelixQuestion
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.ProposalState
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.StepOrigin
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.learn.CheckIn
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest

/**
 * His looks (LR-03) on temporary stores (docs/plan_v4/architecture.md §The rules), his message read by the real
 * caller from a stand-in for Claude's API ([FelixHarness]): written into the chat, his one notification
 * made from it, his next look set.
 */
class LooksTest {
    private val felix = FelixHarness()
    private val stores = felix.stores
    private val now = felix.clock.now()

    @AfterTest
    fun close() = felix.close()

    /** The worksheet, due tomorrow morning, with a reading's question about it waiting to be put (AI-10). */
    private suspend fun questionWaiting() {
        stores.tasks.update {
            it.copy(
                tasks = listOf(
                    TaskItem(
                        id = "teams:sheet", source = Source.Teams, sourceId = "sheet", title = "Forces worksheet", dueAt = Fixtures.at("2026-10-20T08:30"),
                        kind = Kind.Homework, sourceEffortMin = 30, firstSeenAt = now, lastSeenAt = now,
                    ),
                ),
            )
        }
        stores.chat.update { it.copy(felix = it.felix.copy(questions = listOf(FelixQuestion("teams:sheet", "Which questions are set?", now)))) }
    }

    @Test
    fun `a look with a question waiting writes in the chat, makes his notification from it and sets his next`() = runBlocking {
        questionWaiting()
        felix.answers("""{"texts":["which questions are set on the forces sheet?"],"send":1,"replies":["Yes","Not yet"],"nextCheckMin":15,"memories":[]}""")
        felix.looks.check()
        val message = stores.chat.value.messages.single()
        assertEquals(Speaker.Felix to MessageKind.Question, message.from to message.kind)
        assertEquals("teams:sheet", message.about.taskId)
        assertEquals("Forces worksheet", message.about.taskTitle)
        // A question's answer is in your words (AI-10): no replies offered.
        assertEquals("which questions are set on the forces sheet?" to emptyList<String>(), message.text to message.suggestedReplies)
        assertEquals(felix.clock.time + 15 * 60_000L, message.nextCheckAt)
        val notice = felix.ports.showing!!
        assertEquals(listOf(message.id to message.text), notice.lines.map { it.id to it.text })
        assertEquals(message.id, notice.replyTo)
        assertTrue(notice.alert)
        val state = stores.chat.value.felix
        assertTrue(state.questions.isEmpty())
        assertEquals(felix.clock.time + 15 * 60_000L, state.nextCheckAt)
        assertEquals(felix.clock.time, state.lastSentAt)
        // Looked at again before the check he set: nothing more to say.
        felix.looks.check()
        assertEquals(1, stores.chat.value.messages.size)
        assertEquals(1, felix.server.requestCount)
    }

    @Test
    fun `once the server says what he says, a look, his morning and his reminders' words are written there, none here`() = runBlocking {
        questionWaiting()
        felix.byServer = true
        felix.failFast()
        felix.answers("""{"texts":["which questions are set?"],"send":1,"replies":[],"nextCheckMin":15,"memories":[]}""")
        felix.looks.check()
        assertFalse(felix.looks.morning())
        felix.looks.remindNow()
        felix.looks.draftReminders()
        felix.settle()
        assertEquals(0, felix.server.requestCount)
        assertTrue(stores.chat.value.messages.isEmpty())
        assertTrue(felix.ports.looks.isEmpty())
        // Mirroring, the same look writes here.
        felix.byServer = false
        felix.looks.check()
        assertEquals(1, stores.chat.value.messages.size)
    }

    @Test
    fun `his notifications off silence only them, and he still writes in the chat`() = runBlocking {
        questionWaiting()
        felix.shown = false
        felix.answers("""{"texts":["which questions are set?"],"send":1,"replies":[],"nextCheckMin":15,"memories":[]}""")
        felix.looks.check()
        assertEquals("which questions are set?", stores.chat.value.messages.single().text)
        assertNull(felix.ports.showing)
    }

    @Test
    fun `his silence is kept in the chat, shown nowhere, and counted as said`() = runBlocking {
        stores.chat.update { it.copy(felix = it.felix.copy(assessLater = listOf(AssessLater("teams:sheet", "Forces worksheet", now)))) }
        felix.clock.time = Fixtures.at("2026-10-19T19:30")
        felix.answers("""{"texts":[""],"send":1,"replies":[],"nextCheckMin":15,"memories":[]}""")
        felix.looks.check()
        val silent = stores.chat.value.messages.single()
        assertEquals("" to MessageKind.Completions, silent.text to silent.kind)
        assertNull(felix.ports.showing)
        assertEquals(1, FelixRules.sent(stores.chat.value.messages, 0).size)
    }

    @Test
    fun `his note on how he felt is kept with his message, told him again that day, and your rating of one never (D-119, D-120)`() = runBlocking {
        questionWaiting()
        // His message before, with his note on it, rated by you.
        val rated = ChatMessage("n1", Speaker.Felix, "worksheet's due tomorrow", felix.clock.time - 60_000L, About(taskId = "teams:sheet"), kind = MessageKind.Question, feeling = "NOTE-MARKER", rating = Conversation.RATED_DOWN, feedback = "FEEDBACK-MARKER", ratedAt = 1)
        stores.chat.update { it.copy(messages = listOf(rated)) }
        felix.answers("""{"feeling":" curious: what's set ","texts":["which ones are set?","what's on the sheet?",""],"send":2,"replies":[],"nextCheckMin":10,"memories":[]}""")
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("worksheet's due tomorrow" in asked)
        assertTrue("(you felt: “NOTE-MARKER”)" in asked, asked)
        assertFalse("FEEDBACK-MARKER" in asked)
        assertEquals("curious: what's set", stores.chat.value.messages.last().feeling)
        // The one he chose sent, the text he wrote beside it kept with it (D-120), the empty one not.
        assertEquals("what's on the sheet?" to listOf("which ones are set?"), stores.chat.value.messages.last().let { it.text to it.unsent })
    }

    @Test
    fun `his call is told today's story and his diary of the week from the stores, the check-in in your words (D-120)`() = runBlocking {
        questionWaiting()
        val now = felix.clock.time
        val yesterday = Instant.ofEpochMilli(now).atZone(Fixtures.LONDON).toLocalDate().minusDays(1)
        val at = yesterday.atTime(17, 0).atZone(Fixtures.LONDON).toInstant().toEpochMilli()
        // Yesterday's essay finished, his let-down about the sheet kept on his message, and the week's check-in.
        stores.log.update {
            it.copy(
                completions = it.completions + CompletionRecord("teams:essay", "Essay", Source.Teams, Kind.Homework, null, 30, 0, null, 0, at),
                checkIns = it.checkIns + CheckIn("2026-10-12", now - 2 * 86_400_000L, 2, "the sheet", "", "", "low"),
            )
        }
        stores.chat.update {
            it.copy(
                messages = listOf(
                    ChatMessage("y1", Speaker.Felix, "sheet's still not started", at + 40 * 60_000L, About(taskId = "teams:sheet"), kind = MessageKind.Question, mood = "Firm"),
                    ChatMessage("t1", Speaker.Felix, "sheet's due tomorrow", now - 5 * 60_000L, About(taskId = "teams:sheet", taskTitle = "Forces worksheet"), kind = MessageKind.Question, feeling = "just a nudge"),
                ),
            )
        }
        felix.answers("""{"texts":["which questions are set?"],"send":1,"replies":[],"nextCheckMin":10,"memories":[]}""")
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        val day = yesterday.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)).lowercase(Locale.UK)
        assertTrue("- $day: finished: Essay; you were not impressed once" in asked, asked)
        assertTrue("in their words: the week felt 2 of 5; put off: “the sheet”; energy: “low”" in asked, asked)
        // Today's message in the story, with his note; yesterday's among his texts before today.
        assertTrue("you texted about Forces worksheet: “sheet's due tomorrow” (you felt: “just a nudge”)" in asked, asked)
        assertTrue("you texted: sheet's still not started" in asked, asked)
    }

}
