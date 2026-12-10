package com.thomaswcode.decrastination.settings

import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.data.JsonStore
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * A change of the settings as fields and their new values, so a change made elsewhere to any other field stands: what a
 * screen changed ([changed]), laid over the settings as they are ([laidOver]). Pure.
 */
object SettingsChanges {
    /** Every field of [settings] with its value, as JSON: what a screen shows. */
    fun values(settings: Settings): Map<String, JsonElement> = encode(settings)

    /** [draft]'s fields that differ from [base]'s, with their new values. */
    fun changed(base: Settings, draft: Settings): Map<String, JsonElement> {
        val before = encode(base)
        return encode(draft).filter { (field, value) -> before[field] != value }
    }

    /** [latest] with [fields] laid over it. Throws [IllegalArgumentException] where a value can't be read. */
    fun laidOver(latest: Settings, fields: Map<String, JsonElement>): Settings = decode(JsonObject(encode(latest) + fields))

    /** What a screen showing [base] and edited to [draft] makes of [latest]: only the fields it changed. */
    fun edited(base: Settings, draft: Settings, latest: Settings): Settings = laidOver(latest, changed(base, draft))

    private fun encode(settings: Settings): JsonObject = JsonStore.json.encodeToJsonElement(Settings.serializer(), settings).jsonObject

    private fun decode(json: JsonObject): Settings = JsonStore.json.decodeFromJsonElement(Settings.serializer(), json)
}
