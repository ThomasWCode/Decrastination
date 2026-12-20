package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.MemoryTidyRecord
import com.thomaswcode.decrastination.data.WeeklyReview
import com.thomaswcode.decrastination.learn.Stats
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Stats page and the weeks' records say (docs/spec/learning.md), the phone's and the website's alike. */
class StatsPageTest {
    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val today = StatsPage.Today(spentUsd = 1.5, calls = 2, capUsd = 5, claudeOff = false)

    private fun summary(log: ActivityLog = ActivityLog()) = Stats.summary(log, Fixtures.at("2026-10-14T12:00"), zone)

    @Test
    fun `a period's days are its own, and this term's as the calendar has them`() {
        assertEquals(14, StatsPage.days(Stats.DAYS, LocalDate.of(2026, 10, 14)) { true })
        assertEquals(42, StatsPage.days(StatsPage.SIX_WEEKS, LocalDate.of(2026, 10, 14)) { true })
        assertTrue(StatsPage.days(StatsPage.TERM, LocalDate.of(2026, 10, 14)) { it.isAfter(LocalDate.of(2026, 10, 1)) } in 1..14)
    }

    @Test
    fun `the tiles say what's what, in the phone's words`() {
        val tiles = StatsPage.tiles(summary(), today)
        assertEquals(listOf("Finished", "Claude this month"), tiles.map { it.label })
        assertEquals("$1.50", tiles[1].value)
        assertEquals("2 calls, cap $5", tiles[1].note)
        assertEquals("none with a deadline", tiles[0].note)
    }

    @Test
    fun `Claude off says so, and one call is one`() {
        assertEquals("Off", StatsPage.tiles(summary(), today.copy(claudeOff = true))[1].value)
        assertEquals("nothing sent", StatsPage.tiles(summary(), today.copy(claudeOff = true))[1].note)
        assertEquals("1 call", StatsPage.tiles(summary(), today.copy(calls = 1, capUsd = null))[1].note)
    }

    @Test
    fun `a subject's line has only what applies`() {
        assertEquals("Maths: 1 finished", StatsPage.subject(Stats.SubjectRow("Maths", 1, 0, 0)))
        assertEquals("Maths: 2 finished, 1 of 2 on time", StatsPage.subject(Stats.SubjectRow("Maths", 2, 2, 1)))
    }

    @Test
    fun `a day's line has only what applies, and an empty day fades`() {
        val empty = Stats.Day(LocalDate.of(2026, 10, 14), 0)
        assertEquals("0 done", StatsPage.day(empty))
        assertTrue(StatsPage.quiet(empty))
        val full = Stats.Day(LocalDate.of(2026, 10, 14), 2)
        assertEquals("2 done", StatsPage.day(full))
        assertFalse(StatsPage.quiet(full))
    }

    @Test
    fun `in full, a term says so, and Claude off says nothing was sent`() {
        val lines = StatsPage.inFull(summary(), today, 30, term = true)
        assertTrue("Shown: the last 30 days, this term." in lines)
        assertTrue("Claude this month: $1.50 of $5 in 2 calls." in lines)
        assertTrue("Claude this month: off: nothing sent." in StatsPage.inFull(summary(), today.copy(claudeOff = true), 14, term = false))
        assertTrue("Shown: the last 14 days." in StatsPage.inFull(summary(), today, 14, term = false))
    }

    @Test
    fun `a tidy can be undone only while what's remembered is as it left it`() {
        val after = listOf(Fact("school", "Takes the bus", 1L))
        val review = WeeklyReview(1L, emptyList(), memoryTidy = MemoryTidyRecord(after + after, after))
        val log = ActivityLog(reviews = listOf(review))
        assertEquals(1L, log.undoableTidy(after)?.at)
        assertNull(log.undoableTidy(emptyList()))
    }
}
