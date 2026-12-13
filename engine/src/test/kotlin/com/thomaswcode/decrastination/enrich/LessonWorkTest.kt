package com.thomaswcode.decrastination.enrich

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.calendar.AppEvents
import com.thomaswcode.decrastination.calendar.DeadlineEvents
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Mine
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.SetBy
import com.thomaswcode.decrastination.core.SetSteps
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.StartBy
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.enriched
import com.thomaswcode.decrastination.core.withEnrichment
import com.thomaswcode.decrastination.data.LessonMigration
import com.thomaswcode.decrastination.data.Migration
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.felix.ChatPrompts
import com.thomaswcode.decrastination.felix.FelixHarness
import com.thomaswcode.decrastination.felix.FelixPrompts
import com.thomaswcode.decrastination.felix.FelixWords
import com.thomaswcode.decrastination.felix.WeekNote
import com.thomaswcode.decrastination.sync.protocol.AddOwnChange
import com.thomaswcode.decrastination.sync.protocol.TakeBackQuick
import com.thomaswcode.decrastination.views.TaskViews
import com.thomaswcode.decrastination.widget.WidgetModel
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Work done in its lesson (D-196): read so from an assignment's text, a step at a time; left out of what's due and what's to
 * start until its day, in Felix's lists, the widget and the calendar; said once; and yours to overrule.
 */
class LessonWorkTest {
    /** Friday 9 October 2026, 17:00. */
    private val now = Fixtures.at("2026-10-09T17:00")

    private fun task(id: String, due: String, steps: List<SubStep> = emptyList(), title: String = "Cover work", kind: Kind = Kind.Homework) = TaskItem(
        id = "teams:$id", source = Source.Teams, sourceId = id, title = title, kind = kind, dueAt = Fixtures.at(due), sourceEffortMin = 50,
        detail = "In the lesson, work through the questions on the sheet.", firstSeenAt = now, lastSeenAt = now, subSteps = steps, sourceValues = SourceValues(kind, Fixtures.at(due)),
    )

    private val inClass = listOf(SubStep("The questions on the sheet", 50, inLesson = true))
    private val mixed = listOf(SubStep("Finish the summary table", 25), SubStep("The questions on the sheet", 50, inLesson = true))

    @Test
    fun `a reading says which of an assignment's steps are done in a lesson, and a block of another reading never is`() {
        val answer = """{"subSteps":[{"title":"Finish the summary table on page 52","minutes":25,"ankiSections":[],"where":"home","from":null,"due":null,"anyOrder":false,"inLesson":false},{"title":"Bonding questions on the sheet","minutes":50,"ankiSections":[],"where":"anywhere","from":null,"due":null,"anyOrder":true,"inLesson":true}],"effortMin":75,"ankiSections":[],"testDate":null,"question":null,"reason":"In the lesson, work through the bonding questions","summary":""}"""
        val read = ReadingAnswers.parse(Enrichments.Job.Assignment, answer, task("a", "2026-10-13T14:10"), "claude-opus-5-5", now, LONDON)!!
        assertEquals(listOf(false, true), read.subSteps!!.map { it.inLesson })
        // Laid on its task: homework among its steps, so not lesson work as a whole.
        val laid = task("a", "2026-10-13T14:10").copy(enrichment = read, subSteps = read.subSteps!!)
        assertFalse(laid.inLesson)
        assertTrue(laid.copy(subSteps = laid.subSteps.map { if (it.inLesson) it else it.copy(done = true) }).inLesson, "once its homework's done, what's left is the lesson's")
        // The prompt asks for it of an assignment alone, plainly, and the schema has it there alone.
        assertTrue("Each step's inLesson is true only where the instructions plainly say" in ReadingPrompts.system(Enrichments.Job.Assignment))
        fun schema(job: Enrichments.Job) = ReadingPrompts.schemaJson(job).toString()
        assertTrue("inLesson" in schema(Enrichments.Job.Assignment) && "inLesson" !in schema(Enrichments.Job.Email) && "inLesson" !in schema(Enrichments.Job.Effort))
        assertEquals(11, ReadingPrompts.VERSION)
    }

