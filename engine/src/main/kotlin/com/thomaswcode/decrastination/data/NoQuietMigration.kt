package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Felix never kept quiet (7.7.0): the calendar's events judged no more, so nothing is asked of them and nothing kept of your
 * answers (D-193), and no quiet hours (D-194). Taken out of every store that held them, the rest as it was; a backup made
 * before the install keeps them. Each is idempotent, and leaves alone what isn't there, as a backup's parts hold only some of
 * a store's fields.
 */
object NoQuietMigration {
    /** The setting gone. */
    const val QUIET_HOURS = "quietHours"

    /** The change type gone: how much of your time an event took. */
    const val EVENT_TIME = "EventTime"

    /** The fields only that type had. */
    private val EVENT_FIELDS = setOf("eventKey", "eventTitle", "eventAnswer")

    /** The commands no build has now: an event asked about, and its questions settled. */
    val ACTIONS_GONE = setOf("AskAboutEvent", "SettleEvent")

    /** settings.json from version 8. */
    val SETTINGS = Migration(8) { obj -> obj.minus(setOf(QUIET_HOURS)) }

    /** calendar.json from version 4: your answers about events, and those asked about, gone. */
    val CALENDAR = Migration(4) { obj -> obj.minus(setOf("eventAnswers", "eventsAsked")) }

    /** The server's calendar-read.json from version 1: your answers gone, and of each event what only judging it read. */
    val CALENDAR_READ = Migration(1) { obj -> obj.minus(setOf("answers")).mapIn("events") { it.minus(setOf("busy", "calendar")) } }

    /** instructions.json from version 7: an event's changes gone, and an instruction left with none of its own gone with them. */
    val INSTRUCTIONS = Migration(7) { obj -> obj.mapIn("instructions", ::instruction) }

    /** chat.json from version 19: each message as [message] leaves it. */
    val CHAT = Migration(19) { obj -> obj.mapIn("messages", ::message) }

    /** A month of the chat's archive from version 18, as [CHAT]. */
    val ARCHIVE = Migration(18) { obj -> obj.mapIn("messages", ::message) }

    /**
     * outbox.json from version 3: a command no build has now let go; one that makes an event's change, or takes one back,
     * likewise; a settings change without the quiet hours, and one with nothing else let go.
     */
    val OUTBOX = Migration(3) { obj -> obj.mapIn("commands", ::command) }

    private fun command(c: JsonObject): JsonObject? {
        val action = c["action"] as? JsonObject ?: return c
        val kept = when (action.string("type")) {
            in ACTIONS_GONE -> return null
            "AddOwnChange" -> {
                val given = action["change"] as? JsonObject ?: return c
                JsonObject(action + ("change" to (change(given) ?: return null)))
            }
            "TakeBackQuick" -> if (action.string("kind") == EVENT_TIME) return null else action
            "ChangeSettings" -> (action["fields"] as? JsonObject)?.let { fields ->
                if (QUIET_HOURS !in fields) return c
                val left = fields.minus(setOf(QUIET_HOURS)).takeIf { it.isNotEmpty() } ?: return null
                JsonObject(action + ("fields" to left))
            } ?: action
            else -> action
        }
        return JsonObject(c + ("action" to kept))
    }

    /** A change without the event's fields; null for an event's. */
    private fun change(c: JsonObject): JsonObject? = if (c.string("type") == EVENT_TIME) null else c.minus(EVENT_FIELDS)

    private fun instruction(i: JsonObject): JsonObject? {
        val changes = i["changes"] as? JsonArray ?: return i
        val kept = changes.mapNotNull { if (it is JsonObject) change(it) else it }
        // One whose every change was an event's has nothing left to say: gone with them.
        if (changes.isNotEmpty() && kept.isEmpty()) return null
        return JsonObject(i + ("changes" to JsonArray(kept)))
    }

    /** A message as it's kept now: an event's question a note, with no answers to offer; a card's event changes left out. */
    private fun message(m: JsonObject): JsonObject {
        val out = if (m.string("kind") == "EventQuestion") JsonObject(m.minus(setOf("suggestedReplies")) + ("kind" to JsonPrimitive("Note"))) else m
        return out.mapIn("proposals") { p -> p.mapIn("changes", ::change) }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun JsonObject.minus(keys: Set<String>): JsonObject = if (keys.none { it in this }) this else JsonObject(filterKeys { it !in keys })

    /** [this] with the list at [key] made what [f] makes of each object in it, one it drops (null) left out. */
    private fun JsonObject.mapIn(key: String, f: (JsonObject) -> JsonObject?): JsonObject {
        val list = this[key] as? JsonArray ?: return this
        return JsonObject(this + (key to JsonArray(list.mapNotNull { if (it is JsonObject) f(it) else it })))
    }
}
