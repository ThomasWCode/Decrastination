package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.SetBy
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.WeeklyRules
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.NoReviewMigration
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.ChatMigration
import com.thomaswcode.decrastination.data.CheckNotesMigration
import com.thomaswcode.decrastination.data.CreditMigration
import com.thomaswcode.decrastination.data.EmptyTimetableMigration
import com.thomaswcode.decrastination.data.DeadlinesMigration
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LearningState
import com.thomaswcode.decrastination.data.LessonMigration
import com.thomaswcode.decrastination.data.TaskEditMigration
import com.thomaswcode.decrastination.data.MemoryMigration
import com.thomaswcode.decrastination.data.NeedsMigration
import com.thomaswcode.decrastination.data.NoPlanMigration
import com.thomaswcode.decrastination.data.AssistantMigration
import com.thomaswcode.decrastination.data.NoQuietMigration
import com.thomaswcode.decrastination.data.NotSameMigration
import com.thomaswcode.decrastination.data.PhotoDoorsMigration
import com.thomaswcode.decrastination.data.SessionState
import com.thomaswcode.decrastination.data.SessionIdMigration
import com.thomaswcode.decrastination.data.SettingsMigration
import com.thomaswcode.decrastination.data.SpeaksMigration
import com.thomaswcode.decrastination.data.SpeechMigration
import com.thomaswcode.decrastination.data.StepOrderMigration
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.TasksMigration
import com.thomaswcode.decrastination.data.TimerMigration
import com.thomaswcode.decrastination.data.WeeklyMigration
import com.thomaswcode.decrastination.data.ZoomMigration
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** What's blocked, steps ticked, completions recorded and the timer on a task or a step (D-112), on temporary stores. */
class FocusTest {

    @Test
    fun `a checked browser can instead be covered outright`() = runTest {
        val browser = settings.value.checkedBrowsers.first()
        assertTrue(focus.isCheckedBrowser(browser))
        assertNull(focus.target(browser))
        settings.update { it.copy(checkedBrowsers = it.checkedBrowsers - browser, blockedBrowsers = it.blockedBrowsers + browser) }
        assertFalse(focus.isCheckedBrowser(browser))
        assertIs<Focus.Target.Browser>(focus.target(browser))
    }