    @Test
    fun `your word is over the reading's either way, and comes from a change of its own`() {
        val applied = listOf(
            Instruction("i1", "it's homework", About(taskId = "teams:a"), now, InstructionStatus.Applied, changes = listOf(Change(ChangeType.Homework, taskId = "teams:a")), appliedAt = now),
            Instruction("i2", "done in class", About(taskId = "teams:b"), now, InstructionStatus.Applied, changes = listOf(Change(ChangeType.InLesson, taskId = "teams:b")), appliedAt = now, by = By.Felix),
        )
        val mine = InstructionRules.taskOverrides(applied)
        assertEquals(SetBy(false, By.You) to SetBy(true, By.Felix), mine.getValue("teams:a").inLesson to mine.getValue("teams:b").inLesson)
        val a = task("a", "2026-10-13T14:10", inClass)
        assertTrue(a.inLesson && a.lessonAhead(now))
        assertFalse(a.copy(mine = mine.getValue("teams:a")).inLesson)
        assertTrue(task("b", "2026-10-13T14:10").copy(mine = mine.getValue("teams:b")).inLesson)
        // Once its date's gone by it's overdue like any other.
        assertFalse(a.lessonAhead(Fixtures.at("2026-10-13T15:00")))
        // Claude's change is taken for a task, never for an event.
        val tasks = listOf(a, task("e", "2026-10-13T14:10", kind = Kind.Event)).associateBy { it.id }
        fun given(type: String, id: String) = InstructionAnswers.change(InstructionAnswers.Given(type, taskId = id), tasks, now, LONDON)
        assertEquals(Change(ChangeType.Homework, taskId = "teams:a"), given("Homework", "teams:a"))
        assertEquals(Change(ChangeType.InLesson, taskId = "teams:a"), given("InLesson", "teams:a"))
        assertNull(given("InLesson", "teams:e"))
        assertTrue("- Homework: a task the list marks as done in its lesson is homework after all" in InstructionPrompts.CHANGE_TYPES && "- InLesson: " in InstructionPrompts.CHANGE_TYPES)
        assertEquals("“Cover work”: homework, to do before its date", InstructionRules.describe(Change(ChangeType.Homework, taskId = "teams:a"), tasks, LONDON))
    }

    @Test
    fun `Felix is told of it on its day alone, as what it is, and never as work to start`() {
        // Due Monday: on Friday, and on Sunday when it's "tomorrow", it isn't due soon; on Monday morning it's said as the lesson's.
        val lesson = task("a", "2026-10-12T14:10", inClass)
        val essay = task("b", "2026-10-12T08:30", title = "Essay")
        val sunday = Fixtures.at("2026-10-11T08:30")
        assertEquals(listOf("Essay, due Mon 12 Oct, 08:30"), FelixPrompts.dueSoon(listOf(lesson, essay), sunday, LONDON))
        val monday = Fixtures.at("2026-10-12T07:00")
        assertEquals(listOf("Essay, due Mon 12 Oct, 08:30", "Cover work, done in today's lesson, not homework"), FelixPrompts.dueSoon(listOf(lesson, essay), monday, LONDON))
        // Nothing to start, so never late and never today's to start.
        assertTrue(WeekNote.lateStarts(listOf(lesson), Calibration(), sunday, LONDON).isEmpty() && WeekNote.startsToday(listOf(lesson), Calibration(), sunday, LONDON).isEmpty())
        // The week's note says its day, and no day to start by.
        assertEquals(listOf("Cover work, done in its lesson on Mon 12 Oct, not homework"), WeekNote.ahead(listOf(lesson), Calibration(), LocalDate.parse("2026-10-05"), now, LONDON))
        // The chat's list marks it, with no start-by day, and its step.
        val context = ChatPrompts.context(listOf(lesson, essay), emptyList(), emptyList(), now, LONDON)
        val line = context.lines().single { it.startsWith("- teams:a |") }
        assertTrue("Mon 12 Oct 2026 14:10, done in its lesson then, not homework |" in line && "start by" !in line, line)
        assertTrue("step 0: The questions on the sheet (50 min), done in the lesson" in context && "start by" in context.lines().single { it.startsWith("- teams:b |") }, context)
        assertTrue("Work the list marks as done in its lesson" in ChatPrompts.system())
    }

