package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.SessionRecord
import com.thomaswcode.decrastination.data.WeekRollup
import com.thomaswcode.decrastination.ui.StatsPage
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class StatsTest {

    @Test
    fun `calibration rows keep the label and forget action on the same entry`() {
        val calibration = Calibration(
            multipliers = mapOf("Homework|Class" to 1.34, "Homework|" to 1.1),
            timed = mapOf("Homework|Class" to 4, "Homework|" to 6, "Homework|Next" to 2),
        )
        val rows = Stats.calibrationRows(calibration)
        assertEquals(
            listOf(
                "Homework: takes 1.1× the estimate (from 6 timed pieces)" to null,
                "Homework, Class: takes 1.34× the estimate (from 4 timed pieces)" to "Homework|Class",
                "Homework, Next: 2 timed pieces so far; its own figure counts from 3" to "Homework|Next",
            ),
            rows.map { it.line to it.forget },
        )
    }

    private val now = Fixtures.at("2026-10-09T20:00")

    private fun completion(id: String, done: String, due: String?) = CompletionRecord(
        taskId = id,
        title = id,
        source = Source.Teams,
        kind = Kind.Homework,
        estimateMin = 40,
        workedMin = 0,
        dueAt = due?.let(Fixtures::at),
        firstSeenAt = Fixtures.at("2026-10-01T09:00"),
        doneAt = Fixtures.at(done),
    )

    @Test
    fun `the fortnight's totals and each day's, newest first, leaving out what's older`() {
        val log = ActivityLog(
            completions = listOf(
                completion("a", "2026-10-09T18:00", due = "2026-10-10T08:30"),
                completion("b", "2026-10-08T19:00", due = "2026-10-08T08:30"),
                completion("c", "2026-10-08T20:00", due = null),
                // A date the app set, a plan: not met or missed (PL-14).
                completion("d", "2026-10-08T21:00", due = "2026-10-08T08:30").copy(hardDeadline = false),
                completion("old", "2026-09-01T18:00", due = "2026-09-02T08:30"),
            ),
        )
        val stats = Stats.summary(log, now, LONDON)
        assertEquals(Stats.DAYS, stats.days.size)
        assertEquals(listOf(LocalDate.parse("2026-10-09"), LocalDate.parse("2026-10-08")), stats.days.take(2).map { it.date })
        assertEquals(listOf(1, 3), stats.days.take(2).map { it.completions })
        assertEquals(listOf(4, 2, 1, 1), listOf(stats.completions, stats.dated, stats.onTime, stats.late))
    }

    @Test
    fun `each subject's focus sessions, most minutes first, and nothing from before the period`() {
        fun session(className: String?, at: String, minutes: Int) = SessionRecord("teams:$at", "Sheet", Kind.Homework, className, Fixtures.at(at), minutes)
        val log = ActivityLog(
            sessions = listOf(
                session("12Ma", "2026-10-09T17:00", 30), session("12Ph", "2026-10-08T17:00", 50), session("12Ma", "2026-10-07T17:00", 25),
                session(null, "2026-10-06T17:00", 10), session("12Ph", "2026-09-01T17:00", 90),
            ),
        )
        assertEquals(
            listOf(Stats.SessionRow("Maths", 55, 2), Stats.SessionRow("12Ph", 50, 1), Stats.SessionRow(Stats.OTHER, 10, 1)),
            Stats.sessionsBySubject(log, mapOf("12Ma" to "Maths"), now, LONDON),
        )
        assertEquals("Maths: 55 min in 2 sessions", StatsPage.session(Stats.SessionRow("Maths", 55, 2)))
    }

    @Test
    fun `Felix's messages by why he wrote, those with words, each once, in the period`() {
        fun his(id: String, kind: MessageKind, at: String, text: String = "hey") = ChatMessage(id, Speaker.Felix, text, Fixtures.at(at), kind = kind)
        val messages = listOf(
            his("m1", MessageKind.Morning, "2026-10-09T07:00"), his("m2", MessageKind.Morning, "2026-10-08T07:00"), his("m2", MessageKind.Morning, "2026-10-08T07:00"),
            his("w1", MessageKind.Week, "2026-10-04T21:00"), his("s1", MessageKind.Question, "2026-10-09T17:00", text = ""),
            his("old", MessageKind.Morning, "2026-09-01T07:00"), ChatMessage("you", Speaker.You, "hi", Fixtures.at("2026-10-09T08:00")),
        )
        assertEquals(listOf(Stats.ReasonRow(MessageKind.Morning, 2), Stats.ReasonRow(MessageKind.Week, 1)), Stats.felixByReason(messages, now, LONDON))
        assertEquals("Notes on the week: 1", StatsPage.felix(Stats.ReasonRow(MessageKind.Week, 1)))
    }

    @Test
    fun `the pace labels recorded answers even when they postdate the displayed figure`() {
        val calibration = Calibration(multipliers = mapOf("Homework|" to 1.1, "Revision|" to 0.9))
        val answers = listOf(
            completion("a", "2026-10-09T18:00", null).copy(assessment = Calibrator.HARDER),
            completion("b", "2026-10-08T18:00", null).copy(assessment = Calibrator.HARDER),
            completion("c", "2026-10-07T18:00", null).copy(assessment = Calibrator.EASIER),
            // Your own minutes teach nothing, so they aren't what it came from.
            completion("d", "2026-10-07T18:00", null).copy(assessment = Calibrator.HARDER, yourEstimate = true),
        )
        assertEquals(
            listOf("Homework: takes 1.1× the estimate (2 harder, 1 easier recorded)", "Revision: takes 0.9× the estimate"),
            Stats.calibrationRows(calibration, answers).map { it.line },
        )
    }

    @Test
    fun `the calibration in words`() {
        val calibration = Calibration(
            multipliers = mapOf("Homework|Physics" to 1.34, "Homework|" to 1.1, "Revision|" to 0.9),
            timed = mapOf("Homework|Physics" to 4, "Homework|" to 6, "Homework|German" to 2),
        )
        assertEquals(
            listOf(
                "Homework: takes 1.1× the estimate (from 6 timed pieces)",
                "Homework, Physics: takes 1.34× the estimate (from 4 timed pieces)",
                "Revision: takes 0.9× the estimate",
                "Homework, German: 2 timed pieces so far; its own figure counts from 3",
            ),
            Stats.calibrationRows(calibration).map { it.line },
        )
        assertEquals(emptyList(), Stats.calibrationRows(Calibration()))
        // A class's figure, and one coming, can be forgotten (LR-06); a kind's can't.
        assertEquals(listOf(null, "Homework|Physics", null, "Homework|German"), Stats.calibrationRows(calibration).map { it.forget })
    }

    @Test
    fun `each subject's work finished and deadlines met, most finished first`() {
        val log = ActivityLog(
            completions = listOf(
                completion("p1", "2026-10-08T18:00", "2026-10-09T08:30").copy(className = "12.9-PH1"),
                completion("p2", "2026-10-07T18:00", "2026-10-07T08:30").copy(className = "12.9-PH1"),
                completion("g1", "2026-10-07T19:00", null).copy(className = "German"),
            ),
        )
        val rows = Stats.bySubject(log, mapOf("12.9-PH1" to "Physics"), now, LONDON)
        assertEquals(listOf(Stats.SubjectRow("Physics", 2, 2, 1), Stats.SubjectRow("German", 1, 0, 0)), rows)
    }

    @Test
    fun `a week's rollup, and a period past what the log keeps reading the rollups`() {
        val log = ActivityLog(completions = listOf(completion("a", "2026-10-06T18:00", "2026-10-07T08:30")))
        val week = Stats.rollup(log, LocalDate.parse("2026-10-05"), LONDON)
        assertEquals(WeekRollup("2026-10-05", 1, 1, 1), week)
        // A rollup from five months back: in a 26-week period's totals, not a 2-week one's.
        val old = week.copy(week = "2026-05-04", finished = 3)
        val withOld = log.copy(weeks = listOf(old))
        assertEquals(1 + 3, Stats.summary(withOld, now, LONDON, days = 26 * 7).completions)
        assertEquals(1, Stats.summary(withOld, now, LONDON).completions)
        // A rollup written on its Sunday, before a finish later that Sunday, made again while the log holds the week whole.
        val late = log.copy(weeks = listOf(week), completions = log.completions + completion("b", "2026-10-11T19:00", null))
        assertEquals(2, Stats.refreshedWeeks(late, now, LONDON).single().finished)
    }

    @Test
    fun `this term began after the last run of days without school`() {
        // Made-up breaks: nine days in November, and the Christmas holidays.
        val breaks = listOf(LocalDate.parse("2026-11-14")..LocalDate.parse("2026-11-22"), LocalDate.parse("2026-12-19")..LocalDate.parse("2027-01-03"))
        fun school(d: LocalDate) = breaks.none { d in it } && d.dayOfWeek.value <= 5
        assertEquals(LocalDate.parse("2026-11-23"), Stats.termStart(LocalDate.parse("2026-12-04"), ::school))
        // On a weekend in term, and on the first day back.
        assertEquals(LocalDate.parse("2026-11-23"), Stats.termStart(LocalDate.parse("2026-12-06"), ::school))
        assertEquals(LocalDate.parse("2027-01-04"), Stats.termStart(LocalDate.parse("2027-01-04"), ::school))
        // In the holidays, this term is the one before them, not a day long.
        assertEquals(LocalDate.parse("2026-11-23"), Stats.termStart(LocalDate.parse("2026-12-30"), ::school))
        // None in the time looked back: that far.
        assertEquals(LocalDate.parse("2026-11-20").minusDays(120), Stats.termStart(LocalDate.parse("2026-11-20")) { it.dayOfWeek.value <= 5 })
    }

    @Test
    fun `the record as CSV, cells with commas, quotes and line breaks quoted`() {
        assertEquals("plain", Export.cell("plain"))
        assertEquals("\"a, b\"", Export.cell("a, b"))
        assertEquals("\"say \"\"hi\"\"\"", Export.cell("say \"hi\""))
        assertEquals("\"two\nlines\"", Export.cell("two\nlines"))
        // What a spreadsheet would take for a formula, shown as text; numbers as they are.
        assertEquals("'=HYPERLINK(\"x\")".let { "\"" + it.replace("\"", "\"\"") + "\"" }, Export.cell("=HYPERLINK(\"x\")"))
        assertEquals("'+44 7700", Export.cell("+44 7700"))
        assertEquals("'@SUM(A1)", Export.cell("@SUM(A1)"))
        assertEquals("-5", Export.cell("-5"))
        assertEquals("0.75", Export.cell("0.75"))
        val files = Export.csv(ActivityLog(completions = listOf(completion("a", "2026-10-06T18:00", null))), Calibration(), LONDON)
        assertEquals(listOf("completions.csv", "felix.csv", "calibration.csv"), files.keys.toList())
        assertEquals("task,title,source,kind,class,estimate_min,worked_min,due,hard_deadline,first_seen,done,assessment,note,by_hand,your_estimate", files.getValue("completions.csv").lineSequence().first())
        assertEquals("a,a,Teams,Homework,,40,0,,true,2026-10-01T09:00,2026-10-06T18:00,,,false,false", files.getValue("completions.csv").lines()[1])
    }
}
