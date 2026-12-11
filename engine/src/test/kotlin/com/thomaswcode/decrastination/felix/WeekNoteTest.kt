package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.CompletionRecord
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What Felix's note on the week is made of (D-176), and the morning's line for work past its start-by day (D-173). */
class WeekNoteTest {
    /** Sunday 25 Oct 2026, 21:00: the week is Monday 19 to Sunday 25, the next Monday 26 to Sunday 1 Nov. */
    private val now = Fixtures.at("2026-10-25T21:00")
    private val monday = LocalDate.parse("2026-10-19")

    private fun done(title: String, due: String?, at: String, hard: Boolean = true) = CompletionRecord(
        taskId = "teams:$title", title = title, source = Source.Teams, kind = Kind.Homework, estimateMin = 30, workedMin = 0,
        dueAt = due?.let(Fixtures::at), firstSeenAt = 0, doneAt = Fixtures.at(at), hardDeadline = hard,
    )

    private fun task(title: String, due: String?, minutes: Int = 60) = TaskItem(
        id = "teams:$title", source = Source.Teams, sourceId = title, title = title, kind = Kind.Homework, dueAt = due?.let(Fixtures::at),
        sourceEffortMin = minutes, firstSeenAt = 0, lastSeenAt = 0, sourceValues = SourceValues(Kind.Homework, due?.let(Fixtures::at)),
    )

    private val completions = listOf(
        done("Essay", "2026-10-23T09:00", "2026-10-22T20:00"),
        done("Sheet", "2026-10-20T08:30", "2026-10-21T18:00"),
        done("Reading", "2026-10-22T23:59", "2026-10-21T18:00", hard = false),
        done("Last week's", "2026-10-16T09:00", "2026-10-16T08:00"),
    )

    @Test
    fun `what was finished this week, each against its due day`() {
        assertEquals(
            listOf(
                "Sheet, due Tue 20 Oct, 08:30, done Wed 21 Oct: late",
                "Reading, no deadline, done Wed 21 Oct",
                "Essay, due Fri 23 Oct, 09:00, done Thu 22 Oct: on time",
            ),
            WeekNote.finished(completions, monday, LONDON),
        )
    }

    @Test
    fun `a record made after midnight, or on the Monday, is of the week before, and looks to the week just begun`() {
        val late = Fixtures.at("2026-10-26T00:30")
        val tasks = listOf(task("Quiz", "2026-10-27T08:30"), task("Later", "2026-11-03T09:00"))
        assertEquals(3, WeekNote.finished(completions + done("Monday's", null, "2026-10-26T00:10", hard = false), monday, LONDON).size)
        assertEquals(listOf("Quiz, due Tue 27 Oct, 08:30, start by Mon 26 Oct"), WeekNote.ahead(tasks, Calibration(), monday, late, LONDON))
        assertEquals("the week: 3 finished, 1 of 2 by their deadline", WeekNote.appWords(completions, tasks, Calibration(), monday, late, LONDON).lines().first())
    }

    @Test
    fun `what's due next week, the soonest first, with its start-by day, and nothing of this week or the one after`() {
        val tasks = listOf(
            task("Project", "2026-10-30T23:59", minutes = 240), task("Quiz", "2026-10-27T08:30"), task("Overdue", "2026-10-24T09:00"),
            task("Later", "2026-11-03T09:00"), task("Done", "2026-10-28T09:00").copy(status = Status.Done), task("Undated", null),
        )
        assertEquals(
            listOf("Quiz, due Tue 27 Oct, 08:30, start by Mon 26 Oct", "Project, due Fri 30 Oct, 23:59, start by Mon 26 Oct"),
            WeekNote.ahead(tasks, Calibration(), monday, now, LONDON),
        )
    }

    @Test
    fun `the morning names work past its start-by day with nothing done, and he's told it`() {
        val monday = Fixtures.at("2026-10-26T07:00")
        val tasks = listOf(task("Project", "2026-10-28T23:59", minutes = 240), task("Quiz", "2026-10-30T08:30"), task("Started", "2026-10-28T23:59", minutes = 240).copy(workedMin = 30))
        val late = WeekNote.lateStarts(tasks, Calibration(), monday, LONDON)
        assertEquals(listOf("Project, due Wed 28 Oct, 23:59, start by Sat 24 Oct"), late)
        val text = FelixPrompts.describe(FelixPrompts.Reason.Morning, null, emptyList(), null, monday, LONDON, tasks = tasks, lateStarts = late)
        assertTrue("Past the day to start by, nothing done yet: Project, due Wed 28 Oct, 23:59, start by Sat 24 Oct" in text, text)
    }

    @Test
    fun `his week's message is told both lists, and nothing of them on another reason`() {
        val week = FelixPrompts.describe(FelixPrompts.Reason.Week, null, emptyList(), null, now, LONDON, finished = WeekNote.finished(completions, monday, LONDON), ahead = emptyList())
        assertTrue("Reason: Week" in week, week)
        assertTrue("Finished this week: Sheet, due Tue 20 Oct, 08:30, done Wed 21 Oct: late; " in week, week)
        assertTrue("Due next week: nothing" in week, week)
        val question = FelixPrompts.describe(FelixPrompts.Reason.Question, null, emptyList(), "Which?", now, LONDON, finished = listOf("x"), ahead = listOf("y"))
        assertTrue("Finished this week" !in question && "Due next week" !in question, question)
    }

    @Test
    fun `in the app's words, the week in a line and what's due next, five lines at most`() {
        val tasks = (1..6).map { task("Sheet $it", "2026-10-2${6 + it % 3}T09:00") }
        val words = WeekNote.appWords(completions, tasks, Calibration(), monday, now, LONDON).lines()
        assertEquals("the week: 3 finished, 1 of 2 by their deadline", words.first())
        assertEquals(WeekNote.LINES, words.size)
        assertEquals("due next week:", words[1])
        assertEquals("and 4 more", words.last())
        assertEquals(listOf("the week: 0 finished", "nothing due next week"), WeekNote.appWords(emptyList(), emptyList(), Calibration(), monday, now, LONDON).lines())
    }
}
