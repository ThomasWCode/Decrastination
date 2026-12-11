package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Deadlines told and kept (7.1.0, stage 2 of docs/plan_assistant): AnkiDroid's daily cards due by the day's end, so the time
 * they were due by goes from the settings and from a settings change still to send (D-9); and the calendar the deadlines'
 * events are in kept (D-174), none at first. Each is idempotent, and leaves alone what isn't there, as a backup's parts hold
 * only some of a store's fields.
 */
object DeadlinesMigration {
    /** The setting gone: the daily cards are due by the day's end. */
    const val ANKI_DEADLINE = "ankiDeadlineMin"

    /** settings.json from version 5. */
    val SETTINGS = Migration(5) { obj -> if (ANKI_DEADLINE in obj) JsonObject(obj - ANKI_DEADLINE) else obj }

    /** calendar.json from version 3: the calendar the deadlines are in, none yet, added by its default. */
    val CALENDAR = Migration(3) { it }

    /** outbox.json from version 2: a settings change without the setting gone, and one with nothing else let go. */
    val OUTBOX = Migration(2) { obj ->
        val commands = obj["commands"] as? JsonArray ?: return@Migration obj
        JsonObject(obj + ("commands" to JsonArray(commands.mapNotNull { if (it is JsonObject) command(it) else it })))
    }

    private fun command(c: JsonObject): JsonObject? {
        val action = c["action"] as? JsonObject ?: return c
        if ((action["type"] as? JsonPrimitive)?.contentOrNull != "ChangeSettings") return c
        val fields = action["fields"] as? JsonObject ?: return c
        if (ANKI_DEADLINE !in fields) return c
        val left = JsonObject(fields - ANKI_DEADLINE).takeIf { it.isNotEmpty() } ?: return null
        return JsonObject(c + ("action" to JsonObject(action + ("fields" to left))))
    }
}
