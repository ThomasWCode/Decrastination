package com.thomaswcode.decrastination.widget

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.SourceStatus
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.TaskTimer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The widget's list of deadlines (stage 1 of docs/plan_assistant, Q182), and when it's drawn again by itself. */
class WidgetModelTest {
    private val now = Fixtures.at("2026-10-09T17:00")

    private fun task(id: String, due: String?, effort: Int = 40, kind: Kind = Kind.Homework) = TaskItem(
        id = "teams:$id",
        source = Source.Teams,
        sourceId = id,
        title = id,
        dueAt = due?.let(Fixtures::at),
        kind = kind,
        sourceEffortMin = effort,
        firstSeenAt = now,
        lastSeenAt = now,
    )

    /** Teams read an hour ago, so its warning isn't what's tested. */
    private val fresh = mapOf(Source.Teams to SourceStatus(lastSuccessAt = now, dataAsOf = now - 3_600_000L))

    private fun model(tasks: List<TaskItem>, sources: Map<Source, SourceStatus> = fresh, timer: TaskTimer? = null) =
        WidgetModel.from(TaskState(tasks, sources), now, LONDON, timer)

    @Test
    fun `the open tasks by due day, the overdue first and in red, with no date last`() {
        val model = model(
            listOf(
                task("later", "2026-10-14T09:00"), task("tonight", "2026-10-09T21:00"), task("late", "2026-10-08T09:00"),
                task("tomorrow", "2026-10-10T08:30"), task("whenever", null),
            ),
        )
        val days = model.list.filterIsInstance<WidgetModel.Day>()
        assertEquals(listOf("Overdue", "Today", "Tomorrow", "Wed 14 Oct", "No date"), days.map { it.text })
        assertEquals(listOf(true, false, false, false, false), days.map { it.urgent })
        val lines = model.list.filterIsInstance<WidgetModel.Line>()
        assertEquals(listOf("late", "tonight", "tomorrow", "later", "whenever"), lines.map { it.text })
        assertTrue(lines.first().urgent && lines.drop(1).none { it.urgent })
        assertEquals("21:00", lines[1].due)
        assertEquals("", lines.last().due)
        // Each heading before its day's tasks.
        assertTrue(model.list.first() is WidgetModel.Day && model.list[1] == lines.first())
        assertEquals("1 overdue · 1 today · 1 tomorrow", model.summary)
    }

    @Test
    fun `what isn't work, or isn't open, isn't listed`() {
        val done = task("done", "2026-10-09T21:00").copy(status = Status.Done, doneAt = now)
        val event = task("match", "2026-10-09T19:00", kind = Kind.Event)
        val model = model(listOf(done, event))
        assertTrue(model.list.isEmpty())
        assertEquals("Nothing due today or tomorrow", model.summary)
    }

    @Test
    fun `its play times its first step still to do, or the task where it has none`() {
        val steps = task("sheet", "2026-10-09T21:00").copy(subSteps = listOf(SubStep("One", 10, done = true), SubStep("Two", 30)))
        val lines = model(listOf(steps, task("essay", "2026-10-10T09:00"))).list.filterIsInstance<WidgetModel.Line>()
        assertEquals(listOf(1, null), lines.map { it.step })
        assertEquals(listOf("teams:sheet", "teams:essay"), lines.map { it.taskId })
    }

    @Test
    fun `a timer on a task turns its play to stop, and its pill says till when, then over`() {
        val timer = TaskTimer("teams:sheet", null, null, "sheet", 30, Fixtures.at("2026-10-09T16:50"))
        val line = model(listOf(task("sheet", "2026-10-09T21:00"), task("other", "2026-10-09T22:00")), timer = timer).list.filterIsInstance<WidgetModel.Line>()
        assertTrue(line[0].timing)
        assertEquals(com.thomaswcode.decrastination.sync.protocol.StopSession(timer.sessionId), StartAction.shown(StartAction.parameters(line[0])))
        assertEquals(com.thomaswcode.decrastination.sync.protocol.StartSession("teams:other", null, timer.sessionId, null), StartAction.shown(StartAction.parameters(line[1])))
        assertNull(StartAction.shown(androidx.glance.action.actionParametersOf(StartAction.TASK to "teams:sheet", StartAction.STEP to -1)))
        assertEquals("⏱ till 17:20", line[0].timerPill)
        assertFalse(line[1].timing)
        assertNull(line[1].timerPill)
        assertEquals("⏱ over", WidgetModel.timerPill(timer, Fixtures.at("2026-10-09T17:30"), LONDON))
        // Stopped: no longer its.
        assertFalse(model(listOf(task("sheet", "2026-10-09T21:00")), timer = timer.copy(stoppedAt = now)).list.filterIsInstance<WidgetModel.Line>().single().timing)
    }

    @Test
    fun `a long list says how many more the app has`() {
        val many = (1..40).map { task("t$it", "2026-10-20T09:00") }
        val model = model(many)
        assertEquals(30, model.list.filterIsInstance<WidgetModel.Line>().size)
        assertEquals(10, model.more)
    }

    @Test
    fun `a source that can't be read, then stale Teams data, are warned about`() {
        val failing = mapOf(Source.Gmail to SourceStatus(error = "No network"))
        assertEquals("Can't read Gmail", model(emptyList(), failing).warning)
        val stale = mapOf(Source.Teams to SourceStatus(lastSuccessAt = now, dataAsOf = now - 30 * 3_600_000L))
        assertEquals("Teams synced 30 h ago", model(emptyList(), stale).warning)
        assertNull(model(emptyList()).warning)
        // Read but never synced by the Teams widget, or not read at all: no Teams data at all.
        assertEquals("Teams hasn't synced yet", model(emptyList(), mapOf(Source.Teams to SourceStatus(lastSuccessAt = now, dataAsOf = null))).warning)
        assertEquals("Teams hasn't synced yet", model(emptyList(), emptyMap()).warning)
        // The Teams widget's own trouble is shown too: a refresh it refused, its service off.
        val off = mapOf(Source.Teams to SourceStatus(lastSuccessAt = now, dataAsOf = now - 3_600_000L, note = "The Teams widget's sync service is off"))
        assertEquals("The Teams widget's sync service is off", model(emptyList(), off).warning)
    }

    @Test
    fun `it's drawn again at midnight, at the next deadline, when Teams turns stale, and at a timer's zero, a minute on at the soonest`() {
        val tasks = listOf(task("tonight", "2026-10-09T21:00"), task("done", "2026-10-09T18:00").copy(status = Status.Done, doneAt = now))
        assertEquals(Fixtures.at("2026-10-09T21:00"), WidgetUpdater.nextRedrawAt(tasks, now, LONDON))
        assertEquals(Fixtures.at("2026-10-10T00:00"), WidgetUpdater.nextRedrawAt(emptyList(), now, LONDON))
        assertEquals(Fixtures.at("2026-10-09T18:00"), WidgetUpdater.nextRedrawAt(tasks, now, LONDON, teamsAsOf = Fixtures.at("2026-10-08T18:00")))
        assertEquals(Fixtures.at("2026-10-09T17:20"), WidgetUpdater.nextRedrawAt(tasks, now, LONDON, timerEndsAt = Fixtures.at("2026-10-09T17:20")))
        assertEquals(now + 60_000L, WidgetUpdater.nextRedrawAt(tasks, now, LONDON, timerEndsAt = now + 10_000L))
    }
}
