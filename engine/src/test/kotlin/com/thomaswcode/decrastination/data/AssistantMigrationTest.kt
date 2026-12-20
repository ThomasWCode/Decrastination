package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.Settings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Felix's line brought to the assistant's default, where it's the one the app gave before (D-195). */
class AssistantMigrationTest {
    private fun line(json: JsonObject) = json.getValue("felixLine").jsonPrimitive.content

    private fun settings(line: String?) = JsonObject(listOfNotNull("version" to JsonPrimitive(9), line?.let { "felixLine" to JsonPrimitive(it) }).toMap())

    @Test
    fun `the old default line becomes the default now, and one you typed stays as you typed it`() {
        val moved = AssistantMigration.SETTINGS.apply(settings(AssistantMigration.OLD_LINE))
        assertEquals(Settings().felixLine to 10, line(moved) to Migration.versionOf(moved))
        assertNotEquals(AssistantMigration.OLD_LINE, Settings().felixLine)
        assertEquals("my strict friend", line(AssistantMigration.SETTINGS.apply(settings("my strict friend"))))
        // None stored: the default's taken as the file's read, nothing written in its place.
        assertEquals(null, AssistantMigration.SETTINGS.apply(settings(null))["felixLine"])
    }

    @Test
    fun `a line from before 4-7-0 comes to the default now through every migration`() {
        // SpeechMigration brings its old defaults to the default now, whatever that is, and each one after leaves it there.
        val since = listOf(SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS)
        for (old in SpeechMigration.OLD_LINES) {
            val moved = since.fold(JsonObject(mapOf("version" to JsonPrimitive(3), "felixLine" to JsonPrimitive(old)))) { json, migration -> migration.apply(json) }
            assertEquals(Settings().felixLine to Settings().version, line(moved) to Migration.versionOf(moved))
        }
    }
}