    @Test
    fun `the calendar has one event for it, on its day, and the two before are taken out once it's read so`() {
        val homework = task("a", "2026-10-12T14:10")
        val before = DeadlineEvents.desired(listOf(homework), now, LONDON)
        assertEquals(listOf("DUE 2 DAYS 14:10: Cover work", "DUE TOMORROW 14:10: Cover work", "DUE TODAY 14:10: Cover work"), before.map { it.desired.title })
        val after = DeadlineEvents.desired(listOf(homework.copy(subSteps = inClass)), now, LONDON)
        assertEquals(listOf("IN LESSON TODAY: Cover work" to LocalDate.parse("2026-10-12")), after.map { it.desired.title to it.day })
        assertEquals("Teams. Done in the lesson on Mon 12 Oct.", after.single().desired.description)
        // Written before as three: the day's own renamed in place, the other two deleted.
        val existing = before.mapIndexed { i, e -> AppEvents.Existing(i + 1L, e.desired.uri, e.desired.start, e.desired.end, e.desired.title, e.desired.description) }
        val diff = DeadlineEvents.diff(after, existing, LocalDate.parse("2026-10-09"), now)
        assertEquals(Triple(0, listOf(3L), listOf(1L, 2L)), Triple(diff.inserts.size, diff.updates.map { it.first }, diff.deletes.sorted()))
        // Homework among its steps keeps all three, and so does one you've said is homework.
        assertEquals(3, DeadlineEvents.desired(listOf(homework.copy(subSteps = mixed)), now, LONDON).size)
    }

    @Test
    fun `the widget lists it on its day alone, with no time to be done by`() {
        val friday = WidgetModel.from(TaskState(listOf(task("a", "2026-10-10T14:10", inClass), task("b", "2026-10-10T08:30", title = "Essay"))), now, LONDON)
        assertEquals(listOf("Essay"), friday.list.filterIsInstance<WidgetModel.Line>().map { it.text })
        assertEquals("1 tomorrow", friday.summary)
        val onTheDay = WidgetModel.from(TaskState(listOf(task("a", "2026-10-10T14:10", inClass))), Fixtures.at("2026-10-10T08:00"), LONDON)
        assertEquals(listOf("Cover work" to WidgetModel.IN_CLASS), onTheDay.list.filterIsInstance<WidgetModel.Line>().map { it.text to it.due })
    }

    @Test
    fun `its sheet says so, with your word against it, and that word's undo`() {
        val lesson = task("a", "2026-10-12T14:10", inClass)
        val field = TaskViews.lesson(lesson, emptyList(), changeable = true)!!
        assertEquals(Triple("Lesson work", "Done in its lesson, as its text says", "It's homework"), Triple(field.label, field.says, field.undo?.label))
        assertEquals(Change(ChangeType.Homework, taskId = "teams:a"), (field.undo!!.action as AddOwnChange).change)
        assertNull(TaskViews.lesson(lesson, emptyList(), changeable = false)!!.undo)
        // Said homework by a quick change of yours: its Undo, and nothing once Claude's change is what's in force.
        val quick = Instruction("q", "Homework", About(taskId = "teams:a"), now, InstructionStatus.Applied, changes = listOf(Change(ChangeType.Homework, taskId = "teams:a")), quick = true)
        val said = lesson.copy(mine = lesson.mine.copy(inLesson = SetBy(false, By.You)))
        assertEquals(TakeBackQuick("teams:a", ChangeType.Homework), TaskViews.lesson(said, listOf(quick), changeable = true)!!.undo!!.action)
        assertNull(TaskViews.lesson(said, emptyList(), changeable = true))
        assertNull(TaskViews.lesson(task("b", "2026-10-12T14:10"), emptyList(), changeable = true))
        // Homework with a lesson's step among it: the step is named, with the same word against it; nothing once that step's done.
        val some = TaskViews.lesson(task("c", "2026-10-12T14:10", mixed), emptyList(), changeable = true)!!
        assertEquals(Triple("“The questions on the sheet” is done in its lesson, as its text says", "Not counted in the day to start by.", "It's homework"), Triple(some.says, some.note, some.undo?.label))
        assertEquals("2 steps are done in a lesson, as its text says", TaskViews.lesson(task("d", "2026-10-12T14:10", mixed + SubStep("The practical", 30, inLesson = true)), emptyList(), changeable = true)!!.says)
        assertNull(TaskViews.lesson(task("c", "2026-10-12T14:10", mixed.map { it.copy(done = it.inLesson) }), emptyList(), changeable = true))
    }

