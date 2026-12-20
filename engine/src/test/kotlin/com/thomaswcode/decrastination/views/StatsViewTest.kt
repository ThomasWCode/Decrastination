package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.sync.protocol.ForgetCalibration
import com.thomaswcode.decrastination.ui.StatsPage
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
}
