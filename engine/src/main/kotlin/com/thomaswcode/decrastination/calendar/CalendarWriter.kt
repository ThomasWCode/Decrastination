package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.CalendarState
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.ports.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The app's events in your calendar (`calendar.json`'s owner): those the plan wrote taken out of each calendar still to
 * clear, with the copies a sync brought back of them, known by their fingerprints (D-43, [clearOldCalendars]); the calendar's
 * changes watched; and your answers about events (D-44, [answer]). Built like [com.thomaswcode.decrastination.block.Focus]:
 * its store, the clock, the scope, the calendar as a port and small callbacks.
 */
class CalendarWriter(
    private val calendar: JsonStore<CalendarState>,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    /** The calendar on the phone: its events read, written and deleted. */
    private val provider: CalendarProvider,
    /** An event's question answered elsewhere ([answer]): its question in the chat settled. */
    private val settleEvent: suspend (String) -> Unit,
    /** The calendar read again, as an answer changes what it holds. */
    private val reread: suspend () -> Unit,
) {
    /** Held while a calendar's cleared, so two runs never take the same events out together. */
    private val clearing = Mutex()

    /**
     * The app's events taken out of each calendar still to clear, with the copies of them a sync brought back, each calendar
     * kept on the list till that's done (no permission, or a failure, tries again at the next start or change). The
     * fingerprints stay (D-43), though once a calendar's let go nothing looks there for a copy again.
     */
    suspend fun clearOldCalendars() = clearing.withLock {
        val waiting = calendar.value.calendarsToClear
        if (waiting.isEmpty()) return@withLock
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
        runCatching { provider.watch { changes.tryEmit(Unit) } }
            .onSuccess { calendarWatched = it }.onFailure { Log.w(Log.TAG, "Can't watch the calendar", it) }
    }

    /** What's still to clear taken out at the app's start, and again at each change of the calendar, as its permission may come later. */
    fun start() {
        scope.launch {
            clearOldCalendars()
            calendarChanged.collect { clearOldCalendars() }
        }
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
}
