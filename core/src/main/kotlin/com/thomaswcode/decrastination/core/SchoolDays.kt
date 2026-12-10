package com.thomaswcode.decrastination.core

import java.time.LocalDate

/** Where a piece of work can be done (PL-15): anywhere, a free period at school included, or only at home, as a reading or your form says. */
enum class Where {
    Anywhere,
    Home,
    ;

    companion object {
        /** As a step or a task keeps it ("home", "anywhere"), or null when it doesn't say. */
        fun of(text: String?): Where? = when (text?.trim()?.lowercase()) {
            "home" -> Home
            "anywhere" -> Anywhere
            else -> null
        }
    }
}

/** Whether a day is a school day's or a weekend's (D-74): a weekday off school is a weekend's day. */
enum class DayKind {
    /** A school day. */
    Weekday,

    /** Saturday and Sunday, and a weekday off school. */
    Weekend,
}

/** Which days are school days, by the school calendar (PL-16). Pure. */
object SchoolDays {

    /** A weekend for Saturdays, Sundays and days with no school; else a weekday. */
    fun kindOf(date: LocalDate, school: SchoolCalendar): DayKind = if (school.isSchoolDay(date)) DayKind.Weekday else DayKind.Weekend
}
