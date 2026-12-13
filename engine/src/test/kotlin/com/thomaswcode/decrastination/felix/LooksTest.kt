package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.AssessLater
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.FelixQuestion
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.ProposalState
import com.thomaswcode.decrastination.core.SessionOffer
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.StepOrigin
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.TaskTimer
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

    private fun says(text: String) = """{"texts":["$text"],"send":1,"replies":["ok"],"nextCheckMin":20,"memories":[]}"""

    /** An hour's work due [due], so to be started the day before it. */
    private fun work(id: String, due: String) =
        TaskItem(id = "teams:$id", source = Source.Teams, sourceId = id, title = "Work $id", dueAt = Fixtures.at(due), kind = Kind.Homework, sourceEffortMin = 60, firstSeenAt = now, lastSeenAt = now, subSteps = listOf(SubStep("Read", 60, id = "r$id")))

    @Test
    fun `on the day to start something he says so at quarter past six on a school day, all of it at once, once, with a session's card for each (D-184)`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(work("a", "2026-10-20T23:59"), work("b", "2026-10-20T12:00"), work("c", "2026-10-22T23:59"), work("d", "2026-10-20T23:59").copy(workedMin = 5))) }
        felix.failFast()
        // His own check an hour off doesn't hold it: its time's the one you gave.
        stores.chat.update { it.copy(felix = it.felix.copy(nextCheckAt = Fixtures.at("2026-10-19T23:00"))) }
        felix.clock.time = Fixtures.at("2026-10-19T18:14")
        felix.looks.check()
        assertEquals(0, felix.server.requestCount)
        felix.clock.time = Fixtures.at("2026-10-19T18:15")
        felix.answers(says("a and b want starting today"))
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Reason: Start" in asked && "Today's the day to start, nothing done yet: Work b, due Tue 20 Oct, 12:00, about 1 h of it, first step: Read; Work a, due Tue 20 Oct, 23:59" in asked, asked)
        assertFalse("Work c" in asked.substringAfter("Today's the day to start").substringBefore("Their"))
        val message = stores.chat.value.messages.single()
        assertEquals(MessageKind.Start, message.kind)
        assertEquals(listOf("teams:b" to SessionOffer("rb", "Read"), "teams:a" to SessionOffer("ra", "Read")), message.proposals.map { it.open to it.session })
        felix.clock.time = Fixtures.at("2026-10-19T20:00")
        felix.looks.check()
        assertEquals(1, stores.chat.value.messages.size, "once a day")
        assertEquals(1, felix.server.requestCount, "not asked again")
    }

    @Test
    fun `on a day off he says what to start from eleven, and not while a timer's running with time left`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(work("a", "2026-10-20T23:59"))) }
        felix.schoolDay = false
        felix.failFast()
        felix.clock.time = Fixtures.at("2026-10-19T10:59")
        felix.looks.check()
        felix.clock.time = Fixtures.at("2026-10-19T11:00")
        stores.session.update { it.copy(timer = TaskTimer("teams:z", null, null, "Other", startedAt = felix.clock.time, minutes = 30)) }
        felix.looks.check()
        assertEquals(0, felix.server.requestCount)
        felix.clock.time += 30 * 60_000L
        felix.answers(says("start a today"))
        felix.looks.check()
        assertEquals("teams:a", stores.chat.value.messages.single().about.taskId)
    }

    private fun need(id: String, who: String = "Miss Hart", by: String = "") = Need("gmail:$id", Place.Gmail, who, "Trip", "Send the form back", by, receivedAt = now, version = "1", madeAt = now)

    @Test
    fun `something new that needs you is put to him once, all of it together, not one he's to leave nor one dealt with since (D-184)`() = runBlocking {
        val needs = listOf(need("1"), need("2", who = "The library"), need("3"), need("4"))
        stores.needs.update { it.copy(needs = needs) }
        stores.settings.update { it.copy(felixLeaves = listOf("library")) }
        felix.looks.needsOpened(needs)
        assertEquals(listOf("gmail:1", "gmail:3", "gmail:4"), stores.chat.value.felix.events.map { it.ref })
        stores.needs.update { s -> s.copy(needs = s.needs.map { if (it.key == "gmail:3") it.copy(closed = Need.Closed.Replied, closedAt = now) else it }) }
        felix.answers("""{"texts":["","",""],"send":1,"replies":[],"nextCheckMin":5,"memories":[]}""")
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Reason: Needs" in asked)
        assertEquals(2, asked.split("an email (Gmail) from Miss Hart, “Trip”: Send the form back").size - 1, asked)
        // His choice not to write is his say on them: they aren't put to him again, that day or while nothing's new.
        val state = stores.chat.value.felix
        assertTrue(state.events.isEmpty())
        assertEquals(setOf("Needs:gmail:1", "Needs:gmail:4"), state.told.keys)
        assertEquals("", stores.chat.value.messages.single().text)
        felix.failFast()
        felix.looks.needsOpened(listOf(need("1")))
        felix.clock.time += 2 * 3_600_000L
        felix.looks.check()
        assertEquals(1, felix.server.requestCount, "not twice in a day")
        assertEquals(1, stores.chat.value.felix.events.size, "kept till a day's gone by")
        felix.clock.time += 23 * 3_600_000L
        felix.answers(says("miss hart's still after that form"))
        felix.looks.check()
        assertEquals("miss hart's still after that form" to MessageKind.Needs, stores.chat.value.messages.last().let { it.text to it.kind })
    }

    @Test
    fun `a deadline its source moved is put to him, but Power Planner's, one he's watching, and one moved back`() = runBlocking {
        val was = Fixtures.at("2026-10-28T09:00")
        val planner = work("p", "2026-10-29T09:00").copy(id = "powerplanner:p", source = Source.PowerPlanner)
        stores.tasks.update { it.copy(tasks = listOf(work("a", "2026-10-29T09:00"), work("w", "2026-10-29T09:00"), planner)) }
        felix.looks.deadlinesMoved(stores.tasks.value.tasks.map { it to was }, watched = { it == "teams:w" })
        assertEquals(listOf<Pair<String, Long?>>("teams:a" to was), stores.chat.value.felix.events.map { it.ref to it.was })
        felix.answers(says("a's thursday now"))
        felix.looks.check()
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Reason: Moved" in asked && "Work a, due Thu 29 Oct, 09:00 now, was Wed 28 Oct, 09:00" in asked, asked)
        assertEquals(MessageKind.Moved to "teams:a", stores.chat.value.messages.single().let { it.kind to it.about.taskId })
        // Moved and put back before he's said it: nothing to say, and it's let go.
        felix.failFast()
        felix.looks.deadlinesMoved(listOf(work("b", "2026-10-29T09:00") to was), watched = { false })
        stores.tasks.update { it.copy(tasks = it.tasks + work("b", "2026-10-28T09:00")) }
        felix.clock.time += 3_600_000L
        felix.looks.check()
        assertTrue(stores.chat.value.felix.events.isEmpty())
        assertEquals(1, felix.server.requestCount)
    }

    @Test
    fun `the morning tells what's come and what's wanted by tomorrow, so it isn't a message of its own after`() = runBlocking {
        stores.needs.update { it.copy(needs = listOf(need("new"), need("soon", who = "Mr Cole", by = "2026-10-20"), need("later", who = "Dr Mann", by = "2026-10-30"))) }
        felix.looks.needsOpened(listOf(need("new")))
        felix.answers(says("morning. miss hart wants that form"))
        assertTrue(felix.looks.morning())
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Waiting on them: an email (Gmail) from Miss Hart" in asked && "from Mr Cole, “Trip”: Send the form back, wanted by Tue 20 Oct" in asked, asked)
        assertFalse("Dr Mann" in asked)
        assertTrue(stores.chat.value.felix.events.isEmpty() && "Needs:gmail:new" in stores.chat.value.felix.told)
    }

    @Test
    fun `the morning leaves out what's wanted soon of someone he's told to leave (D-183)`() = runBlocking {
        stores.settings.update { it.copy(felixLeaves = listOf("Mr Cole")) }
        stores.needs.update { it.copy(needs = listOf(need("soon", who = "Mr Cole", by = "2026-10-20"), need("also", who = "Ms Reed", by = "2026-10-20"))) }
        felix.answers(says("morning. the form for ms reed"))
        assertTrue(felix.looks.morning())
        val asked = felix.server.takeRequest().body.readUtf8()
        assertTrue("Ms Reed" in asked, asked)
        assertFalse("Mr Cole" in asked, asked)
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
