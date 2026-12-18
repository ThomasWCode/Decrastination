package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Note
import com.thomaswcode.decrastination.core.NoteScope
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.SetBy
import com.thomaswcode.decrastination.core.yours
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.sync.protocol.TickBlock
import com.thomaswcode.decrastination.sync.protocol.TakeBackQuick
import java.time.LocalDate
import com.thomaswcode.decrastination.data.TaskTimer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A task's sheet as the website gets it (W-14): what can be done comes ready made, and in mirror mode nothing can. */
class TaskViewTest {

    @Test
    fun `a later instruction removes the quick undo until it is taken back`() {
        val source = task()
        val change = Change(ChangeType.DueBy, taskId = source.id, time = now)
        val quick = Instruction("first", "A date", About(taskId = source.id), now, InstructionStatus.Applied, changes = listOf(change), quick = true)
        val later = quick.copy(id = "later", at = now + 1, quick = false)
        fun undo(vararg instructions: Instruction) = view(source, applied = instructions.toList()).fields.single { it.kind == TaskAsk.DUE }.undo
        assertEquals(TakeBackQuick(source.id, ChangeType.DueBy), undo(quick)?.action)
        assertNull(undo(quick, later))
        assertNull(undo())
    }

    private val now = Fixtures.at("2026-10-12T17:00")

    private fun task(id: String = "a", due: String? = "2026-10-20T12:00", source: Source = Source.Teams, status: Status = Status.Open, steps: List<SubStep> = emptyList(), kind: Kind = Kind.Homework) = TaskItem(
        id = "${source.name.lowercase()}:$id", source = source, sourceId = id, title = "The $id", dueAt = due?.let { Fixtures.at(it) }, kind = kind,
        sourceEffortMin = 30, firstSeenAt = now, lastSeenAt = now, status = status, subSteps = steps, doneAt = if (status == Status.Done) now else null,
    )

    private fun view(task: TaskItem, writable: Boolean = true, applied: List<Instruction> = emptyList(), notes: List<Note> = emptyList(), timer: TaskTimer? = null): TaskView =
        TaskViews.of(task, mapOf(task.id to task), Settings(), applied, notes, now, LONDON, writable, timer)

    private fun TaskView.labels() = actions.map { it.label }

    @Test
    fun `a source's open task can be timed and called not a task, which asks first`() {
        val sheet = view(task())
        assertEquals(listOf("Start", "Help me start", "Not a task"), sheet.labels())
        assertEquals(TaskAsk.SESSION, sheet.actions[0].ask?.kind)
        assertEquals("Not a task?", sheet.actions.last().confirm)
        assertNull(sheet.edit, "only yours goes to the form")
    }

    @Test
    fun `one of your own can be finished, placed and deleted, and goes to the form`() {
        val sheet = view(task(source = Source.Own))
        assertEquals(listOf("Start", "Help me start", "All of it done", "Not a task", "Home only", "Delete"), sheet.labels())
        assertEquals("Delete “The a”?", sheet.actions.last().confirm)
        assertEquals("a", sheet.edit?.sourceId)
        assertEquals("You can do this task anywhere.", sheet.where)
    }

    @Test
    fun `yours done can be opened again, and nothing else`() {
        val sheet = view(task(source = Source.Own, status = Status.Done))
        assertEquals(listOf("Not done", "Delete"), sheet.labels())
        assertNull(sheet.edit)
        assertFalse(sheet.notable)
        assertTrue(sheet.fields.none { it.changes })
    }

    @Test
    fun `in mirror mode it's all there to read, and there's nothing to press`() {
        val sheet = view(task(source = Source.Own, steps = listOf(SubStep("First", 15))), writable = false, notes = listOf(Note("n", "Bring the book", now, By.You, taskId = "own:a")))
        assertTrue(sheet.actions.isEmpty())
        assertFalse(sheet.notable)
        assertNull(sheet.edit)
        assertNull(sheet.where)
        assertTrue(sheet.fields.none { it.changes || it.undo != null })
        assertNull(sheet.steps.single().tick)
        assertNull(sheet.notes.single().delete)
        assertEquals("The a", sheet.title)
        assertTrue(sheet.notes.single().line.contains("Bring the book"), "what it says is all still there")
    }

    @Test
    fun `its fields say what they do, an event by its time alone`() {
        assertEquals(listOf(TaskAsk.DUE, TaskAsk.START_BY, TaskAsk.MINUTES, TaskAsk.START), view(task()).fields.map { it.kind })
        val startBy = view(task()).fields.first { it.kind == TaskAsk.START_BY }
        assertFalse(startBy.changes, "a start-by day is shown, never given")
        assertTrue(startBy.note!!.endsWith("left at your pace, at an hour a day"))
        val event = view(task(source = Source.Own, kind = Kind.Event)).fields.single()
        assertEquals("When", event.label)
        assertTrue(event.changes)
        assertFalse(view(task(kind = Kind.Event)).fields.single().changes, "a source's event says its own time")
    }

