package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.FelixSettings
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.settings.SettingsChanges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The settings Felix may change from the chat. */
class FelixSettingsTest {
    private val settings = Settings()

    @Test
    fun `a setting is set from its words, said, and refused out of range or unknown`() {
        val (check, line) = FelixSettings.set(settings, "felixDefaultCheckMin", "40")!!
        assertEquals(40, check.felixDefaultCheckMin)
        assertEquals("${FelixSettings.field("felixDefaultCheckMin")!!.label}: 20 → 40", line)
        assertEquals(7 * 60 + 30, FelixSettings.set(settings, "briefingWeekdayMin", "07:30")!!.first.briefingWeekdayMin)
        assertEquals("Max", FelixSettings.set(settings, "felixName", " Max ")!!.first.felixName)
        assertNull(FelixSettings.set(settings, "felixDefaultCheckMin", "4000"))
        assertNull(FelixSettings.set(settings, "briefingWeekdayMin", "25:00"))
        assertNull(FelixSettings.set(settings, "felixName", " "))
        assertNull(FelixSettings.set(settings, "blockedApps", "[]"))
        assertNull(FelixSettings.set(settings, "quietHours", "22:00-07:00"))
        assertNull(FelixSettings.set(settings, "aiMonthlyCapUsd", "1000"))
    }

    @Test
    fun `none of them is the blocker's, Claude's or the calendars'`() {
        for (field in FelixSettings.FIELDS) {
            assertFalse(field.name in setOf("blockedApps", "blockedSites", "checkedBrowsers", "blockedBrowsers", "quietHours", "aiMonthlyCapUsd", "aiEnabled", "calendarWriteId", "classMap", "profileLines", "teamsAutoSync"), field.name)
            assertTrue(field.name in SettingsChanges.values(settings), field.name)
        }
        assertEquals("felixDefaultCheckMin | ${FelixSettings.field("felixDefaultCheckMin")!!.label} | 20", FelixSettings.describe(settings).first { it.startsWith("felixDefaultCheckMin") })
    }
}
