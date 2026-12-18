package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.data.TaskTimer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserChecksTest {
    @Test
    fun `an idle or queued check reads nothing and a new session starts without the last hidden page`() {
        val active = TaskTimer("task", null, null, "Work", 20, 1L)
        var timer: TaskTimer? = null
        val checks = BrowserChecks { timer }
        var count = 0
        val inspect = { checks.address { count++; "example.org" } }
        assertNull(inspect())
        timer = active
        assertEquals("example.org", inspect())
        val site = Focus.Target.Site("example.org", "browser")
        checks.lastSite["browser"] = site
        checks.pipSite["browser"] = site
        checks.lookedFor += "browser"
        timer = active.copy(told = true)
        assertNull(checks.address { null })
        assertEquals(site, checks.lastSite["browser"])
        timer = null
        assertNull(inspect())
        assertEquals(1, count)
        assertTrue(checks.lastSite.isEmpty() && checks.pipSite.isEmpty() && checks.lookedFor.isEmpty())
        timer = active
        assertTrue(checks.active())
        checks.lastSite["browser"] = site
        timer = active.copy(startedAt = 2L)
        assertTrue(checks.active())
        assertTrue(checks.lastSite.isEmpty())
    }
}
