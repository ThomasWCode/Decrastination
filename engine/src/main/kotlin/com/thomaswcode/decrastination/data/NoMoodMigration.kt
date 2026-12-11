package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * Felix without a mood (7.0.2): the level a message of his was written at (`mood`) and his note on how he felt (`feeling`)
 * taken off every message, in the chat and its archive's months, and his note off a reminder's draft; your rating of a
 * message, and what you wrote of it, kept. Each is idempotent, and leaves alone what isn't there, as a backup's parts hold
 * only some of a store's fields.
 */
object NoMoodMigration {
    /** What a message had of his mood. */
    private val GONE = setOf("mood", "feeling")

    /** chat.json from version 15. */
    val CHAT = Migration(15) { obj -> obj.mapIn("messages") { it.minus(GONE) } }

    /** A month of the chat's archive from version 14, as [CHAT]. */
    val ARCHIVE = Migration(14) { obj -> obj.mapIn("messages") { it.minus(GONE) } }

    /** felix.json from version 4: a reminder's draft without his note. */
    val FELIX = Migration(4) { obj -> obj.mapIn("reminders") { r -> r.mapField("draft") { (it as? JsonObject)?.minus(setOf("feeling")) ?: it } } }

    private fun JsonObject.minus(keys: Set<String>): JsonObject = if (keys.none { it in this }) this else JsonObject(filterKeys { it !in keys })

    /** [this] with the list at [key] made what [f] makes of each object in it. */
    private fun JsonObject.mapIn(key: String, f: (JsonObject) -> JsonObject): JsonObject {
        val list = this[key] as? JsonArray ?: return this
        return JsonObject(this + (key to JsonArray(list.map { if (it is JsonObject) f(it) else it })))
    }

    /** [this] with the value at [key] made what [f] makes of it, where it's there and not null. */
    private fun JsonObject.mapField(key: String, f: (JsonElement) -> JsonElement): JsonObject {
        val value = this[key]?.takeUnless { it is JsonNull } ?: return this
        return JsonObject(this + (key to f(value)))
    }
}
