package com.thomaswcode.decrastination.sync

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Fetched
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.data.NoReviewMigration
import com.thomaswcode.decrastination.data.EmptyTimetableMigration
import com.thomaswcode.decrastination.data.ChatMigration
import com.thomaswcode.decrastination.data.DeadlinesMigration
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LessonMigration
import com.thomaswcode.decrastination.data.TaskEditMigration
import com.thomaswcode.decrastination.data.NeedsMigration
import com.thomaswcode.decrastination.data.NoPlanMigration
import com.thomaswcode.decrastination.data.AssistantMigration
import com.thomaswcode.decrastination.data.NoQuietMigration
import com.thomaswcode.decrastination.data.NotSameMigration
import com.thomaswcode.decrastination.data.SettingsMigration
import com.thomaswcode.decrastination.data.RuntimeSplit
import com.thomaswcode.decrastination.data.RuntimeState
import com.thomaswcode.decrastination.data.StepOrderMigration
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.SpeaksMigration
import com.thomaswcode.decrastination.data.SpeechMigration
import com.thomaswcode.decrastination.data.WeeklyMigration
import com.thomaswcode.decrastination.data.ZoomMigration
import com.thomaswcode.decrastination.data.TasksMigration
import com.thomaswcode.decrastination.data.TeamsDelayMigration
import com.thomaswcode.decrastination.data.TeamsSkipMigration
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.sources.ReadContext
import com.thomaswcode.decrastination.sources.SourceRead
import com.thomaswcode.decrastination.sources.TaskSource
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking

/**
 * What the app reads, through the Sync service on temporary stores (docs/plan_v4/architecture.md §The rules): a sync
 * with one source failing, the Teams widget asked and its answers said, the calendar read as busy
 * time with what the rules can't judge asked about once, and what's read again from the start; what
 * Android does is a list ([Ports]). The syncer's own rules are `SyncerTest`'s.
 */
