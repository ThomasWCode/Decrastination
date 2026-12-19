package com.thomaswcode.decrastination.calendar

import java.time.ZoneId

/**
 * What [CalendarWriter] asks of the calendar provider (docs/plan_v4/architecture.md §Ports),
 * so its rules are tested without it: the app's events read, and those worded like them; inserts, updates and deletes made
 * in one batch; the app's events in a calendar deleted; and the calendar's changes watched. `PhoneCalendar` on the phone, events in memory in a test.
 */
interface CalendarProvider {
    /** Whether events may be written. */
    fun allowed(): Boolean

    /** The app's events in [calendarId] (its package on them), not deleted, whenever they are. */
    fun existing(calendarId: Long): List<AppEvents.Existing>

    /**
     * The events in [calendarId] with no app's marks in its words ([AppEvents.looksWritten]),
     * whenever they are: copies of its own the calendar's sync brought back without them
     * ([AppEvents.isCopy]), or events of yours so worded.
     */
    fun unmarked(calendarId: Long): List<AppEvents.Existing>

    /**
     * In [calendarId], [inserts] made, each event [updates] names (by its id) made what it says, and
     * [deletes] (marked ids) deleted, in one batch. Delete unmarked [copies] only while they still match.
     */
    fun apply(calendarId: Long, zone: ZoneId, inserts: List<AppEvents.Desired>, updates: List<Pair<Long, AppEvents.Desired>>, deletes: List<Long>, copies: List<AppEvents.Existing>)

    /** The app's events in [calendarId], all of them, deleted by its package. */
    fun deleteOwn(calendarId: Long)

    /** [onChange] at each change the calendar announces, once its events may be read: false while they can't be. */
    fun watch(onChange: () -> Unit): Boolean
}
