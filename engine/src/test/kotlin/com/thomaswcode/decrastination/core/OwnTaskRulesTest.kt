package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.enrich.InstructionAnswers
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.tasks.TaskEdit
import com.thomaswcode.decrastination.ui.DueGroup
import com.thomaswcode.decrastination.ui.Groups
import com.thomaswcode.decrastination.views.TaskAsks
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnTaskRulesTest {

    @Test
    fun `sheet edits validate the whole draft and retain the original editing base`() {
        val original = own(steps = listOf(OwnStep("Draft", 60), OwnStep("Check", 30)))
        fun made(change: Change) = TaskAsks.made(original, change, "Edit")
        fun edit(change: Change): SaveOwnTask = assertIs<SaveOwnTask>(made(change).actions.single())
        val length = edit(Change(ChangeType.Minutes, taskId = original.id, minutes = 180))
        assertEquals(listOf(120, 60), length.task.steps.map { it.minutes })
        assertEquals(TaskEdit.fingerprint(original), length.base)
        val due = Fixtures.at("2026-10-18T12:00")
        assertEquals(due, edit(Change(ChangeType.DueBy, taskId = original.id, time = due)).task.dueAt)
        val earlier = Fixtures.at("2026-10-14T15:30")
        assertEquals(earlier, edit(Change(ChangeType.StartFrom, taskId = original.id, time = earlier)).task.startFrom)
        val invalid = made(Change(ChangeType.StartFrom, taskId = original.id, time = due))
        assertTrue(invalid.actions.isEmpty())
        assertEquals("It can't start after it's due", invalid.why)
    }

    // Monday 12 Oct 2026, 17:00.
    private val now = Fixtures.at("2026-10-12T17:00")

    private fun own(title: String = "UCAS statement", due: String? = "2026-10-16T17:00", minutes: Int = 90, steps: List<OwnStep> = emptyList(), from: String? = null) =
        OwnTaskRules.create(OwnTask(title = title, dueAt = due?.let(Fixtures::at), startFrom = from?.let(Fixtures::at), minutes = minutes, steps = steps), "u1", now)

    private fun teams(id: String, due: String?, effort: Int = 60, steps: List<SubStep> = emptyList()) = TaskItem(
        id = "teams:$id", source = Source.Teams, sourceId = id, title = id, dueAt = due?.let(Fixtures::at), kind = Kind.Homework,
        sourceEffortMin = effort, subSteps = steps, firstSeenAt = now, lastSeenAt = now,
        sourceValues = SourceValues(Kind.Homework, due?.let(Fixtures::at), null),
    )

    private fun applied(vararg changes: Change) = Instruction("i", "words", at = now, state = InstructionStatus.Applied, changes = changes.toList(), appliedAt = now)

    // --- Your own tasks ---

    @Test
    fun `one of your own is made as a source's task would be, with you as its source`() {
        val task = own()
        assertEquals("own:u1", task.id)
        assertEquals(Source.Own, task.source)
        assertEquals(Fixtures.at("2026-10-16T17:00"), task.dueAt)
        assertEquals(90, task.effortMin)
        // What an instruction is laid over, and comes back to.
        assertEquals(SourceValues(Kind.Homework, Fixtures.at("2026-10-16T17:00"), null, "UCAS statement"), task.sourceValues)
        assertTrue(task.isOpen)
        // Your minutes are planned as you gave them.
        assertTrue(task.yourMinutes)
    }

    @Test
    fun `with steps, its minutes are theirs together, and an event takes none`() {
        val stepped = own(steps = listOf(OwnStep("Draft", 60), OwnStep("Redraft", 45)))
        assertEquals(105, stepped.effortMin)
        assertEquals(listOf("Draft", "Redraft"), stepped.subSteps.map { it.title })
        val event = OwnTaskRules.create(OwnTask(title = "Dentist", kind = Kind.Event, dueAt = Fixtures.at("2026-10-14T16:00"), minutes = 30), "e1", now)
        assertEquals(0, event.effortMin)
    }

    @Test
    fun `what the form won't take is said`() {
        assertEquals("It needs a name", OwnTaskRules.problem(OwnTask(title = " ")))
        assertEquals("An event needs its date and time", OwnTaskRules.problem(OwnTask(title = "Party", kind = Kind.Event)))
        assertTrue(OwnTaskRules.problem(OwnTask(title = "x", minutes = 0))!!.startsWith("Its minutes"))
        assertEquals("It can't start after it's due", OwnTaskRules.problem(OwnTask(title = "x", dueAt = now, startFrom = now + 1)))
        assertNull(OwnTaskRules.problem(OwnTask(title = "x", minutes = 45)))
    }

    @Test
    fun `changed in the form, it keeps the work done on it and its steps done`() {
        val stepped = own(steps = listOf(OwnStep("Draft", 60), OwnStep("Redraft", 45)))
        val worked = stepped.copy(workedMin = 60, subSteps = stepped.subSteps.mapIndexed { i, s -> if (i == 0) s.copy(done = true) else s })
        val edited = OwnTaskRules.edited(worked, OwnTaskRules.draftOf(worked).copy(title = "Personal statement", dueAt = Fixtures.at("2026-10-20T17:00")))
        assertEquals("Personal statement", edited.title)
        assertEquals(Fixtures.at("2026-10-20T17:00"), edited.dueAt)
        assertEquals(60, edited.workedMin)
        assertEquals(listOf(true, false), edited.subSteps.map { it.done })
        assertEquals(now, edited.firstSeenAt)
    }

    @Test
    fun `an instruction's date, start or minutes is made on one of your own, minutes scaling its steps`() {
        fun applied(task: TaskItem, change: Change): TaskItem {
            val draft = checkNotNull(OwnTaskRules.draftWithAll(task, listOf(change)))
            assertNull(OwnTaskRules.problem(draft))
            return OwnTaskRules.edited(task, draft)
        }
        val stepped = own(steps = listOf(OwnStep("Draft", 60), OwnStep("Redraft", 30)))
        val due = applied(stepped, Change(ChangeType.DueBy, taskId = stepped.id, time = Fixtures.at("2026-10-18T12:00")))
        assertEquals(Fixtures.at("2026-10-18T12:00"), due.dueAt)
        assertEquals(Fixtures.at("2026-10-18T12:00"), due.sourceValues?.dueAt)
        val longer = applied(stepped, Change(ChangeType.Minutes, taskId = stepped.id, minutes = 180))
        assertEquals(listOf(120, 60), longer.subSteps.map { it.minutes })
        assertEquals(180, longer.effortMin)
        // Minutes that don't divide evenly still come to exactly yours.
        val three = own(steps = listOf(OwnStep("a", 10), OwnStep("b", 10), OwnStep("c", 10)))
        assertEquals(100, applied(three, Change(ChangeType.Minutes, taskId = three.id, minutes = 100)).effortMin)
        val started = applied(stepped, Change(ChangeType.StartFrom, taskId = stepped.id, time = Fixtures.at("2026-10-14T00:00")))
        assertEquals(Fixtures.at("2026-10-14T00:00"), started.notBefore)
        // Starting after it's due isn't made: the task is as it was.
        val late = Change(ChangeType.StartFrom, taskId = stepped.id, time = Fixtures.at("2026-10-30T00:00"))
        assertEquals(emptyList(), OwnTaskRules.madeOn(listOf(stepped), listOf(late)))
    }

    @Test
    fun `undoing a card puts back only what it changed`() {
        val was = OwnTask(title = "Essay", dueAt = Fixtures.at("2026-10-16T17:00"), minutes = 60)
        // Since the card moved the due date, another changed the minutes.
        val moved = Change(ChangeType.DueBy, taskId = "own:u1", time = Fixtures.at("2026-10-20T17:00"))
        val now = was.copy(dueAt = Fixtures.at("2026-10-20T17:00"), minutes = 90)
        val back = OwnTaskRules.restored(now, was, listOf(moved))
        assertEquals(Fixtures.at("2026-10-16T17:00"), back.dueAt)
        assertEquals(90, back.minutes)
        // Moved again since, by you: your date stands.
        val again = now.copy(dueAt = Fixtures.at("2026-10-21T17:00"))
        assertEquals(Fixtures.at("2026-10-21T17:00"), OwnTaskRules.restored(again, was, listOf(moved)).dueAt)
    }

    @Test
    fun `a split undone puts back the steps it replaced, unless they've been changed since`() {
        val was = OwnTask(title = "Essay", minutes = 90, steps = listOf(OwnStep("Write it", 90)))
        val split = Change(ChangeType.Steps, taskId = "own:u1", steps = listOf(OwnStep("Plan", 15), OwnStep("Draft", 60), OwnStep("Check", 15)))
        val now = was.copy(minutes = 90, steps = split.steps!!)
        assertEquals(was.steps, OwnTaskRules.restored(now, was, listOf(split)).steps)
        val since = now.copy(steps = listOf(OwnStep("Plan", 20), OwnStep("Draft", 70)), minutes = 90)
        assertEquals(since.steps, OwnTaskRules.restored(since, was, listOf(split)).steps)
        // A later card that changed only a step's mark (D-109) is a change since too: undoing the split leaves it.
        val marked = now.copy(steps = now.steps.mapIndexed { i, s -> if (i == 2) s.copy(anyOrder = true) else s })
        assertEquals(marked.steps, OwnTaskRules.restored(marked, was, listOf(split)).steps)
        // A later card that replaced the split: undoing the split first leaves it what the split replaced.
        assertEquals(was.steps, OwnTaskRules.relayered(now, listOf(split), was).steps)
    }

    @Test
    fun `undoing two cards in the opposite order leaves neither's value`() {
        val friday = OwnTask(title = "Essay", dueAt = Fixtures.at("2026-10-16T17:00"))
        val toSunday = Change(ChangeType.DueBy, taskId = "own:u1", time = Fixtures.at("2026-10-18T17:00"))
        val toMonday = Change(ChangeType.DueBy, taskId = "own:u1", time = Fixtures.at("2026-10-19T17:00"))
        val sunday = friday.copy(dueAt = toSunday.time)
        val monday = friday.copy(dueAt = toMonday.time)
        // Card A (Friday to Sunday) undone first: Monday stands, and B now replaced Friday.
        assertEquals(monday, OwnTaskRules.restored(monday, friday, listOf(toSunday)))
        val bWas = OwnTaskRules.relayered(sunday, listOf(toSunday), friday)
        assertEquals(friday.dueAt, bWas.dueAt)
        // Then card B: back to Friday, not A's Sunday.
        assertEquals(friday.dueAt, OwnTaskRules.restored(monday, bWas, listOf(toMonday)).dueAt)
    }

    @Test
    fun `fewer minutes than one of yours has steps is refused, saying why`() {
        val three = own(steps = listOf(OwnStep("a", 10), OwnStep("b", 10), OwnStep("c", 10)))
        val two = listOf(Change(ChangeType.Minutes, taskId = three.id, minutes = 2))
        assertEquals("It would leave “UCAS statement” as it can't be: its 3 steps need at least a minute each", OwnTaskRules.problemWith(listOf(three), two))
        assertEquals(emptyList(), OwnTaskRules.madeOn(listOf(three), two))
        assertNull(OwnTaskRules.draftWithAll(three, two))
    }

    @Test
    fun `step ids keep work on the same repeated title even if positions are stale`() {
        val original = own(steps = listOf(OwnStep("Review", 20, id = "first"), OwnStep("Review", 30, id = "second")))
        val edited = OwnTaskRules.draftOf(original).copy(title = "New name", fromForm = true)
        val reordered = original.copy(workedMin = 6, subSteps = listOf(
            original.subSteps[1].copy(timedMin = 6), original.subSteps[0].copy(done = true, byHand = true),
        ))
        val result = OwnTaskRules.edited(reordered, edited)
        assertEquals(listOf(true, false), result.subSteps.map { it.done })
        assertEquals(listOf(0, 6), result.subSteps.map { it.timedMin })
    }

    @Test
    fun `in the form, a renamed step keeps its tick, a new one of an old name has none, and where it's done goes on it`() {
        val task = own(steps = listOf(OwnStep("Draft", 60), OwnStep("Redraft", 45)))
        val firstDone = task.copy(subSteps = task.subSteps.mapIndexed { i, s -> if (i == 0) s.copy(done = true) else s })
        // The first renamed, the second needing home, and a new "Draft" after them.
        val draft = OwnTaskRules.draftOf(firstDone).let { d -> d.copy(steps = listOf(d.steps[0].copy(title = "First draft"), d.steps[1].copy(where = "home"), OwnStep("Draft", 20))) }
        val edited = OwnTaskRules.edited(firstDone, draft)
        assertEquals(listOf("First draft" to true, "Redraft" to false, "Draft" to false), edited.subSteps.map { it.title to it.done })
        assertEquals(listOf(null, "home", null), edited.subSteps.map { it.where })
        assertEquals(125, edited.sourceEffortMin)
    }

    @Test
    fun `steps of the same name keep their own ticks through an edit`() {
        val task = own(steps = listOf(OwnStep("Review", 20), OwnStep("Write", 30), OwnStep("Review", 20)))
        val firstDone = task.copy(subSteps = task.subSteps.mapIndexed { i, s -> if (i == 0) s.copy(done = true) else s })
        val edited = OwnTaskRules.edited(firstDone, OwnTaskRules.draftOf(firstDone).copy(title = "Essay"))
        assertEquals(listOf(true, false, false), edited.subSteps.map { it.done })
    }

    @Test
    fun `one of yours with every step ticked opens again with its last step to do`() {
        val stepped = own(steps = listOf(OwnStep("Draft", 60), OwnStep("Redraft", 30)))
        val done = stepped.copy(status = Status.Done, doneAt = now, workedMin = 70, subSteps = stepped.subSteps.map { it.copy(done = true, byHand = true, timedMin = 35) })
        val again = OwnTaskRules.reopened(done)
        assertTrue(again.isOpen)
        assertEquals(listOf(true, false), again.subSteps.map { it.done })
        assertEquals(70, again.workedMin)
        // Each step's timed minutes stay with it, so none is shared out to another.
        assertEquals(listOf(35, 35), again.subSteps.map { it.timedMin })
        // One without steps is just open again.
        assertEquals(Status.Open, OwnTaskRules.reopened(own().copy(status = Status.Done, doneAt = now)).status)
    }

    @Test
    fun `an instruction's changes to one of yours are made together, or not at all with why`() {
        val task = own(due = "2026-10-16T17:00")
        // A start and a due date both later: the start alone would be after the old due date.
        val later = listOf(
            Change(ChangeType.StartFrom, taskId = task.id, time = Fixtures.at("2026-10-20T00:00")),
            Change(ChangeType.DueBy, taskId = task.id, time = Fixtures.at("2026-10-25T17:00")),
        )
        assertNull(OwnTaskRules.problemWith(listOf(task), later))
        assertEquals(later, OwnTaskRules.madeOn(listOf(task), later))
        val made = OwnTaskRules.edited(task, OwnTaskRules.draftWithAll(task, later)!!)
        assertEquals(Fixtures.at("2026-10-20T00:00"), made.notBefore)
        assertEquals(Fixtures.at("2026-10-25T17:00"), made.dueAt)
        // A start after its due date isn't, and says why; another task's changes aren't touched.
        val after = listOf(Change(ChangeType.StartFrom, taskId = task.id, time = Fixtures.at("2026-10-20T00:00")))
        assertEquals("It would leave “UCAS statement” as it can't be: it can't start after it's due", OwnTaskRules.problemWith(listOf(task), after))
        assertEquals(emptyList(), OwnTaskRules.madeOn(listOf(task), after))
        assertNull(OwnTaskRules.problemWith(listOf(task), listOf(Change(ChangeType.DueBy, taskId = "teams:essay", time = now))))
    }

    @Test
    fun `undo is offered only where your quick change is what's in force`() {
        val quick = Instruction("q", "Takes 1 h in all (set in Tasks)", at = now, state = InstructionStatus.Applied, changes = listOf(Change(ChangeType.Minutes, taskId = "teams:essay", minutes = 60)), appliedAt = now, quick = true)
        val claudes = Instruction("c", "it takes 2 hours", at = now, state = InstructionStatus.Applied, changes = listOf(Change(ChangeType.Minutes, taskId = "teams:essay", minutes = 120)), appliedAt = now + 1)
        assertTrue(InstructionRules.quickInForce(listOf(quick), "teams:essay", ChangeType.Minutes))
        assertFalse(InstructionRules.quickInForce(listOf(quick, claudes), "teams:essay", ChangeType.Minutes))
        assertFalse(InstructionRules.quickInForce(listOf(quick), "teams:essay", ChangeType.DueBy))
    }

    // --- Your minutes for any task ---

    @Test
    fun `your minutes for a task are laid over the estimate, and taken back`() {
        val essay = teams("essay", "2026-10-16T09:00", effort = 60)
        val overrides = InstructionRules.taskOverrides(listOf(applied(Change(ChangeType.Minutes, taskId = essay.id, minutes = 150))))
        val longer = essay.withMine(overrides.getValue(essay.id))
        assertEquals(150, longer.effortMin)
        assertEquals(60, longer.appEffortMin)
        assertEquals(60, longer.withMine(Mine.NONE).effortMin)
    }

    @Test
    fun `your minutes aren't scaled by what the app has learned of its own estimates`() {
        val slow = Calibration(multipliers = mapOf("Homework|" to 2.0))
        val essay = teams("essay", "2026-10-16T09:00", effort = 60)
        assertEquals(120.0, essay.remaining(slow.multiplierFor(essay)))
        val mine = essay.yours(minutes = 60)
        assertEquals(60.0, mine.remaining(slow.multiplierFor(mine)))
    }

    @Test
    fun `your minutes for a task with steps scale its steps to add up to them`() {
        val steps = listOf(SubStep("Q1-8", 30), SubStep("Q9-16", 30))
        val mine = teams("prep", "2026-10-16T09:00", steps = steps).yours(minutes = 120)
        assertEquals(listOf(60, 60), mine.plannedStepMinutes(1.0))
    }

    @Test
    fun `your minutes shared over steps add up to exactly yours`() {
        val steps = listOf(SubStep("a", 10), SubStep("b", 10), SubStep("c", 10))
        val mine = teams("prep", "2026-10-30T09:00", steps = steps).yours(minutes = 100)
        assertEquals(listOf(34, 33, 33), mine.plannedStepMinutes(1.0))
        // Fewer minutes than steps can't be given: they couldn't add up to it.
        assertEquals(3..OwnTaskRules.MINUTES.last, OwnTaskRules.minutesFor(mine))
        // A short step beside a long one, the total cut well below them: each its minute first, the total still yours.
        assertEquals(listOf(8, 1, 1), shareOut(10, listOf(100, 1, 1)))
        assertEquals(listOf(9, 1), shareOut(10, listOf(60, 2)))
        assertEquals(listOf(1, 1, 1), shareOut(3, listOf(100, 1, 1)))
        // Steps that already add up to the total are kept as they are.
        assertEquals(listOf(60, 2), shareOut(62, listOf(60, 2)))
        assertEquals(listOf(10, 10, 10), shareOut(30, listOf(10, 10, 10)))
        // Raised, still in proportion: a one-minute step grows with the rest.
        assertEquals(listOf(10, 20), shareOut(30, listOf(1, 2)))
        assertEquals(listOf(10, 20, 30), shareOut(60, listOf(1, 2, 3)))
    }

    @Test
    fun `Claude's minutes for a listed task are read, in range`() {
        val essay = teams("essay", "2026-10-16T09:00")
        fun parse(minutes: Int) = InstructionAnswers.parse(
            """{"understood":true,"question":null,"changes":[{"type":"Minutes","taskId":"teams:essay","afterTaskId":null,"eventKey":null,"eventTime":null,"minutes":$minutes,"date":null,"weekday":null,"time":null,"endTime":null}]}""",
            listOf(essay), now, LONDON,
        )
        assertEquals(Change(ChangeType.Minutes, taskId = "teams:essay", minutes = 45), assertIs<InstructionAnswers.Reading.Changes>(parse(45)).changes.single())
        assertIs<InstructionAnswers.Reading.Unclear>(parse(0))
        assertIs<InstructionAnswers.Reading.Unclear>(parse(100_000))
    }

    @Test
    fun `your minutes read in words`() {
        val essay = teams("essay", "2026-10-16T09:00", effort = 60)
        val change = Change(ChangeType.Minutes, taskId = essay.id, minutes = 90)
        assertEquals("“essay”: takes 1 h 30 min in all (now 1 h)", InstructionRules.describe(change, mapOf(essay.id to essay), LONDON))
        val inUse = essay.yours(minutes = 90)
        assertEquals("“essay”: takes 1 h 30 min in all (the app's estimate: 1 h)", InstructionRules.describe(change, mapOf(essay.id to inUse), LONDON))
    }

    // --- How Work and the widget's list group them ---

    @Test
    fun `tasks are grouped by when they're due, soonest first, this week running to Sunday`() {
        val tasks = listOf(
            teams("late", "2026-10-12T09:00"),
            teams("tonight", "2026-10-12T23:59"),
            teams("tomorrow", "2026-10-13T08:30"),
            teams("friday", "2026-10-16T09:00"),
            teams("sunday", "2026-10-18T20:00"),
            teams("next-week", "2026-10-19T09:00"),
            teams("whenever", null),
            teams("earlier-friday", "2026-10-16T08:00"),
        )
        val groups = Groups.byDue(tasks, now, LONDON)
        assertEquals(
            listOf(
                DueGroup.Overdue to listOf("late"),
                DueGroup.Today to listOf("tonight"),
                DueGroup.Tomorrow to listOf("tomorrow"),
                DueGroup.ThisWeek to listOf("earlier-friday", "friday", "sunday"),
                DueGroup.Later to listOf("next-week"),
                DueGroup.NoDate to listOf("whenever"),
            ),
            groups.map { (g, ts) -> g to ts.map { it.title } },
        )
    }

    @Test
    fun `a date the app or Claude set that has gone by is today's, not overdue`() {
        // Claude's reading of an email, not quoting it, gave this morning (PL-14): a plan, planned again.
        val reading = Enrichment(inputHash = "", by = "claude", at = now, kind = Kind.Admin, deadline = Fixtures.at("2026-10-12T09:00"))
        val email = teams("email", "2026-10-12T09:00").copy(id = "gmail:email", source = Source.Gmail, enrichment = reading)
        val groups = Groups.byDue(listOf(teams("late", "2026-10-12T09:00"), email), now, LONDON)
        assertEquals(listOf(DueGroup.Overdue to listOf("late"), DueGroup.Today to listOf("email")), groups.map { (g, ts) -> g to ts.map { it.title } })
        // A test date Claude read gone by, before Teams' own next Monday: under the real deadline's group.
        val test = teams("prep", "2026-10-09T08:30").copy(sourceValues = SourceValues(Kind.Homework, Fixtures.at("2026-10-19T09:00"), null))
        assertEquals(listOf(DueGroup.Later to listOf("prep")), Groups.byDue(listOf(test), now, LONDON).map { (g, ts) -> g to ts.map { it.title } })
    }

    @Test
    fun `a step made anew in the form after every old one went has no tick, even with an old one's name`() {
        val made = OwnTaskRules.create(OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 40))), "s", now)
        val ticked = made.copy(subSteps = made.subSteps.map { if (it.title == "Plan") it.copy(done = true) else it })
        val anew = OwnTaskRules.edited(ticked, OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 30)), fromForm = true))
        assertEquals(listOf("Plan" to false), anew.subSteps.map { it.title to it.done })
    }

    @Test
    fun `a done step deleted takes its worked minutes with it`() {
        val made = OwnTaskRules.create(OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 30))), "w", now)
        val ticked = made.copy(subSteps = made.subSteps.map { if (it.title == "Plan") it.copy(done = true) else it }, workedMin = 20)
        val draft = OwnTaskRules.draftOf(ticked)
        val left = OwnTaskRules.edited(ticked, draft.copy(steps = draft.steps.drop(1), fromForm = true))
        assertEquals(listOf("Write" to false), left.subSteps.map { it.title to it.done })
        assertEquals(0, left.workedMin)
    }

    @Test
    fun `a step to do deleted takes its own timer's minutes with it, not left for the next step ticked`() {
        val made = OwnTaskRules.create(OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 30))), "w", now)
        val timed = made.copy(subSteps = made.subSteps.map { if (it.title == "Plan") it.copy(timedMin = 25) else it }, workedMin = 25)
        val draft = OwnTaskRules.draftOf(timed)
        val left = OwnTaskRules.edited(timed, draft.copy(steps = draft.steps.drop(1), fromForm = true))
        assertEquals(0, left.workedMin)
        assertEquals(0.0, left.unspentMin(1.0))
    }
}
