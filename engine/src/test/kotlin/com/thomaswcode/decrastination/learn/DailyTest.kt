package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.block.TeamsAutoSync
import com.thomaswcode.decrastination.core.HalfDay
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.DailyRetry
import com.thomaswcode.decrastination.core.Settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DailyTest {

    private val settings = Settings()

    @Test
    fun `the briefing is at 7 on school days and half past 8 at weekends`() {
        // Thursday evening: Friday 07:00.
        assertEquals(Fixtures.at("2026-10-09T07:00"), Daily.nextBriefing(Fixtures.at("2026-10-08T21:00"), LONDON, settings, SchoolCalendar()))
        // Friday after the briefing: Saturday 08:30.
        assertEquals(Fixtures.at("2026-10-10T08:30"), Daily.nextBriefing(Fixtures.at("2026-10-09T07:00"), LONDON, settings, SchoolCalendar()))
        // Sunday 09:00: Monday 07:00.
        assertEquals(Fixtures.at("2026-10-12T07:00"), Daily.nextBriefing(Fixtures.at("2026-10-11T09:00"), LONDON, settings, SchoolCalendar()))
    }

    @Test
    fun `a weekday with no school has the weekends' briefing, and a half day the school days'`() {
        // Friday a day off: Thursday evening's next briefing is Friday 08:30, as a weekend's.
        val dayOff = SchoolCalendar(noSchool = listOf(NoSchool("2026-10-09", "2026-10-09")))
        assertEquals(Fixtures.at("2026-10-09T08:30"), Daily.nextBriefing(Fixtures.at("2026-10-08T21:00"), LONDON, settings, dayOff))
        // A week off: every day of it at 08:30, and school again on the Monday after at 07:00.
        val week = SchoolCalendar(noSchool = listOf(NoSchool("2026-10-12", "2026-10-16")))
        assertEquals(Fixtures.at("2026-10-14T08:30"), Daily.nextBriefing(Fixtures.at("2026-10-13T09:00"), LONDON, settings, week))
        assertEquals(Fixtures.at("2026-10-19T07:00"), Daily.nextBriefing(Fixtures.at("2026-10-18T09:00"), LONDON, settings, week))
        // A half day is still a school day.
        val half = SchoolCalendar(halfDays = listOf(HalfDay("2026-10-09", 12 * 60)))
        assertEquals(Fixtures.at("2026-10-09T07:00"), Daily.nextBriefing(Fixtures.at("2026-10-08T21:00"), LONDON, settings, half))
    }

    @Test
    fun `only a morning already sent is handed over at the switch`() {
        assertEquals(mapOf("morning" to 7L), Daily.ranBeforeSwitch(7L))
        assertEquals(emptyMap(), Daily.ranBeforeSwitch(null))
    }

    @Test
    fun `Sunday maintenance and a late run on Monday update the same totals`() {
        val at = Fixtures.at("2026-10-11T21:00")
        assertEquals(at, Daily.nextSunday(at - 1, LONDON, Daily.MAINTENANCE_MIN))
        assertEquals(Fixtures.at("2026-10-18T21:00"), Daily.nextSunday(at, LONDON, Daily.MAINTENANCE_MIN))
        assertEquals("2026-10-05", Daily.maintenanceWeek(at, LONDON).toString())
        assertEquals("2026-10-05", Daily.maintenanceWeek(Fixtures.at("2026-10-12T01:00"), LONDON).toString())
    }

    @Test
    fun `the briefing says what's due, the overdue first`() {
        val now = Fixtures.at("2026-10-09T07:00")
        fun task(id: String, due: String) = TaskItem(id = "teams:$id", source = Source.Teams, sourceId = id, title = id, dueAt = Fixtures.at(due), kind = Kind.Homework, sourceEffortMin = 40, firstSeenAt = now, lastSeenAt = now)
        val (title, lines) = Briefing.summary(listOf(task("Moments Prep", "2026-10-09T21:00"), task("Late sheet", "2026-10-08T09:00"), task("Far off", "2026-10-20T09:00")), now, LONDON)
        assertEquals("due soon: 2 things", title)
        assertEquals(listOf("Late sheet, overdue since Thu 8 Oct, 09:00", "Moments Prep, due Fri 9 Oct, 21:00"), lines)
        assertEquals("nothing due today or tomorrow", Briefing.summary(emptyList(), now, LONDON).first)
        // Six hours of work due next Wednesday, untouched: past its start-by day, Thursday, and named (D-173).
        val project = task("Project", "2026-10-14T09:00").copy(sourceEffortMin = 360)
        assertEquals(
            "nothing due today or tomorrow; 1 to start" to listOf("not started: Project, due Wed 14 Oct, 09:00, start by Thu 8 Oct"),
            Briefing.summary(listOf(project), now, LONDON),
        )
        // Due soon as well: named once, as due soon.
        assertEquals("due soon: 1 thing", Briefing.summary(listOf(project.copy(dueAt = Fixtures.at("2026-10-10T09:00"))), now, LONDON).first)
    }

    @Test
    fun `the morning's Teams sync is offered at an unlock before school, once`() {
        val now = Fixtures.at("2026-10-09T07:20")
        val state = TeamsAutoSync.State(morningUntil = Fixtures.at("2026-10-09T08:30"))
        assertEquals(TeamsAutoSync.Trigger.Morning, TeamsAutoSync.due(now, LONDON, settings, state, teamsSyncedAt = null, unlocked = true))
        // Not the morning's without an unlock (Teams never read, the three-hourly one is due, a school day's
        // hours being any other's, D-105), and none once offered.
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, TeamsAutoSync.due(now, LONDON, settings, state, teamsSyncedAt = null, unlocked = false))
        val offered = TeamsAutoSync.offered(state, now, LONDON, settings)
        assertEquals(null, TeamsAutoSync.due(now + 60_000L, LONDON, settings, offered, teamsSyncedAt = null, unlocked = true))
        // Delayed: not before its five minutes, then even though the morning's window has gone.
        val delayed = state.copy(delayedUntil = now + 5 * 60_000L)
        assertEquals(null, TeamsAutoSync.due(now + 60_000L, LONDON, settings, delayed, teamsSyncedAt = null, unlocked = true))
        assertEquals(TeamsAutoSync.Trigger.Delayed, TeamsAutoSync.due(Fixtures.at("2026-10-09T08:45"), LONDON, settings, delayed, teamsSyncedAt = null, unlocked = false))
    }

    @Test
    fun `a daily alarm that failed is tried again, three times, then left to its next time`() {
        var retries = emptyMap<String, DailyRetry>()
        repeat(Daily.RETRIES) { retries = Daily.failed(retries, Daily.ACTION_BRIEFING, Fixtures.at("2026-10-12T07:00")) }
        assertEquals(DailyRetry(Fixtures.at("2026-10-12T07:10"), Daily.RETRIES), retries[Daily.ACTION_BRIEFING])
        assertEquals(emptyMap(), Daily.failed(retries, Daily.ACTION_BRIEFING, Fixtures.at("2026-10-12T07:30")))
    }

    @Test
    fun `a briefing that ran today isn't run again when its time moves later`() {
        val ran = Fixtures.at("2026-10-12T07:00")
        val later = Settings(briefingWeekdayMin = 8 * 60)
        assertEquals(Fixtures.at("2026-10-13T08:00"), Daily.nextBriefing(Daily.from(ran, Fixtures.at("2026-10-12T07:30"), LONDON), LONDON, later, SchoolCalendar()))
        // Run yesterday, today's still to be delivered keeps its time.
        assertEquals(Fixtures.at("2026-10-12T07:00"), Daily.nextBriefing(Daily.from(Fixtures.at("2026-10-11T08:30"), Fixtures.at("2026-10-12T07:05"), LONDON), LONDON, Settings(), SchoolCalendar()))
    }

}
