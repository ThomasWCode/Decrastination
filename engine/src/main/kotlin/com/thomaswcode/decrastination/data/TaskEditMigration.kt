package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.sync.Protocol
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A form can only match work to a known step. Give each legacy row its own id, leaving its progress where it is. */
object TaskEditMigration {
    val TASKS = Migration(8) { state ->
        JsonObject(state.mapValues { (name, value) ->
            if (name in setOf("tasks", "unrewarded") && value is JsonArray) JsonArray(value.map(::task)) else value
        })
    }

    private fun task(value: JsonElement): JsonElement {
        val task = value as? JsonObject ?: return value
        val steps = task["subSteps"] as? JsonArray ?: return value
        val ids = steps.map { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull.orEmpty() }
        val counts = ids.groupingBy { it }.eachCount()
        val taken = ids.toMutableSet()
        val fixed = steps.mapIndexed { index, step ->
            val old = ids[index]
            if (step !is JsonObject || (old.isNotBlank() && counts[old] == 1)) return@mapIndexed step
            // Both ends migrate the same snapshot to the same ids. Never pick a winner for a duplicate legacy id.
            var attempt = 0
            var id: String
            do {
                id = Protocol.hash("legacy-step:${task["id"]}:$index:${attempt++}").take(8)
            } while (!taken.add(id))
            JsonObject(step + ("id" to JsonPrimitive(id)))
        }
        return JsonObject(task + ("subSteps" to JsonArray(fixed)))
    }

    /** A deleted task kept for Undo may still return. Older Add cards have no creation snapshot and cannot delete anything. */
    private fun messages(chat: JsonObject): JsonObject = chat.each("messages") { message ->
        message.each("acts") { act ->
            act["was"]?.let { JsonObject(act + ("was" to task(it))) } ?: act
        }
    }

    private fun JsonObject.each(name: String, change: (JsonObject) -> JsonObject): JsonObject {
        val list = this[name] as? JsonArray ?: return this
        return JsonObject(this + (name to JsonArray(list.map { if (it is JsonObject) change(it) else it })))
    }

    val CHAT = Migration(21, ::messages)
    val ARCHIVE = Migration(20, ::messages)

    /**
     * A queued creation and an edit of a since-deleted task can look identical. Keep the id for a lost
     * acknowledgement. Without a receipt, a base that cannot match any fingerprint sends the draft to Setup.
     */
    val OUTBOX = Migration(6) { state ->
        state.each("commands") { command ->
            val action = command["action"] as? JsonObject ?: return@each command
            if (action["type"] != JsonPrimitive("SaveOwnTask") || (action["base"] as? JsonPrimitive)?.contentOrNull != null) return@each command
            JsonObject(command + ("action" to JsonObject(action + ("base" to JsonPrimitive("unknown")))))
        }
    }
}
