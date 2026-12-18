package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.calendar.AppEvents.Desired
import com.thomaswcode.decrastination.calendar.AppEvents.Existing
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.CalendarState
import com.thomaswcode.decrastination.data.ChatMigration
import com.thomaswcode.decrastination.data.CheckNotesMigration
import com.thomaswcode.decrastination.data.CreditMigration
import com.thomaswcode.decrastination.data.DeadlinesMigration
import com.thomaswcode.decrastination.data.EmptyTimetableMigration
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.MemoryMigration
import com.thomaswcode.decrastination.data.NoPlanMigration
import com.thomaswcode.decrastination.data.NoQuietMigration
import com.thomaswcode.decrastination.data.NotSameMigration
import com.thomaswcode.decrastination.data.PhotoDoorsMigration
import com.thomaswcode.decrastination.data.RuntimeSplit
import com.thomaswcode.decrastination.data.SettingsMigration
import com.thomaswcode.decrastination.data.SpeechMigration
import com.thomaswcode.decrastination.data.StepOrderMigration
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.TasksMigration
import com.thomaswcode.decrastination.data.TimerMigration
import com.thomaswcode.decrastination.data.WeeklyMigration
import com.thomaswcode.decrastination.data.ZoomMigration
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * The app's events in the calendar through the writer, on temporary stores, the calendar provider a calendar in memory
 * ([Calendar]): the deadlines' all-day events (D-174), those the plan wrote taken out with their copies (D-43), the watch,
 * historical event answers (D-44, superseded by D-193).
 */
class CalendarWriterTest {
    private val dir: File = Files.createTempDirectory("calendar").toFile()
    private val clock = FixedClock(Fixtures.at("2026-10-19T16:00"), LONDON)
    private val versions = JsonStore(File(dir, "calendar.json"), CalendarState.serializer(), ::CalendarState, migrations = listOf(RuntimeSplit.CALENDAR, NoPlanMigration.CALENDAR, DeadlinesMigration.CALENDAR, NoQuietMigration.CALENDAR))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calendar = Calendar()
    private val tasks = MutableStateFlow(TaskState())
    private val settings = MutableStateFlow(Settings())
    private val writer = CalendarWriter(versions, clock, scope, calendar, tasks, settings, quietMs = 20)

    private fun task(id: String, due: String?, status: Status = Status.Open, title: String = "Essay", kind: Kind = Kind.Homework) = TaskItem(
        id = "teams:$id", source = Source.Teams, sourceId = id, title = title, kind = kind, dueAt = due?.let(Fixtures::at), firstSeenAt = 0, lastSeenAt = 0,
        status = status, sourceValues = SourceValues(kind, due?.let(Fixtures::at)),
    )

    /** The app's events in calendar 7, each "its title on its day". */
    private fun deadlines(calendarId: Long = 7): List<String> = calendar.events.filter { it.calendarId == calendarId && it.uri != null }
        .map { "${it.title} on ${Instant.ofEpochMilli(it.start).atZone(ZoneOffset.UTC).toLocalDate()}" }.sorted()

