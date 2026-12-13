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

    @Test
    fun `none for work done in its lesson, whose steps among homework aren't counted, unless you've said it's homework (D-196)`() {
        val lesson = task(60, steps = listOf(SubStep("The questions on the sheet", 60, inLesson = true)))
        assertNull(StartBy.day(lesson, Calibration(), now, LONDON))
        assertFalse(StartBy.late(lesson, Calibration(), Fixtures.at("2026-12-11T08:00"), LONDON))
        // Homework with it: the homework's minutes alone, a day; the lot, three.
        val mixed = task(180, steps = listOf(SubStep("Finish the table", 60), SubStep("The questions on the sheet", 120, inLesson = true)))
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(mixed, Calibration(), now, LONDON))
        val said = mixed.copy(mine = Mine(inLesson = SetBy(false, By.You)))
        assertEquals(LocalDate.parse("2026-12-08"), StartBy.day(said, Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(lesson.copy(mine = Mine(inLesson = SetBy(false, By.You))), Calibration(), now, LONDON))
        // Minutes you gave the whole task keep each step's share: the homework's 60 of 180, a day, not all 180 over it alone.
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(mixed.copy(mine = Mine(minutes = SetMinutes(180, By.You))), Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-09"), StartBy.day(mixed.copy(mine = Mine(minutes = SetMinutes(360, By.You))), Calibration(), now, LONDON))
        // A lesson's step done already takes nothing off, and one with its timer run part-way only what's left of it.
        val done = mixed.copy(subSteps = mixed.subSteps.map { if (it.inLesson) it.copy(done = true) else it })
        assertEquals(LocalDate.parse("2026-12-10"), StartBy.day(done, Calibration(), now, LONDON))
        // Said to be the lesson's, with no step read so: none.
        assertNull(StartBy.day(task(60).copy(mine = Mine(inLesson = SetBy(true, By.Felix))), Calibration(), now, LONDON))
    }

    @Test
    fun `never before the day it can first be started, nor after its due day`() {
        // Ten hours' work due Friday 11th: start by Tuesday 1st, but it can't be started before Wednesday 9th.
        val big = task(600)
        assertEquals(LocalDate.parse("2026-12-01"), StartBy.day(big, Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-09"), StartBy.day(big.copy(mine = Mine(from = SetBy(Fixtures.at("2026-12-09T00:00"), By.You))), Calibration(), now, LONDON))
        assertEquals(LocalDate.parse("2026-12-09"), StartBy.day(big.copy(notBefore = Fixtures.at("2026-12-09T08:00")), Calibration(), now, LONDON))
        // So it isn't late on a day it couldn't have been started.
        val held = big.copy(availableFrom = Fixtures.at("2026-12-09T00:00"))
        assertFalse(StartBy.late(held, Calibration(), Fixtures.at("2026-12-08T08:00"), LONDON))
        assertTrue(StartBy.late(held, Calibration(), Fixtures.at("2026-12-10T08:00"), LONDON))
        // A start after its due day is no day to start by: its due day at the latest.
        assertEquals(LocalDate.parse("2026-12-11"), StartBy.day(big.copy(notBefore = Fixtures.at("2026-12-20T08:00")), Calibration(), now, LONDON))
        // One that can be started already keeps its day.
        assertEquals(LocalDate.parse("2026-12-01"), StartBy.day(big.copy(notBefore = Fixtures.at("2026-11-20T08:00")), Calibration(), now, LONDON))
    }
}
