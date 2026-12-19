package com.thomaswcode.decrastination.notify

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The routine notifications' ceiling (LR-07). */
class NotifyRulesTest {
    @Test
    fun `the routine go four a day, at any hour, and Felix and protection always`() {
        for (channel in NotifyRules.CEILINGED) {
            assertTrue(NotifyRules.goesNow(channel, 3))
            assertFalse(NotifyRules.goesNow(channel, 4))
        }
        for (channel in listOf(Channels.FELIX, Channels.PROTECTION, Channels.FREE_TIME)) assertTrue(NotifyRules.goesNow(channel, 9))
    }
}
