package com.thomaswcode.decrastination.calendar

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.calendar.AppEvents.Desired
import com.thomaswcode.decrastination.calendar.AppEvents.Existing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The app's events in your calendar (NF-07, D-43): how a copy of one is known, and an event of yours never taken for one. */
class AppEventsTest {
    private val five = Fixtures.at("2026-10-13T17:00")
    private val half = Fixtures.at("2026-10-13T17:30")

    private fun want(key: String, start: Long = five, title: String = "Essay") =
        Desired("decrastination://slot/2026-10-13/$key", title, "Teams. Spread over the 3 days to its deadline.", start, start + 30 * 60_000L)

    @Test
    fun `the app's words are a piece's, its source first, a break outside's or a busy time's, not an event of yours`() {
        assertTrue(AppEvents.looksWritten("Yours. Undated: fills spare time this week. First: Open your vocab book"))
        assertTrue(AppEvents.looksWritten("Power Planner. Due Mon 19 Oct."))
        assertTrue(AppEvents.looksWritten(AppEvents.OUTSIDE))
        assertTrue(AppEvents.looksWritten(AppEvents.BUSY))
        assertFalse(AppEvents.looksWritten("Bring the signed form"))
        assertFalse(AppEvents.looksWritten("Teamsheet for Saturday"))
        assertFalse(AppEvents.looksWritten(""))
    }

    @Test
    fun `a copy is one the app wrote, under its title at its times, and an event of yours in its words isn't`() {
        val end = five + 30 * 60_000L
        val words = "Gmail. Due Mon 19 Oct."
        val versions = setOf(AppEvents.version(22, "Essay", words, five, end))
        assertTrue(AppEvents.isCopy(22, "Essay", words, five, end, versions))
        // Worded like one, but never written: yours, kept. Nor one at another time, of another name, or in another calendar.
        assertFalse(AppEvents.isCopy(22, "Dentist", words, five, end, versions))
        assertFalse(AppEvents.isCopy(22, "Essay", words, half, half + 30 * 60_000L, versions))
        assertFalse(AppEvents.isCopy(7, "Essay", words, five, end, versions))
        // At a time the app wrote, but not in its words.
        assertFalse(AppEvents.isCopy(22, "Essay", "Bring the signed form", five, end, versions))
        assertFalse(AppEvents.isCopy(22, "Essay", "$words\nAdded note", five, end, versions))
        // Recorded by the previous implementation for calendar 7, Work, 100 to 200. No description was hashed.
        assertFalse(AppEvents.isCopy(7, "Work", "Teams. Due soon.", 100, 200, setOf(1751115619295141080L)))
    }

    @Test
    fun `an event of yours at an event's title and times before it's written is never remembered, so never taken for a copy`() {
        val end = five + 30 * 60_000L
        val mine = Existing(9, "", five, end, "Essay", want("a").description, marked = false)
        val version = AppEvents.version(22, "Essay", mine.description, five, end)
        val yours = AppEvents.yours(22, listOf(want("a")), listOf(mine), versions = emptySet())
        assertEquals(setOf(version), yours)
        val remembered = AppEvents.remembered(emptyList(), listOf(version).filterNot { it in yours })
        assertFalse(AppEvents.isCopy(22, mine.title, mine.description, mine.start, mine.end, remembered.toSet()))
        // A copy of a version written before is still one, never yours.
        val earlier = AppEvents.version(22, "Essay", want("b").description, half, half + 30 * 60_000L)
        val copy = Existing(10, "", half, half + 30 * 60_000L, "Essay", "Teams. Spread over the 3 days to its deadline.", marked = false)
        assertEquals(emptySet(), AppEvents.yours(22, listOf(want("a"), want("b", start = half)), listOf(copy), setOf(earlier)))
    }

    @Test
    fun `the versions written are remembered once each, the latest last, the oldest let go`() {
        assertEquals(listOf(1L, 3L, 2L, 4L), AppEvents.remembered(listOf(1, 2, 3), listOf(2, 4, 4)))
        val full = (1L..AppEvents.MAX_VERSIONS.toLong()).toList()
        val next = AppEvents.remembered(full, listOf(0L))
        assertEquals(AppEvents.MAX_VERSIONS, next.size)
        assertEquals(listOf(2L, 3L), next.take(2))
        assertEquals(0L, next.last())
        assertEquals(next, AppEvents.remembered(next, listOf(0L)))
    }
}