    @Test
    fun `lesson work split another way by you or Felix is still the lesson's, and a mixed task's new steps are homework`() {
        fun read(steps: String, minutes: Int) = ReadingAnswers.parse(Enrichments.Job.Assignment, """{"subSteps":[$steps],"effortMin":$minutes,"ankiSections":[],"testDate":null,"question":null,"reason":"In the lesson","summary":""}""", task("a", "2026-10-13T14:10"), "claude-opus-5-5", now, LONDON)!!
        fun step(title: String, inLesson: Boolean) = """{"title":"$title","minutes":25,"ankiSections":[],"where":"anywhere","from":null,"due":null,"anyOrder":true,"inLesson":$inLesson}"""
        val yours = Mine(steps = SetSteps(listOf(OwnStep("Questions 1 to 5", 20), OwnStep("Questions 6 to 10", 30)), By.Felix))
        val whole = task("a", "2026-10-13T14:10").withEnrichment(read(step("The questions on the sheet", true), 25))
        assertTrue(whole.inLesson)
        val split = whole.copy(mine = yours).enriched()
        assertEquals(listOf("Questions 1 to 5" to true, "Questions 6 to 10" to true), split.subSteps.map { it.title to it.inLesson })
        assertTrue(split.inLesson && split.lessonAhead(now) && StartBy.day(split, Calibration(), now, LONDON) == null)
        // Said to be homework, it's homework, split or not.
        assertFalse(split.copy(mine = yours.copy(inLesson = SetBy(false, By.You))).enriched().inLesson)
        // Homework among the reading's steps: which of the new ones are the lesson's can't be told, so none is.
        val some = task("a", "2026-10-13T14:10").withEnrichment(read(step("Finish the table", false) + "," + step("The questions on the sheet", true), 50)).copy(mine = yours).enriched()
        assertEquals(listOf(false, false), some.subSteps.map { it.inLesson })
    }

    @Test
    fun `it's said once in the chat, about its task, with the reply that makes it homework`() = runBlocking {
        FelixHarness(start = "2026-10-09T17:00").use { felix ->
            val lesson = task("a", "2026-10-12T14:10", inClass)
            felix.looks.lessonRead(lesson)
            felix.looks.lessonRead(lesson)
            val said = felix.stores.chat.value.messages.single()
            assertEquals("I've read “Cover work” as work for the lesson on Mon, so it isn't listed as homework before then.", said.text)
            assertTrue(said.byApp && said.kind == MessageKind.Note && said.about.taskId == "teams:a" && said.suggestedReplies == listOf(FelixWords.LESSON_HOMEWORK))
            assertEquals("I've read “Cover work” as work for the lesson tomorrow, so it isn't listed as homework before then.", FelixWords.lessonWork("Cover work", "tomorrow"))
        }
    }

    @Test
    fun `every store that holds a task or a change is raised, nothing in it changed`() {
        for ((migration, from) in listOf(LessonMigration.TASKS to 7, LessonMigration.INSTRUCTIONS to 8, LessonMigration.CHAT to 20, LessonMigration.ARCHIVE to 19, LessonMigration.OUTBOX to 4)) {
            val file = JsonObject(mapOf("version" to JsonPrimitive(from), "kept" to JsonPrimitive("as it was")))
            val moved = migration.apply(file)
            assertEquals(from + 1 to JsonPrimitive("as it was"), Migration.versionOf(moved) to moved["kept"])
        }
    }
}
