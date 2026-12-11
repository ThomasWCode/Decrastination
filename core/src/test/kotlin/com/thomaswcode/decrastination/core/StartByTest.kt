package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A task's start-by day (D-173): its due day less the days its minutes left need at an hour a day, each task alone. */
class StartByTest {
    private val now = Fixtures.at("2026-12-07T17:00")

    private fun task(minutes: Int, due: String? = "2026-12-11T23:59", kind: Kind = Kind.Homework, source: Source = Source.Teams, sourceId: String = "a", steps: List<SubStep> = emptyList(), worked: Int = 0) =
        TaskItem(
            id = TaskItem.id(source, sourceId), source = source, sourceId = sourceId, title = "An essay", kind = kind, dueAt = due?.let(Fixtures::at),
            sourceEffortMin = minutes, firstSeenAt = 0, lastSeenAt = 0, subSteps = steps, workedMin = worked, sourceValues = SourceValues(kind, due?.let(Fixtures::at)),
        )

    @Test
    fun `an hour a day of what's left, rounded up, one day at least`() {
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(task(40), Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(task(60), Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-08"), StartBy.day(task(180), Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-01"), StartBy.day(task(600), Calibration(), now, LONDON))
        assertEquals(listOf(1, 1, 1, 2, 10), listOf(0, 1, 60, 61, 600).map(StartBy::days))
    }

    @Test
    fun `the minutes are what's left at your pace`() {
        val slower = Calibration(multipliers = mapOf("Homework|" to 2.0))
        assertEquals(LocalDate.parse("2026-12-05"), StartBy.day(task(180), slower, now, LONDON))
        // Minutes worked come off what's left.
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(task(180, worked = 150), Calibration(), now, LONDON))
    }

    @Test
    fun `none for an event, the daily cards, a task with no date, or one done`() {
        assertNull(StartBy.day(task(60, kind = Kind.Event), Calibration(), now, LONDON))
        assertNull(StartBy.day(task(20, source = Source.Anki, sourceId = AnkiRules.QUOTA_PREFIX + "2026-12-07"), Calibration(), now, LONDON))
        assertNull(StartBy.day(task(60, due = null), Calibration(), now, LONDON))
        assertNull(StartBy.day(task(60).copy(status = Status.Done), Calibration(), now, LONDON))
        // A deck for homework has its assignment's date, so it has one.
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(task(30, source = Source.Anki, sourceId = "deck:12"), Calibration(), now, LONDON))
    }

    @Test
    fun `late only past its start-by day, untouched and not yet overdue`() {
        val big = task(300)
        assertFalse(StartBy.late(big, Calibration(), Fixtures.at("2026-12-06T08:00"), LONDON))
        assertFalse(StartBy.late(big, Calibration(), Fixtures.at("2026-12-06T23:00"), LONDON))
        assertTrue(StartBy.late(big, Calibration(), Fixtures.at("2026-12-07T08:00"), LONDON))
        assertFalse(StartBy.late(big.copy(subSteps = listOf(SubStep("Plan it", 30, done = true), SubStep("Write it", 270))), Calibration(), Fixtures.at("2026-12-07T08:00"), LONDON))
        assertFalse(StartBy.late(big.copy(workedMin = 10), Calibration(), Fixtures.at("2026-12-07T08:00"), LONDON))
        assertFalse(StartBy.late(big, Calibration(), Fixtures.at("2026-12-12T08:00"), LONDON))
    }
}
