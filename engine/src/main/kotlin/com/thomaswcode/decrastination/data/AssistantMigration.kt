package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.Settings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Felix as your assistant (7.8.0, D-195): his line, where it's the default his voice had from 4.7.0, the default now,
 * which his first sentence carries; a line you typed is kept as you typed it (D-4).
 */
object AssistantMigration {
    /** Felix's line by default from 4.7.0 to 7.7.0. */
    const val OLD_LINE = "your best mate, the one who keeps you on it"

    /** settings.json from version 9. */
    val SETTINGS = Migration(9) { json ->
        if ((json["felixLine"] as? JsonPrimitive)?.contentOrNull == OLD_LINE) JsonObject(json + ("felixLine" to JsonPrimitive(Settings().felixLine))) else json
    }
}
