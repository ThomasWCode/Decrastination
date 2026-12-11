package com.thomaswcode.decrastination.data

import kotlinx.serialization.Serializable

/**
 * The versions of its events the app has written to calendars, as [com.thomaswcode.decrastination.calendar.AppEvents.version]'s
 * fingerprints, oldest first: how a copy of one that's lost the app's marks is told from an event of yours worded like one, which
 * is never deleted (D-43); the calendars whose events of the app's are still to be taken out, and the one the deadlines are in;
 * your answers about events. The calendar writer's (its events' questions are the sync's). Kept in `calendar.json`.
 */
@Serializable
data class CalendarState(
    val written: List<Long> = emptyList(),
    /** Calendars whose events of the app's are still to be taken out (no permission, or a failure, the last time). */
    val calendarsToClear: List<Long> = emptyList(),
    /** Your answers about calendar events, by name: "free", "busy" or "load:<minutes>" (Q7). */
    val eventAnswers: Map<String, String> = emptyMap(),
    /** Events you've been asked about, by name, so each is asked once. */
    val eventsAsked: Set<String> = emptySet(),
    /** The calendar the deadlines' events were last written to (D-174): taken out of it once another, or none, is picked. */
    val deadlinesIn: Long? = null,
    /** The shape this is in ([Migration]): raised with each change of it. */
    val version: Int = 4,
)
