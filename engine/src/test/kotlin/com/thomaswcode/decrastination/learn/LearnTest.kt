package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.DayKind
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.SchoolDays
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.PaceWord
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

private fun done(
    task: String,
    kind: Kind = Kind.Homework,
    className: String? = "12.1 Physics",
    estimate: Int = 40,
    worked: Int = 0,
    dueAt: Long? = Fixtures.at("2026-10-20T09:00"),
    doneAt: Long = Fixtures.at("2026-10-18T19:00"),
    assessment: String? = null,
) = CompletionRecord(task, task, Source.Teams, kind, className, estimate, worked, dueAt, 0, doneAt, assessment)

class CalibratorTest {
    @Test
    fun `a completion planned by your own minutes teaches nothing of the app's estimates`() {
        // Timed, and twice its estimate: but the estimate was yours, which no multiplier is laid over.
        val yours = done("a", estimate = 30, worked = 60).copy(yourEstimate = true, assessment = Calibrator.HARDER)
        assertEquals(emptyMap(), Calibrator.multipliers(listOf(yours)))
    }


    @Test
    fun `a calibration from before evidence was counted is made again under its rule`() {
        // Learned before 1.8.0: the class's own, and no counts kept.
        val one = listOf(done("a", assessment = Calibrator.HARDER))
        val old = Calibration(multipliers = mapOf("Homework|" to 1.18, "Homework|12.1 Physics" to 1.18))
        val now = Calibrator.upgraded(old, one)!!
        assertTrue(now.counted)
        assertNull(now.multipliers["Homework|12.1 Physics"])
        assertEquals(1.10, now.multipliers.getValue("Homework|"), 1e-9)
        // One made since: left as it is.
        assertNull(Calibrator.upgraded(now, one))
        assertNull(Calibrator.upgraded(Calibration(multipliers = mapOf("Homework|" to 1.1), counted = true), one))
        assertNull(Calibrator.upgraded(Calibration(), one))
        assertTrue(Calibrator.learn(ActivityLog(), Calibration()).calibration.counted)
    }

    @Test
    fun `harder and easier nudge it, and minutes worked teach nothing (D-112)`() {
        assertEquals(1.10, Calibrator.multipliers(listOf(done("a", assessment = Calibrator.HARDER))).getValue("Homework|"), 1e-9)
        assertEquals(0.90, Calibrator.multipliers(listOf(done("a", assessment = Calibrator.EASIER))).getValue("Homework|"), 1e-9)
        // No answer, whatever was worked: nothing learned.
        assertEquals(emptyMap(), Calibrator.multipliers(listOf(done("a"), done("b", worked = 90))))
    }

    private fun word(times: Double, at: String = "2026-10-11T19:00", className: String? = "12.1 Physics") = PaceWord("w$at", "t", "Sheet", Kind.Homework, className, Fixtures.at(at), times)

    @Test
    fun `an assessment given after a class pace change is ordered by completion`() {
        val earlier = done("earlier", doneAt = Fixtures.at("2026-10-10T19:00"), className = "Other")
        val log = ActivityLog(completions = listOf(earlier), paces = listOf(word(2.0, className = "Group")))
        val key = "Homework|Group"
        val before = Calibrator.learn(log, Calibration()).calibration
        assertEquals(2.0, before.multipliers[key])
        val later = Assessment.answered(log, earlier.taskId, earlier.doneAt, Calibrator.HARDER, null)
        // The other class's assessment changes the kind before Group takes its own starting value.
        assertEquals(2.2, Calibrator.learn(later, before).calibration.multipliers.getValue(key), 1e-9)
        assertEquals(2.0, before.multipliers[key])
    }

