package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Busy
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
        assertEquals("Homework, 12.1 Physics: takes 3× the estimate (from what you told Felix: 2×, 1.5×)", rows.single().line)
        // Said on a figure that stood elsewhere: what you said beside what it comes to.
        val onKind = Stats.calibrationRows(Calibration(multipliers = mapOf(key to 1.35, "Homework|" to 0.9)), paces = listOf(word(1.5)))
        assertEquals("Homework, 12.1 Physics: takes 1.35× the estimate (from what you told Felix: 1.5×)", onKind.single { it.forget == key }.line)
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
    private val start = Fixtures.at("2026-10-10T14:00")

    private fun event(title: String, allDay: Boolean = false, busy: Boolean = true, calendar: String = "Thomas", hours: Int = 2) = CalendarEvent(
        id = title.hashCode().toLong(), title = title, start = if (allDay) LocalDate.parse("2026-10-10").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() else start,
        end = if (allDay) LocalDate.parse("2026-10-11").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() else start + hours * HOUR,
        allDay = allDay, busy = busy, calendar = calendar,
    )

    @Test
    fun `a lesson takes its slot, a train doesn't, an all-day event is asked about`() {
        assertEquals(EventJudge.Judgement.Busy, EventJudge.judge(event("Drum lesson"), emptyMap()))
        assertEquals(EventJudge.Judgement.Free, EventJudge.judge(event("Train to Manchester"), emptyMap()))
        // Marked free in the calendar.
        assertEquals(EventJudge.Judgement.Free, EventJudge.judge(event("Football", busy = false), emptyMap()))
        assertEquals(EventJudge.Judgement.Ask, EventJudge.judge(event("Van hire", allDay = true), emptyMap()))
        // Booked 9 to 6 rather than all day: still asked about, not nine hours gone.
        assertEquals(EventJudge.Judgement.Ask, EventJudge.judge(event("Van hire", hours = 9), emptyMap()))
        assertEquals(EventJudge.Judgement.Free, EventJudge.judge(event("Bank holiday", allDay = true, calendar = "Holidays in United Kingdom"), emptyMap()))
    }

    @Test
    fun `a timed event saying it's optional or tentative is asked about`() {
        // DX-12: its own words say it may not need you; an all-day one is asked about anyway.
        assertEquals(EventJudge.Judgement.Ask, EventJudge.judge(event("Revision club").copy(description = "Optional: drop in if you can"), emptyMap()))
        assertEquals(EventJudge.Judgement.Ask, EventJudge.judge(event("Planning call").copy(description = "Tentative, to be confirmed", location = "Zoom"), emptyMap()))
        assertEquals(EventJudge.Judgement.Busy, EventJudge.judge(event("Drum lesson").copy(description = "Bring the optionality worksheet"), emptyMap()))
        // Marked free, it's free whatever it says.
        assertEquals(EventJudge.Judgement.Free, EventJudge.judge(event("Revision club", busy = false).copy(description = "Optional"), emptyMap()))
    }

    @Test
    fun `your answer holds for every event of that name`() {
        val answers = mapOf("van hire" to "load:${EventJudge.FEW_HOURS_MIN}")
        val time = EventJudge.time(listOf(event("Van Hire", allDay = true), event("Drum lesson")), answers, LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(mapOf(LocalDate.parse("2026-10-10") to EventJudge.FEW_HOURS_MIN), time.dayLoads)
        assertEquals(1, time.busy.size)
        assertEquals(emptyList(), time.toAsk)
    }

    @Test
    fun `a timed event's minutes are busy at its ends, half at its start and the rest at its end`() {
        // Q147: a 15:00 to 17:20 train told to take 70 minutes: 15:00 to 15:35 and 16:45 to 17:20, its middle free.
        val train = CalendarEvent(7, "Train", Fixtures.at("2026-10-10T15:00"), Fixtures.at("2026-10-10T17:20"), allDay = false)
        val time = EventJudge.time(listOf(train), mapOf("train" to "load:70"), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(listOf(Busy(Fixtures.at("2026-10-10T15:00"), Fixtures.at("2026-10-10T15:35")), Busy(Fixtures.at("2026-10-10T16:45"), Fixtures.at("2026-10-10T17:20"))), time.busy)
        assertEquals(emptyMap(), time.dayLoads)
    }

    @Test
    fun `odd minutes put the start's half down and the rest at the end`() {
        val train = CalendarEvent(7, "Train", Fixtures.at("2026-10-10T15:00"), Fixtures.at("2026-10-10T17:21"), allDay = false)
        assertEquals(listOf(Busy(train.start, Fixtures.at("2026-10-10T15:35")), Busy(Fixtures.at("2026-10-10T16:45"), train.end)), EventJudge.within(train, 71))
        // A single minute: none at its start, the one at its end.
        assertEquals(listOf(Busy(Fixtures.at("2026-10-10T17:20"), train.end)), EventJudge.within(train, 1))
        assertEquals(emptyList(), EventJudge.within(train, 0))
    }

    @Test
    fun `minutes as long as a timed event take all of it, longer ones what's over straight after it too`() {
        // Q148: a 19:00 to 21:00 concert said to take 3 hours of the evening: busy 19:00 to 22:00, in the plan alone.
        val concert = CalendarEvent(8, "Concert", Fixtures.at("2026-10-10T19:00"), Fixtures.at("2026-10-10T21:00"), allDay = false)
        assertEquals(listOf(Busy(concert.start, concert.end)), EventJudge.time(listOf(concert), mapOf("concert" to "load:120"), LONDON, askUntil = Long.MAX_VALUE).busy)
        val longer = EventJudge.time(listOf(concert), mapOf("concert" to "load:180"), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(listOf(Busy(concert.start, Fixtures.at("2026-10-10T22:00"))), longer.busy)
        assertEquals(emptyMap(), longer.dayLoads)
    }

    @Test
    fun `a timed event across midnight takes its end's part from the next day, and what's over after it`() {
        val night = CalendarEvent(9, "Party", Fixtures.at("2026-10-10T22:00"), Fixtures.at("2026-10-11T02:00"), allDay = false)
        val time = EventJudge.time(listOf(night), mapOf(EventJudge.key(night) to "load:180"), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(listOf(Busy(night.start, Fixtures.at("2026-10-10T23:30")), Busy(Fixtures.at("2026-10-11T00:30"), night.end)), time.busy)
        assertEquals(emptyMap(), time.dayLoads)
        val over = EventJudge.time(listOf(night), mapOf(EventJudge.key(night) to "load:300"), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(listOf(Busy(night.start, Fixtures.at("2026-10-11T03:00"))), over.busy)
    }

    @Test
    fun `an all-day event's minutes stay at no set time on each of its days`() {
        val trip = CalendarEvent(
            6, "Field trip", LocalDate.parse("2026-10-10").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            LocalDate.parse("2026-10-12").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), allDay = true,
        )
        val time = EventJudge.time(listOf(trip), mapOf("field trip" to "load:90"), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(mapOf(LocalDate.parse("2026-10-10") to 90, LocalDate.parse("2026-10-11") to 90), time.dayLoads)
        assertEquals(emptyList(), time.busy)
    }

    @Test
    fun `untitled events are answered apart`() {
        val a = CalendarEvent(1, "", Fixtures.at("2026-10-10T10:00"), Fixtures.at("2026-10-10T18:00"), allDay = false)
        val b = CalendarEvent(2, " ", Fixtures.at("2026-10-11T10:00"), Fixtures.at("2026-10-11T18:00"), allDay = false)
        assertTrue(EventJudge.key(a) != EventJudge.key(b))
        assertEquals("party", EventJudge.key(CalendarEvent(3, " Party ", Fixtures.at("2026-10-12T20:00"), Fixtures.at("2026-10-12T23:00"), allDay = false)))
    }

    @Test
    fun `an all-day event past the week ahead counts as a few hours of its day, not a question`() {
        // Seen on Thursday 8 Oct: the van hire on Saturday is asked about, all of its day till you
        // answer; a trip three weeks on isn't asked yet (DX-14), but takes its few hours out of its
        // day meanwhile.
        val now = Fixtures.at("2026-10-08T17:00")
        val trip = CalendarEvent(5, "School trip", LocalDate.parse("2026-10-29").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), LocalDate.parse("2026-10-30").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), allDay = true)
        val time = EventJudge.time(listOf(event("Van hire", allDay = true), trip), emptyMap(), LONDON, askUntil = now + 7 * DAY)
        assertEquals(listOf("Van hire"), time.toAsk.map { it.title })
        assertEquals(mapOf(LocalDate.parse("2026-10-10") to 24 * 60, LocalDate.parse("2026-10-29") to EventJudge.FEW_HOURS_MIN), time.dayLoads)
        // Answered, the answer holds there too.
        val answered = EventJudge.time(listOf(trip), mapOf(EventJudge.key(trip) to "busy"), LONDON, askUntil = now + 7 * DAY)
        assertEquals(mapOf(LocalDate.parse("2026-10-29") to 24 * 60), answered.dayLoads)
    }

    @Test
    fun `a long timed event past the week ahead takes a few hours inside it, not of its day`() {
        // Nine hours on a Thursday three weeks on: its few hours at its ends, meanwhile.
        val now = Fixtures.at("2026-10-08T17:00")
        val hire = CalendarEvent(5, "Van hire", Fixtures.at("2026-10-29T09:00"), Fixtures.at("2026-10-29T18:00"), allDay = false)
        val time = EventJudge.time(listOf(hire), emptyMap(), LONDON, askUntil = now + 7 * DAY)
        assertEquals(emptyList(), time.toAsk)
        assertEquals(emptyMap(), time.dayLoads)
        assertEquals(listOf(Busy(hire.start, Fixtures.at("2026-10-29T10:30")), Busy(Fixtures.at("2026-10-29T16:30"), hire.end)), time.busy)
    }

    @Test
    fun `a timed event under four hours has half of it, kept as half its minutes, others a few hours`() {
        // Q149: half of a 141-minute train, rounded down; an all-day event or a nine-hour one, a few hours.
        val train = CalendarEvent(7, "Train", Fixtures.at("2026-10-10T15:00"), Fixtures.at("2026-10-10T17:21"), allDay = false)
        assertEquals(listOf("All of it" to "busy", "Half of it" to "load:70", "None" to "free"), CalendarTime.answers(train))
        assertEquals(listOf("All of it" to "busy", "Half of it" to "load:119", "None" to "free"), CalendarTime.answers(event("Club", hours = 4).copy(end = start + 4 * HOUR - 60_000L)))
        assertEquals(CalendarTime.ANSWERS, CalendarTime.answers(event("Van hire", hours = 4)))
        assertEquals(CalendarTime.ANSWERS, CalendarTime.answers(event("Van hire", allDay = true)))
        // A question's answers are its event's as last read, found by its name and start; one gone, the three of old.
        assertEquals(CalendarTime.answers(train), CalendarTime.answers("train", train.start, listOf(event("Van hire", allDay = true), train)))
        assertEquals(CalendarTime.ANSWERS, CalendarTime.answers("train", train.start + HOUR, listOf(train)))
        assertEquals(CalendarTime.ANSWERS, CalendarTime.answers("train", null, listOf(train)))
    }

    @Test
    fun `a short tentative event past the week ahead takes half of it meanwhile, at its ends`() {
        val now = Fixtures.at("2026-10-08T17:00")
        val club = CalendarEvent(5, "Revision club", Fixtures.at("2026-10-29T18:00"), Fixtures.at("2026-10-29T19:30"), allDay = false, description = "Tentative")
        val time = EventJudge.time(listOf(club), emptyMap(), LONDON, askUntil = now + 7 * DAY)
        assertEquals(listOf(Busy(club.start, Fixtures.at("2026-10-29T18:22")), Busy(Fixtures.at("2026-10-29T19:07"), club.end)), time.busy)
    }

    @Test
    fun `what can't be judged is listed to ask, and asked once per name`() {
        val time = EventJudge.time(listOf(event("Van hire", allDay = true), event("van hire ", allDay = true)), emptyMap(), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(2, time.toAsk.size)
        assertEquals(1, CalendarTime.questions(time.toAsk, emptySet(), start - 3_600_000L).size)
        // Till you answer, all of its day (D-44).
        assertEquals(mapOf(LocalDate.parse("2026-10-10") to 24 * 60), time.dayLoads)
    }

    @Test
    fun `an event asked about takes all its time till you answer, then what you said`() {
        // D-44: a nine-hour van hire on Saturday, not yet answered, takes its hours; answered "None", none.
        val hire = event("Van hire", hours = 9)
        val time = EventJudge.time(listOf(hire), emptyMap(), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(listOf(hire), time.toAsk)
        assertEquals(listOf(Busy(hire.start, hire.end)), time.busy)
        val answered = EventJudge.time(listOf(hire), mapOf(EventJudge.key(hire) to "free"), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(emptyList(), answered.busy)
        assertEquals(emptyList(), answered.toAsk)
    }
}

class CalendarQuestionsTest {
    private val now = Fixtures.at("2026-10-09T17:00")

    private fun event(id: Long, title: String, start: String, end: String) = CalendarEvent(id, title, Fixtures.at(start), Fixtures.at(end), allDay = false)

    @Test
    fun `the calendar is read ninety days ahead, to that day's end`() {
        // 90 days on from Thursday 15 Oct is Wednesday 13 Jan: read until its midnight, whatever the time now.
        assertEquals(Fixtures.at("2027-01-14T00:00"), CalendarTime.readUntil(Fixtures.at("2026-10-15T17:00"), LONDON))
        assertEquals(Fixtures.at("2027-01-14T00:00"), CalendarTime.readUntil(Fixtures.at("2026-10-15T00:05"), LONDON))
    }

    @Test
    fun `an ended occurrence of a long event doesn't stand in for the next`() {
        val yesterday = event(7, "Course", "2026-10-08T09:00", "2026-10-08T15:00")
        val tomorrow = event(8, "Course", "2026-10-10T09:00", "2026-10-10T15:00")
        val time = EventJudge.time(listOf(yesterday, tomorrow), emptyMap(), LONDON, askUntil = Long.MAX_VALUE)
        assertEquals(listOf(tomorrow), CalendarTime.questions(time.toAsk, emptySet(), now))
    }

    @Test
    fun `asked about only if not over, within the week, and not asked before`() {
        val over = event(1, "Van hire", "2026-10-08T09:00", "2026-10-08T18:00")
        val soon = event(2, "Open day", "2026-10-10T09:00", "2026-10-10T17:00")
        val far = event(3, "Trip", "2026-10-20T09:00", "2026-10-20T17:00")
        val asked = event(4, "Course", "2026-10-11T09:00", "2026-10-11T14:00")
        assertEquals(listOf(soon), CalendarTime.questions(listOf(over, soon, far, asked), setOf(EventJudge.key(asked)), now))
    }

    @Test
    fun `a question names a timed event's day where you are, and an all-day one's as stored`() {
        // Just after midnight in summer time: still Saturday here, though Friday in UTC.
        assertEquals("Saturday 10 October", CalendarTime.questionDay(event(5, "Party", "2026-10-10T00:30", "2026-10-10T05:00"), LONDON))
        val utcMidnight = LocalDate.parse("2026-10-12").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals("Monday 12 October", CalendarTime.questionDay(CalendarEvent(6, "Holiday", utcMidnight, utcMidnight + DAY, allDay = true), LONDON))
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

