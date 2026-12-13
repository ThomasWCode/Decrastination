package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.CalendarState
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.ports.Log
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The app's events in your calendar (`calendar.json`'s owner): each dated task's deadline as all-day events in the calendar
 * you picked (D-174, [writeDeadlines]); the app's events taken out of each calendar still to clear, with the copies a sync
 * brought back of them, known by their fingerprints (D-43, [clearOldCalendars]); the calendar's changes watched; and your
 * answers about events (D-44, [answer]). Built like [com.thomaswcode.decrastination.block.Focus]: its store, the clock, the
 * scope, the calendar as a port and small callbacks.
 */
@OptIn(FlowPreview::class)
class CalendarWriter(
    private val calendar: JsonStore<CalendarState>,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    /** The calendar on the phone: its events read, written and deleted. */
    private val provider: CalendarProvider,
    /** The tasks, whose deadlines are written. */
    private val tasks: StateFlow<TaskState>,
    /** The settings: the calendar picked for the app's events ([Settings.calendarWriteId]). */
    private val settings: StateFlow<Settings>,
    /** An event's question answered elsewhere ([answer]): its question in the chat settled. */
    private val settleEvent: suspend (String) -> Unit,
    /** The calendar read again, as an answer changes what it holds. */
    private val reread: suspend () -> Unit,
    /** How long the tasks and the calendar are quiet before the deadlines are written: [QUIET_MS], but in a test. */
    private val quietMs: Long = QUIET_MS,
) {
    /** Held while the calendar's written or a calendar's cleared, so two runs never write or take out the same events together. */
    private val writing = Mutex()

    /**
     * The app's events taken out of each calendar still to clear, with the copies of them a sync brought back, each calendar
     * kept on the list till that's done (no permission, or a failure, tries again at the next start or change). The
     * fingerprints stay (D-43), though once a calendar's let go nothing looks there for a copy again.
     */
    suspend fun clearOldCalendars() = writing.withLock { clearOld() }

    /** [clearOldCalendars], under [writing]. */
    private suspend fun clearOld() {
        val waiting = calendar.value.calendarsToClear
        if (waiting.isEmpty()) return
        val versions = calendar.value.written.toSet()
        val cleared = withContext(Dispatchers.IO) { waiting.filter { clear(it, versions) } }
        if (cleared.isNotEmpty()) calendar.update { it.copy(calendarsToClear = it.calendarsToClear - cleared.toSet()) }
    }

    /**
     * The app's events in [calendarId], all of them, and the copies of them that lost the app's marks, by their words and
     * [versions]. False when they can't be (no permission, or the provider failed), to be tried again.
     */
    private fun clear(calendarId: Long, versions: Set<Long>): Boolean {
        if (!provider.allowed()) return false
        return runCatching {
            provider.deleteOwn(calendarId)
            val copies = provider.unmarked(calendarId).filter { AppEvents.isCopy(calendarId, it.title, it.description, it.start, it.end, versions) }.map { it.id }
            if (copies.isNotEmpty()) provider.apply(calendarId, clock.zone(), emptyList(), emptyList(), copies)
        }.onFailure { Log.w(Log.TAG, "Clearing the calendar failed", it) }.isSuccess
    }

    /** Whether the calendar has changed since it was last read for the deadlines: till it has, deadlines as written last aren't read again. */
    @Volatile
    private var calendarTouched = true

    /** The calendar last written to and the events wanted there then. */
    @Volatile
    private var lastWritten: Pair<Long, List<DeadlineEvents.Event>>? = null

    /**
     * Each dated task's deadline written to the calendar you picked as its all-day events (D-174, [DeadlineEvents]): those
     * wanted and missing written, on days from today on; those changed made as wanted; those no longer wanted (their task
     * done, deleted or given another date) deleted, days gone by too; and copies a sync brought back of its own deleted (D-43).
     * A calendar no longer picked is put on the list to clear first. Each version written is remembered, so a copy of it is
     * known. Only [start]'s writes, once quiet, call it, and its tests.
     */
    internal suspend fun writeDeadlines(): Unit = writing.withLock {
        val id = settings.value.calendarWriteId
        val was = calendar.value.deadlinesIn
        // The calendar picked changed, or none is now: the events written to the one before are taken out of it.
        if (was != null && was != id) calendar.update { it.copy(deadlinesIn = null, calendarsToClear = (it.calendarsToClear + was).distinct()) }
        clearOld()
        if (id == null || !provider.allowed()) return@withLock
        val zone = clock.zone()
        val now = clock.now()
        val desired = DeadlineEvents.desired(tasks.value.tasks, now, zone)
        if (!calendarTouched && lastWritten == (id to desired) && was == id) return@withLock
        calendarTouched = false
        val versions = calendar.value.written.toSet()
        val wrote = try {
            withContext(Dispatchers.IO) {
                val unmarked = provider.unmarked(id)
                val copies = unmarked.filter { AppEvents.isCopy(id, it.title, it.description, it.start, it.end, versions) }.map { it.id }
                // An event of yours with a wanted one's very title and times, there before the app wrote that version: the
                // version isn't remembered while it's there, so no later write takes it for a copy (D-43).
                val yours = AppEvents.yours(id, desired.map { it.desired }, unmarked, versions)
                val diff = DeadlineEvents.diff(desired, provider.existing(id), Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), now)
                provider.apply(id, zone, diff.inserts, diff.updates, diff.deletes + copies)
                (diff.inserts + diff.updates.map { it.second }).map { AppEvents.version(id, it.title, it.start, it.end) }.filterNot { it in yours }
            }
        } catch (e: Throwable) {
            // Not written: the calendar's read again at the next write.
            calendarTouched = true
            throw e
        }
        if (wrote.isNotEmpty() || was != id) {
            calendar.update { state ->
                state.copy(written = AppEvents.remembered(state.written, wrote), deadlinesIn = id)
            }
        }
        lastWritten = id to desired
    }

    /** The calendar announces each change; it's read again once they stop. */
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each change the calendar announces, once it's watched ([watchCalendar]). */
    val calendarChanged: SharedFlow<Unit> = changes

    private var calendarWatched = false

    /**
     * Watches the calendar for changes, once it may be read: at start, and at each read of it
     * after (so allowing it later, in Setup or Android's settings, starts the watching too).
     */
    @Synchronized
    fun watchCalendar() {
        if (calendarWatched) return
        runCatching {
            provider.watch {
                calendarTouched = true
                changes.tryEmit(Unit)
            }
        }.onSuccess { calendarWatched = it }.onFailure { Log.w(Log.TAG, "Can't watch the calendar", it) }
    }

    /**
     * A write wanted, counted: the tasks, the calendar picked or the calendar changed. Written once they're quiet. A state, so
     * one wanted before [start]'s write listens is still seen.
     */
    private val toWrite = MutableStateFlow(0L)

    private fun wantWrite() = toWrite.update { it + 1 }

    /**
     * The deadlines written at the app's start, and again once the tasks, the calendar picked or the calendar itself have
     * been quiet [quietMs] after a change (a burst of a sync's changes is one write, not events inserted and changed again
     * while the calendar's sync has them in hand, which brought copies back); what's still to clear taken out first.
     */
    fun start() {
        scope.launch {
            toWrite.debounce(quietMs).collect { runCatching { writeDeadlines() }.onFailure { Log.w(Log.TAG, "Writing the deadlines to the calendar failed", it) } }
        }
        scope.launch { tasks.collect { wantWrite() } }
        scope.launch { settings.map { it.calendarWriteId }.distinctUntilChanged().collect { wantWrite() } }
        scope.launch { calendarChanged.collect { wantWrite() } }
    }

    /**
     * Your [answer] about every event named [key] (null: forgotten, for the rules to judge again):
     * kept, his question answered, and the calendar read again.
     */
    suspend fun answer(key: String, answer: String?) {
        calendar.update { it.copy(eventAnswers = if (answer == null) it.eventAnswers - key else it.eventAnswers + (key to answer)) }
        settleEvent(key)
        reread()
    }

    companion object {
        /** How long the tasks and the calendar are quiet before the deadlines are written ([start]). */
        const val QUIET_MS = 5_000L
    }
}
