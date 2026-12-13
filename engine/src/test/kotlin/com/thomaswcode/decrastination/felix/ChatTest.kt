package com.thomaswcode.decrastination.felix

import com.anthropic.core.jsonMapper
import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatAction
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.ChatState
import com.thomaswcode.decrastination.core.Enrichment
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Given
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.Proposal
import com.thomaswcode.decrastination.core.ProposalState
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.yours
import com.thomaswcode.decrastination.core.asSubStep
import com.thomaswcode.decrastination.enrich.Found
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.enrich.ResearchPrompts
import com.thomaswcode.decrastination.enrich.searchTool
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.sources.gmail.GmailThreads
import com.thomaswcode.decrastination.sources.gmail.Mime
import com.thomaswcode.decrastination.sources.teams.TeamsRows
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatTest {
    // Monday 12 Oct 2026, 22:45.
    private val now = Fixtures.at("2026-10-12T22:45")
    private val bridge = TaskItem(
        id = "teams:bridge", source = Source.Teams, sourceId = "bridge", title = "Bridge and Balances Beam Q's", dueAt = Fixtures.at("2026-10-13T08:30"),
        kind = Kind.Homework, sourceEffortMin = 100, firstSeenAt = now, lastSeenAt = now, sourceValues = SourceValues(Kind.Homework, Fixtures.at("2026-10-13T08:30"), null),
    )

    private fun parse(json: String, about: About = About()) = ChatAnswers.parse(json, listOf(bridge), about, now, LONDON)

    private val none = """"changes":[]"""

    @Test
    fun `a reply with a task and a change is read, the task as the form would take it`() {
        val reading = parse(
            """{"reply":"I'd add the statement and set the physics to 90 minutes.",
              "newTasks":[{"title":"UCAS personal statement","kind":"Admin","subject":null,"dueDate":"2026-12-01","dueTime":null,"startDate":null,"minutes":480,"notes":null,
                "steps":[{"title":"First draft","minutes":240,"startDate":null,"dueDate":"2026-11-08"},{"title":"Redraft","minutes":240,"startDate":null,"dueDate":null}]}],
              "changes":[{"type":"Minutes","taskId":"teams:bridge","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":90,"date":null,"weekday":null,"time":null,"endTime":null}]}""",
        )!!
        assertEquals("I'd add the statement and set the physics to 90 minutes.", reading.reply)
        val task = reading.tasks.single()
        assertEquals("UCAS personal statement", task.title)
        assertEquals(Kind.Admin, task.kind)
        // No time: the end of that day.
        assertEquals(Fixtures.at("2026-12-01T23:59"), task.dueAt)
        assertEquals(listOf(240, 240), task.steps.map { it.minutes })
        assertEquals(Fixtures.at("2026-11-08T23:59"), task.steps[0].dueAt)
        assertEquals(Change(ChangeType.Minutes, taskId = "teams:bridge", minutes = 90), reading.changes.single())
        assertTrue(reading.leftOut.isEmpty())
    }

    @Test
    fun `a new task's steps and a task's new steps say which don't need the ones before them done first (D-109)`() {
        val reading = parse("""{"reply":"I'd add it, and split the worksheet.","newTasks":[{"title":"Statement","kind":"Admin","subject":"","dueDate":"2026-12-01","dueTime":"","startDate":"","minutes":480,"notes":"",
            "steps":[{"title":"Draft","minutes":240,"startDate":"","dueDate":"","anyOrder":false},{"title":"Ask for a reference","minutes":240,"startDate":"","dueDate":"","anyOrder":true}]}],
            "changes":[{"type":"Steps","taskId":"teams:bridge","afterTaskId":"","eventKey":"","eventTime":"","minutes":-1,"date":"","endDate":"","weekday":"","time":"","endTime":"","title":"",
            "steps":[{"title":"Questions 1-5","minutes":50,"startDate":"","dueDate":"","where":"anywhere","anyOrder":false},{"title":"Questions 6-10","minutes":50,"startDate":"","dueDate":"","where":"anywhere","anyOrder":true}]}]}""")!!
        assertEquals(listOf(false, true), reading.tasks.single().steps.map { it.anyOrder })
        assertEquals(listOf(false, true), reading.changes.single().steps!!.map { it.anyOrder })
        // Laid on the task, the step says so too.
        assertEquals(listOf(false, true), reading.changes.single().steps!!.map { it.asSubStep(By.Felix).anyOrder })
    }

    @Test
    fun `a task's total is Claude's, shared over steps that don't come to it`() {
        val reading = parse("""{"reply":"I'd add 8 hours of it.","newTasks":[{"title":"Statement","kind":"Admin","subject":null,"dueDate":"2026-12-01","dueTime":null,"startDate":null,"minutes":480,"notes":null,
            "steps":[{"title":"Draft","minutes":240,"startDate":null,"dueDate":null},{"title":"Redraft","minutes":180,"startDate":null,"dueDate":null}]}],$none}""")!!
        val task = reading.tasks.single()
        assertEquals(480, task.steps.sumOf { it.minutes })
        assertEquals(listOf(274, 206), task.steps.map { it.minutes })
    }

    @Test
    fun `an event of yours is at its time, or nine in the morning`() {
        val reading = parse("""{"reply":"I'd add it.","newTasks":[{"title":"Dentist","kind":"Event","subject":null,"dueDate":"2026-10-14","dueTime":"16:20","startDate":null,"minutes":0,"notes":null,"steps":[]}],$none}""")!!
        assertEquals(Fixtures.at("2026-10-14T16:20"), reading.tasks.single().dueAt)
        val untimed = parse("""{"reply":"I'd add it.","newTasks":[{"title":"Match","kind":"Event","subject":null,"dueDate":"2026-10-17","dueTime":null,"startDate":null,"minutes":0,"notes":null,"steps":[]}],$none}""")!!
        assertEquals(Fixtures.at("2026-10-17T09:00"), untimed.tasks.single().dueAt)
    }

    @Test
    fun `an answer's empty fields are none, as its schema has no nullable fields`() {
        // A task with no date, its step undated; a change with no time or minutes; an event's minutes -1 held at none.
        val reading = parse(
            """{"reply":"Added them.","newTasks":[
                {"title":"Revise vectors","kind":"Revision","subject":"","dueDate":"","dueTime":"","startDate":"","minutes":45,"notes":"","steps":[{"title":"Read the notes","minutes":45,"startDate":"","dueDate":""}]},
                {"title":"Match","kind":"Event","subject":"","dueDate":"2026-10-17","dueTime":"","startDate":"","minutes":-1,"notes":"","steps":[]}],
              "changes":[{"type":"DueBy","taskId":"teams:bridge","afterTaskId":"","eventKey":"","eventTime":"","minutes":-1,"date":"2026-10-14","endDate":"","weekday":"","time":"","endTime":"","title":"","steps":[],"paced":false}],
              "memories":[],"suggestedReplies":[],"actions":[],"research":""}""",
        )!!
        assertTrue(reading.leftOut.isEmpty(), "${reading.leftOut}")
        val (revise, match) = reading.tasks
        assertNull(revise.dueAt)
        assertNull(revise.steps.single().from)
        assertEquals(Fixtures.at("2026-10-17T09:00"), match.dueAt)
        assertEquals(0, match.minutes)
        assertEquals(Change(ChangeType.DueBy, taskId = "teams:bridge", time = Fixtures.at("2026-10-14T23:59")), reading.changes.single())
    }

    @Test
    fun `a new task's step with no minutes is no step, so the task is left out, saying why`() {
        // An unused number is -1 in the schema; a step's minutes are always used, so -1 there is wrong.
        val reading = parse(
            """{"reply":"Added it.","newTasks":[{"title":"Essay","kind":"Homework","subject":"","dueDate":"2026-10-20","dueTime":"","startDate":"","minutes":60,"notes":"",
              "steps":[{"title":"Draft","minutes":-1,"startDate":"","dueDate":""}]}],"changes":[],"memories":[],"suggestedReplies":[],"actions":[],"research":""}""",
        )!!
        assertTrue(reading.tasks.isEmpty())
        assertTrue(reading.leftOut.single().startsWith("the task “Essay” (each step needs a name"), "${reading.leftOut}")
    }

    @Test
    fun `what can't be used is left out and said, the rest kept`() {
        val reading = parse(
            """{"reply":"Here you go.",
              "newTasks":[{"title":"","kind":"Admin","subject":null,"dueDate":null,"dueTime":null,"startDate":null,"minutes":20,"notes":null,"steps":[]},
                          {"title":"Far off","kind":"Admin","subject":null,"dueDate":"2031-01-01","dueTime":null,"startDate":null,"minutes":20,"notes":null,"steps":[]},
                          {"title":"Buy mum a present","kind":"Admin","subject":null,"dueDate":"2026-10-17","dueTime":null,"startDate":null,"minutes":45,"notes":null,"steps":[]}],
              "changes":[{"type":"DueBy","taskId":"teams:nope","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-15","weekday":null,"time":null,"endTime":null},
                         {"type":"Minutes","taskId":"teams:bridge","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":30,"date":null,"weekday":null,"time":null,"endTime":null}]}""",
        )!!
        assertEquals(listOf("Buy mum a present"), reading.tasks.map { it.title })
        assertEquals(listOf(Change(ChangeType.Minutes, taskId = "teams:bridge", minutes = 30)), reading.changes)
        assertEquals(3, reading.leftOut.size)
        assertTrue(reading.leftOut.any { "isn't listed" in it })
    }

    @Test
    fun `changes past the most taken at once are said, not dropped quietly`() {
        val one = """{"type":"Minutes","taskId":"teams:bridge","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":30,"date":null,"weekday":null,"time":null,"endTime":null}"""
        val reading = parse("""{"reply":"Here.","newTasks":[],"changes":[${List(ChatAnswers.MAX_CHANGES + 3) { one }.joinToString(",")}]}""")!!
        assertEquals(ChatAnswers.MAX_CHANGES, reading.changes.size)
        assertEquals(listOf("3 more changes than the app takes at once"), reading.leftOut)
    }

    @Test
    fun `an answer with no reply, or not an answer, can't be read`() {
        assertNull(parse("""{"reply":" ","newTasks":[],$none}"""))
        assertNull(parse("I'd add it"))
        // A question back, with nothing to do: read, with no cards.
        val question = parse("""{"reply":"When's the test, and in what?","newTasks":[],$none}""")!!
        assertTrue(question.tasks.isEmpty() && question.changes.isEmpty())
    }

    // --- Each task's own text (D-93) ---

    private val sheet = bridge.copy(
        id = "teams:sheet", sourceId = "sheet", title = "Forces worksheet", detail = "Answer questions 1 to 6.\nShow your working.",
        extra = mapOf(TeamsRows.EXTRA_LINKS to "https://example.org/forces"),
    )
    private val letter = bridge.copy(
        id = "gmail:letter", source = Source.Gmail, sourceId = "letter", title = "Trip form", kind = Kind.Admin, detail = "Please return the form. " + "x".repeat(1_000) + " Update: it's now due Monday.",
        extra = mapOf(GmailThreads.EXTRA_FROM_NAME to "Ms Example", GmailThreads.EXTRA_ATTACHMENTS to GmailThreads.attachmentsExtra(listOf(Mime.Attachment("form.pdf", "application/pdf", 110_000)))),
    )

    @Test
    fun `the context ends with each open task's own text, cut short, what comes with it on its line`() {
        val counts = bridge.copy(id = "anki:quota", source = Source.Anki, sourceId = "quota", title = "Anki: 20 new", detail = "20 cards", derived = true)
        val text = ChatPrompts.context(listOf(bridge, sheet, letter, counts), emptyList(), emptyList(), now, LONDON)
        val section = text.substringAfter("The tasks' own text")
        assertTrue("- teams:sheet\n    Answer questions 1 to 6.\n    Show your working." in section, section)
        assertTrue("- gmail:letter\n    Please return the form." in section, section)
        // Cut, its start and its end are kept: an email's newest reply is at its end.
        assertTrue("[… ${letter.detail.length - ChatPrompts.BRIEF_TEXT} characters left out …]" in section, section)
        assertTrue("x Update: it's now due Monday." in section, section)
        // Nothing of its own (the bridge), or Anki's counts: not listed.
        assertFalse("teams:bridge" in section || "anki:quota" in section, section)
        // Who it's from, what's attached and linked, and how long its text is: on each task's line.
        val list = text.substringBefore("The tasks' own text")
        assertTrue("| links: https://example.org/forces; text 43 characters\n" in list, list)
        assertTrue("| from Ms Example; attachments: form.pdf (107 KB); text 1,053 characters\n" in list, list)
        assertTrue("teams:bridge |" in list && "| no text\n" in list, list)
        // The app's own count, with no text of its own to ask for.
        assertTrue(list.lines().single { it.startsWith("- anki:quota |") }.endsWith(" | -"), list)
    }

    @Test
    fun `what each task's text holds has a room of its own, so every task stays listed beside the text block's own room`() {
        // Eighty tasks, each with a long name of a file and a long text: every one listed, each line's part within
        // 160 characters, the length always said, and the lot within 6 000, the later ones their length alone.
        val file = "a-very-long-name-for-an-attached-worksheet-".repeat(4) + ".pdf"
        val tasks = (1..InstructionPrompts.MAX_TASKS).map { i ->
            letter.copy(
                id = "gmail:l$i", sourceId = "l$i", title = "Letter $i", dueAt = now + i * 3_600_000L, detail = "w".repeat(1_200),
                extra = mapOf(GmailThreads.EXTRA_FROM_NAME to "Ms Example", GmailThreads.EXTRA_ATTACHMENTS to GmailThreads.attachmentsExtra(listOf(Mime.Attachment(file, "application/pdf", 50_000)))),
            )
        }
        val text = ChatPrompts.context(tasks, emptyList(), emptyList(), now, LONDON)
        val lines = text.substringBefore("The tasks' own text").lines().filter { it.startsWith("- gmail:l") }
        assertEquals(InstructionPrompts.MAX_TASKS, lines.size)
        val holds = lines.map { it.substringAfterLast(" | ") }
        assertTrue(holds.all { it.length <= 160 && it.endsWith("text 1,200 characters") }, holds.first())
        assertTrue(holds.sumOf { it.length } <= 6_000 + holds.size * "text 1,200 characters".length, "${holds.sumOf { it.length }}")
        assertTrue(holds.first().startsWith("from Ms Example; attachments: a-very-long"), holds.first())
        assertEquals("text 1,200 characters", holds.last())
        // The text block: each text at most its 600 characters (its start and end, with the cut said), 12 000 in all.
        val section = text.substringAfter("The tasks' own text")
        val entries = section.split("\n- gmail:").drop(1)
        assertTrue(entries.all { it.length <= ChatPrompts.BRIEF_TEXT + 200 }, entries.first())
        assertTrue(section.length <= 12_000 + 600, "${section.length}")
        assertTrue("left out for room" in section, section.takeLast(200))
    }

    @Test
    fun `a text too long for its room is its reading's summary, where the reading in force made one`() {
        // D-93: the summary covers all of it, where the start and end would leave out the middle.
        val read = letter.copy(enrichment = Enrichment(inputHash = Enrichments.inputHash(letter), by = "test", at = now, summary = "Return the form by Monday."))
        val section = ChatPrompts.context(listOf(read), emptyList(), emptyList(), now, LONDON).substringAfter("The tasks' own text")
        assertTrue("    Its reading's summary of all ${letter.detail.length} characters: Return the form by Monday." in section, section)
        assertFalse("characters left out" in section, section)
        // A message about it has it whole, the summary first where even that's cut.
        val asked = ChatMessage("y1", Speaker.You, "What does it need?", now, about = About(taskId = read.id, taskTitle = read.title))
        assertFalse("Its reading's summary" in ChatPrompts.turns(listOf(asked), "", mapOf(read.id to read), LONDON).single().second)
        val long = read.copy(detail = "z".repeat(ChatPrompts.WHOLE_TEXT + 10)).let { it.copy(enrichment = read.enrichment!!.copy(inputHash = Enrichments.inputHash(it))) }
        assertTrue("  Its reading's summary of all of it: Return the form by Monday.\n  zzz" in ChatPrompts.turns(listOf(asked), "", mapOf(long.id to long), LONDON).single().second)
        // A reading for older content isn't its summary: its start and end instead.
        val stale = read.copy(detail = read.detail + " Now it's Tuesday.")
        assertTrue("characters left out" in ChatPrompts.context(listOf(stale), emptyList(), emptyList(), now, LONDON))
    }

    @Test
    fun `a message about a task carries all of its text before your words, and what he asked to read after them`() {
        val long = letter.copy(detail = "y".repeat(ChatPrompts.WHOLE_TEXT + 200), answers = listOf("It's for the Year 12 trip"))
        val asked = ChatMessage("y1", Speaker.You, "What does it need?", now, about = About(taskId = long.id, taskTitle = long.title))
        val turns = ChatPrompts.turns(listOf(asked), "CONTEXT", mapOf(long.id to long, sheet.id to sheet), LONDON, read = listOf(sheet))
        val newest = turns.single().second
        val about = newest.indexOf("The task this message is about, gmail:letter “Trip form” (Gmail, from Ms Example; attachments: form.pdf (107 KB)), in full:")
        assertTrue(about > 0, newest)
        assertTrue("[… 200 characters left out …]" in newest, newest)
        assertTrue("y\nTheir answers to its questions: It's for the Year 12 trip" in newest, newest)
        val words = newest.indexOf("(About the task gmail:letter, “Trip form”) What does it need?")
        val read = newest.indexOf("The whole text of the tasks you asked to read")
        assertTrue(about < words && words < read, newest)
        assertTrue("- teams:sheet “Forces worksheet” (Teams; links: https://example.org/forces):\n  Answer questions 1 to 6." in newest, newest)
    }

    @Test
    fun `a message about an event carries where it is and what it says`() {
        val event = CalendarEvent(1, "Open day", Fixtures.at("2026-10-17T10:00"), Fixtures.at("2026-10-17T15:00"), allDay = false, location = "The main hall", description = "Talks every hour; bring a pen.")
        val asked = ChatMessage("y1", Speaker.You, "Do I need to go?", now, about = About(eventKey = "open day", eventTitle = "Open day"))
        val newest = ChatPrompts.turns(listOf(asked), "CONTEXT", emptyMap(), LONDON, events = listOf(event)).single().second
        assertTrue("The event this message is about, “Open day”: where: The main hall; its description: Talks every hour; bring a pen." in newest, newest)
    }

    @Test
    fun `he asks to read only listed open tasks, three at most, never the one a message is about`() {
        val others = (1..4).map { i -> sheet.copy(id = "teams:s$i", sourceId = "s$i") }
        val reading = ChatAnswers.parse(
            """{"reply":"Reading them.","newTasks":[],"changes":[],"memories":[],"suggestedReplies":[],"actions":[],"research":"",
              "details":["teams:sheet","nope"," teams:s1","teams:s2","teams:s1","teams:s3","teams:s4"]}""",
            listOf(sheet) + others, About(taskId = sheet.id), now, LONDON,
        )!!
        assertEquals(listOf("teams:s1", "teams:s2", "teams:s3"), reading.details)
    }

    @Test
    fun `beside three tasks' texts he asks for the week's numbers and the calendar, each once, any other word dropped`() {
        val others = (1..4).map { i -> sheet.copy(id = "teams:s$i", sourceId = "s$i") }
        fun asked(details: String) = ChatAnswers.parse(
            """{"reply":"Looking.","newTasks":[],"changes":[],"memories":[],"suggestedReplies":[],"actions":[],"research":"","details":[$details]}""",
            listOf(sheet) + others, About(), now, LONDON,
        )!!
        val reading = asked(""""stats","teams:s1","calendar:2026-12","teams:s2","STATS","calendar","teams:s3","teams:s4","calendar:December","weather"""")
        assertEquals(listOf("teams:s1", "teams:s2", "teams:s3"), reading.details)
        assertTrue(reading.stats)
        // The calendar first asked for: December's.
        assertEquals("2026-12", reading.calendar)
        // Alone, the four weeks after the fortnight; a month that doesn't read asks for nothing, as does nothing.
        assertEquals("", asked(""""calendar"""").calendar)
        assertNull(asked(""""calendar:December"""").calendar)
        assertEquals("2027-01", asked("""" calendar:2027-01 """").calendar)
        // A month as four digits of a year and two of a month, or none: a signed year far off can't be made a time.
        assertNull(asked(""""calendar:+999999999-12"""").calendar)
        assertNull(asked(""""calendar:26-12"""").calendar)
        assertFalse(asked("").stats)
        assertNull(asked("").calendar)
    }

    @Test
    fun `the week's numbers and each span of the calendar take a round the first time each is asked for, never again`() {
        val reading = parse("""{"reply":"Looking.","newTasks":[],$none,"memories":[],"suggestedReplies":[],"actions":[],"research":"","details":[]}""")!!
        assertEquals(ChatRounds.Next(null, emptyList(), stats = true), ChatRounds.next(reading.copy(stats = true), searched = false, searches = true, read = emptyList()))
        assertEquals(ChatRounds.Next(null, emptyList(), calendar = listOf("2026-12")), ChatRounds.next(reading.copy(calendar = "2026-12"), searched = false, searches = true, read = emptyList()))
        // Brought already: nothing new.
        assertNull(ChatRounds.next(reading.copy(stats = true), searched = false, searches = true, read = emptyList(), stats = true))
        assertNull(ChatRounds.next(reading.copy(calendar = "2026-12"), searched = false, searches = true, read = emptyList(), calendar = listOf("2026-12")))
        // Another span after it: brought too, two at most.
        assertEquals(listOf("", "2027-01"), ChatRounds.next(reading.copy(calendar = "2027-01"), searched = false, searches = true, read = emptyList(), calendar = listOf(""))!!.calendar)
        assertNull(ChatRounds.next(reading.copy(calendar = "2027-02"), searched = false, searches = true, read = emptyList(), calendar = listOf("", "2027-01")))
        // A third span, as a fourth text, is still asked for, though no round brings it: said under his answer.
        assertTrue(ChatRounds.asking(reading.copy(calendar = "2027-02"), searched = false, searches = true, read = emptyList(), stats = false, calendar = listOf("", "2027-01")))
        assertTrue(ChatRounds.asking(reading.copy(details = listOf("d")), searched = false, searches = true, read = listOf("a", "b", "c"), stats = false, calendar = emptyList()))
        assertFalse(ChatRounds.asking(reading.copy(calendar = "2027-01", details = listOf("a")), searched = true, searches = true, read = listOf("a"), stats = false, calendar = listOf("2027-01")))
        // With a text to read and what came before kept: one round for all of it.
        assertEquals(
            ChatRounds.Next(null, listOf("teams:s1"), stats = true, calendar = listOf("")),
            ChatRounds.next(reading.copy(details = listOf("teams:s1"), calendar = ""), searched = false, searches = true, read = emptyList(), stats = true),
        )
    }

    @Test
    fun `a search the texts show a need for, or texts a search does, take another round, but nothing twice`() {
        val reading = parse("""{"reply":"Reading it.","newTasks":[],$none,"memories":[],"suggestedReplies":[],"actions":[],"research":"","details":[]}""")!!
        // Texts first; then, having read them, the search they showed a need for.
        assertEquals(ChatRounds.Next(null, listOf("teams:s1")), ChatRounds.next(reading.copy(details = listOf("teams:s1")), searched = false, searches = true, read = emptyList()))
        assertEquals(ChatRounds.Next("the trip's date", listOf("teams:s1")), ChatRounds.next(reading.copy(research = "the trip's date"), searched = false, searches = true, read = listOf("teams:s1")))
        // Both at once: one round.
        assertEquals(ChatRounds.Next("q", listOf("a")), ChatRounds.next(reading.copy(research = "q", details = listOf("a")), searched = false, searches = true, read = emptyList()))
        // A search made or tried isn't made again, none with searches off, and texts read aren't new.
        assertNull(ChatRounds.next(reading.copy(research = "again"), searched = true, searches = true, read = listOf("teams:s1")))
        assertNull(ChatRounds.next(reading.copy(research = "q"), searched = false, searches = false, read = emptyList()))
        assertNull(ChatRounds.next(reading.copy(details = listOf("teams:s1")), searched = false, searches = true, read = listOf("teams:s1")))
        // Three texts at most in all.
        assertEquals(listOf("a", "b", "c"), ChatRounds.next(reading.copy(details = listOf("c", "d")), searched = false, searches = true, read = listOf("a", "b"))!!.read)
    }

    @Test
    fun `the tasks he asked to read share their room, so none is left out`() {
        val long = (1..3).map { i -> sheet.copy(id = "teams:l$i", sourceId = "l$i", title = "Long $i", detail = "Start $i. " + "w ".repeat(6_000) + "End $i.") }
        val newest = ChatPrompts.turns(listOf(ChatMessage("y1", Speaker.You, "Which first?", now)), "CONTEXT", long.associateBy { it.id }, LONDON, read = long).single().second
        for (i in 1..3) assertTrue("Start $i." in newest && "End $i." in newest, "$i")
    }

    @Test
    fun `a message about a repeating event carries the occurrence it was asked about`() {
        val first = CalendarEvent(1, "Drum lesson", Fixtures.at("2026-10-14T18:00"), Fixtures.at("2026-10-14T18:45"), allDay = false, description = "Bring the grade 3 book.")
        val next = first.copy(id = 2, start = Fixtures.at("2026-10-21T18:00"), end = Fixtures.at("2026-10-21T18:45"), description = "Exam practice: bring the grade 4 book.")
        val asked = ChatMessage("y1", Speaker.You, "What do I need?", now, about = About(eventKey = "drum lesson", eventTitle = "Drum lesson", eventStart = next.start))
        fun newest(m: ChatMessage) = ChatPrompts.turns(listOf(m), "CONTEXT", emptyMap(), LONDON, events = listOf(first, next)).single().second
        assertTrue("its description: Exam practice: bring the grade 4 book." in newest(asked), newest(asked))
        // Without its start (a message from before it was kept): the first.
        assertTrue("its description: Bring the grade 3 book." in newest(asked.copy(about = asked.about.copy(eventStart = null))))
    }

    @Test
    fun `your words come whole, however much what they're about says`() {
        val event = CalendarEvent(1, "Open day", Fixtures.at("2026-10-17T10:00"), Fixtures.at("2026-10-17T15:00"), allDay = false, location = "x".repeat(50_000), description = "y".repeat(50_000))
        val asked = ChatMessage("y1", Speaker.You, "Do I need to go?", now, about = About(eventKey = "open day", eventTitle = "Open day"))
        val newest = ChatPrompts.turns(listOf(asked), "CONTEXT", emptyMap(), LONDON, events = listOf(event)).single().second
        assertTrue(newest.endsWith("(About the calendar event “Open day”) Do I need to go?"), newest.takeLast(200))
        assertTrue("where: " + "x".repeat(200) + ";" in newest && "x".repeat(201) !in newest, newest.take(300))
        // However large it is, it's cut to the room your words leave.
        val small = ChatPrompts.turns(listOf(asked), "", emptyMap(), LONDON, budget = 300, events = listOf(event)).single().second
        assertTrue(small.endsWith("(About the calendar event “Open day”) Do I need to go?") && "where: xxx" in small, small)
    }

    @Test
    fun `the conversation is sent from one of yours, with Claude's cards and what became of them, and now's context on the newest`() {
        fun you(text: String) = ChatMessage(text, Speaker.You, text, now, answeredAt = now)
        val card = Proposal("p", task = OwnTask(title = "Revise mechanics", kind = Kind.Revision, minutes = 180), state = ProposalState.Applied)
        val messages = listOf(
            ChatMessage("c0", Speaker.Felix, "an old answer cut off from its question", now),
            you("I've got a test soon"),
            ChatMessage("c1", Speaker.Felix, "When is it?", now, proposals = listOf(card)),
            ChatMessage("y2", Speaker.You, "Friday", now, about = About(taskId = "teams:bridge", taskTitle = "Bridge and Balances Beam Q's")),
        )
        val turns = ChatPrompts.turns(messages, "CONTEXT", mapOf(bridge.id to bridge), LONDON)
        assertEquals(listOf(Speaker.You, Speaker.Felix, Speaker.You), turns.map { it.first })
        assertEquals("I've got a test soon", turns[0].second)
        assertEquals("When is it?\n[Suggested: add the task “Revise mechanics” — the student applied it]", turns[1].second)
        assertTrue(turns[2].second.startsWith("CONTEXT\n\n(About the task teams:bridge, “Bridge and Balances Beam Q's”) Friday"))
    }

    @Test
    fun `the whole conversation keeps to one budget, the oldest going first and never your newest words`() {
        fun you(id: String, text: String) = ChatMessage(id, Speaker.You, text, now, answeredAt = now)
        val messages = listOf(
            you("y1", "a".repeat(300)),
            ChatMessage("c1", Speaker.Felix, "b".repeat(300), now),
            you("y2", "c".repeat(100)),
            ChatMessage("c2", Speaker.Felix, "d".repeat(100), now),
            ChatMessage("y3", Speaker.You, "the question", now),
        )
        val turns = ChatPrompts.turns(messages, "x".repeat(2_000), emptyMap(), LONDON, budget = 1_000)
        // The first exchange didn't fit history's share; the context was cut beside the question, which is whole.
        assertEquals(listOf(Speaker.You, Speaker.Felix, Speaker.You), turns.map { it.first })
        assertEquals(1_000, turns.sumOf { it.second.length })
        assertTrue(turns.last().second.endsWith("\n\nthe question"))
        assertEquals("c".repeat(100), turns.first().second)
    }

    @Test
    fun `a step dated out of range leaves its task out`() {
        val reading = parse("""{"reply":"I'd add it.","newTasks":[{"title":"Project","kind":"Homework","subject":null,"dueDate":"2026-11-30","dueTime":null,"startDate":null,"minutes":120,"notes":null,
            "steps":[{"title":"Plan","minutes":60,"startDate":"2019-01-01","dueDate":null},{"title":"Write","minutes":60,"startDate":null,"dueDate":null}]}],$none}""")!!
        assertTrue(reading.tasks.isEmpty())
        assertEquals(1, reading.leftOut.size)
    }

    @Test
    fun `the context lists the open tasks with their ids, minutes, minutes worked and dates, and the changes in use`() {
        val context = ChatPrompts.context(listOf(bridge.copy(workedMin = 25)), emptyList(), emptyList(), now, LONDON)
        assertTrue(context.startsWith("Today: Monday 12 October 2026, 22:45 (Europe/London)"))
        assertTrue("- teams:bridge | Bridge and Balances Beam Q's | Teams | - | Homework | Tue 13 Oct 2026 08:30, start by Sun 11 Oct | 100 | 25 | -" in context, context)
        assertFalse("Changes already in use" in context)
        // An email's date Claude didn't quote is a plan, and said to be (PL-14).
        val unread = bridge.copy(id = "gmail:form", source = Source.Gmail, title = "Form", dueAt = Fixtures.at("2026-10-14T23:59"))
        val reading = Enrichment(inputHash = Enrichments.inputHash(unread), by = "claude", at = now, kind = Kind.Admin, deadline = Fixtures.at("2026-10-14T23:59"))
        val email = unread.copy(enrichment = reading)
        val withEmail = ChatPrompts.context(listOf(email), emptyList(), emptyList(), now, LONDON)
        assertTrue("| Gmail | - | Homework | Wed 14 Oct 2026 23:59 (a plan), start by Mon 12 Oct |" in withEmail, withEmail)
        assertFalse("(a plan)" in ChatPrompts.context(listOf(email.copy(enrichment = reading.copy(deadlineQuoted = true))), emptyList(), emptyList(), now, LONDON))
        // The calendar's read as far as the plan reaches (DX-14); the chat's told of the fortnight's events.
        val drums = CalendarEvent(1, "Drums", Fixtures.at("2026-10-15T18:00"), Fixtures.at("2026-10-15T19:00"), allDay = false)
        val trip = CalendarEvent(2, "Trip", Fixtures.at("2026-11-02T08:00"), Fixtures.at("2026-11-02T18:00"), allDay = false)
        val withEvents = ChatPrompts.context(emptyList(), listOf(drums, trip), emptyList(), now, LONDON)
        assertTrue("- Drums |" in withEvents, withEvents)
        assertFalse("- Trip |" in withEvents, withEvents)
    }

    @Test
    fun `a total Felix works out at the student's pace is read as paced, and the instructions' reader is never asked for one`() {
        val reading = parse("""{"reply":"Split, at your pace.","changes":[{"type":"Minutes","taskId":"teams:bridge","minutes":150,"paced":true}]}""")!!
        // With the app's estimate it came from, as it is now.
        assertEquals(Change(ChangeType.Minutes, taskId = "teams:bridge", minutes = 150, pacedFrom = 100, pacedHash = Enrichments.inputHash(bridge)), reading.changes.single())
        // The chat's schema has it; the instructions' reader's hasn't, as it reads the student's own words.
        assertTrue("paced" in ChatPrompts.SCHEMA.toString())
        assertFalse("paced" in InstructionPrompts.SCHEMA.toString())
    }

    @Test
    fun `the context gives the student's pace, and what each task's minutes come to by it`() {
        // D-63: Felix knows the pace, so he allows for it; minutes given stand as given.
        val pace = Calibration(multipliers = mapOf("Homework|" to 1.5, "Homework|Physics" to 1.25), timed = mapOf("Homework|" to 6, "Homework|Physics" to 3))
        val physics = bridge.copy(id = "teams:physics", sourceId = "physics", title = "Physics", className = "Physics")
        val given = bridge.copy(id = "teams:given", sourceId = "given", title = "Given", subSteps = listOf(SubStep("All of it", 100))).yours(steps = listOf(OwnStep("All of it", 100)))
        val context = ChatPrompts.context(listOf(bridge, physics, given), emptyList(), emptyList(), now, LONDON, calibration = pace)
        assertTrue("- teams:bridge | Bridge and Balances Beam Q's | Teams | - | Homework | Tue 13 Oct 2026 08:30, start by Sat 10 Oct | 100, 150 at their pace | 0 | -" in context, context)
        assertTrue("| Physics | Teams | Physics | Homework | Tue 13 Oct 2026 08:30, start by Sat 10 Oct | 100, 125 at their pace |" in context, context)
        assertTrue("| Given | Teams | - | Homework | Tue 13 Oct 2026 08:30, start by Sun 11 Oct | 100, as given |" in context, context)
        // A total Felix worked out at their pace, said so, with the app's estimate it came from.
        val unpaced = bridge.copy(id = "teams:paced", sourceId = "paced", title = "Paced").yours(minutes = 150, pacedFrom = 100)
        val paced = unpaced.yours(pacedHash = Enrichments.inputHash(unpaced))
        fun line(t: TaskItem) = ChatPrompts.context(listOf(t), emptyList(), emptyList(), now, LONDON, calibration = pace)
        assertTrue("| Paced | Teams | - | Homework | Tue 13 Oct 2026 08:30, start by Sat 10 Oct | 150, as given: the app's 100 at their pace |" in line(paced), line(paced))
        // The app's estimate changed since, or the task itself: said, so he can set it again.
        assertTrue("| 150, as given: the app's 100 at their pace, which it now puts at 120 |" in line(paced.copy(sourceEffortMin = 120)))
        assertTrue("| 150, as given: the app's 100 at their pace, the task changed since |" in line(paced.copy(detail = "Also questions 9 to 12.")))
        assertTrue("- Homework | ×1.5 (from 6 timed)" in context, context)
        assertTrue("- Homework, Physics | ×1.25 (from 3 timed)" in context, context)
        // Nothing learned yet: said so, and the minutes as they are.
        val none = ChatPrompts.context(listOf(bridge), emptyList(), emptyList(), now, LONDON, calibration = Calibration())
        assertTrue("(nothing learned yet: the app's estimates stand as they are)" in none, none)
        assertTrue("| Tue 13 Oct 2026 08:30, start by Sun 11 Oct | 100 | 0 | -" in none, none)
    }

    @Test
    fun `the context's list of tasks is cut by the dates shown, a plan's gone by not crowding out nearer ones`() {
        // Eighty tasks whose test dates Claude read are gone by, Teams' own at the end of November; one due tomorrow.
        val faded = (1..80).map { i -> bridge.copy(id = "teams:t$i", sourceId = "t$i", title = "t$i", dueAt = Fixtures.at("2026-10-01T08:30"), sourceValues = SourceValues(Kind.Homework, Fixtures.at("2026-11-30T23:59"), null)) }
        val context = ChatPrompts.context(faded + bridge, emptyList(), emptyList(), now, LONDON)
        assertTrue("- teams:bridge |" in context, context)
        assertTrue("- teams:t1 | t1 | Teams | - | Homework | Mon 30 Nov 2026 23:59, start by Sat 28 Nov |" in context, context)
    }

    @Test
    fun `the prompts are whole, the change types in both, with no stray indent`() {
        for (system in listOf(ChatPrompts.system(), InstructionPrompts.system())) {
            assertTrue("\n- Minutes: how long the whole task takes" in system, system)
            // A pair's why under it the one indent there is (D-120).
            assertFalse(system.lines().any { it.startsWith(" ") && !it.startsWith("  Why: ") }, system)
        }
        assertNotNull(ChatPrompts.SCHEMA["properties"])
    }

    @Test
    fun `the chat waits on your last message till it's answered`() {
        val asked = ChatMessage("y", Speaker.You, "hello", now)
        assertEquals(asked, ChatState(listOf(asked)).unanswered)
        assertNull(ChatState(listOf(asked.copy(answeredAt = now), ChatMessage("c", Speaker.Felix, "hi", now))).unanswered)
        // A reply of yours taken with no call (a check-in's "4") comes answered: what waits before it still waits.
        val question = ChatMessage("q", Speaker.Felix, "How was the week, 1 to 5?", now, kind = MessageKind.CheckIn, byApp = true, answeredAt = now)
        val four = ChatMessage("4", Speaker.You, "4", now, kind = MessageKind.CheckIn, replyTo = "q", answeredAt = now)
        assertEquals(asked, ChatState(listOf(asked, question, four)).unanswered)
    }

    @Test
    fun `an answer's memories are read, an empty text forgetting`() {
        val text = """{"reply":"Noted.","newTasks":[],"changes":[],"memories":[{"topic":"football","text":"on Tuesdays","kind":"fact"},{"topic":"messages before 8","text":"","kind":"rule"}]}"""
        val reading = ChatAnswers.parse(text, emptyList(), About(), now, LONDON)!!
        assertEquals(
            listOf(Given("football", "on Tuesdays"), Given("messages before 8", "", Given.RULE)),
            reading.memories,
        )
        // One from before this was asked for has none.
        assertEquals(emptyList(), ChatAnswers.parse("""{"reply":"Noted.","newTasks":[],"changes":[]}""", emptyList(), About(), now, LONDON)!!.memories)
    }

    @Test
    fun `everything a reading gives is made as it comes, its changes on one card, then each new task, then a task to show`() {
        val reading = ChatAnswers.Reading(
            reply = "Due at 19:30 now, and added the statement and the half term.",
            tasks = listOf(OwnTask(title = "Statement", minutes = 60)),
            changes = listOf(Change(ChangeType.DueBy, taskId = "teams:bridge", time = Fixtures.at("2026-10-13T19:30")), Change(ChangeType.NoSchool, date = "2026-10-26", endDate = "2026-10-30")),
            leftOut = emptyList(),
            actions = listOf(ChatAction(ChatAction.Type.Open, "teams:bridge")),
        )
        var n = 0
        val cards = ChatAnswers.cards(reading, mapOf(bridge.id to bridge), LONDON) { "c${++n}" }
        // Days off and a new task too (D-60): nothing waits for Add or Apply.
        assertEquals(listOf("c1" to true, "c2" to true), cards.take(2).map { it.id to it.instant })
        assertEquals(listOf(ChangeType.DueBy, ChangeType.NoSchool), cards[0].changes.map { it.type })
        assertEquals("Statement", cards[1].task?.title)
        assertEquals("teams:bridge", cards[2].open)
    }

    @Test
    fun `replies to offer are read, three at most, and the chat is Felix`() {
        val reading = parse("""{"reply":"Moved.","newTasks":[],$none,"memories":[],"suggestedReplies":[" Thanks ","","Undo that","Thanks","Move it to 20:00 instead, after football training finishes","More"]}""")!!
        assertEquals(listOf("Thanks", "Undo that", "Move it to 20:00 instead, after football"), reading.suggestedReplies)
        val system = ChatPrompts.system(Settings(felixName = "Max", felixLine = "a coach"))
        // Who he is as his messages have it, and no year of the student's (D-195).
        assertTrue(system.startsWith("You're Max, the assistant of the person this planner app belongs to. The app describes you to them as “a coach”."), system)
        assertTrue("This is the chat in that app" in system && "Year" !in system, system)
        assertTrue("is made as soon as you give it" in system && "give what puts it back" in system && "never what you'd do" in system)
        // What he notices himself is offered, never made (D-195).
        assertTrue(ChatPrompts.NOTICED in system && "Make nothing for it until they say so" in system, system)
    }

    @Test
    fun `a message of Felix's before any of yours goes with your first turn`() {
        val messages = listOf(
            ChatMessage("f", Speaker.Felix, "Ten minutes into the physics: starting?", now - 600_000L, kind = MessageKind.Question),
            ChatMessage("r", Speaker.You, "Give me 15", now),
        )
        val turns = ChatPrompts.turns(messages, "", mapOf(bridge.id to bridge), LONDON)
        assertEquals(listOf(Speaker.You), turns.map { it.first })
        assertTrue("(You'd written to them: “Ten minutes into the physics: starting?”)" in turns.single().second, turns.single().second)
        assertTrue(turns.single().second.endsWith("Give me 15"))
    }

    @Test
    fun `two messages of Felix's in a row are one turn`() {
        val messages = listOf(
            ChatMessage("1", Speaker.You, "Move the physics", now - 3_000_000L, answeredAt = now - 2_900_000L),
            ChatMessage("2", Speaker.Felix, "Moved it to 19:30.", now - 2_900_000L),
            ChatMessage("3", Speaker.Felix, "Ten minutes into the physics: starting?", now - 600_000L, kind = MessageKind.Question),
            ChatMessage("4", Speaker.You, "Give me 15", now),
        )
        val turns = ChatPrompts.turns(messages, "", mapOf(bridge.id to bridge), LONDON)
        assertEquals(listOf(Speaker.You, Speaker.Felix, Speaker.You), turns.map { it.first })
        assertEquals("Moved it to 19:30.\n\nTen minutes into the physics: starting?", turns[1].second)
    }

    @Test
    fun `a reply to a message that isn't just before it starts with that one, quoted, from the whole chat`() {
        val messages = listOf(
            ChatMessage("n", Speaker.Felix, "The essay plan's up at 18:00.", now - 3_000_000L, kind = MessageKind.Question),
            ChatMessage("1", Speaker.You, "Move the physics", now - 2_000_000L, answeredAt = now - 1_900_000L),
            ChatMessage("2", Speaker.Felix, "Moved it to 19:30.", now - 1_900_000L),
            ChatMessage("3", Speaker.You, "can it be half six?", now - 1_000_000L, replyTo = "n", answeredAt = now - 900_000L),
            ChatMessage("4", Speaker.Felix, "Done: 18:30.", now - 900_000L),
            ChatMessage("5", Speaker.You, "and that one?", now, replyTo = "1"),
        )
        val turns = ChatPrompts.turns(messages, "", emptyMap(), LONDON)
        assertEquals(listOf(Speaker.You, Speaker.Felix, Speaker.You, Speaker.Felix, Speaker.You), turns.map { it.first })
        assertEquals("(Replying to your message: “The essay plan's up at 18:00.”)\ncan it be half six?", turns[2].second)
        assertTrue(turns.last().second.endsWith("(Replying to their own earlier message: “Move the physics”)\nand that one?"), turns.last().second)
        // One the window has lost is quoted all the same, from the whole chat.
        val long = (1..20).flatMap { i -> listOf(ChatMessage("q$i", Speaker.You, "question $i", now - 100_000L + i * 2, answeredAt = now), ChatMessage("a$i", Speaker.Felix, "answer $i", now - 100_000L + i * 2 + 1)) }
        val far = ChatPrompts.turns(messages.take(2) + long + ChatMessage("6", Speaker.You, "back to this", now, replyTo = "1"), "", emptyMap(), LONDON)
        assertTrue(far.last().second.endsWith("(Replying to their own earlier message: “Move the physics”)\nback to this"), far.last().second)
        assertTrue("quoted, it's answering that one" in ChatPrompts.system())
    }

    @Test
    fun `a reply to a message the window no longer holds is quoted from the archive`() {
        val old = ChatMessage("old", Speaker.Felix, "The essay's plan is due Friday.", now - 90 * 86_400_000L, kind = MessageKind.Question)
        val asked = listOf(ChatMessage("q", Speaker.You, "is that still Friday?", now, replyTo = "old"))
        assertFalse("Replying to" in ChatPrompts.turns(asked, "", emptyMap(), LONDON).single().second)
        val newest = ChatPrompts.turns(asked, "", emptyMap(), LONDON, quoted = listOf(old)).single().second
        assertTrue(newest.endsWith("(Replying to your message: “The essay's plan is due Friday.”)\nis that still Friday?"), newest)
    }

    @Test
    fun `a reply to the message just before it isn't quoted where that stands alone, and the app's words in his name are said as such`() {
        val asked = listOf(
            ChatMessage("ci", Speaker.Felix, "How was the week, 1 to 5?", now - 60_000L, kind = MessageKind.CheckIn, byApp = true),
            ChatMessage("y", Speaker.You, "what's the review for?", now, replyTo = "ci"),
        )
        val newest = ChatPrompts.turns(asked, "", emptyMap(), LONDON).single().second
        assertFalse("Replying to" in newest, newest)
        assertTrue("(The app wrote to them for you: “How was the week, 1 to 5?”)" in newest, newest)
        val later = listOf(
            ChatMessage("q", Speaker.You, "what's left?", now - 120_000L, answeredAt = now - 100_000L),
            ChatMessage("a", Speaker.Felix, "Just the worksheet.", now - 100_000L),
            ChatMessage("m", Speaker.Felix, "Today: 1 thing, 30 min", now - 60_000L, kind = MessageKind.Morning, byApp = true),
            ChatMessage("y2", Speaker.You, "ok", now, replyTo = "m"),
        )
        val turns = ChatPrompts.turns(later, "", emptyMap(), LONDON)
        assertEquals("Just the worksheet.\n\n(the app wrote this for you) Today: 1 thing, 30 min", turns[1].second)
        // Two of his in a row are one turn: a reply to the second is quoted, so which was meant is told.
        assertTrue(turns.last().second.endsWith("(Replying to your message: “Today: 1 thing, 30 min”)\nok"), turns.last().second)
        val pair = listOf(
            ChatMessage("q", Speaker.You, "the form?", now - 120_000L, answeredAt = now - 100_000L),
            ChatMessage("a", Speaker.Felix, "It's in Files now.", now - 100_000L),
            ChatMessage("b", Speaker.Felix, "The PC found the trip email: just links, no files.", now - 90_000L),
            ChatMessage("y3", Speaker.You, "what's this about?", now, replyTo = "b"),
        )
        val answer = ChatPrompts.turns(pair, "", emptyMap(), LONDON).last().second
        assertTrue(answer.endsWith("(Replying to your message: “The PC found the trip email: just links, no files.”)\nwhat's this about?"), answer)
    }

    @Test
    fun `what's sent is the conversation's last twelve and his last two nudges with your replies, so nudges can't push the conversation out`() {
        var at = now - 24 * 3_600_000L
        fun next() = (at + 60_000L).also { at = it }
        val messages = mutableListOf<ChatMessage>()
        // Seven exchanges with him, and between them a busy evening of nudges, a silent one among them.
        repeat(7) { i ->
            messages += ChatMessage("q$i", Speaker.You, "question $i", next(), answeredAt = at + 30_000L)
            messages += ChatMessage("a$i", Speaker.Felix, "answer $i", next())
            messages += ChatMessage("n$i", Speaker.Felix, "nudge $i", next(), kind = MessageKind.Question)
        }
        messages += ChatMessage("silent", Speaker.Felix, "", next(), kind = MessageKind.Question)
        // A check-in's question answered with no call: your answer goes with it, not as the conversation's.
        messages += ChatMessage("ci", Speaker.Felix, "How was the week, 1 to 5?", next(), kind = MessageKind.CheckIn, byApp = true, answeredAt = at + 30_000L)
        messages += ChatMessage("ci-r", Speaker.You, "4", next(), replyTo = "ci", answeredAt = at)
        // A reply to a nudge he answered is the conversation's.
        messages += ChatMessage("r6", Speaker.You, "give me 10", next(), replyTo = "n6", answeredAt = at + 30_000L)
        messages += ChatMessage("ra6", Speaker.Felix, "fine, 10 then", next())
        messages += ChatMessage("new", Speaker.You, "what's left tonight?", next())
        val sent = ChatPrompts.history(messages).map { it.id }
        // The conversation's last twelve: from the second exchange's answer on, the reply he answered and its answer, and yours now.
        val conversation = listOf("a1", "q2", "a2", "q3", "a3", "q4", "a4", "q5", "a5", "q6", "a6", "r6", "ra6", "new").takeLast(12)
        // His last two nudges that say something: the last slot's, and the check-in's question with its answer.
        assertEquals((conversation + listOf("n6", "ci", "ci-r")).sortedBy { id -> messages.indexOfFirst { it.id == id } }, sent)
        assertTrue("silent" !in sent && "n5" !in sent)
        // As turns, the nudges fold into his turn, and yours starts and ends it.
        val turns = ChatPrompts.turns(messages, "CONTEXT", emptyMap(), LONDON)
        assertEquals(Speaker.You, turns.first().first)
        assertTrue(turns.last().second.endsWith("what's left tonight?"))
        assertTrue(turns.none { "nudge 5" in it.second } && turns.any { "nudge 6" in it.second })
    }

    @Test
    fun `yours still waiting, a reply to an older nudge among them, go with the conversation, as they're what's answered`() {
        var at = now - 3_600_000L
        fun next() = (at + 60_000L).also { at = it }
        val messages = listOf(
            ChatMessage("n0", Speaker.Felix, "nudge 0", next(), kind = MessageKind.Question),
            ChatMessage("n1", Speaker.Felix, "nudge 1", next(), kind = MessageKind.Question),
            ChatMessage("n2", Speaker.Felix, "nudge 2", next(), kind = MessageKind.Question),
            // Yours to the oldest nudge, then another sent while he answered it: both wait for his answer.
            ChatMessage("r0", Speaker.You, "can that one move?", next(), replyTo = "n0"),
            ChatMessage("new", Speaker.You, "to tomorrow, I mean", next()),
        )
        assertEquals(listOf("n1", "n2", "r0", "new"), ChatPrompts.history(messages).map { it.id })
    }

    @Test
    fun `with fewer than twelve said, everything with words is sent`() {
        val messages = listOf(
            ChatMessage("n", Speaker.Felix, "the essay plan's up at 17:00", now - 120_000L, kind = MessageKind.Morning),
            ChatMessage("s", Speaker.Felix, "", now - 90_000L, kind = MessageKind.Question),
            ChatMessage("y", Speaker.You, "and after it?", now),
        )
        assertEquals(listOf("n", "y"), ChatPrompts.history(messages).map { it.id })
    }

    @Test
    fun `a step said done is ticked, a task shown is a card, and what can't be is said`() {
        val essay = OwnTaskRules.create(
            OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 40))),
            "e", now,
        )
        val reading = ChatAnswers.parse(
            """{"reply":"Ticked the plan.","newTasks":[],"changes":[],"memories":[],"suggestedReplies":[],"actions":[{"type":"tickStep","taskId":"${essay.id}","stepIndex":0},{"type":"open","taskId":"${essay.id}","stepIndex":-1},{"type":"tickStep","taskId":"${essay.id}","stepIndex":7},{"type":"open","taskId":"nope","stepIndex":-1}]}""",
            listOf(essay), About(), now, LONDON,
        )!!
        assertEquals(
            listOf(
                ChatAction(ChatAction.Type.TickStep, essay.id, 0, stepTitle = "Plan"),
                ChatAction(ChatAction.Type.Open, essay.id),
            ),
            reading.actions,
        )
        assertEquals(2, reading.leftOut.size)
        val cards = ChatAnswers.cards(reading, mapOf(essay.id to essay), LONDON)
        assertEquals(listOf(essay.id), cards.mapNotNull { it.open })
        // Its steps are listed by their place, for that.
        val context = ChatPrompts.context(listOf(essay), emptyList(), emptyList(), now, LONDON)
        assertTrue("    step 0: Plan (20 min)\n    step 1: Write (40 min)" in context, context)
    }

    @Test
    fun `a step to do again, a task of yours done, open again or deleted, and a setting are read, each only as it can be`() {
        val essay = OwnTaskRules.create(
            OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 40))),
            "e", now,
        ).let { t -> t.copy(subSteps = t.subSteps.mapIndexed { i, s -> if (i == 0) s.copy(done = true) else s }) }
        val finished = OwnTaskRules.create(OwnTask(title = "Letter", minutes = 20), "l", now)
            .copy(status = Status.Done, doneAt = now - 3_600_000L)
        val settings = Settings()
        fun action(type: String, task: String = "", step: Int = -1, setting: String = "", value: String = "") =
            """{"type":"$type","taskId":"$task","stepIndex":$step,"setting":"$setting","value":"$value"}"""
        val reading = ChatAnswers.parse(
            """{"reply":"Done.","newTasks":[],"changes":[],"memories":[],"suggestedReplies":[],"actions":[""" + listOf(
                action("untickStep", essay.id, 0), action("untickStep", essay.id, 1),
                action("done", essay.id), action("done", bridge.id),
                action("reopen", finished.id), action("delete", finished.id), action("delete", bridge.id),
                action("setting", setting = "felixDefaultCheckMin", value = "40"), action("setting", setting = "felixDefaultCheckMin", value = "4000"), action("setting", setting = "blockedApps", value = "none"),
            ).joinToString(",") + "]}",
            listOf(essay, finished, bridge), About(), now, LONDON, settings,
        )!!
        assertEquals(
            listOf(
                ChatAction(ChatAction.Type.UntickStep, essay.id, 0, stepTitle = essay.subSteps[0].title),
                ChatAction(ChatAction.Type.Done, essay.id),
                ChatAction(ChatAction.Type.Reopen, finished.id),
                ChatAction(ChatAction.Type.Delete, finished.id),
                ChatAction(ChatAction.Type.Setting, "", setting = "felixDefaultCheckMin", value = "40"),
            ),
            reading.actions.take(5),
        )
        assertEquals(5, reading.actions.size)
        // A step not done, a Teams task marked done or deleted, a check every 4000 minutes, and a blocker's setting: each said, not taken.
        assertEquals(5, reading.leftOut.size, reading.leftOut.toString())
        assertTrue(reading.leftOut.any { "is done when Teams says so" in it }, reading.leftOut.toString())
        assertTrue(reading.leftOut.any { "a setting the app doesn't let him change (blockedApps)" in it }, reading.leftOut.toString())
        // A returned piece of work done by its tick (NF-06) is theirs to open again too.
        val feedback = bridge.copy(id = "teams:fb", sourceId = "fb", status = Status.Done, doneAt = now - 60_000L, extra = mapOf(TaskItem.EXTRA_TICK_DONE to "true"))
        val reopened = ChatAnswers.parse(
            """{"reply":"Opened.","newTasks":[],"changes":[],"memories":[],"suggestedReplies":[],"actions":[${action("reopen", feedback.id)}]}""",
            listOf(feedback), About(), now, LONDON, settings,
        )!!
        assertEquals(listOf(ChatAction(ChatAction.Type.Reopen, feedback.id)), reopened.actions)
        // He's told of their own finished lately, and of the settings he can change, with their values.
        val context = ChatPrompts.context(listOf(essay, finished, bridge), emptyList(), emptyList(), now, LONDON, settings = settings)
        assertTrue("Their own tasks finished in the last week (id | title | finished):\n- ${finished.id} | Letter | " in context, context)
        assertTrue("- felixDefaultCheckMin | Felix checks again after (minutes) | 20" in context, context)
        assertTrue("- briefingWeekdayMin | Morning briefing, school days | 07:00" in context, context)
    }

    @Test
    fun `he asks to look things up only while he may, and the search keeps the pages found, each once`() {
        assertTrue("6. Look things up (research)" in ChatPrompts.system(Settings()))
        assertFalse("Look things up" in ChatPrompts.system(Settings(felixSearches = false)))
        assertTrue("6. research is always an empty string" in ChatPrompts.system(Settings(felixSearches = false)))
        val found = listOf(
            "Essay prize" to "https://example.org/prize", "Essay prize again" to "https://example.org/prize",
            "Not a page" to "ftp://example.org/x", "Rules" to "https://example.org/rules",
            "A" to "https://a.example", "B" to "https://b.example", "C" to "https://c.example",
        )
        assertEquals(
            listOf("https://example.org/prize", "https://example.org/rules", "https://a.example", "https://b.example"),
            ResearchPrompts.sources(found).map { it.url },
        )
        assertEquals("Essay prize", ResearchPrompts.sources(found).first().title)
        // What to look up is read from his answer; none, an empty string, is none.
        assertEquals("Essay prize rules and dates", parse("""{"reply":"Looking it up.","newTasks":[],$none,"memories":[],"suggestedReplies":[],"actions":[],"research":" Essay prize rules and dates "}""")!!.research)
        assertNull(parse("""{"reply":"Moved.","newTasks":[],$none,"memories":[],"suggestedReplies":[],"actions":[],"research":""}""")!!.research)
        // Asked again, his newest turn carries what was found, to answer and act on.
        val messages = listOf(ChatMessage("1", Speaker.You, "Look up the essay prize", now))
        val looked = Found("Essay prize rules and dates", "Entries close 23 October 2026; 2,000 words.", listOf("essay prize 2026"), ResearchPrompts.sources(found))
        val turn = ChatPrompts.turns(messages, "", emptyMap(), LONDON, found = looked).single().second
        assertTrue("What a web search found for “Essay prize rules and dates”" in turn && "Entries close 23 October 2026; 2,000 words." in turn && "From: Essay prize; Rules" in turn, turn)
        // The tool as the live call of the 16th sent it: the basic search, three at most, from the UK.
        val tool = jsonMapper().writeValueAsString(searchTool(LONDON))
        for (part in listOf("\"type\":\"web_search_20250305\"", "\"name\":\"web_search\"", "\"max_uses\":3", "\"country\":\"GB\"", "\"timezone\":\"Europe/London\"", "\"type\":\"approximate\"")) {
            assertTrue(part in tool, tool)
        }
    }

}