    private val dir: File = Files.createTempDirectory("focus").toFile()
    private val clock = FixedClock(Fixtures.at("2026-10-10T12:00"), LONDON)
    private val tasks = JsonStore(File(dir, "tasks.json"), TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS))
    private val settings = JsonStore(File(dir, "settings.json"), Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS))
    private val session = JsonStore(File(dir, "session.json"), SessionState.serializer(), ::SessionState, migrations = listOf(CreditMigration.SESSION, TimerMigration.SESSION, CheckNotesMigration.SESSION, PhotoDoorsMigration.SESSION, NoPlanMigration.SESSION, SessionIdMigration.SESSION))
    private val learning = JsonStore(File(dir, "learning.json"), LearningState.serializer(), ::LearningState, migrations = listOf(NoPlanMigration.LEARNING))
    private val log = JsonStore(File(dir, "log.json"), ActivityLog.serializer(), ::ActivityLog, migrations = listOf(ChatMigration.LOG, MemoryMigration.LOG, CreditMigration.LOG, NoPlanMigration.LOG, DeadlinesMigration.LOG, SpeaksMigration.LOG, NoReviewMigration.LOG))

    /** The tasks a tick or an untick said had moved on, or back, in order. */
    private val worked = mutableListOf<String>()
    private val unworked = mutableListOf<String>()
    private val focus = Focus(tasks, settings, session, learning, log, clock, onWorked = { worked += it }, onUnworked = { unworked += it })

    @AfterTest
    fun close() {
        dir.deleteRecursively()
    }

    private fun task(id: String, kind: Kind = Kind.Homework, due: String? = "2026-10-20T09:00", steps: List<SubStep> = emptyList(), effort: Int = 45, source: Source = Source.Teams) = TaskItem(
        id = "${source.name.lowercase()}:$id", source = source, sourceId = id, title = id, dueAt = due?.let(Fixtures::at), kind = kind,
        sourceEffortMin = effort, subSteps = steps, firstSeenAt = clock.time, lastSeenAt = clock.time,
    )

    private fun stored(id: String) = tasks.value.tasks.first { it.id == id }

    @Test
    fun `what counts as blocked follows the settings`() {
        assertIs<Focus.Target.App>(focus.target(Settings().blockedApps.first()))
        assertNull(focus.target("com.example.calculator"))
        assertIs<Focus.Target.Browser>(focus.target(Settings().blockedBrowsers.first()))
        val chrome = Settings().checkedBrowsers.first()
        assertNull(focus.target(chrome))
        assertNotNull(focus.siteTarget(chrome, "https://www.youtube.com/watch?v=1"))
        assertNull(focus.siteTarget(chrome, "https://en.wikipedia.org/wiki/Moment"))
        assertTrue(focus.isCheckedBrowser(chrome))
    }

    @Test
    fun `any task's step but Anki's is ticked by hand, once, and an untick makes it to do again`() = runTest {
        val sheet = task("sheet", steps = listOf(SubStep("Q1-5", 20), SubStep("Q6-10", 20)))
        val deck = task("deck", source = Source.Anki, steps = listOf(SubStep("20 new cards", 9))).copy(derived = true)
        tasks.update { it.copy(tasks = listOf(sheet, deck)) }
        assertTrue(focus.tickBlock(sheet.id, 1, "Q6-10"))
        assertFalse(focus.tickBlock(sheet.id, 1, "Q6-10"), "ticked already")
        assertFalse(focus.tickBlock(sheet.id, 0, "Q6-11"), "a step changed under it")
        assertFalse(focus.tickBlock(deck.id, 0, "20 new cards"), "Anki's steps are its cards")
        assertEquals(listOf(false, true), stored(sheet.id).subSteps.map { it.done })
        assertTrue(stored(sheet.id).subSteps[1].byHand)
        assertEquals(listOf(sheet.id), worked)
        assertTrue(focus.untickBlock(sheet.id, 1, "Q6-10"))
        assertEquals(listOf(false, false), stored(sheet.id).subSteps.map { it.done })
        assertEquals(listOf(sheet.id), unworked)
    }

    @Test
    fun `a step ticked after the timer ran on it keeps those minutes, up to its length, so the next step doesn't lose them`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", steps = listOf(SubStep("Q1-5", 20), SubStep("Q6-10", 20))).copy(workedMin = 30))) }
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        assertEquals(20, stored("teams:sheet").subSteps[0].timedMin)
        focus.tickBlock("teams:sheet", 1, "Q6-10")
        assertEquals(10, stored("teams:sheet").subSteps[1].timedMin)
    }

    @Test
    fun `a tick that finished one of your own is taken back with it open again`() = runTest {
        val own = OwnTaskRules.create(OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20))), "e", clock.time)
        tasks.update { it.copy(tasks = listOf(own.copy(subSteps = own.subSteps.map { s -> s.copy(done = true, byHand = true) }, status = Status.Done, doneAt = clock.time))) }
        assertFalse(focus.untickBlock(own.id, 0, "Plan"), "not without reopen")
        assertTrue(focus.untickBlock(own.id, 0, "Plan", reopen = true))
        assertEquals(Status.Open, stored(own.id).status)
        assertFalse(stored(own.id).subSteps[0].done)
    }

    @Test
    fun `a completion is recorded once, however often it's offered, its estimate what was left when first seen`() = runTest {
        val done = task("essay", effort = 60).copy(sourceProgress = 0.5, firstProgress = 0.5, status = Status.Done, doneAt = clock.time, workedMin = 25)
        tasks.update { it.copy(tasks = listOf(done), unrewarded = listOf(done)) }
        val handed = mutableListOf<List<TaskItem>>()
        focus.recordCompletions { handed += it }
        focus.recordCompletions { handed += it }
        focus.onCompleted(listOf(done))
        val record = log.value.completions.single()
        assertEquals(30, record.estimateMin)
        assertEquals(25, record.workedMin)
        assertTrue(record.hardDeadline)
        assertEquals(1, handed.size)
        assertTrue(tasks.value.unrewarded.isEmpty())
    }

    @Test
    fun `a completion with a step ticked by hand says so, and one of yours teaches nothing about the app's estimates`() = runTest {
        val email = task("thr", source = Source.Gmail, steps = listOf(SubStep("Reply", 10, done = true, byHand = true))).copy(status = Status.Done, doneAt = clock.time)
        val own = OwnTaskRules.create(OwnTask(title = "Essay", minutes = 50), "e", clock.time).copy(status = Status.Done, doneAt = clock.time)
        tasks.update { it.copy(tasks = listOf(email, own)) }
        focus.onCompleted(listOf(email, own))
        val (byHand, yours) = log.value.completions
        assertTrue(byHand.byHand)
        assertTrue(yours.yourEstimate)
    }

    @Test
    fun `a timer on a step runs its own minutes at the pace learned, on a task what's left of it`() = runTest {
        learning.update { it.copy(calibration = Calibration(multipliers = mapOf("Homework|" to 1.5))) }
        tasks.update { it.copy(tasks = listOf(task("sheet", steps = listOf(SubStep("Q1-5", 20), SubStep("Q6-10", 30))), task("essay", effort = 40).copy(workedMin = 10))) }
        assertEquals(45, focus.startTimer("teams:sheet", 1)?.minutes)
        assertEquals("sheet: Q6-10", focus.timer?.label)
        // 40 at 1.5 is 60, less 10 worked.
        assertEquals(50, focus.startTimer("teams:essay", null)?.minutes)
        assertNull(focus.startTimer("teams:sheet", 7), "a step it hasn't")
        assertNull(focus.startTimer("teams:gone", null), "a task that's gone")
    }

    @Test
    fun `stale timer buttons leave the next session running even on the same task in the same millisecond`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet"), task("essay"))) }
        val first = assertNotNull(focus.startTimer("teams:sheet", null, expected = null))
        val next = assertNotNull(focus.startTimer("teams:essay", null, expected = first.sessionId))
        assertFalse(focus.stopTimer(expected = first.sessionId))
        assertNull(focus.startTimer("teams:sheet", null, expected = null))
        assertNull(focus.startTimer("teams:sheet", null, expected = first.sessionId))
        assertEquals(next, focus.blocking())
        assertTrue(focus.stopTimer(expected = next.sessionId))
        assertFalse(focus.stopTimer(expected = next.sessionId))
        val again = assertNotNull(focus.startTimer("teams:sheet", null, expected = null))
        assertEquals(first.startedAt, again.startedAt)
        assertTrue(first.sessionId != again.sessionId)
        clock.time += 8 * 60_000L
        assertFalse(focus.stopTimer(expected = first.sessionId))
        assertEquals(again, focus.blocking())
        assertTrue(log.value.sessions.isEmpty())
        assertTrue(focus.stopTimer(expected = again.sessionId))
        assertEquals(8, stored("teams:sheet").workedMin)
        assertEquals(1, log.value.sessions.size)
    }

    @Test
    fun `a stale step and a hidden task can't start but their running session can always stop`() = runTest {
        val work = task("sheet", steps = listOf(SubStep("Part", 20, id = "first"), SubStep("Part", 40, id = "second")))
        tasks.update { it.copy(tasks = listOf(work)) }
        assertNull(focus.startTimer(work.id, 0, expected = null, stepKey = "second"))
        val started = assertNotNull(focus.startTimer(work.id, 0, expected = null, stepKey = "first"))
        val hidden = work.copy(mine = work.mine.copy(notATask = SetBy(true, By.You)))
        tasks.update { it.copy(tasks = listOf(hidden)) }
        assertFalse(Focus.canTime(hidden, null))
        assertFalse(Focus.canTime(hidden, 1))
        assertNull(focus.startTimer(work.id, 1, expected = started.sessionId))
        assertTrue(focus.stopTimer(expected = started.sessionId))
        assertNull(focus.blocking())
    }

    @Test
    fun `a Start on what runs restarts nothing, another counts the one it replaces`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet"), task("essay"))) }
        val first = assertNotNull(focus.startTimer("teams:sheet", null))
        clock.time += 20 * 60_000L
        assertEquals(first, focus.startTimer("teams:sheet", null))
        focus.startTimer("teams:essay", null)
        assertEquals(20, stored("teams:sheet").workedMin)
        assertEquals("teams:essay", focus.timer?.taskId)
    }

    @Test
    fun `only the deck with the timer receives worked minutes when the timer ends`() = runTest {
        val first = task("one", source = Source.Anki).copy(derived = true)
        val second = task("two", source = Source.Anki).copy(derived = true)
        tasks.update { it.copy(tasks = listOf(first, second)) }
        assertNotNull(focus.startTimer(first.id, null))
        clock.time += 7 * 60_000L
        assertEquals(0, stored(first.id).workedMin)
        assertTrue(focus.stopTimer())
        assertEquals(7, stored(first.id).workedMin)
        assertEquals(0, stored(second.id).workedMin)
    }

    @Test
    fun `a stop counts its minutes on its task, never more than twice its length, and keeps it with its stop`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 30))) }
        focus.startTimer("teams:sheet", null)
        clock.time += 5 * 3_600_000L
        assertTrue(focus.stopTimer())
        assertFalse(focus.stopTimer(), "none runs")
        assertEquals(60, stored("teams:sheet").workedMin)
        assertNotNull(focus.timer?.stoppedAt)
    }

    @Test
    fun `a task finished while its timer runs keeps the minutes it ran to its close, on its completion too`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("essay", effort = 60))) }
        focus.startTimer("teams:essay", null)
        clock.time += 20 * 60_000L
        val done = stored("teams:essay").copy(status = Status.Done, doneAt = clock.time)
        tasks.update { it.copy(tasks = listOf(done)) }
        clock.time += 10 * 60_000L
        focus.onCompleted(listOf(done))
        assertEquals(20, stored("teams:essay").workedMin)
        assertEquals(20, log.value.completions.single().workedMin)
        assertNull(focus.timer)
    }

    @Test
    fun `a step ticked while a timer runs on its whole task keeps what it's run so far, so the week counts it once`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 90, steps = listOf(SubStep("Q1-5", 30), SubStep("Q6-10", 60))))) }
        focus.startTimer("teams:sheet", null)
        clock.time += 30 * 60_000L
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        assertEquals(30, stored("teams:sheet").subSteps[0].timedMin)
        clock.time += 60 * 60_000L
        focus.stopTimer()
        assertEquals(90, stored("teams:sheet").workedMin)
        assertEquals(90, WeeklyRules.doneMin(stored("teams:sheet")))
    }

    @Test
    fun `a timer on a task with steps runs what its steps still to do leave, less the minutes no tick has taken`() = runTest {
        val steps = listOf(SubStep("Q1-5", 30, done = true, byHand = true), SubStep("Q6-10", 30, done = true, byHand = true), SubStep("Q11-15", 30))
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 90, steps = steps).copy(workedMin = 10))) }
        assertEquals(20, focus.startTimer("teams:sheet", null)?.minutes)
    }

    @Test
    fun `a step timed past its length keeps all its own minutes, so the next step ticked keeps its own`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 50, steps = listOf(SubStep("Q1-5", 30), SubStep("Q6-10", 20))))) }
        focus.startTimer("teams:sheet", 0)
        clock.time += 50 * 60_000L
        focus.stopTimer()
        assertEquals(50, stored("teams:sheet").subSteps[0].timedMin, "its own, as they ran")
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        focus.tickBlock("teams:sheet", 1, "Q6-10")
        assertEquals(listOf(50, 0), stored("teams:sheet").subSteps.map { it.timedMin })
        // 50 timed on the first, and the second's 20 untimed.
        assertEquals(70, WeeklyRules.doneMin(stored("teams:sheet")))
    }

    @Test
    fun `a step unticked keeps the minutes timed on it, so the next step ticked keeps its own and its own tick again keeps them`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 50, steps = listOf(SubStep("Q1-5", 30), SubStep("Q6-10", 20))))) }
        focus.startTimer("teams:sheet", 0)
        clock.time += 50 * 60_000L
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        assertTrue(focus.untickBlock("teams:sheet", 0, "Q1-5"))
        assertEquals(50, stored("teams:sheet").subSteps[0].timedMin)
        focus.tickBlock("teams:sheet", 1, "Q6-10")
        assertEquals(70, WeeklyRules.doneMin(stored("teams:sheet")))
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        assertEquals(listOf(50, 0), stored("teams:sheet").subSteps.map { it.timedMin })
        assertEquals(70, WeeklyRules.doneMin(stored("teams:sheet")))
    }

    @Test
    fun `a step's own minutes from several runs of its timer are all its, and another step's are that one's`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 50, steps = listOf(SubStep("Q1-5", 30), SubStep("Q6-10", 20))))) }
        focus.startTimer("teams:sheet", 0)
        clock.time += 25 * 60_000L
        focus.startTimer("teams:sheet", 1)
        clock.time += 5 * 60_000L
        focus.startTimer("teams:sheet", 0)
        clock.time += 25 * 60_000L
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        focus.tickBlock("teams:sheet", 1, "Q6-10")
        assertEquals(listOf(50, 5), stored("teams:sheet").subSteps.map { it.timedMin })
        // 50 on the first, 5 timed on the second and its other 15 untimed.
        assertEquals(70, WeeklyRules.doneMin(stored("teams:sheet")))
    }

    @Test
    fun `what's left of a task takes off each step's own minutes so far`() = runTest {
        val steps = listOf(SubStep("Q1-5", 30, timedMin = 10), SubStep("Q6-10", 30))
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 120, steps = steps).copy(workedMin = 10))) }
        assertEquals(50, focus.startTimer("teams:sheet", null)?.minutes)
    }

    @Test
    fun `a stop and a settle at the same moment count the run once`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("essay", effort = 60))) }
        focus.startTimer("teams:essay", null)
        clock.time += 20 * 60_000L
        tasks.update { it.copy(tasks = it.tasks.map { t -> t.copy(status = Status.Done, doneAt = clock.time) }) }
        coroutineScope {
            launch { focus.stopTimer() }
            launch { focus.settleTimer() }
        }
        assertEquals(20, stored("teams:essay").workedMin)
        assertNull(focus.timer)
    }

    @Test
    fun `a session blocks while its timer runs, past its zero too, and not once it's stopped or its task is done`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 30), task("essay"))) }
        assertNull(focus.blocking(), "nothing blocks by itself")
        focus.startTimer("teams:sheet", null)
        assertEquals("teams:sheet", focus.blocking()?.taskId)
        clock.time += 45 * 60_000L
        assertEquals("teams:sheet", focus.blocking()?.taskId, "past its zero it blocks till it's stopped")
        focus.stopTimer()
        assertNull(focus.blocking())
        // Its minutes on record for Stats (D-175), as they're counted on its task.
        assertEquals(listOf("teams:sheet" to 45), log.value.sessions.map { it.taskId to it.minutes })
        focus.startTimer("teams:essay", null)
        assertEquals("teams:essay", focus.blocking()?.taskId)
        tasks.update { it.copy(tasks = it.tasks.map { t -> if (t.id == "teams:essay") t.copy(status = Status.Done, doneAt = clock.time) else t }) }
        focus.settleTimer()
        assertNull(focus.blocking())
    }

    @Test
    fun `a timer's zero is told once`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", effort = 30))) }
        focus.startTimer("teams:sheet", null)
        assertFalse(focus.timerOver())
        clock.time += 31 * 60_000L
        assertTrue(focus.timerOver())
        assertFalse(focus.timerOver())
    }

    @Test
    fun `a timer ends with its step ticked or its task closed, its minutes counted, and stands while they're as they were`() = runTest {
        tasks.update { it.copy(tasks = listOf(task("sheet", steps = listOf(SubStep("Q1-5", 20), SubStep("Q6-10", 20))), task("essay"))) }
        focus.startTimer("teams:sheet", 0)
        clock.time += 15 * 60_000L
        assertFalse(focus.settleTimer(), "nothing's done")
        focus.tickBlock("teams:sheet", 0, "Q1-5")
        assertNull(focus.timer)
        assertEquals(15, stored("teams:sheet").workedMin)
        // Counted before the tick, so the step keeps them as its own, not counted again as untimed work.
        assertEquals(15, stored("teams:sheet").subSteps[0].timedMin)
        focus.startTimer("teams:essay", null)
        val done = stored("teams:essay").copy(status = Status.Done, doneAt = clock.time)
        tasks.update { it.copy(tasks = it.tasks.map { t -> if (t.id == done.id) done else t }) }
        focus.onCompleted(listOf(done))
        assertNull(focus.timer)
    }
}
