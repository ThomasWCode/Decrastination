package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.enrich.InstructionAnswers
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.sources.gmail.GmailThreads
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstructionRulesTest {
    private val now = Fixtures.at("2026-10-09T21:00")

    private fun task(id: String, due: String?, effort: Int = 60, source: Source = Source.Teams) = TaskItem(
        id = "${source.name.lowercase()}:$id",
        source = source,
        sourceId = id,
        title = id,
        dueAt = due?.let(Fixtures::at),
        kind = Kind.Homework,
        sourceEffortMin = effort,
        firstSeenAt = now,
        lastSeenAt = now,
        sourceValues = SourceValues(Kind.Homework, due?.let(Fixtures::at), null),
    )

    private fun applied(vararg changes: Change, at: Long = now) = Instruction("i$at", "words", at = at, state = InstructionStatus.Applied, changes = changes.toList(), appliedAt = at)

    // --- Tasks ---

    @Test
    fun `a due date of yours is laid over the source's, kept through a sync, and taken back`() {
        val essay = task("essay", "2026-10-12T09:00")
        val due = Fixtures.at("2026-10-16T23:59")
        val overrides = InstructionRules.taskOverrides(listOf(applied(Change(ChangeType.DueBy, taskId = essay.id, time = due))))
        val moved = essay.withMine(overrides.getValue(essay.id))
        assertEquals(due, moved.dueAt)
        // A sync reads the source's date again: yours still stands.
        val synced = Merge.apply(listOf(moved), Source.Teams, listOf(Fetched("essay", "essay", Kind.Homework, dueAt = Fixtures.at("2026-10-12T09:00"), sourceEffortMin = 60)), now).tasks.single()
        assertEquals(due, synced.dueAt)
        // Taken back: the source's again.
        assertEquals(Fixtures.at("2026-10-12T09:00"), synced.withMine(Mine.NONE).dueAt)
    }

    @Test
    fun `a total Felix works out at your pace is kept as paced through a sync, and a later one of yours isn't`() {
        val essay = task("essay", "2026-10-12T09:00")
        val paced = applied(Change(ChangeType.Minutes, taskId = essay.id, minutes = 90, pacedFrom = 60, pacedHash = Enrichments.inputHash(essay)))
        val laid = essay.withMine(InstructionRules.taskOverrides(listOf(paced)).getValue(essay.id))
        assertEquals(Triple(90, true, true), Triple(laid.effortMin, laid.pacedMinutes, laid.pacedTeaches))
        assertTrue("“essay”: takes 1 h 30 min in all at your pace" in InstructionRules.describe(paced.changes.single(), mapOf(essay.id to essay), LONDON))
        // A sync keeps it, as it keeps your other changes.
        fun synced(estimate: Int, detail: String = "") =
            Merge.apply(listOf(laid), Source.Teams, listOf(Fetched("essay", "essay", Kind.Homework, detail = detail, dueAt = Fixtures.at("2026-10-12T09:00"), sourceEffortMin = estimate)), now).tasks.single()
        assertTrue(synced(60).pacedTeaches)
        // Estimated anew, its content the same (as a re-read for newer prompts is): still the pace.
        assertEquals(Triple(90, true, true), synced(120).let { Triple(it.effortMin, it.pacedMinutes, it.pacedTeaches) })
        // Its content changed (new instructions): still Felix's total, but the work may have changed, so not the pace.
        assertEquals(Triple(90, true, false), synced(60, detail = "Also questions 9 to 12.").let { Triple(it.effortMin, it.pacedMinutes, it.pacedTeaches) })
        // Your own reckoning after it: yours, not paced; and taken back, neither.
        val yours = applied(Change(ChangeType.Minutes, taskId = essay.id, minutes = 120), at = now + 1)
        val mine = essay.withMine(InstructionRules.taskOverrides(listOf(paced, yours)).getValue(essay.id))
        assertEquals(120 to false, mine.effortMin to mine.pacedMinutes)
        assertFalse(laid.withMine(Mine.NONE).pacedMinutes)
        // Never on a task of your own, whose estimate is yours.
        assertFalse(task("mine", "2026-10-12T09:00", source = Source.Own).withMine(mineOf(minutes = 90, minutesPacedFrom = 60)).pacedMinutes)
    }

    @Test
    fun `a later instruction's change to a task wins over an earlier one's`() {
        val first = applied(Change(ChangeType.StartFrom, taskId = "teams:a", time = 1L), at = now)
        val second = applied(Change(ChangeType.StartFrom, taskId = "teams:a", time = 2L), Change(ChangeType.NotATask, taskId = "teams:a"), at = now + 1)
        val state = InstructionState(listOf(second, first))
        val o = InstructionRules.taskOverrides(state.applied).getValue("teams:a")
        assertEquals(2L, o.from?.value)
        assertTrue(o.notATask != null)
    }

    @Test
    fun `a task you've said isn't one is hidden, and one that waits for another still open waits`() {
        val email = task("note", null, source = Source.Gmail).withMine(mineOf(notATask = true))
        val first = task("first", "2026-10-12T09:00")
        val second = task("second", "2026-10-13T09:00").withMine(mineOf(after = first.id))
        assertTrue(email.hidden)
        assertTrue(InstructionRules.waiting(second, listOf(first, second).associateBy { it.id }))
        // The first done, the second waits no more.
        assertFalse(InstructionRules.waiting(second, listOf(first.copy(status = Status.Done), second).associateBy { it.id }))
    }


    @Test
    fun `a task said not to be one isn't read by the enrichment`() {
        assertNull(Enrichments.jobFor(task("a", null, source = Source.Gmail).yours(notATask = true), GmailThreads::textRead))
    }

    // --- Days ---

    @Test
    fun `tasks waiting on each other in a circle neither wait, and a circle isn't applied`() {
        val a = task("a", "2026-10-12T09:00").yours(after = "teams:b")
        val b = task("b", "2026-10-13T09:00").yours(after = "teams:a")
        val byId = listOf(a, b).associateBy { it.id }
        assertFalse(InstructionRules.waiting(a, byId))
        assertFalse(InstructionRules.waiting(b, byId))
        // One waiting on a task stuck in a circle still waits for it.
        val c = task("c", "2026-10-14T09:00").yours(after = "teams:a")
        assertTrue(InstructionRules.waiting(c, byId + (c.id to c)))
        // A new one closing a circle with one applied is caught.
        val applied = listOf(applied(Change(ChangeType.After, taskId = "teams:a", afterTaskId = "teams:b")))
        assertTrue(InstructionRules.makesCircle(listOf(Change(ChangeType.After, taskId = "teams:b", afterTaskId = "teams:a")), applied))
        assertFalse(InstructionRules.makesCircle(listOf(Change(ChangeType.After, taskId = "teams:c", afterTaskId = "teams:a")), applied))
    }

    @Test
    fun `an event's answer from an instruction is the calendar's`() {
        val rule = applied(Change(ChangeType.EventTime, eventKey = "drum lesson", eventAnswer = "free"))
        assertEquals(mapOf("drum lesson" to "free"), InstructionRules.eventAnswers(listOf(rule)))
    }

    @Test
    fun `changes read in words`() {
        val essay = task("Essay", "2026-10-12T09:00")
        val tasks = mapOf(essay.id to essay)
        assertEquals("“Essay”: due Fri 16 Oct 23:59 (now Mon 12 Oct 09:00)", InstructionRules.describe(Change(ChangeType.DueBy, taskId = essay.id, time = Fixtures.at("2026-10-16T23:59")), tasks, LONDON))
        // Once it's the date in use, against the source's.
        val moved = essay.withMine(mineOf(dueAt = Fixtures.at("2026-10-16T23:59")))
        assertEquals("“Essay”: due Fri 16 Oct 23:59 (its source says Mon 12 Oct 09:00)", InstructionRules.describe(Change(ChangeType.DueBy, taskId = essay.id, time = Fixtures.at("2026-10-16T23:59")), mapOf(essay.id to moved), LONDON))
        assertEquals("“Essay”: can't be started before Wed 14 Oct", InstructionRules.describe(Change(ChangeType.StartFrom, taskId = essay.id, time = Fixtures.at("2026-10-14T00:00")), tasks, LONDON))
        assertEquals("“Train”: takes 2 h of its time", InstructionRules.describe(Change(ChangeType.EventTime, eventKey = "train", eventTitle = "Train", eventAnswer = "load:120"), tasks, LONDON))
    }

    // --- Claude's reading, checked ---

    private val essay = task("essay", "2026-10-12T09:00")
    private val prep = task("prep", "2026-10-13T09:00")
    private val drums = CalendarEvent(1, "Drum lesson", Fixtures.at("2026-10-13T17:00"), Fixtures.at("2026-10-13T18:00"), allDay = false)

    private fun parse(json: String) = InstructionAnswers.parse(json, listOf(essay, prep), listOf(drums), About(), now, LONDON)

    @Test
    fun `a step is dated against the deadline the same reading gives its task, extended or brought forward`() {
        fun read(due: String, stepDue: String) = parse(
            """{"understood":true,"question":null,"changes":[{"type":"DueBy","taskId":"teams:prep","date":"$due"},{"type":"Steps","taskId":"teams:prep","steps":[{"title":"All of it","minutes":60,"dueDate":"$stepDue"}]}]}""",
        )
        // Prep was due the 13th: moved to the 20th, a step due the 18th is inside it.
        assertIs<InstructionAnswers.Reading.Changes>(read("2026-10-20", "2026-10-18"))
        // Brought forward to the 12th, a step due the 13th is past it.
        assertIs<InstructionAnswers.Reading.Unclear>(read("2026-10-12", "2026-10-13"))
    }

    @Test
    fun `a reading that names listed tasks, events and plausible dates is taken`() {
        val reading = parse(
            """{"understood":true,"question":null,"changes":[
              {"type":"After","taskId":"teams:prep","afterTaskId":"teams:essay","eventKey":null,"eventTime":null,"minutes":null,"date":null,"weekday":null,"time":null,"endTime":null},
              {"type":"DueBy","taskId":"teams:essay","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-16","weekday":null,"time":null,"endTime":null},
              {"type":"EventTime","taskId":null,"afterTaskId":null,"eventKey":"drum lesson","eventTime":"hours","minutes":90,"date":null,"weekday":null,"time":null,"endTime":null}
            ]}""",
        )
        val changes = assertIs<InstructionAnswers.Reading.Changes>(reading).changes
        assertEquals(Change(ChangeType.After, taskId = "teams:prep", afterTaskId = "teams:essay"), changes[0])
        assertEquals(Fixtures.at("2026-10-16T23:59"), changes[1].time)
        assertEquals("load:90", changes[2].eventAnswer)
        assertEquals("Drum lesson", changes[2].eventTitle)
    }

    @Test
    fun `a field given empty is none, as the schema has no nullable fields`() {
        // The same reading as nulls give, with an empty string for an unused field and -1 for an unused number.
        fun change(type: String, taskId: String = "", after: String = "", event: String = "", eventTime: String = "", minutes: Int = -1, date: String = "", endDate: String = "", weekday: String = "", time: String = "", endTime: String = "") =
            """{"type":"$type","taskId":"$taskId","afterTaskId":"$after","eventKey":"$event","eventTime":"$eventTime","minutes":$minutes,"date":"$date","endDate":"$endDate","weekday":"$weekday","time":"$time","endTime":"$endTime","title":"","steps":[]}"""
        val reading = parse(
            """{"understood":true,"question":null,"changes":[
              ${change("After", taskId = "teams:prep", after = "teams:essay")},
              ${change("DueBy", taskId = "teams:essay", date = "2026-10-16")},
              ${change("StartFrom", taskId = "teams:prep", date = "2026-10-12")},
              ${change("EventTime", event = "drum lesson", eventTime = "hours", minutes = 90)},
              ${change("NoSchool", date = "2026-10-14")}
            ]}""",
        )
        val changes = assertIs<InstructionAnswers.Reading.Changes>(reading).changes
        assertEquals(Change(ChangeType.After, taskId = "teams:prep", afterTaskId = "teams:essay"), changes[0])
        assertEquals(Fixtures.at("2026-10-16T23:59"), changes[1].time)
        // No time: the start of the day.
        assertEquals(Fixtures.at("2026-10-12T00:00"), changes[2].time)
        assertEquals("load:90", changes[3].eventAnswer)
        // No end date: the one day.
        assertEquals(Change(ChangeType.NoSchool, date = "2026-10-14", endDate = "2026-10-14"), changes[4])
    }

    @Test
    fun `days off and half-days are read as dates, and said`() {
        // Half term as one change over its days; a half-day ending at 12:30 (PL-16).
        val reading = parse(
            """{"understood":true,"question":null,"changes":[
              {"type":"NoSchool","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-26","endDate":"2026-10-30","weekday":null,"time":null,"endTime":null},
              {"type":"NoSchool","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-11-13","endDate":null,"weekday":null,"time":null,"endTime":null},
              {"type":"HalfDay","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-23","endDate":null,"weekday":null,"time":null,"endTime":"12:30"}
            ]}""",
        )
        val changes = assertIs<InstructionAnswers.Reading.Changes>(reading).changes
        assertEquals(Change(ChangeType.NoSchool, date = "2026-10-26", endDate = "2026-10-30"), changes[0])
        assertEquals(Change(ChangeType.NoSchool, date = "2026-11-13", endDate = "2026-11-13"), changes[1])
        assertEquals(Change(ChangeType.HalfDay, date = "2026-10-23", endMin = 750), changes[2])
        val tasks = emptyMap<String, TaskItem>()
        assertEquals("No school from Mon 26 Oct to Fri 30 Oct", InstructionRules.describe(changes[0], tasks, LONDON))
        assertEquals("No school on Fri 13 Nov", InstructionRules.describe(changes[1], tasks, LONDON))
        assertEquals("Half-day on Fri 23 Oct, ends 12:30", InstructionRules.describe(changes[2], tasks, LONDON))
        assertEquals(NoSchool("2026-10-26", "2026-10-30"), InstructionRules.schoolEntry(changes[0]))
        assertEquals(HalfDay("2026-10-23", 750), InstructionRules.schoolEntry(changes[2]))
        // An end before the start, or a weekday for a stretch, isn't a reading the app can use.
        fun one(change: String) = parse("""{"understood":true,"question":null,"changes":[$change]}""")
        assertIs<InstructionAnswers.Reading.Unclear>(one("""{"type":"NoSchool","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-30","endDate":"2026-10-26","weekday":null,"time":null,"endTime":null}"""))
        assertIs<InstructionAnswers.Reading.Unclear>(one("""{"type":"NoSchool","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":null,"endDate":null,"weekday":"Monday","time":null,"endTime":null}"""))
        assertIs<InstructionAnswers.Reading.Unclear>(one("""{"type":"HalfDay","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-23","endDate":null,"weekday":null,"time":null,"endTime":null}"""))
    }

    @Test
    fun `the school calendar merges stretches that overlap or run on, and knows its days`() {
        val calendar = SchoolCalendar()
            .with(NoSchool("2026-10-26", "2026-10-28", "Half term"))
            .with(NoSchool("2026-10-28", "2026-10-30"))
            .with(NoSchool("2026-12-21", "2027-01-01", "Christmas"))
            // Runs on from half term: the same stretch.
            .with(NoSchool("2026-10-31", "2026-11-01"))
            .with(HalfDay("2026-10-23", 750))
            .with(HalfDay("2026-10-23", 780))
        assertEquals(listOf(NoSchool("2026-10-26", "2026-11-01", "Half term"), NoSchool("2026-12-21", "2027-01-01", "Christmas")), calendar.noSchool)
        assertEquals(listOf(HalfDay("2026-10-23", 780)), calendar.halfDays)
        assertFalse(calendar.isSchoolDay(LocalDate.parse("2026-10-27")))
        assertTrue(calendar.isSchoolDay(LocalDate.parse("2026-11-02")))
        assertFalse(calendar.isSchoolDay(LocalDate.parse("2026-10-24")))
        assertEquals(780, calendar.halfDay(LocalDate.parse("2026-10-23"))?.endsAtMin)
        // A stretch that joins two others makes them one.
        val joined = SchoolCalendar().with(NoSchool("2026-10-01", "2026-10-02")).with(NoSchool("2026-10-05", "2026-10-06")).with(NoSchool("2026-10-03", "2026-10-04"))
        assertEquals(listOf(NoSchool("2026-10-01", "2026-10-06")), joined.noSchool)
        assertEquals(listOf(NoSchool("2026-12-21", "2027-01-01", "Christmas")), calendar.without(calendar.noSchool.first()).noSchool)
    }

    @Test
    fun `minutes fewer than a task's steps aren't taken from Claude`() {
        val stepped = essay.copy(subSteps = listOf(SubStep("a", 20), SubStep("b", 20), SubStep("c", 20)))
        val reading = InstructionAnswers.parse(
            """{"understood":true,"question":null,"changes":[{"type":"Minutes","taskId":"teams:essay","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":2,"date":null,"weekday":null,"time":null,"endTime":null}]}""",
            listOf(stepped, prep), listOf(drums), About(), now, LONDON,
        )
        assertIs<InstructionAnswers.Reading.Unclear>(reading)
    }

    @Test
    fun `one change that can't be made and none are, with why`() {
        val unknown = parse("""{"understood":true,"question":null,"changes":[{"type":"NotATask","taskId":"teams:nope","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":null,"weekday":null,"time":null,"endTime":null}]}""")
        assertEquals("Claude's reading couldn't be used: it names a task that isn't listed", assertIs<InstructionAnswers.Reading.Unclear>(unknown).why)
        val backwards = parse("""{"understood":true,"question":null,"changes":[{"type":"HalfDay","taskId":null,"afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2026-10-14","weekday":null,"time":null,"endTime":"26:00"}]}""")
        assertIs<InstructionAnswers.Reading.Unclear>(backwards)
        val farOff = parse("""{"understood":true,"question":null,"changes":[{"type":"DueBy","taskId":"teams:essay","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":null,"date":"2030-01-01","weekday":null,"time":null,"endTime":null}]}""")
        assertIs<InstructionAnswers.Reading.Unclear>(farOff)
        val self = parse("""{"understood":true,"question":null,"changes":[{"type":"After","taskId":"teams:essay","afterTaskId":"teams:essay","eventKey":null,"eventTime":null,"minutes":null,"date":null,"weekday":null,"time":null,"endTime":null}]}""")
        assertIs<InstructionAnswers.Reading.Unclear>(self)
    }

    @Test
    fun `a reading with tasks waiting on each other in a circle isn't taken`() {
        val circle = parse(
            """{"understood":true,"question":null,"changes":[
              {"type":"After","taskId":"teams:prep","afterTaskId":"teams:essay","eventKey":null,"eventTime":null,"minutes":null,"date":null,"weekday":null,"time":null,"endTime":null},
              {"type":"After","taskId":"teams:essay","afterTaskId":"teams:prep","eventKey":null,"eventTime":null,"minutes":null,"date":null,"weekday":null,"time":null,"endTime":null}
            ]}""",
        )
        assertIs<InstructionAnswers.Reading.Unclear>(circle)
    }

    @Test
    fun `what Claude found unclear is said back`() {
        val reading = parse("""{"understood":false,"question":"Which Saturday do you mean?","changes":[]}""")
        assertEquals("Which Saturday do you mean?", assertIs<InstructionAnswers.Reading.Unclear>(reading).why)
        assertIs<InstructionAnswers.Reading.Unclear>(parse("not json"))
    }

    @Test
    fun `Claude is shown each task's deadline in force, a plan's gone by giving way to the real one`() {
        // Claude read a test on Thursday 8 Oct before Teams' Friday 23 Oct: gone by, Teams' date holds.
        val test = task("test", "2026-10-08T08:30").copy(sourceValues = SourceValues(Kind.Homework, Fixtures.at("2026-10-23T23:59"), null))
        val instruction = Instruction("i", "two days later", About(taskId = test.id, taskTitle = test.title), now)
        val text = InstructionPrompts.describe(instruction, listOf(test), emptyList(), now, LONDON)
        assertTrue("  Due: Fri 23 Oct 2026 23:59\n" in text, text)
        assertTrue("- teams:test | test | Teams | Fri 23 Oct 2026 23:59\n" in text, text)
        // Still to come, it's shown as the plan it is.
        val later = test.copy(dueAt = Fixtures.at("2026-10-14T08:30"))
        assertTrue("  Due: Wed 14 Oct 2026 08:30 (a plan)" in InstructionPrompts.describe(instruction, listOf(later), emptyList(), now, LONDON))
    }

    @Test
    fun `a reply to Felix's question is read shown the question, and Claude says whether it answers it`() {
        val asked = prep.copy(enrichment = Enrichment(inputHash = Enrichments.inputHash(prep), by = "test", at = now, question = "Is it questions 1 to 6, or all of them?"))
        val reply = Instruction("i", "is the essay ticked in teams?", About(taskId = asked.id, taskTitle = asked.title), now, answer = true)
        val text = InstructionPrompts.describe(reply, listOf(essay, asked), emptyList(), now, LONDON)
        assertTrue("It's their reply to the question asked about it: \"Is it questions 1 to 6, or all of them?\"\n" in text, text)
        // The task changed since it was read: still the question its reading asked; given his words as he put it, those.
        val changed = asked.copy(detail = "Questions 1 to 6, then 7 to 12 for extension.")
        assertTrue("about it: \"Is it questions 1 to 6, or all of them?\"\n" in InstructionPrompts.describe(reply, listOf(essay, changed), emptyList(), now, LONDON))
        assertTrue("about it: \"is it 1 to 6 or all of them?\"\n" in InstructionPrompts.describe(reply, listOf(essay, changed), emptyList(), now, LONDON, question = "is it 1 to 6 or all of them?"))
        // One that isn't a reply is told of none.
        assertTrue("their reply" !in InstructionPrompts.describe(reply.copy(answer = false), listOf(essay, asked), emptyList(), now, LONDON))
        // Read back: no answer, with nothing to change; an answer, with a change; one read without the field, an answer.
        assertEquals(InstructionAnswers.Reading.Unclear("Claude couldn't turn it into a change the app can make", answers = false), parse("""{"understood":false,"question":null,"changes":[],"answersQuestion":false}"""))
        val due = """{"type":"DueBy","taskId":"teams:essay","afterTaskId":"","eventKey":"","eventTime":"","minutes":-1,"date":"2026-10-16","endDate":"","weekday":"","time":"","endTime":"","title":"","steps":[]}"""
        assertTrue(assertIs<InstructionAnswers.Reading.Changes>(parse("""{"understood":true,"question":null,"changes":[$due],"answersQuestion":true}""")).answers)
        assertTrue(parse("""{"understood":false,"question":"Which task?","changes":[]}""").answers)
        assertTrue("Set answersQuestion to whether the reply answers that question" in InstructionPrompts.system())
    }

    @Test
    fun `Claude is shown the instruction, what it's about, and what it can name`() {
        val instruction = Instruction("i", "this can't be done until the essay is", About(taskId = prep.id, taskTitle = prep.title), now)
        val text = InstructionPrompts.describe(instruction, listOf(essay, prep), listOf(drums), now, LONDON)
        assertTrue(text.startsWith("Today: Friday 9 October 2026, 21:00 (Europe/London)"))
        assertTrue("Instruction: \"this can't be done until the essay is\"" in text)
        assertTrue("About the task teams:prep:" in text)
        assertTrue("- teams:essay | essay | Teams | Mon 12 Oct 2026 09:00" in text)
        assertTrue("- drum lesson | Drum lesson | Tue 13 Oct 2026 17:00 to Tue 13 Oct 2026 18:00" in text)
        // Every field of a change is required, as the API's strict schemas need.
        @Suppress("UNCHECKED_CAST")
        val change = ((InstructionPrompts.SCHEMA["properties"] as Map<String, Any>)["changes"] as Map<String, Any>)["items"] as Map<String, Any>
        assertEquals((change["properties"] as Map<*, *>).keys.toList(), change["required"])
    }

    @Test
    fun `steps for a task of your own are read, said and made on it, its ticks kept by name`() {
        val own = OwnTaskRules.create(OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 40))), "e", Fixtures.at("2026-10-12T17:00"))
        val ticked = own.copy(subSteps = own.subSteps.map { if (it.title == "Plan") it.copy(done = true) else it })
        val given = InstructionAnswers.Given(
            "Steps", taskId = own.id,
            steps = listOf(
                InstructionAnswers.GivenStep("Plan", 20),
                InstructionAnswers.GivenStep("Draft", 30, dueDate = "2026-10-14"),
                InstructionAnswers.GivenStep("Polish", 10, where = "home"),
            ),
        )
        val change = InstructionAnswers.change(given, mapOf(own.id to ticked), emptyMap(), Fixtures.at("2026-10-12T17:00"), Fixtures.LONDON)!!
        assertEquals(listOf("Plan", "Draft", "Polish"), change.steps!!.map { it.title })
        assertEquals("“Essay” in steps: Plan (20 min), Draft (30 min), Polish (10 min)", InstructionRules.describe(change, mapOf(own.id to ticked), Fixtures.LONDON))
        // A step that doesn't need the ones before it says so (D-109).
        val free = change.copy(steps = change.steps!!.mapIndexed { i, s -> if (i == 1) s.copy(anyOrder = true) else s })
        assertEquals("“Essay” in steps: Plan (20 min), Draft (30 min, in any order), Polish (10 min)", InstructionRules.describe(free, mapOf(own.id to ticked), Fixtures.LONDON))
        val draft = OwnTaskRules.draftWith(ticked, change)!!
        val made = OwnTaskRules.edited(ticked, draft)
        assertEquals(listOf("Plan" to true, "Draft" to false, "Polish" to false), made.subSteps.map { it.title to it.done })
        assertEquals(60, made.subSteps.sumOf { it.minutes })
        // A source's task's too, but not one made from Anki's cards.
        val teams = ticked.copy(id = "teams:x", source = Source.Teams)
        assertTrue(InstructionAnswers.change(given.copy(taskId = teams.id), mapOf(teams.id to teams), emptyMap(), Fixtures.at("2026-10-12T17:00"), Fixtures.LONDON) != null)
        val deck = ticked.copy(id = "anki:deck", source = Source.Anki, derived = true)
        assertNull(InstructionAnswers.change(given.copy(taskId = deck.id), mapOf(deck.id to deck), emptyMap(), Fixtures.at("2026-10-12T17:00"), Fixtures.LONDON))
        assertEquals("an Anki task's steps and name come from its cards", InstructionAnswers.problem(given.copy(taskId = deck.id), mapOf(deck.id to deck), emptyMap()))
        // Its steps come to its 60 minutes; to 70 only with a Minutes change saying so.
        val longer = change.copy(steps = change.steps!!.map { if (it.title == "Polish") it.copy(minutes = 20) else it })
        val tasks = mapOf(own.id to ticked)
        assertNull(InstructionAnswers.stepsProblem(listOf(change), tasks))
        assertEquals("the steps for “Essay” add up to 70 minutes, not its 60, and nothing says its total changes", InstructionAnswers.stepsProblem(listOf(longer), tasks))
        assertNull(InstructionAnswers.stepsProblem(listOf(longer, Change(ChangeType.Minutes, taskId = own.id, minutes = 70)), tasks))
        // A step's date years ahead, or after the task's own: not taken.
        val dated = ticked.copy(dueAt = Fixtures.at("2026-10-15T17:00"))
        fun withDue(due: String) = given.copy(steps = given.steps.map { if (it.title == "Draft") it.copy(dueDate = due) else it })
        assertNull(InstructionAnswers.change(withDue("2029-01-01"), mapOf(own.id to dated), emptyMap(), Fixtures.at("2026-10-12T17:00"), Fixtures.LONDON))
        assertNull(InstructionAnswers.change(withDue("2026-10-16"), mapOf(own.id to dated), emptyMap(), Fixtures.at("2026-10-12T17:00"), Fixtures.LONDON))
        assertTrue(InstructionAnswers.change(withDue("2026-10-15"), mapOf(own.id to dated), emptyMap(), Fixtures.at("2026-10-12T17:00"), Fixtures.LONDON) != null)
    }

    @Test
    fun `steps for a source's task are laid over its own, kept through a sync, their ticks by name, and taken back`() {
        val at = Fixtures.at("2026-10-12T17:00")
        val reading = Enrichment("h", "claude", at, effortMin = 45, subSteps = listOf(SubStep("Find the clip", 15), SubStep("Upload", 15), SubStep("Link it", 15)))
        val email = task("vid", "2026-10-17T23:59", effort = 45, source = Source.Gmail).let { it.copy(enrichment = reading.copy(inputHash = Enrichments.inputHash(it))).enriched() }
            .let { t -> t.copy(subSteps = t.subSteps.mapIndexed { i, s -> if (i == 0) s.copy(done = true, byHand = true) else s }) }
        assertEquals(3, email.subSteps.size)
        val one = Change(ChangeType.Steps, taskId = email.id, steps = listOf(OwnStep("Find the clip", 10), OwnStep("Put it on the site", 20, where = "home")))
        val laid = email.withMine(InstructionRules.taskOverrides(listOf(applied(one)))[email.id]!!)
        assertEquals(listOf("Find the clip" to true, "Put it on the site" to false), laid.subSteps.map { it.title to it.done })
        assertEquals("home", laid.subSteps[1].where)
        // A sync's merge, and the enrichment read again, keep them.
        val synced = Merge.apply(listOf(laid), Source.Gmail, listOf(Fetched("vid", "vid", Kind.Admin, dueAt = Fixtures.at("2026-10-17T23:59"))), at + 60_000L).tasks.single()
        assertEquals(listOf("Find the clip", "Put it on the site"), synced.subSteps.map { it.title })
        assertEquals(listOf("Find the clip", "Put it on the site"), synced.withEnrichment(reading.copy(inputHash = Enrichments.inputHash(synced), at = at + 120_000L)).subSteps.map { it.title })
        // Taken back: the enrichment's again, the tick on the first kept by its name.
        val back = synced.withMine(Mine.NONE)
        assertEquals(listOf("Find the clip" to true, "Upload" to false, "Link it" to false), back.subSteps.map { it.title to it.done })
        // Never over a deck's steps, which are its cards.
        val deck = task("deck", null, source = Source.Anki).copy(derived = true, subSteps = listOf(SubStep("1.1", 10)))
        assertEquals(listOf("1.1"), deck.withMine(mineOf(steps = listOf(OwnStep("All", 10)))).subSteps.map { it.title })
    }

    @Test
    fun `a name for a source's task is laid over its own, which a sync keeps beneath it, and isn't new content to read`() {
        val at = Fixtures.at("2026-10-12T17:00")
        val vectors = task("Vectors Practice", "2026-10-16T23:59").let { it.copy(sourceValues = it.sourceValues!!.copy(title = it.title)) }
        val hash = Enrichments.inputHash(vectors)
        val rename = Change(ChangeType.Rename, taskId = vectors.id, title = "Vectors practice")
        assertEquals("“Vectors Practice” renamed “Vectors practice”", InstructionRules.describe(rename, mapOf(vectors.id to vectors), LONDON))
        val renamed = vectors.withMine(InstructionRules.taskOverrides(listOf(applied(rename)))[vectors.id]!!)
        assertEquals("Vectors practice", renamed.title)
        // In use, it's said against its source's name.
        assertEquals("“Vectors Practice” renamed “Vectors practice”", InstructionRules.describe(rename, mapOf(vectors.id to renamed), LONDON))
        assertEquals(hash, Enrichments.inputHash(renamed))
        val synced = Merge.apply(listOf(renamed), Source.Teams, listOf(Fetched(vectors.sourceId, "Vectors Practice", Kind.Homework, dueAt = vectors.dueAt)), at).tasks.single()
        assertEquals("Vectors practice", synced.title)
        assertEquals("Vectors Practice", synced.withMine(Mine.NONE).title)
        // One kept from before names were kept has its own taken as its source's when it's first renamed.
        val old = task("Essay", null).copy(sourceValues = SourceValues(Kind.Homework, null, null))
        assertEquals("Essay", old.withMine(mineOf(title = "Big essay")).withMine(Mine.NONE).title)
        // Read from Claude: a name it gives; none, or for a task not listed, isn't taken.
        val given = InstructionAnswers.Given("Rename", taskId = vectors.id, title = " Vectors practice ")
        assertEquals(rename, InstructionAnswers.change(given, mapOf(vectors.id to vectors), emptyMap(), at, LONDON))
        assertNull(InstructionAnswers.change(given.copy(title = " "), mapOf(vectors.id to vectors), emptyMap(), at, LONDON))
        assertEquals("the new name is missing", InstructionAnswers.problem(given.copy(title = ""), mapOf(vectors.id to vectors), emptyMap()))
    }

    @Test
    fun `a name for a task of your own is made on it, and put back by its card's Undo`() {
        val own = OwnTaskRules.create(OwnTask(title = "Essay", minutes = 60), "e", now)
        val rename = Change(ChangeType.Rename, taskId = own.id, title = "Philosophy essay")
        assertEquals(listOf(rename), OwnTaskRules.madeOn(listOf(own), listOf(rename)))
        val renamed = OwnTaskRules.changed(own, rename)
        assertEquals("Philosophy essay", renamed.title)
        assertEquals("Philosophy essay", renamed.sourceValues?.title)
        val back = OwnTaskRules.restored(OwnTaskRules.draftOf(renamed), OwnTaskRules.draftOf(own), listOf(rename))
        assertEquals("Essay", back.title)
    }

    @Test
    fun `a day off taken back leaves the school calendar as it was, unless it's been deleted since`() {
        val before = SchoolCalendar(noSchool = listOf(NoSchool("2026-10-26", "2026-10-27", "Half term")))
        val after = before.with(NoSchool("2026-10-28", "2026-10-30")).with(HalfDay("2026-10-23", 750))
        assertEquals(before, after.undone(before, after))
        // A day off of yours added since stays; one it added that you've deleted since: not taken back.
        val more = after.with(NoSchool("2026-12-21", "2026-12-21"))
        assertEquals(before.with(NoSchool("2026-12-21", "2026-12-21")), more.undone(before, after))
        assertNull(after.without(after.noSchool.first()).undone(before, after))
    }
}