    @Test
    fun `a dated task's deadline is three all-day events, one seen late has only its days to come, and none for an event`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        // Monday 19 Oct, 16:00: one due Thursday at 08:30, one due tomorrow by the day's end.
        tasks.value = TaskState(listOf(task("a", "2026-10-22T08:30"), task("b", "2026-10-20T23:59", title = "Reading"), task("c", "2026-10-21T18:00", kind = Kind.Event), task("d", null)))
        writer.writeDeadlines()
        assertEquals(
            listOf(
                "DUE 2 DAYS 08:30: Essay on 2026-10-20", "DUE TODAY 08:30: Essay on 2026-10-22", "DUE TODAY: Reading on 2026-10-20",
                "DUE TOMORROW 08:30: Essay on 2026-10-21", "DUE TOMORROW: Reading on 2026-10-19",
            ),
            deadlines(),
        )
        assertTrue(calendar.events.all { it.allDay && it.description.startsWith("Teams. Due ") })
        assertEquals(7L, versions.value.deadlinesIn)
        assertEquals(5, versions.value.written.size, "each version written remembered")
    }

    @Test
    fun `an event of yours is in the calendar at its own time, follows it, goes with it, and stays once it's over (D-187)`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        fun event(at: String, minutes: Int = 0, status: Status = Status.Open) =
            TaskItem("own:gig", Source.Own, "gig", "Concert", kind = Kind.Event, dueAt = Fixtures.at(at), firstSeenAt = 0, lastSeenAt = 0, status = status, sourceEffortMin = minutes.takeIf { it > 0 })
        tasks.value = TaskState(listOf(event("2026-10-21T18:00", minutes = 90)))
        writer.writeDeadlines()
        val made = calendar.events.single()
        assertEquals(listOf("Concert", Fixtures.at("2026-10-21T18:00"), Fixtures.at("2026-10-21T19:30"), false), listOf(made.title, made.start, made.end, made.allDay))
        tasks.value = TaskState(listOf(event("2026-10-21T19:00", minutes = 90)))
        writer.writeDeadlines()
        assertEquals(Fixtures.at("2026-10-21T19:00"), calendar.events.single().start)
        // Over, and its task done, then gone from the list: it happened, so it stays.
        clock.time = Fixtures.at("2026-10-22T09:00")
        tasks.value = TaskState(listOf(event("2026-10-21T19:00", minutes = 90, status = Status.Done)))
        writer.writeDeadlines()
        assertEquals(1, calendar.events.size)
        tasks.value = TaskState()
        writer.writeDeadlines()
        assertEquals(1, calendar.events.size)
        // Made as yours are, by the form or Felix (D-187): its length kept, an event counting no minutes of work.
        val made90 = OwnTaskRules.create(OwnTask("Dentist", kind = Kind.Event, dueAt = Fixtures.at("2026-10-25T10:00"), minutes = 90), "dentist", 0)
        assertEquals(0, made90.effortMin)
        assertEquals(90, OwnTaskRules.draftOf(made90).minutes)
        tasks.value = TaskState(listOf(made90))
        writer.writeDeadlines()
        assertEquals(Fixtures.at("2026-10-25T11:30"), calendar.events.single { it.title == "Dentist" }.end)
        // Changed to no length, it's an hour.
        tasks.value = TaskState(listOf(OwnTaskRules.edited(made90, OwnTaskRules.draftOf(made90).copy(minutes = 0))))
        writer.writeDeadlines()
        assertEquals(Fixtures.at("2026-10-25T11:00"), calendar.events.single { it.title == "Dentist" }.end)
        tasks.value = TaskState()
        writer.writeDeadlines()
        // One still to come and taken back is taken out.
        tasks.value = TaskState(listOf(event("2026-10-24T18:00").copy(id = "own:trip", sourceId = "trip")))
        writer.writeDeadlines()
        tasks.value = TaskState()
        writer.writeDeadlines()
        assertEquals(listOf(Fixtures.at("2026-10-21T19:00")), calendar.events.map { it.start })
    }

    @Test
    fun `a task done has its events taken out, days gone by too, and one given another date has them moved`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59"), task("b", "2026-10-21T23:59", title = "Reading")))
        writer.writeDeadlines()
        assertEquals(6, deadlines().size)
        // Two days on: the days gone by keep their events while the tasks are open, and nothing more is written.
        clock.time = Fixtures.at("2026-10-21T09:00")
        writer.writeDeadlines()
        assertEquals(6, deadlines().size)
        clock.time = Fixtures.at("2026-10-22T09:00")
        writer.writeDeadlines()
        assertEquals(6, deadlines().size, "overdue: the calendar's quiet, its events left")
        // One finished: all three go. The other given a new date ahead: three more there, the old ones gone.
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59", status = Status.Done), task("b", "2026-10-27T23:59", title = "Reading")))
        writer.writeDeadlines()
        assertEquals(listOf("DUE 2 DAYS: Reading on 2026-10-25", "DUE TODAY: Reading on 2026-10-27", "DUE TOMORROW: Reading on 2026-10-26"), deadlines())
    }

    @Test
    fun `a task renamed has its events renamed, and a copy a sync brought back of one is taken out`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59")))
        writer.writeDeadlines()
        val today = calendar.events.first { it.title == "DUE TODAY: Essay" }
        calendar.add(null, Desired("", today.title, today.description, today.start, today.end))
        val edited = calendar.add(null, Desired("", today.title, today.description + "\nA note", today.start, today.end))
        val yours = calendar.add(null, Desired("", "DUE TODAY: My own", today.description, today.start, today.end))
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59", title = "Essay on energy")))
        writer.writeDeadlines()
        assertEquals(listOf("DUE 2 DAYS: Essay on energy on 2026-10-19", "DUE TODAY: Essay on energy on 2026-10-21", "DUE TOMORROW: Essay on energy on 2026-10-20"), deadlines())
        assertEquals(listOf(edited, yours), calendar.events.filter { it.uri == null }.map { it.id }, "the copy gone, yours left")
    }

    @Test
    fun `an event of yours with a deadline's very title and times, there first, is never taken for a copy`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        val day = Instant.parse("2026-10-21T00:00:00Z").toEpochMilli()
        val yours = calendar.add(null, Desired("", "DUE TODAY: Essay", "Teams. Due Wed 21 Oct.", day, day + 86_400_000L, allDay = true))
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59")))
        writer.writeDeadlines()
        assertEquals(3, deadlines().size)
        // Written again, its task renamed: yours is still there, its version never remembered.
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59", title = "Essay on energy")))
        writer.writeDeadlines()
        assertEquals(listOf(yours), calendar.events.filter { it.uri == null }.map { it.id })
        assertTrue(AppEvents.version(7, "DUE TODAY: Essay", "Teams. Due Wed 21 Oct.", day, day + 86_400_000L) !in versions.value.written)
    }

    @Test
    fun `another calendar picked has the events taken out of the one before and written to it, and none picked writes nothing`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59")))
        writer.writeDeadlines()
        settings.value = Settings(calendarWriteId = 8)
        writer.writeDeadlines()
        assertEquals(emptyList(), deadlines(7))
        assertEquals(3, deadlines(8).size)
        assertEquals(8L, versions.value.deadlinesIn)
        settings.value = Settings(calendarWriteId = null)
        writer.writeDeadlines()
        assertEquals(emptyList(), deadlines(8))
        assertEquals(null, versions.value.deadlinesIn)
    }

    @Test
    fun `the deadlines are written once the tasks are quiet after a change`() = runBlocking {
        settings.value = Settings(calendarWriteId = 7)
        writer.start()
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59")))
        until("the events written") { deadlines().size == 3 }
        tasks.value = TaskState(listOf(task("a", "2026-10-21T23:59", status = Status.Done)))
        until("the events gone") { deadlines().isEmpty() }
    }

    @AfterTest
    fun cleanUp() {
        // Waited for, as a store's write runs on past a cancel: the folder goes once nothing can write to it, so no write
        // fails in a later test.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        dir.deleteRecursively()
    }

    private val event = Desired("decrastination://slot/2026-10-19/teams:essay#-1#1", "Essay", "Teams. Spread over the 3 days to its deadline.", Fixtures.at("2026-10-19T17:00"), Fixtures.at("2026-10-19T17:30"))

    @Test
    fun `a calendar still to clear is cleared of the app's events and their copies, tried again till it is, the fingerprints kept`() = runBlocking {
        val version = AppEvents.version(7, event.title, event.description, event.start, event.end)
        versions.update { it.copy(written = listOf(version), calendarsToClear = listOf(7)) }
        calendar.add(event.uri, event)
        val copy = calendar.add(null, event)
        val yours = calendar.add(null, event.copy(title = "Essay club"))
        // Not allowed: kept on the list.
        calendar.writable = false
        writer.clearOldCalendars()
        assertEquals(listOf(7L), versions.value.calendarsToClear)
        assertEquals(3, calendar.events.size)
        // Allowed: the app's event and its copy go, not yours; the fingerprints stay.
        calendar.writable = true
        writer.clearOldCalendars()
        assertEquals(emptyList(), versions.value.calendarsToClear)
        assertEquals(listOf(yours), calendar.events.map { it.id })
        assertTrue(copy !in calendar.events.map { it.id })
        assertEquals(listOf(version), versions.value.written)
    }

    @Test
    fun `indistinguishable copies and a note added during cleanup survive`() = runBlocking {
        val version = AppEvents.version(7, event.title, event.description, event.start, event.end)
        versions.update { it.copy(written = listOf(version), calendarsToClear = listOf(7)) }
        val first = calendar.add(null, event)
        val second = calendar.add(null, event)
        writer.clearOldCalendars()
        assertEquals(listOf(first, second), calendar.events.map { it.id })
        calendar.events.removeAt(1)
        calendar.beforeApply = { calendar.events[0] = calendar.events[0].copy(description = event.description + " Note") }
        versions.update { it.copy(calendarsToClear = listOf(7)) }
        writer.clearOldCalendars()
        assertEquals(event.description + " Note", calendar.events.single().description)
    }

    @Test
    fun `a calendar put on the list again has a copy brought back since taken out at its next change`() = runBlocking {
        versions.update { it.copy(written = listOf(AppEvents.version(7, event.title, event.description, event.start, event.end)), calendarsToClear = listOf(7)) }
        writer.watchCalendar()
        writer.start()
        until("the first clear") { versions.value.calendarsToClear.isEmpty() }
        // The calendar's sync brings a copy back, and the calendar on the list again (a restore): its change clears it.
        calendar.add(null, event)
        versions.update { it.copy(calendarsToClear = listOf(7)) }
        calendar.changed()
        until("the copy goes") { calendar.events.isEmpty() }
    }

    @Test
    fun `the calendar is watched once it may be read, and each change it announces is passed on`() = runBlocking {
        calendar.readable = false
        writer.watchCalendar()
        assertEquals(0, calendar.watches)
        calendar.readable = true
        writer.watchCalendar()
        writer.watchCalendar()
        assertEquals(1, calendar.watches)
        val announced = async(start = CoroutineStart.UNDISPATCHED) { writer.calendarChanged.first() }
        calendar.changed()
        withTimeout(5_000) { announced.await() }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "never: $what" }
            Thread.sleep(10)
        }
    }

    /** A calendar in memory, as the provider has it: the app's events (with a URI) and others' (without). */
    private class Calendar : CalendarProvider {
        data class Event(val id: Long, val calendarId: Long, val uri: String?, val start: Long, val end: Long, val title: String, val description: String, val allDay: Boolean = false)

        val events: MutableList<Event> = Collections.synchronizedList(mutableListOf())
        @Volatile var writable = true
        @Volatile var readable = true
        @Volatile var watches = 0
        @Volatile private var watching: (() -> Unit)? = null
        private var next = 100L

        override fun allowed(): Boolean = writable

        override fun existing(calendarId: Long): List<Existing> =
            events.filter { it.calendarId == calendarId && it.uri != null }.map { Existing(it.id, it.uri!!, it.start, it.end, it.title, it.description) }

        override fun unmarked(calendarId: Long): List<Existing> =
            events.filter { it.calendarId == calendarId && it.uri == null && AppEvents.looksWritten(it.description) }
                .map { Existing(it.id, "", it.start, it.end, it.title, it.description, marked = false) }

        var beforeApply: () -> Unit = {}

        override fun apply(calendarId: Long, zone: ZoneId, inserts: List<Desired>, updates: List<Pair<Long, Desired>>, deletes: List<Long>, copies: List<Existing>) {
            beforeApply()
            inserts.forEach { add(it.uri, it, calendarId) }
            updates.forEach { (id, want) -> events.replaceAll { e -> if (e.id == id) e.copy(uri = want.uri, start = want.start, end = want.end, title = want.title, description = want.description, allDay = want.allDay) else e } }
            events.removeAll { row ->
                row.calendarId == calendarId && if (row.uri != null) row.id in deletes else
                    Existing(row.id, "", row.start, row.end, row.title, row.description, marked = false) in copies
            }
        }

        override fun deleteOwn(calendarId: Long) {
            events.removeAll { it.calendarId == calendarId && it.uri != null }
        }

        override fun watch(onChange: () -> Unit): Boolean {
            if (!readable) return false
            watches++
            watching = onChange
            return true
        }

        /** An event of [want]'s words and times in [calendarId], the app's if it has [uri]; its id. */
        fun add(uri: String?, want: Desired, calendarId: Long = 7): Long = (next++).also { events += Event(it, calendarId, uri, want.start, want.end, want.title, want.description, want.allDay) }

        /** The calendar announcing a change. */
        fun changed() {
            watching?.invoke()
        }
    }
}
