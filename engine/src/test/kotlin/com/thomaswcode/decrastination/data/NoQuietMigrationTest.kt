package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.Fixtures
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What 7.7.0 takes out of each store with the event questions (D-193) and the quiet hours (D-194), on made-up files of the
 * shape before: what goes, what stays, and each run twice giving what it gave once. Every older shape read whole through
 * them is `StoresDecodeTest`'s.
 */
class NoQuietMigrationTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(sealed: ByteArray) = sealed
    }

    private fun json(text: String): JsonObject = JsonStore.json.parseToJsonElement(text).jsonObject

    /** [migration] applied to [text], checked to give the same applied again. */
    private fun moved(migration: Migration, text: String): JsonObject {
        val once = migration.apply(json(text))
        assertEquals(once, migration.apply(once), "run twice, it gives what it gave once")
        return once
    }

    @Test
    fun `the quiet hours go from the settings, the rest stays`() {
        val settings = moved(NoQuietMigration.SETTINGS, """{"version":8,"quietHours":{"startMin":1350,"endMin":420},"felixName":"Fe"}""")
        assertEquals(setOf("version", "felixName"), settings.keys)
        assertEquals(setOf("version"), moved(NoQuietMigration.SETTINGS, """{"version":8}""").keys)
    }

    @Test
    fun `your answers about events and those asked go from the calendar, its fingerprints stay`() {
        val calendar = moved(NoQuietMigration.CALENDAR, """{"version":4,"written":[7],"eventAnswers":{"open day":"busy"},"eventsAsked":["open day"],"deadlinesIn":3}""")
        assertEquals(setOf("version", "written", "deadlinesIn"), calendar.keys)
    }

    @Test
    fun `the server's read of the calendar keeps its events, without your answers or what only judging them read`() {
        val read = moved(
            NoQuietMigration.CALENDAR_READ,
            """{"version":1,"answers":{"open day":"busy"},"from":1,"to":2,
               "events":[{"id":1,"title":"Open day","start":1,"end":2,"allDay":true,"busy":false,"calendar":"Holidays","location":"A hall"}]}""",
        )
        assertEquals(setOf("version", "from", "to", "events"), read.keys)
        assertEquals(setOf("id", "title", "start", "end", "allDay", "location"), read.getValue("events").jsonArray.single().jsonObject.keys)
    }

    @Test
    fun `an event's change goes from an instruction, and one left with none goes with it`() {
        val instructions = moved(
            NoQuietMigration.INSTRUCTIONS,
            """{"version":7,"instructions":[
               {"id":"only","text":"the open day takes all day","changes":[{"type":"EventTime","eventKey":"open day","eventTitle":"Open day","eventAnswer":"busy"}]},
               {"id":"both","text":"the open day's all day, and the essay's due friday","changes":[
                 {"type":"EventTime","eventKey":"open day","eventAnswer":"busy"},
                 {"type":"DueBy","taskId":"teams:a","time":5,"eventKey":null,"eventTitle":null,"eventAnswer":null}]},
               {"id":"none","text":"not read yet","changes":[]}]}""",
        )
        val kept = instructions.getValue("instructions").jsonArray.map { it.jsonObject }
        assertEquals(listOf("both", "none"), kept.map { it.getValue("id").jsonPrimitive.content })
        val change = kept.first().getValue("changes").jsonArray.single().jsonObject
        assertEquals(setOf("type", "taskId", "time"), change.keys)
    }

    @Test
    fun `an event's question is kept as a note with no answers to offer, and a card's event changes go`() {
        val text = """{"version":19,"messages":[
            {"id":"q","from":"Claude","text":"Open day, saturday 24 october: how much of your day does that take?","at":1,"kind":"EventQuestion",
             "about":{"eventKey":"open day","eventTitle":"Open day","eventStart":5},"byApp":true,"suggestedReplies":["all of it","a few hours","none"]},
            {"id":"c","from":"Claude","text":"done","at":2,"kind":"Chat","proposals":[{"id":"p","changes":[
              {"type":"EventTime","eventKey":"train","eventAnswer":"free"},{"type":"Minutes","taskId":"teams:a","minutes":30,"eventKey":null}]}]}]}"""
        val chat = moved(NoQuietMigration.CHAT, text)
        val (question, card) = chat.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals("Note", question.getValue("kind").jsonPrimitive.content)
        assertTrue("suggestedReplies" !in question)
        assertEquals("open day", question.getValue("about").jsonObject.getValue("eventKey").jsonPrimitive.content, "what it was about stays")
        val changes = card.getValue("proposals").jsonArray.single().jsonObject.getValue("changes").jsonArray.map { it.jsonObject }
        assertEquals(listOf(setOf("type", "taskId", "minutes")), changes.map { it.keys })
        // A month of the archive alike.
        val month = moved(NoQuietMigration.ARCHIVE, text.replace("\"version\":19", "\"version\":18"))
        assertEquals("Note", month.getValue("messages").jsonArray.first().jsonObject.getValue("kind").jsonPrimitive.content)
    }

    @Test
    fun `the commands still to send that no build has now go, a settings change keeping what else it changes`() {
        val outbox = moved(
            NoQuietMigration.OUTBOX,
            """{"version":3,"commands":[
               {"id":"1","action":{"type":"AskAboutEvent","key":"k","title":"An event","day":"Monday","start":5,"answers":[]}},
               {"id":"2","action":{"type":"SettleEvent","key":"k"}},
               {"id":"3","action":{"type":"AddOwnChange","id":"i","text":"t","about":{},"change":{"type":"EventTime","eventKey":"k","eventAnswer":"free"}}},
               {"id":"4","action":{"type":"AddOwnChange","id":"j","text":"t","about":{},"change":{"type":"Minutes","taskId":"teams:a","minutes":30,"eventKey":null}}},
               {"id":"5","action":{"type":"TakeBackQuick","taskId":"","kind":"EventTime"}},
               {"id":"6","action":{"type":"ChangeSettings","fields":{"quietHours":{"startMin":0,"endMin":1}}}},
               {"id":"7","action":{"type":"ChangeSettings","fields":{"quietHours":{"startMin":0,"endMin":1},"felixName":"Fe"}}},
               {"id":"8","action":{"type":"NoteSource","source":"Teams","note":"a note"}}]}""",
        )
        val commands = outbox.getValue("commands").jsonArray.map { it.jsonObject }
        assertEquals(listOf("4", "7", "8"), commands.map { it.getValue("id").jsonPrimitive.content })
        assertEquals(setOf("type", "taskId", "minutes"), commands[0].getValue("action").jsonObject.getValue("change").jsonObject.keys)
        assertEquals(setOf("felixName"), commands[1].getValue("action").jsonObject.getValue("fields").jsonObject.keys)
    }

    @Test
    fun `7_6_0's stores read whole, its instruction of an event's change alone gone and the rest kept`() {
        val dir = Files.createTempDirectory("no-quiet").toFile()
        try {
            val before = Fixtures.file("stores/2026-12-13-7.6.0")
            before.listFiles()!!.forEach { it.copyTo(File(dir, it.name)) }
            val was = JsonStore.json.parseToJsonElement(File(before, "instructions.json").readText()).jsonObject.getValue("instructions").jsonArray.size
            val stores = Stores(dir, Plain)
            assertTrue(stores.problems.isEmpty())
            val instructions = stores.instructions.value.instructions
            assertEquals(was - 1, instructions.size)
            assertTrue(instructions.none { it.id == "i-days" })
            assertTrue(stores.chat.value.messages.isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