    @Test
    fun `a value of yours can be cleared, and a quick change on a source's undone`() {
        val own = view(task(source = Source.Own)).fields.first { it.kind == TaskAsk.DUE }
        assertEquals("Clear", own.undo?.label)
        assertEquals(TaskAsk(TaskAsk.CLEAR_DUE), own.undo?.ask)
        assertNull(own.undo?.action, "asked of the task as it is, not sent as a copy of it")
        val source = task()
        val quick = Instruction("i", "Due Friday (set in Tasks)", About(taskId = source.id), now, InstructionStatus.Applied, changes = listOf(Change(ChangeType.DueBy, taskId = source.id, time = now)), quick = true)
        val undo = view(source, applied = listOf(quick)).fields.first { it.kind == TaskAsk.DUE }.undo
        assertEquals("Undo", undo?.label)
        assertEquals(TakeBackQuick(source.id, ChangeType.DueBy), undo?.action)
        assertNull(view(source).fields.first { it.kind == TaskAsk.DUE }.undo, "with nothing of yours on it, there's nothing to undo")
    }

    @Test
    fun `a task with no steps has a timer on the task, Stop saying its time while it runs (D-112)`() {
        val task = task()
        val start = view(task).actions.first()
        assertEquals("Start", start.label)
        assertEquals(TaskAsk(TaskAsk.SESSION), start.ask)
        val running = TaskTimer(task.id, null, null, "The a", 30, now - 600_000L)
        val stop = view(task, timer = running).actions.first()
        assertEquals("Stop (20 min left)", stop.label)
        assertEquals(StopSession(running.sessionId), stop.action)
        assertEquals("Start", view(task, timer = running.copy(stoppedAt = now)).actions.first().label, "stopped, it can be started again")
        assertEquals("Start", view(task, timer = running.copy(taskId = "teams:other")).actions.first().label, "and one on another task isn't this one's")
    }

    @Test
    fun `a step still to do can be ticked by hand, but not an Anki deck's`() {
        val task = task().copy(subSteps = listOf(SubStep("First", 10, done = true), SubStep("Second", 20)))
        assertEquals(listOf(null, TickBlock(task.id, 1, "Second")), view(task).steps.map { it.tick })
        val deck = task(source = Source.Anki).copy(subSteps = listOf(SubStep("Cards", 20)))
        assertNull(view(deck).steps.single().tick)
    }

    @Test
    fun `a task with steps has a timer on each still to do, not on the task`() {
        val task = task().copy(subSteps = listOf(SubStep("First", 10, done = true), SubStep("Second", 20)))
        val sheet = view(task)
        assertFalse("Start" in sheet.labels())
        assertEquals(listOf(null, "Start"), sheet.steps.map { it.timer?.label })
        assertEquals(TaskAsk(TaskAsk.SESSION, step = 1, stepKey = "Second"), sheet.steps[1].timer?.ask)
        val running = TaskTimer(task.id, 1, "Second", "The a: Second", 30, now - 600_000L)
        assertEquals("Stop (20 min left)", view(task, timer = running).steps[1].timer?.label)
        val both = task.copy(subSteps = listOf(SubStep("First", 10), SubStep("Second", 20)))
        assertEquals(listOf("Start", "Stop (20 min left)"), view(both, timer = running).steps.map { it.timer?.label }, "the other's still to start")
        assertNull(view(task, writable = false).steps[1].timer, "and none while mirroring")
    }

    @Test
    fun `both sheets share explicit minutes and preserve Stop on hidden work`() {
        val work = task(steps = listOf(SubStep("First", 30), SubStep("Second", 30))).yours(minutes = 120)
        assertEquals(listOf("First (1 h)", "Second (1 h)"), view(work).steps.map { it.line })
        val hidden = work.copy(mine = work.mine.copy(notATask = SetBy(true, By.You)))
        val running = TaskTimer(work.id, 0, "First", "The a: First", 60, now)
        assertTrue(view(hidden).steps.all { it.timer == null })
        assertEquals(StopSession(running.sessionId), view(hidden, timer = running).steps.first().timer?.action)
        val whole = hidden.copy(subSteps = emptyList())
        assertFalse("Start" in view(whole).labels())
        assertEquals(StopSession(running.sessionId), view(whole, timer = running.copy(stepIndex = null)).actions.first().action)
        assertEquals(running.sessionId, view(task("other"), timer = running).actions.first().ask?.expected)
    }

    @Test
    fun `a standing note says it goes from every task it's for`() {
        val standing = Note("n", "On sheets", now, By.You, scope = NoteScope(source = Source.Teams))
        assertEquals("Delete the note for every task from Teams?", view(task(), notes = listOf(standing)).notes.single().delete?.confirm)
        val own = Note("m", "Bring the book", now, By.You, taskId = "teams:a")
        assertNull(view(task(), notes = listOf(own)).notes.single().delete?.confirm, "one on this task alone goes at a tap")
    }

}
