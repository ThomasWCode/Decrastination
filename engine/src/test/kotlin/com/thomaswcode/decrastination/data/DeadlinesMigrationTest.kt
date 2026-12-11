package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What deadlines told and kept take out of the settings and a settings change still to send (7.1.0, D-9: the daily cards due
 * by the day's end), and the stores raised for what's new (the calendar the deadlines are in, the sessions' record, Felix's
 * note on the week), on made-up files of the shape before; each run twice gives what it gave once. Every older shape read
 * whole through them is `StoresDecodeTest`'s.
 */
class DeadlinesMigrationTest {
    private fun json(text: String): JsonObject = JsonStore.json.parseToJsonElement(text).jsonObject

    /** [migration] applied to [text], checked to give the same applied again. */
    private fun moved(migration: Migration, text: String): JsonObject {
        val once = migration.apply(json(text))
        assertEquals(once, migration.apply(once), "run twice, it gives what it gave once")
        return once
    }

    @Test
    fun `the settings lose the time the daily cards were due by, and keep the rest`() {
        val settings = moved(DeadlinesMigration.SETTINGS, """{"version":5,"ankiDeadlineMin":1290,"ankiTextbook":2,"felixName":"Fe"}""")
        assertEquals(json("""{"version":6,"ankiTextbook":2,"felixName":"Fe"}"""), settings)
        // A backup's parts, without it, as they are.
        assertEquals(json("""{"version":6,"felixName":"Fe"}"""), moved(DeadlinesMigration.SETTINGS, """{"version":5,"felixName":"Fe"}"""))
    }

    @Test
    fun `a settings change still to send loses it, one with nothing else let go, other commands as they are`() {
        val outbox = moved(
            DeadlinesMigration.OUTBOX,
            """{"version":2,"commands":[
               {"id":"c1","action":{"type":"ChangeSettings","fields":{"ankiDeadlineMin":1320,"felixName":"Fe"}}},
               {"id":"c2","action":{"type":"ChangeSettings","fields":{"ankiDeadlineMin":1320}}},
               {"id":"c3","action":{"type":"StopTimer"}}]}""",
        )
        val commands = outbox.getValue("commands").jsonArray.map { it.jsonObject }
        assertEquals(listOf("c1", "c3"), commands.map { it.getValue("id").toString().trim('"') })
        assertEquals(json("""{"felixName":"Fe"}"""), commands.first().getValue("action").jsonObject.getValue("fields"))
        assertEquals(json("""{"id":"c3","action":{"type":"StopTimer"}}"""), commands.last())
    }

    @Test
    fun `the calendar, the log, the chat and its archive are raised as they are, their new fields by their defaults`() {
        assertEquals(json("""{"version":4,"written":[1]}"""), moved(DeadlinesMigration.CALENDAR, """{"version":3,"written":[1]}"""))
        assertEquals(json("""{"version":6,"completions":[]}"""), moved(DeadlinesMigration.LOG, """{"version":5,"completions":[]}"""))
        // 2.0.0's focus sessions, of another shape, let go.
        assertEquals(json("""{"version":6,"completions":[]}"""), moved(DeadlinesMigration.LOG, """{"version":5,"completions":[],"sessions":[{"label":"t","plannedMin":30}]}"""))
        assertEquals(json("""{"version":17,"messages":[]}"""), moved(DeadlinesMigration.CHAT, """{"version":16,"messages":[]}"""))
        assertEquals(json("""{"version":16,"messages":[]}"""), moved(DeadlinesMigration.ARCHIVE, """{"version":15,"messages":[]}"""))
    }
}
