package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Window
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.MemoryTidyRecord
import com.thomaswcode.decrastination.data.WeeklyReview
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.sync.protocol.ChangeSettings
import com.thomaswcode.decrastination.sync.protocol.ForgetCalibration
import com.thomaswcode.decrastination.sync.protocol.UndoTidy
import com.thomaswcode.decrastination.ui.ReviewPage
import com.thomaswcode.decrastination.ui.StatsPage
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

/** Stats, This week and the weeks' records as the website draws them (docs/spec/website.md). */
class StatsViewTest {
    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val now = Fixtures.at("2026-10-14T12:00")
    private val today = StatsPage.Today(1.5, 2, 5, false)

    private fun stats(
        log: ActivityLog = ActivityLog(),
        calibration: Calibration = Calibration(),
        period: String? = null,
        writable: Boolean = true,
    ) = StatsViews.of(log, calibration, SchoolCalendar(), Settings(), today, period, now, zone, writable)

    @Test
    fun `the period's one of those named, and one that isn't is the shortest`() {
        assertEquals("The last 14 days", stats().heading)
        assertEquals("The last 42 days", stats(period = "six").heading)
        assertEquals(listOf("2 weeks", "6 weeks", "This term"), stats().periods.map { it.label })
        assertEquals(listOf(false, true, false), stats(period = "six").periods.map { it.chosen })
        assertEquals("The last 14 days", stats(period = "9999999").heading, "a page can't ask for any length it likes")
        assertEquals(listOf(true, false, false), stats(period = "9999999").periods.map { it.chosen })
    }

    @Test
    fun `each day has its bar against the busiest, today marked, and the first week's shown before the fold`() {
        val view = stats()
        assertEquals(14, view.days.size)
        assertEquals("Today", view.days.first().label)
        assertTrue(view.days.first().today)
        assertFalse(view.days.last().today)
        assertEquals(StatsPage.WEEK, view.foldAfter)
        assertEquals(0.0, view.days.first().share, "with nothing finished, no bar: not a sum by nothing")
    }

    private fun done(at: String) = CompletionRecord("own:$at", "t", Source.Own, Kind.Homework, null, 30, 0, null, 0, Fixtures.at(at))

    @Test
    fun `a day's bar is its share of the busiest's`() {
        val view = stats(ActivityLog(completions = listOf(done("2026-10-13T17:00"), done("2026-10-13T18:00"), done("2026-10-12T17:00"))))
        assertEquals(listOf(0.0, 1.0, 0.5), view.days.take(3).map { it.share })
    }

    @Test
    fun `what's learned can be forgotten where it's a class's, asking first, and not while mirroring`() {
        val calibration = Calibration(multipliers = mapOf("Homework|" to 1.2, "Homework|Maths" to 1.5))
        val view = stats(calibration = calibration)
        assertNull(view.nothingLearned)
        val forgettable = view.learned.mapNotNull { it.forget }
        assertEquals(ForgetCalibration("Homework|Maths"), forgettable.single().action)
        assertEquals(StatsPage.FORGET_TITLE, forgettable.single().confirm)
        assertEquals("Forget", forgettable.single().yes)
        assertEquals("Keep", forgettable.single().no)
        assertTrue(stats(calibration = calibration, writable = false).learned.all { it.forget == null })
    }

    @Test
    fun `nothing learned says so`() {
        assertEquals(StatsPage.NOTHING_LEARNED, stats().nothingLearned)
        assertTrue(stats().learned.isEmpty())
    }

    @Test
    fun `this week's form, its week and what's next`() {
        val view = StatsViews.week(ActivityLog(), Settings(), now, zone, writable = true)
        assertFalse(view.done)
        assertEquals("2026-10-05", view.week)
        assertEquals(listOf("avoided", "inTheWay", "change", "energy"), view.questions.map { it.name })
        assertNull(view.latest)
        val done = StatsViews.week(ActivityLog(checkIns = listOf(CheckIn("2026-10-05", now, 3, "", "", "", ""))), Settings(), now, zone, writable = true)
        assertTrue(done.done)
    }

    @Test
    fun `the latest week's record is shown, newest of them`() {
        val log = ActivityLog(reviews = listOf(WeeklyReview(now - 1, listOf("Older")), WeeklyReview(now, listOf("Newer"))))
        val latest = assertNotNull(StatsViews.week(log, Settings(), now, zone, writable = true).latest)
        assertEquals(listOf("Newer"), latest.lines)
    }

    private val after = listOf(Fact("school", "Takes the bus", 1L))
    private val review = WeeklyReview(now, listOf("A made-up note."), week = "2026-10-12", memoryTidy = MemoryTidyRecord(after + after, after))

    private fun reviews(memory: MemoryState = MemoryState(facts = after), writable: Boolean = true) =
        StatsViews.reviews(ActivityLog(reviews = listOf(review)), memory, zone, writable)

    @Test
    fun `a week's record names itself by its moment, for its Undo to read it from the log`() {
        val card = reviews().cards.single()
        assertEquals(now, card.id)
        assertEquals(UndoTidy(now), card.tidy?.undo)
    }

    @Test
    fun `what can't be undone has no Undo, and mirroring nothing has`() {
        assertNull(reviews(memory = MemoryState()).cards.single().tidy?.undo)
        assertNull(reviews(writable = false).cards.single().tidy?.undo)
    }

    @Test
    fun `no week's record yet says so`() {
        val view = StatsViews.reviews(ActivityLog(), MemoryState(), zone, writable = true)
        assertEquals(ReviewPage.NONE_YET, view.none)
        assertNull(reviews().none)
    }

}
