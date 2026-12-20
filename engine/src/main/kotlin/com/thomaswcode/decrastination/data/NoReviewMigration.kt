package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The Sunday questions and report are retired (D-203). Messages and completed answers remain in their original stores. */
object NoReviewMigration {
    val SETTINGS = Migration(10) { JsonObject(it - "checkInMin") }

    val CHAT = Migration(22) { chat ->
        val felix = chat["felix"] as? JsonObject ?: return@Migration chat
        JsonObject(chat + ("felix" to JsonObject(felix - "checkInDraft")))
    }

    /** Earlier memory tidies are still undoable from their original records. The separate history starts empty. */
    val LOG = Migration(7) { it }

    /** Keep other edits sent in the same settings change. */
    val OUTBOX = Migration(8) { outbox ->
        val commands = outbox["commands"] as? JsonArray ?: return@Migration outbox
        val kept = commands.mapNotNull { command ->
            val action = (command as? JsonObject)?.get("action") as? JsonObject ?: return@mapNotNull command
            when ((action["type"] as? JsonPrimitive)?.content) {
                // RecordCheckIn carries completed answers. It must reach the server before the next pull.
                "EndCheckInFlow" -> null
                "ChangeSettings" -> {
                    val fields = action["fields"] as? JsonObject ?: return@mapNotNull command
                    if ("checkInMin" !in fields) return@mapNotNull command
                    val rest = JsonObject(fields - "checkInMin")
                    if (rest.isEmpty()) null else JsonObject(command + ("action" to JsonObject(action + ("fields" to rest))))
                }
                else -> command
            }
        }
        JsonObject(outbox + ("commands" to JsonArray(kept)))
    }
}
