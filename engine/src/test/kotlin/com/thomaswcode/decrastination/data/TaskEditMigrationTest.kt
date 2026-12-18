package com.thomaswcode.decrastination.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class TaskEditMigrationTest {
    @Test
    fun `each duplicate or missing id gets a distinct stable identity without moving a tick or timer`() {
        val task = """{"id":"own:one","subSteps":[{"title":"Same","id":"x","done":true},{"title":"Same","id":"x","timedMin":8},{"title":"Same"},{"id":"unique"}]}"""
        val old = Json.parseToJsonElement("""{"tasks":[$task],"unrewarded":[$task]}""").jsonObject
        val migrated = TaskEditMigration.TASKS.apply(old)
        assertEquals(migrated, TaskEditMigration.TASKS.apply(old))
        val here = migrated.getValue("tasks").jsonArray.single()
        assertEquals(here, migrated.getValue("unrewarded").jsonArray.single())
        val steps = here.jsonObject.getValue("subSteps").jsonArray.map { it.jsonObject }
        val ids = steps.map { it.getValue("id").jsonPrimitive.content }
        assertEquals(4, ids.toSet().size)
        assertFalse("x" in ids)
        assertEquals("unique", ids.last())
        assertEquals("true", steps[0].getValue("done").toString())
        assertEquals("8", steps[1].getValue("timedMin").toString())
        val deleted = Json.parseToJsonElement("""{"messages":[{"acts":[{"was":$task}]}]}""").jsonObject
        for (migration in listOf(TaskEditMigration.CHAT, TaskEditMigration.ARCHIVE)) {
            val message = migration.apply(deleted).getValue("messages").jsonArray.single().jsonObject
            assertEquals(here, message.getValue("acts").jsonArray.single().jsonObject.getValue("was"))
        }
    }
}
