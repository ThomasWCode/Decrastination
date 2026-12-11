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
import java.time.LocalDate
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
    fun `his note on the week is a message of its own, told what was finished against its due day and what's due next week (D-176)`() = runBlocking {
        val at = Fixtures.at("2026-10-19T15:00")
        stores.log.update { it.copy(completions = it.completions + CompletionRecord("teams:essay", "Essay", Source.Teams, Kind.Homework, null, 30, 0, Fixtures.at("2026-10-19T09:00"), 0, at)) }
        stores.tasks.update {
            it.copy(tasks = listOf(TaskItem(id = "teams:quiz", source = Source.Teams, sourceId = "quiz", title = "Quiz", dueAt = Fixtures.at("2026-10-27T08:30"), kind = Kind.Homework, sourceEffortMin = 60, firstSeenAt = now, lastSeenAt = now)))
        }
        felix.answers("""{"texts":["essay in late but in","quiz tuesday, start it monday"],"send":2,"replies":[],"nextCheckMin":null,"memories":[]}""")
        felix.looks.week(LocalDate.parse("2026-10-19"))
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Reason: Week" in asked, asked)
        assertTrue("Finished this week: Essay, due Mon 19 Oct, 09:00, done Mon 19 Oct: late" in asked, asked)
        assertTrue("Due next week: Quiz, due Tue 27 Oct, 08:30, start by Mon 26 Oct" in asked, asked)
        val message = stores.chat.value.messages.single()
        assertEquals(MessageKind.Week to "quiz tuesday, start it monday", message.kind to message.text)
        assertFalse(message.byApp)
    }

    @Test
    fun `the morning is written for work past its start-by day untouched, with nothing due soon (D-173)`() = runBlocking {
        // Due next Monday, ten hours of it: its start-by day was Friday, and nothing's done.
        stores.tasks.update {
            it.copy(tasks = listOf(TaskItem(id = "teams:project", source = Source.Teams, sourceId = "project", title = "Project", dueAt = Fixtures.at("2026-10-26T09:00"), kind = Kind.Homework, sourceEffortMin = 600, firstSeenAt = now, lastSeenAt = now)))
        }
        felix.answers("""{"texts":["morning","the project wants starting"],"send":2,"replies":[],"nextCheckMin":null,"memories":[]}""")
        assertTrue(felix.looks.morning())
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Past the day to start by, nothing done yet: Project, due Mon 26 Oct, 09:00, start by Fri 16 Oct" in asked, asked)
        assertEquals(MessageKind.Morning, stores.chat.value.messages.single().kind)
    }

    @Test
    fun `with Claude off, his note on the week is in the app's words, and none on the phone while the server writes it`() = runBlocking {
        felix.byServer = true
        felix.failFast()
        felix.looks.week(LocalDate.parse("2026-10-19"))
        assertTrue(stores.chat.value.messages.isEmpty())
        felix.byServer = false
        stores.settings.update { it.copy(aiEnabled = false) }
        felix.looks.week(LocalDate.parse("2026-10-19"))
        val message = stores.chat.value.messages.single()
        assertEquals(MessageKind.Week to true, message.kind to message.byApp)
        assertEquals("the week: 0 finished\nnothing due next week", message.text)
        assertEquals(0, felix.server.requestCount)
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
    fun `your rating of his message is never told him, and the texts he wrote beside the one sent are kept (D-120)`() = runBlocking {
        questionWaiting()
        // His message before, rated by you.
        val rated = ChatMessage("n1", Speaker.Felix, "worksheet's due tomorrow", felix.clock.time - 60_000L, About(taskId = "teams:sheet"), kind = MessageKind.Question, rating = Conversation.RATED_DOWN, feedback = "FEEDBACK-MARKER", ratedAt = 1)
        stores.chat.update { it.copy(messages = listOf(rated)) }
        felix.answers("""{"texts":["which ones are set?","what's on the sheet?",""],"send":2,"replies":[],"nextCheckMin":10,"memories":[]}""")
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("worksheet's due tomorrow" in asked)
        assertFalse("FEEDBACK-MARKER" in asked)
        // The one he chose sent, the text he wrote beside it kept with it (D-120), the empty one not.
        assertEquals("what's on the sheet?" to listOf("which ones are set?"), stores.chat.value.messages.last().let { it.text to it.unsent })
    }

    @Test
    fun `his call is told today's story and his diary of the week from the stores, the check-in in your words (D-120)`() = runBlocking {
        questionWaiting()
        val now = felix.clock.time
        val yesterday = Instant.ofEpochMilli(now).atZone(Fixtures.LONDON).toLocalDate().minusDays(1)
        val at = yesterday.atTime(17, 0).atZone(Fixtures.LONDON).toInstant().toEpochMilli()
        // Yesterday's essay finished, his message about the sheet, and the week's check-in.
        stores.log.update {
            it.copy(
                completions = it.completions + CompletionRecord("teams:essay", "Essay", Source.Teams, Kind.Homework, null, 30, 0, null, 0, at),
                checkIns = it.checkIns + CheckIn("2026-10-12", now - 2 * 86_400_000L, 2, "the sheet", "", "", "low"),
            )
        }
        stores.chat.update {
            it.copy(
                messages = listOf(
                    ChatMessage("y1", Speaker.Felix, "sheet's still not started", at + 40 * 60_000L, About(taskId = "teams:sheet"), kind = MessageKind.Question),
                    ChatMessage("t1", Speaker.Felix, "sheet's due tomorrow", now - 5 * 60_000L, About(taskId = "teams:sheet", taskTitle = "Forces worksheet"), kind = MessageKind.Question),
                ),
            )
        }
        felix.answers("""{"texts":["which questions are set?"],"send":1,"replies":[],"nextCheckMin":10,"memories":[]}""")
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        val day = yesterday.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)).lowercase(Locale.UK)
        assertTrue("- $day: finished: Essay" in asked, asked)
        assertTrue("in their words: the week felt 2 of 5; put off: “the sheet”; energy: “low”" in asked, asked)
        // Today's message in the story; yesterday's among his texts before today.
        assertTrue("you texted about Forces worksheet: “sheet's due tomorrow”" in asked, asked)
        assertTrue("you texted: sheet's still not started" in asked, asked)
    }

}
