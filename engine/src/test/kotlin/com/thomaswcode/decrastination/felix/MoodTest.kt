package com.thomaswcode.decrastination.felix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How Felix may feel (D-119): the levels, how he's told one, and what's kept on his message. */
class MoodTest {
    @Test
    fun `his line, none at neutral, in a person's words with nothing of what it rests on (D-120)`() {
        val strong = Mood.Feeling(Mood.Level.Strong, listOf("what it rests on"))
        assertEquals("How you feel, at most: properly fed up", Mood.line(strong))
        assertEquals("How you feel, at most: not impressed", Mood.line(Mood.Feeling(Mood.Level.Firm)))
        assertEquals(listOf("really pleased", "pleased", "", "not impressed", "properly fed up"), Mood.Level.entries.map(Mood::words))
        assertNull(Mood.line(Mood.NEUTRAL))
    }

    @Test
    fun `kept on his message, its level's name, none at neutral or for a silence (Q103)`() {
        val strong = Mood.Feeling(Mood.Level.Strong)
        assertEquals("Strong", Mood.kept(strong, "three gone today."))
        assertEquals("", Mood.kept(strong, " "))
        assertEquals("", Mood.kept(Mood.NEUTRAL, "what happened?"))
    }
}
