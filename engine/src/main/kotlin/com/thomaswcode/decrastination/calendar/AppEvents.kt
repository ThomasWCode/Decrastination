package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.core.Source
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * The app's events in your calendar (NF-07), known by their URI and package, and the copies of them the calendar's sync can
 * bring back without either: a copy of one of its events that's lost the app's marks is deleted, never an event of yours worded
 * like one (D-43, [isCopy]). Pure.
 */
object AppEvents {
    /**
     * An event as the app writes it: its URI, its words, its times; shown busy in your calendar ([busy]) or free; [allDay], its
     * times a day's midnights in UTC, as the calendar keeps an all-day event's.
     */
    data class Desired(val uri: String, val title: String, val description: String, val start: Long, val end: Long, val busy: Boolean = false, val allDay: Boolean = false)

    /**
     * One of the app's events, as the calendar has it now. Not [marked]: a copy of one that's lost the
     * app's marks (its URI and package), found by its words and a version the app wrote ([isCopy]), to delete.
     */
    data class Existing(val id: Long, val uri: String, val start: Long, val end: Long, val title: String, val description: String, val marked: Boolean = true)

    /** A break outside's words, as the plan's events were written. */
    const val OUTSIDE = "A break outside."

    /** A busy time's words, as the plan's events were written. */
    const val BUSY = "A busy time of yours: no work then."

    /**
     * Whether an event's [description] is in the words the app writes: a piece's, its source first ("Teams. Due …"), a break
     * outside's, or a busy time's. Only one of the signs of a copy ([isCopy]): an event of yours could be worded so.
     */
    fun looksWritten(description: String): Boolean =
        description == OUTSIDE || description == BUSY || Source.entries.any { description.startsWith(it.label + ". ") }

    /** Include all the words, even a note after a line break. Earlier title-only hashes cannot identify a copy. */
    fun version(calendarId: Long, title: String, description: String, start: Long, end: Long): Long {
        val fields = "event\n$calendarId\n$start\n$end\n${title.length}:$title$description"
        val digest = MessageDigest.getInstance("SHA-256").digest(fields.toByteArray(Charsets.UTF_8))
        return ByteBuffer.wrap(digest, 0, 8).long
    }

    /**
     * Whether an event of [calendarId] that has none of the app's marks is a copy of one of its own:
     * in its words ([looksWritten]), with the exact title, description and times it wrote there ([versions],
     * as [version]). The calendar's sync, run while the app changed an event it was still
     * sending, brought it back as a new event, the app's marks left off; such a copy is deleted. Its
     * words alone aren't enough: an event of yours worded like one is never deleted.
     */
    fun isCopy(calendarId: Long, title: String, description: String, start: Long, end: Long, versions: Set<Long>): Boolean =
        looksWritten(description) && version(calendarId, title, description, start, end) in versions

    /** Multiple indistinguishable unmarked rows could include a personal copy. Leave them all for review. */
    fun copies(calendarId: Long, unmarked: List<Existing>, versions: Set<Long>): List<Existing> =
        unmarked.filter { !it.marked && isCopy(calendarId, it.title, it.description, it.start, it.end, versions) }
            .groupBy { version(calendarId, it.title, it.description, it.start, it.end) }.values.mapNotNull { it.singleOrNull() }

    /**
     * Of [desired]'s versions, those an event of yours already has in [calendarId] ([unmarked]: none
     * of the app's marks, in its words), under an event's title at its times before the app has ever
     * written that version (not one of [versions]), so it can't be a copy of one. Not remembered
     * ([remembered]) while it's there, so no write takes it for one.
     */
    fun yours(calendarId: Long, desired: List<Desired>, unmarked: List<Existing>, versions: Set<Long>): Set<Long> {
        val wanted = desired.map { version(calendarId, it.title, it.description, it.start, it.end) }.toSet()
        return unmarked.filter { !it.marked && looksWritten(it.description) }.map { version(calendarId, it.title, it.description, it.start, it.end) }
            .filter { it in wanted && it !in versions }.toSet()
    }

    /** How many versions are remembered ([remembered]): some days of changes, as a copy comes back within minutes. */
    const val MAX_VERSIONS = 2_000

    /** [kept] with [written] remembered, each once, the latest last; past [MAX_VERSIONS], the oldest go. */
    fun remembered(kept: List<Long>, written: List<Long>): List<Long> {
        val fresh = written.distinct()
        return ((kept - fresh.toSet()) + fresh).takeLast(MAX_VERSIONS)
    }
}
