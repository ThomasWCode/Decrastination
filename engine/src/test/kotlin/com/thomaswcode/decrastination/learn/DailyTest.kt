package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.block.TeamsAutoSync
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.DayKind
import com.thomaswcode.decrastination.core.HalfDay
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.DailyRetry
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.data.WeeklyReview
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Pricing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class DailyTest {

    @Test
    fun `the check-in nearest the exact midpoint belongs to the earlier week until one millisecond later`() {
        val minute = 19 * 60 + 30
        val first = Fixtures.at("2026-10-04T19:30")
        val second = Fixtures.at("2026-10-11T19:30")
        val midpoint = first + (second - first) / 2
        assertEquals(first, Daily.lastCheckIn(second - 1, LONDON, minute))
        assertEquals(second, Daily.lastCheckIn(second, LONDON, minute))
        assertEquals("2026-09-28", Daily.checkInWeek(midpoint, LONDON, minute))
        assertEquals("2026-10-05", Daily.checkInWeek(midpoint + 1, LONDON, minute))
    }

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
    fun `the jobs the switch hands the server go by what's done, the morning and the review by the last made, as their alarms run ahead of them`() {
        val morning = Fixtures.at("2026-11-02T07:00")
        val checkIn = Fixtures.at("2026-11-01T18:00")
        // Today's morning and Sunday's review noted by their alarms, neither made yet: the last of each made is what's said.
        val ranAt = mapOf(Daily.ACTION_BRIEFING to Fixtures.at("2026-11-03T07:00"), Daily.ACTION_CHECK_IN to checkIn, Daily.ACTION_REVIEW to Fixtures.at("2026-11-01T19:30"))
        val lastWeek = Fixtures.at("2026-10-25T19:31")
        assertEquals(mapOf("morning" to morning, "check-in" to checkIn, "review" to lastWeek), Daily.ranBeforeSwitch(ranAt, emptyMap(), morning, lastWeek))
        // A check-in with a try to come isn't said, so the server runs it; with no morning or review ever made, none's said.
        val retrying = mapOf(Daily.ACTION_CHECK_IN to DailyRetry(checkIn + 600_000L, 1))
        assertEquals(emptyMap(), Daily.ranBeforeSwitch(ranAt, retrying, null, null))
    }

    @Test
    fun `a late check-in's review is found on the Monday after, not moved a week`() {
        // Check-in at 23:30, review at 01:00: at 00:30 on Monday the alarm is still tonight's.
        assertEquals(Fixtures.at("2026-10-12T01:00"), Daily.nextSunday(Fixtures.at("2026-10-12T00:30"), LONDON, 23 * 60 + 30 + Daily.REVIEW_AFTER_MIN))
    }

    @Test
    fun `a check-in's answers belong to the week of the nearer Sunday`() {
        // Just after a late Sunday check-in, and on Monday afternoon: the week that ended.
        assertEquals("2026-10-05", Daily.checkInWeek(Fixtures.at("2026-10-12T00:30"), LONDON, 23 * 60 + 30))
        assertEquals("2026-10-05", Daily.checkInWeek(Fixtures.at("2026-10-12T16:00"), LONDON, 19 * 60 + 30))
        // On Saturday: the week ending tomorrow.
        assertEquals("2026-10-05", Daily.checkInWeek(Fixtures.at("2026-10-10T12:00"), LONDON, 19 * 60 + 30))
        assertEquals("2026-10-12", Daily.checkInWeek(Fixtures.at("2026-10-17T12:00"), LONDON, 19 * 60 + 30))
    }

    @Test
    fun `a review after midnight still finds Sunday's check-in`() {
        // Check-in at 23:30: the review's alarm goes at 01:00 on Monday.
        assertEquals(Fixtures.at("2026-10-11T23:30"), Daily.lastCheckIn(Fixtures.at("2026-10-12T01:00"), LONDON, 23 * 60 + 30))
        // Before Sunday's, the Sunday before's.
        assertEquals(Fixtures.at("2026-10-04T19:30"), Daily.lastCheckIn(Fixtures.at("2026-10-11T19:00"), LONDON, 19 * 60 + 30))
    }

    @Test
    fun `the check-in is on Sunday evening, and the review an hour and a half after`() {
        assertEquals(Fixtures.at("2026-10-11T19:30"), Daily.nextSunday(Fixtures.at("2026-10-09T17:00"), LONDON, settings.checkInMin))
        assertEquals(Fixtures.at("2026-10-18T19:30"), Daily.nextSunday(Fixtures.at("2026-10-11T19:30"), LONDON, settings.checkInMin))
        assertEquals(Fixtures.at("2026-10-11T21:00"), Daily.nextSunday(Fixtures.at("2026-10-09T17:00"), LONDON, settings.checkInMin + Daily.REVIEW_AFTER_MIN))
        assertEquals("2026-10-05", Daily.weekOf(Fixtures.at("2026-10-11T19:30"), LONDON))
        // The check-in selected when the review runs.
        assertEquals(Fixtures.at("2026-10-11T19:30"), Daily.lastCheckIn(Fixtures.at("2026-10-11T21:00"), LONDON, settings.checkInMin))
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
    fun `a review is once a week, by the week, wherever the check-in is moved`() {
        val reviews = listOf(WeeklyReview(Fixtures.at("2026-10-11T21:00"), listOf("x"), week = "2026-10-05"))
        // The check-in moved to 23:00 after the review: the same week, reviewed.
        assertTrue(Review.reviewed(reviews, "2026-10-05", Fixtures.at("2026-10-11T23:00"), LONDON))
        assertEquals(false, Review.reviewed(reviews, "2026-10-12", Fixtures.at("2026-10-18T19:30"), LONDON))
        // One made midweek (before 7.0.0) isn't the week's: Sunday's still comes, and then the week's had it.
        val midweek = listOf(WeeklyReview(Fixtures.at("2026-10-15T17:00"), listOf("x"), week = "2026-10-12"))
        assertEquals(false, Review.reviewed(midweek, "2026-10-12", Fixtures.at("2026-10-18T19:30"), LONDON))
        assertEquals(false, Review.reviewed(midweek, "2026-10-12", Fixtures.at("2026-10-11T19:30"), LONDON))
        assertTrue(Review.reviewed(midweek + WeeklyReview(Fixtures.at("2026-10-18T19:35"), listOf("y"), week = "2026-10-12"), "2026-10-12", Fixtures.at("2026-10-18T19:30"), LONDON))
    }
}

class ReviewInputTest {
    private val now = Fixtures.at("2026-10-11T21:00")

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

class ClaudeReviewerTest {
}
