package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What Felix without a mood takes out of the chat, its archive and his reminders' drafts (7.0.2, D-172), on made-up files
 * of the shape before: his level and his note go, your rating and the rest stay, and each run twice gives what it gave
 * once. Every older shape read whole through them is `StoresDecodeTest`'s.
 */
class NoMoodMigrationTest {
    private fun json(text: String): JsonObject = JsonStore.json.parseToJsonElement(text).jsonObject

    /** [migration] applied to [text], checked to give the same applied again. */
    private fun moved(migration: Migration, text: String): JsonObject {
        val once = migration.apply(json(text))
        assertEquals(once, migration.apply(once), "run twice, it gives what it gave once")
        return once
    }

    @Test
    fun `a message of his loses its level and his note, and keeps your rating and the texts he didn't send`() {
        val chat = moved(
            NoMoodMigration.CHAT,
            """{"version":15,"readAt":3,"felix":{"nextCheckAt":42},"messages":[
               {"id":"f1","from":"Felix","text":"that's two today","at":1,"mood":"Firm","feeling":"annoyed","rating":"Down","feedback":"too sharp","unsent":["two gone"],"preferred":"two gone"},
               {"id":"y1","from":"You","text":"sorry","at":2}]}""",
        )
        val (his, yours) = chat.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(setOf("id", "from", "text", "at", "rating", "feedback", "unsent", "preferred"), his.keys)
        assertEquals("Down", his.getValue("rating").jsonPrimitive.content)
        assertEquals(setOf("id", "from", "text", "at"), yours.keys)
        assertEquals(setOf("version", "readAt", "felix", "messages"), chat.keys)
    }

    @Test
    fun `a month of the archive loses them too`() {
        val month = moved(NoMoodMigration.ARCHIVE, """{"version":14,"messages":[{"id":"f0","from":"Felix","text":"all done","at":1,"mood":"Proud","feeling":"glad"}]}""")
        assertEquals(setOf("id", "from", "text", "at"), month.getValue("messages").jsonArray.single().jsonObject.keys)
    }

    @Test
    fun `a reminder's draft loses his note and keeps his words, one with no draft as it was`() {
        val felix = moved(
            NoMoodMigration.FELIX,
            """{"version":4,"notes":[],"reminders":[
               {"id":"r1","text":"call home","at":5,"draft":{"message":"you said to call home","replies":[],"feeling":"glad to pass it on","unsent":["call home"]},"draftedAt":4,"draftFor":5},
               {"id":"r2","text":"stretch","at":6,"draft":null}]}""",
        )
        val (drafted, plain) = felix.getValue("reminders").jsonArray.map { it.jsonObject }
        assertEquals(setOf("message", "replies", "unsent"), drafted.getValue("draft").jsonObject.keys)
        assertEquals(json("""{"id":"r2","text":"stretch","at":6,"draft":null}"""), plain)
    }
}
