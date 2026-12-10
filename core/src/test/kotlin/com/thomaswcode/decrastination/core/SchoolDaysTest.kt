package com.thomaswcode.decrastination.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which days are school days (PL-16), by the school calendar. */
class SchoolDaysTest {
    @Test
    fun `a weekday with no school is a weekend's day`() {
        val school = SchoolCalendar(noSchool = listOf(NoSchool("2026-10-26", "2026-10-30", "Half term")))
        assertEquals(DayKind.Weekend, SchoolDays.kindOf(LocalDate.parse("2026-10-27"), school))
        assertEquals(DayKind.Weekday, SchoolDays.kindOf(LocalDate.parse("2026-11-02"), school))
        assertEquals(DayKind.Weekend, SchoolDays.kindOf(LocalDate.parse("2026-10-31"), school))
    }
}