    @Test
    fun `what you say of a class's work gives it a figure of its own from its kind's then, which your answers move after (D-186)`() {
        val before = done("a", doneAt = Fixtures.at("2026-10-10T19:00"), assessment = Calibrator.HARDER)
        val after = done("b", doneAt = Fixtures.at("2026-10-12T19:00"), assessment = Calibrator.HARDER)
        val class1 = "Homework|${before.className}"
        val word = word(2.0, className = before.className)
        // The kind's 1.1 by then, twice over; then harder moves both.
        assertEquals(mapOf("Homework|" to 1.1, class1 to 2.2), Calibrator.multipliers(listOf(before), listOf(word)).mapValues { Math.round(it.value * 1000) / 1000.0 })
        assertEquals(mapOf("Homework|" to 1.21, class1 to 2.42), Calibrator.multipliers(listOf(before, after), listOf(word)).mapValues { Math.round(it.value * 1000) / 1000.0 })
        // Another class's answer before the word moves the kind's, which the word starts from; one after it doesn't move this class's.
        val other = done("b", doneAt = Fixtures.at("2026-10-10T19:00"), assessment = Calibrator.HARDER).copy(className = "12.2 Chemistry")
        assertEquals(2.2, Calibrator.multipliers(listOf(other), listOf(word)).getValue(class1), 1e-9)
        assertEquals(2.0, Calibrator.multipliers(listOf(other.copy(doneAt = Fixtures.at("2026-10-12T19:00"))), listOf(word)).getValue(class1), 1e-9)
        // With no word of it, a class has none of its own; with no class, the word is the kind's.
        assertEquals(setOf("Homework|"), Calibrator.multipliers(listOf(before, after)).keys)
        assertEquals(mapOf("Homework|" to 2.0), Calibrator.multipliers(emptyList(), listOf(word(2.0, className = null))))
        // Held to what a pace can be, however often it's said.
        assertEquals(Calibrator.MAX_MULTIPLIER, Calibrator.multipliers(emptyList(), listOf(word(2.0), word(2.0, at = "2026-10-12T19:00"))).getValue("Homework|12.1 Physics"))
        assertEquals(Calibrator.MIN_MULTIPLIER, Calibrator.multipliers(emptyList(), listOf(word(0.5), word(0.5, at = "2026-10-12T19:00"))).getValue("Homework|12.1 Physics"))
    }

    @Test
    fun `a class forgotten, or a reset, forgets what you'd said of it, not what you say after`() {
        val log = ActivityLog(paces = listOf(word(2.0)))
        val key = "Homework|12.1 Physics"
        assertEquals(2.0, Calibrator.learn(log, Calibration()).calibration.multipliers[key])
        assertEquals(null, Calibrator.learn(log, Calibration(forgotten = mapOf(key to Fixtures.at("2026-10-12T00:00")))).calibration.multipliers[key])
        assertEquals(null, Calibrator.learn(log, Calibration(learnFrom = Fixtures.at("2026-10-12T00:00"))).calibration.multipliers[key])
        val again = log.copy(paces = log.paces + word(1.5, at = "2026-10-13T19:00"))
        assertEquals(1.5, Calibrator.learn(again, Calibration(forgotten = mapOf(key to Fixtures.at("2026-10-12T00:00")))).calibration.multipliers[key])
        val rows = Stats.calibrationRows(Calibration(multipliers = mapOf(key to 3.0)), paces = again.paces)
        assertEquals("Homework, 12.1 Physics: takes 3× the estimate (you told Felix 2×, 1.5×)", rows.single().line)
        // Said on a figure that stood elsewhere: what you said beside what it comes to.
        val onKind = Stats.calibrationRows(Calibration(multipliers = mapOf(key to 1.35, "Homework|" to 0.9)), paces = listOf(word(1.5)))
        assertEquals("Homework, 12.1 Physics: takes 1.35× the estimate (you told Felix 1.5×)", onKind.single { it.forget == key }.line)
    }

    @Test
    fun `a multiplier gone back to its fallback is said`() {
        val previous = Calibration(multipliers = mapOf("Homework|12.1 Physics" to 1.5))
        val learned = Calibrator.learn(ActivityLog(), previous)
        assertTrue(learned.changes.any { "Homework in 12.1 Physics takes ×1.00" in it }, learned.changes.toString())
    }

    @Test
    fun `an answer is kept on the completion it's about`() {
        val log = ActivityLog(completions = listOf(done("t", doneAt = Fixtures.at("2026-10-10T19:00")), done("t", doneAt = Fixtures.at("2026-10-12T19:00"))))
        val answered = Assessment.answered(log, "t", Fixtures.at("2026-10-10T19:00"), Calibrator.HARDER, null)
        assertEquals(listOf(Calibrator.HARDER, null), answered.completions.map { it.assessment })
    }

    @Test
    fun `what changed is said in words`() {
        val learned = Calibrator.learn(ActivityLog(completions = listOf(done("a", assessment = Calibrator.HARDER))), Calibration())
        // The kind's figure, never the class's own, which needed timed pieces (IMP-P2-016).
        assertTrue(learned.changes.any { "Homework, any class takes ×1.10" in it }, learned.changes.toString())
        assertTrue(learned.changes.none { "12.1 Physics" in it }, learned.changes.toString())
    }
}

