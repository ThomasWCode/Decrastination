package com.thomaswcode.decrastination.data

import kotlinx.serialization.Serializable

/**
 * The versions of its events the app has written to calendars, as [com.thomaswcode.decrastination.calendar.AppEvents.version]'s
 * fingerprints, oldest first: how a copy of one that's lost the app's marks is told from an event of yours worded like one, which
 * is never deleted (D-43); the calendars whose events of the app's are still to be taken out, and the one the deadlines are in.
 * The calendar writer's. Kept in `calendar.json`.
 */
@Serializable
data class CalendarState(
    val written: List<Long> = emptyList(),
    /** Calendars whose events of the app's are still to be taken out (no permission, or a failure, the last time). */
    val calendarsToClear: List<Long> = emptyList(),
    /** The calendar the deadlines' events were last written to (D-174): taken out of it once another, or none, is picked. */
    val deadlinesIn: Long? = null,
    /** The shape this is in ([Migration]): raised with each change of it. */
    val version: Int = 5,
)
