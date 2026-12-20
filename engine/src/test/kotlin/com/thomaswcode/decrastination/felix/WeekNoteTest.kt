package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.TaskItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WeekNoteTest {
    private fun task(title: String, due: String?, minutes: Int = 60) = TaskItem(
        id = "teams:$title", source = Source.Teams, sourceId = title, title = title, kind = Kind.Homework, dueAt = due?.let(Fixtures::at),
        sourceEffortMin = minutes, firstSeenAt = 0, lastSeenAt = 0, sourceValues = SourceValues(Kind.Homework, due?.let(Fixtures::at)),
    )

    @Test
    fun `the morning names work past its start-by day with nothing done, and he's told it`() {
        val monday = Fixtures.at("2026-10-26T07:00")
        val tasks = listOf(task("Project", "2026-10-28T23:59", minutes = 240), task("Quiz", "2026-10-30T08:30"), task("Started", "2026-10-28T23:59", minutes = 240).copy(workedMin = 30))
        val late = WeekNote.lateStarts(tasks, Calibration(), monday, LONDON)
        assertEquals(listOf("Project, due Wed 28 Oct, 23:59, start by Sat 24 Oct"), late)
        val text = FelixPrompts.describe(FelixPrompts.Reason.Morning, null, emptyList(), null, monday, LONDON, tasks = tasks, lateStarts = late)
        assertTrue("Past the day to start by, nothing done yet: Project, due Wed 28 Oct, 23:59, start by Sat 24 Oct" in text, text)
    }
}