class EventJudgeTest {
    @Test
    fun `untitled events are named apart`() {
        val a = CalendarEvent(1, "", Fixtures.at("2026-10-10T10:00"), Fixtures.at("2026-10-10T18:00"), allDay = false)
        val b = CalendarEvent(2, " ", Fixtures.at("2026-10-11T10:00"), Fixtures.at("2026-10-11T18:00"), allDay = false)
        assertTrue(EventJudge.key(a) != EventJudge.key(b))
        assertEquals("party", EventJudge.key(CalendarEvent(3, " Party ", Fixtures.at("2026-10-12T20:00"), Fixtures.at("2026-10-12T23:00"), allDay = false)))
    }

    @Test
    fun `an all-day event's days are its dates as stored, a timed one's where you are`() {
        val utcMidnight = LocalDate.parse("2026-10-12").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(listOf(LocalDate.parse("2026-10-12"), LocalDate.parse("2026-10-13")), EventJudge.days(CalendarEvent(6, "Trip", utcMidnight, utcMidnight + 2 * DAY, allDay = true), LONDON))
        // Just after midnight in summer time: still Saturday here, though Friday in UTC.
        assertEquals(listOf(LocalDate.parse("2026-10-10")), EventJudge.days(CalendarEvent(5, "Party", Fixtures.at("2026-10-10T00:30"), Fixtures.at("2026-10-10T05:00"), allDay = false), LONDON))
    }
}

class CalendarTimeTest {
    @Test
    fun `the calendar is read ninety days ahead, to that day's end`() {
        // 90 days on from Thursday 15 Oct is Wednesday 13 Jan: read until its midnight, whatever the time now.
        assertEquals(Fixtures.at("2027-01-14T00:00"), CalendarTime.readUntil(Fixtures.at("2026-10-15T17:00"), LONDON))
        assertEquals(Fixtures.at("2027-01-14T00:00"), CalendarTime.readUntil(Fixtures.at("2026-10-15T00:05"), LONDON))
    }
}

class ForgetTest {
    @Test
    fun `a class forgotten learns nothing from its work before, and afresh from its work after`() {
        fun done(at: String, worked: Int) = CompletionRecord(
            taskId = "t$at", title = "t", source = Source.Teams, kind = Kind.Homework,
            className = "Physics", estimateMin = 30, workedMin = worked, firstSeenAt = Fixtures.at(at) - 3_600_000L,
            doneAt = Fixtures.at(at),
        )
        val before = listOf("2026-10-01T18:00", "2026-10-02T18:00", "2026-10-03T18:00").map { done(it, 60).copy(assessment = Calibrator.HARDER) }
        val forgetting = Calibration(forgotten = mapOf("Homework|Physics" to Fixtures.at("2026-10-04T00:00")))
        assertEquals(emptyList(), Calibrator.remembered(before, forgetting))
        val after = before + listOf("2026-10-05T18:00", "2026-10-06T18:00", "2026-10-07T18:00").map { done(it, 30).copy(assessment = Calibrator.EASIER) }
        assertEquals(3, Calibrator.remembered(after, forgetting).size)
        val learned = Calibrator.learn(ActivityLog(completions = after), forgetting).calibration
        // The kind's own, from what came after alone: three easier.
        assertEquals(0.9 * 0.9 * 0.9, learned.multipliers.getValue("Homework|"), 1e-9)
        assertEquals(forgetting.forgotten, learned.forgotten)
    }

    @Test
    fun `reset, the calibration learns only from what comes after`() {
        fun done(at: String, worked: Int) = CompletionRecord(
            taskId = "t$at", title = "t", source = Source.Teams, kind = Kind.Homework,
            estimateMin = 30, workedMin = worked, firstSeenAt = Fixtures.at(at) - 3_600_000L, doneAt = Fixtures.at(at),
        )
        val reset = Calibration(learnFrom = Fixtures.at("2026-10-04T00:00"))
        val log = ActivityLog(completions = listOf(done("2026-10-01T18:00", 90).copy(assessment = Calibrator.HARDER), done("2026-10-05T18:00", 30).copy(assessment = Calibrator.EASIER)))
        assertEquals(listOf("t2026-10-05T18:00"), Calibrator.remembered(log.completions, reset).map { it.taskId })
        val learned = Calibrator.learn(log, reset).calibration
        assertEquals(0.9, learned.multipliers.getValue("Homework|"), 1e-9)
        assertEquals(reset.learnFrom, learned.learnFrom)
    }

}

