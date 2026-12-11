package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.calendar.AppEvents.Desired
import com.thomaswcode.decrastination.calendar.AppEvents.Existing
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.data.CalendarState
import com.thomaswcode.decrastination.data.ChatMigration
import com.thomaswcode.decrastination.data.CheckNotesMigration
import com.thomaswcode.decrastination.data.CreditMigration
import com.thomaswcode.decrastination.data.EmptyTimetableMigration
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.MemoryMigration
import com.thomaswcode.decrastination.data.NoPlanMigration
import com.thomaswcode.decrastination.data.NotSameMigration
import com.thomaswcode.decrastination.data.PhotoDoorsMigration
import com.thomaswcode.decrastination.data.RuntimeSplit
import com.thomaswcode.decrastination.data.SettingsMigration
import com.thomaswcode.decrastination.data.SpeechMigration
import com.thomaswcode.decrastination.data.StepOrderMigration
import com.thomaswcode.decrastination.data.TasksMigration
import com.thomaswcode.decrastination.data.TimerMigration
import com.thomaswcode.decrastination.data.WeeklyMigration
import com.thomaswcode.decrastination.data.ZoomMigration
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * The app's events in the calendar through the writer, on temporary stores, the calendar provider a calendar in memory
 * ([Calendar]): those the plan wrote taken out with their copies (D-43), the watch, your answers (D-44).
 */
class CalendarWriterTest {
    private val dir: File = Files.createTempDirectory("calendar").toFile()
    private val clock = FixedClock(Fixtures.at("2026-10-19T16:00"), LONDON)
    private val versions = JsonStore(File(dir, "calendar.json"), CalendarState.serializer(), ::CalendarState, migrations = listOf(RuntimeSplit.CALENDAR, NoPlanMigration.CALENDAR))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val calendar = Calendar()
    private val settled: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val rereads = AtomicInteger()
    private val writer = CalendarWriter(versions, clock, scope, calendar, settleEvent = { settled += it }, reread = { rereads.incrementAndGet() })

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
        val version = AppEvents.version(7, event.title, event.start, event.end)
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
    fun `a calendar put on the list again has a copy brought back since taken out at its next change`() = runBlocking {
        versions.update { it.copy(written = listOf(AppEvents.version(7, event.title, event.start, event.end)), calendarsToClear = listOf(7)) }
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

    @Test
    fun `your answer about an event is kept for every event of its name, his question settled and the calendar read again`() = runBlocking {
        writer.answer("open day", "busy")
        assertEquals(mapOf("open day" to "busy"), versions.value.eventAnswers)
        assertEquals(listOf("open day"), settled)
        assertEquals(1, rereads.get())
        // Forgotten: for the rules to judge again.
        writer.answer("open day", null)
        assertEquals(emptyMap<String, String>(), versions.value.eventAnswers)
        assertEquals(2, rereads.get())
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
        data class Event(val id: Long, val calendarId: Long, val uri: String?, val start: Long, val end: Long, val title: String, val description: String)

        val events: MutableList<Event> = Collections.synchronizedList(mutableListOf())
        @Volatile var writable = true
        @Volatile var readable = true
        @Volatile var watches = 0
        @Volatile private var watching: (() -> Unit)? = null
        private var next = 100L

        override fun allowed(): Boolean = writable

        override fun unmarked(calendarId: Long): List<Existing> =
            events.filter { it.calendarId == calendarId && it.uri == null && AppEvents.looksWritten(it.description) }
                .map { Existing(it.id, "", it.start, it.end, it.title, it.description, marked = false) }

        override fun apply(calendarId: Long, zone: ZoneId, inserts: List<Desired>, updates: List<Pair<Long, Desired>>, deletes: List<Long>) {
            inserts.forEach { add(it.uri, it, calendarId) }
            events.removeAll { it.id in deletes }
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
        fun add(uri: String?, want: Desired, calendarId: Long = 7): Long = (next++).also { events += Event(it, calendarId, uri, want.start, want.end, want.title, want.description) }

        /** The calendar announcing a change. */
        fun changed() {
            watching?.invoke()
        }
    }
}
