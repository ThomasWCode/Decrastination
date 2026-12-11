package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Deadlines told and kept (7.1.0, stage 2 of docs/plan_assistant): AnkiDroid's daily cards due by the day's end, so the time
 * they were due by goes from the settings and from a settings change still to send (D-9); the calendar the deadlines' events
 * are in kept (D-174), none at first; the focus sessions' minutes kept in the log (D-175), none at first; and Felix's note on
 * the week a kind of message of its own (D-176), so an older build sets aside a chat that has one rather than misread it.
 * Each is idempotent, and leaves alone what isn't there, as a backup's parts hold only some of a store's fields.
 */
object DeadlinesMigration {
    /** The setting gone: the daily cards are due by the day's end. */
    const val ANKI_DEADLINE = "ankiDeadlineMin"

    /** settings.json from version 5. */
    val SETTINGS = Migration(5) { obj -> if (ANKI_DEADLINE in obj) JsonObject(obj - ANKI_DEADLINE) else obj }

    /** calendar.json from version 3: the calendar the deadlines are in, none yet, added by its default. */
    val CALENDAR = Migration(3) { it }

    /**
     * log.json from version 5: the sessions' record, none yet, added by its default; a `sessions` an older file holds is 2.0.0's
     * focus sessions, of another shape, which no build reads, so it's let go.
     */
    val LOG = Migration(5) { obj -> if ("sessions" in obj) JsonObject(obj - "sessions") else obj }

    /** chat.json from version 16: messages may be of the kind [com.thomaswcode.decrastination.core.MessageKind.Week]; none yet. */
    val CHAT = Migration(16) { it }

    /** A month of the chat's archive from version 15, as [CHAT]. */
    val ARCHIVE = Migration(15) { it }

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