class SyncTest {
    private val dir: File = Files.createTempDirectory("sync-service").toFile()
    private val clock = FixedClock(Fixtures.at("2026-10-19T16:00"), LONDON)
    private val tasks = JsonStore(File(dir, "tasks.json"), TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS))
    private val settings = JsonStore(File(dir, "settings.json"), Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS))
    private val runtime = JsonStore(File(dir, "runtime.json"), RuntimeState.serializer(), ::RuntimeState, migrations = listOf(ChatMigration.RUNTIME, RuntimeSplit.RUNTIME, NotSameMigration.RUNTIME, TeamsSkipMigration.RUNTIME, TeamsDelayMigration.RUNTIME))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ports = Ports()

    /** How often the calendar was watched. */
    private val watched = AtomicInteger()

    private class FakeSource(override val source: Source, var answer: suspend (ReadContext) -> SourceRead) : TaskSource {
        override suspend fun read(context: ReadContext): SourceRead = answer(context)
    }

    private val teams = FakeSource(Source.Teams) { SourceRead(listOf(Fetched("essay", "Essay", Kind.Homework))) }
    private val gmail = FakeSource(Source.Gmail) { throw IOException("No network") }

    private val sync: Sync = Sync(
        settings, clock, scope, Syncer(tasks, settings, listOf(teams, gmail), clock), ports,
        watchCalendar = { watched.incrementAndGet() },
    )

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test
    fun `a sync through the service with one source failing merges the others' tasks, keeps its own, and says why`() = runBlocking {
        val report = sync.sync()
        assertEquals(mapOf(Source.Gmail to "No network"), report.failures)
        assertEquals(listOf("teams:essay"), tasks.value.tasks.map { it.id })
        assertEquals("No network", tasks.value.status(Source.Gmail).error)
        assertNull(tasks.value.status(Source.Teams).error)
        // Only Teams, as the widget's change asks: Gmail isn't read.
        assertEquals(emptyMap(), sync.sync(setOf(Source.Teams)).failures)
    }

    @Test
    fun `refreshing all asks the Teams widget only on a tap, and why it didn't start is said where its state shows`() = runBlocking {
        sync.refreshAll(teams = false)
        assertEquals(0, ports.requests.get())
        assertEquals(listOf<Set<Source>?>(null), ports.syncs)
        ports.answer = TeamsAnswer(started = false, reason = "service_off")
        sync.refreshAll(teams = true)
        until("the refusal is said") { tasks.value.status(Source.Teams).note == "The Teams widget's sync service is off" }
        assertEquals(2, ports.syncs.size)
        // Each answer, in words.
        ports.answer = TeamsAnswer(started = false, reason = "busy")
        assertEquals(Sync.TEAMS_BUSY, sync.requestTeamsSync())
        ports.answer = TeamsAnswer(started = false, reason = "something else")
        assertEquals("The Teams widget didn't start a sync", sync.requestTeamsSync())
        ports.answer = null
        assertEquals("The Teams widget didn't answer", sync.requestTeamsSync())
        ports.answer = TeamsAnswer(started = true, reason = null)
        assertNull(sync.requestTeamsSync())
        // An automatic one says so, for the widget to read less; yours, and a refresh's, don't.
        assertNull(sync.requestTeamsSync(automatic = true))
        assertEquals(true, ports.automatic.last())
        assertTrue(ports.automatic.dropLast(1).none { it })
    }

    @Test
    fun `the widget's list is read soon after it changes, and its state at the start and at each change, a read with it where its sync time or note moved`() = runBlocking {
        val reads = AtomicInteger()
        teams.answer = { reads.incrementAndGet(); SourceRead(listOf(Fetched("essay", "Essay", Kind.Homework))) }
        ports.widget = TeamsWidget(lastSuccessAt = 1_000, noticedAt = 500)
        sync.start(emptyFlow())
        until("the widget's state read at the start") { sync.teamsWidget.value == TeamsWidget(lastSuccessAt = 1_000, noticedAt = 500) }
        until("watching the Teams widget") { ports.watching != null && ports.watchingState != null }
        // The list changed: read within a second, not five.
        val start = System.currentTimeMillis()
        ports.watching!!()
        until("Teams read after its list changed") { reads.get() == 1 }
        assertTrue(System.currentTimeMillis() - start < 2_000)
        // A notice alone: the state's read, Teams isn't.
        ports.widget = TeamsWidget(lastSuccessAt = 1_000, noticedAt = 2_000)
        ports.watchingState!!()
        until("the notice seen") { sync.teamsWidget.value?.noticedAt == 2_000L }
        delay(800)
        assertEquals(1, reads.get())
        // A sync ended (its list's rows the same), both lists seen in full, or the widget's note changed: read.
        ports.widget = TeamsWidget(lastSuccessAt = 3_000, noticedAt = 2_000)
        ports.watchingState!!()
        until("Teams read after a sync") { reads.get() == 2 }
        ports.widget = TeamsWidget(lastSuccessAt = 3_000, listsSeenAt = 4_000, noticedAt = 2_000)
        ports.watchingState!!()
        until("Teams read after both lists were seen") { reads.get() == 3 }
        ports.widget = TeamsWidget(lastSuccessAt = 3_000, listsSeenAt = 4_000, noticedAt = 2_000, note = "The Teams widget's last sync failed")
        ports.watchingState!!()
        until("Teams read after its note changed") { reads.get() == 4 }
        // The widget gone: what was read stands.
        ports.widget = null
        ports.watchingState!!()
        delay(300)
        assertEquals(4_000L, sync.teamsWidget.value?.syncedAt)
    }

    @Test
    fun `the calendar's events are read, those last read standing when a read fails, and none without permission`() = runBlocking {
        val dentist = CalendarEvent(1, "Dentist", Fixtures.at("2026-10-20T10:00"), Fixtures.at("2026-10-20T11:00"), allDay = false)
        val openDay = CalendarEvent(2, "Open day", utc("2026-10-24"), utc("2026-10-25"), allDay = true)
        ports.events = listOf(dentist, openDay)
        sync.refreshCalendar()
        assertEquals(1, watched.get())
        assertEquals(listOf(dentist, openDay), sync.calendarTime.events)
        assertEquals(sync.calendarTime, sync.calendarState.value)
        assertEquals(1, ports.redraws.get())
        // A read that fails keeps the events last read; with no permission, there are none.
        ports.failing = true
        sync.refreshCalendar()
        assertEquals(listOf(dentist, openDay), sync.calendarTime.events)
        ports.allowed = false
        sync.refreshCalendar()
        assertEquals(emptyList(), sync.calendarTime.events)
    }

    @Test
    fun `the calendar's known once read, or once it can't be read at all, and not from the nothing a start has or a first read that failed`() = runBlocking {
        assertFalse(sync.calendarKnown.value, "a start's nothing isn't what the calendar holds")
        ports.failing = true
        sync.refreshCalendar()
        assertFalse(sync.calendarKnown.value, "nor a first read that failed")
        ports.failing = false
        sync.refreshCalendar()
        assertTrue(sync.calendarKnown.value)
        // No permission: nothing in it's to be told, said as known.
        val other = Sync(settings, clock, scope, Syncer(tasks, settings, emptyList(), clock), Ports().apply { allowed = false }, {})
        other.refreshCalendar()
        assertTrue(other.calendarKnown.value)
    }

    @Test
    fun `from the start, the calendars picked read the calendar again, Anki's settings read Anki, and the Teams widget is watched`() = runBlocking {
        sync.start(emptyFlow())
        until("watching the Teams widget") { ports.watching != null }
        untilSeen("the calendar read again, that one left out", { ports.excluded.any { 3L in it } }) { n -> settings.update { it.copy(calendarsExcluded = listOf(3L, 100L + n)) } }
        untilSeen("Anki read again", { setOf(Source.Anki) in ports.syncs }) { n -> settings.update { it.copy(ankiTextbook = 2 + n) } }
    }

    /**
     * [change] made, a new value each time, till [seen]: the start's watches drop the first value they
     * see, so a change made before they're listening is taken for it, as at the app's start.
     */
    private suspend fun untilSeen(what: String, seen: () -> Boolean, change: suspend (Int) -> Unit) {
        var n = 0
        while (!seen()) {
            check(n < 200) { "never: $what" }
            change(n++)
            delay(25)
        }
    }

    /** Epoch millis of [day]'s start in UTC, as an all-day event's are stored. */
    private fun utc(day: String) = Instant.parse("${day}T00:00:00Z").toEpochMilli()

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "never: $what" }
            Thread.sleep(10)
        }
    }

    /** What Android was asked: syncs, the Teams widget's requests and watch, the calendar's reads, the widget's redraws. */
    private class Ports : SyncPorts {
        val syncs: MutableList<Set<Source>?> = Collections.synchronizedList(mutableListOf())
        val requests = AtomicInteger()
        val redraws = AtomicInteger()
        val excluded: MutableList<Set<Long>> = Collections.synchronizedList(mutableListOf())
        @Volatile var answer: TeamsAnswer? = TeamsAnswer(started = true, reason = null)
        val automatic: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())
        @Volatile var watching: (() -> Unit)? = null
        @Volatile var watchingState: (() -> Unit)? = null
        @Volatile var widget: TeamsWidget? = null
        @Volatile var allowed = true
        @Volatile var failing = false
        @Volatile var events: List<CalendarEvent> = emptyList()

        override fun syncNow(sources: Set<Source>?) {
            syncs += sources
        }

        override fun requestTeamsSync(automatic: Boolean): TeamsAnswer? {
            requests.incrementAndGet()
            this.automatic += automatic
            return answer
        }

        override fun watchTeams(onList: () -> Unit, onState: () -> Unit) {
            watching = onList
            watchingState = onState
        }

        override fun teamsWidget(): TeamsWidget? = widget

        override fun calendarAllowed(): Boolean = allowed

        override fun readCalendar(from: Long, to: Long, excluded: Set<Long>): List<CalendarEvent> {
            this.excluded += excluded
            if (failing) throw IOException("The calendar couldn't be read")
            return events
        }

        override suspend fun redraw() {
            redraws.incrementAndGet()
        }
    }
}
