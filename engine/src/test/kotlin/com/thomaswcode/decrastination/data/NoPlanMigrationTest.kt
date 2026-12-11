package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the app without its timed plan takes out of each store (7.0.0, stage 1 of docs/plan_assistant), on made-up files
 * of the shape before: what goes, what stays, and each run twice giving what it gave once. Every older shape read whole
 * through them is `StoresDecodeTest`'s.
 */
class NoPlanMigrationTest {
    private fun json(text: String): JsonObject = JsonStore.json.parseToJsonElement(text).jsonObject

    /** [migration] applied to [text], checked to give the same applied again. */
    private fun moved(migration: Migration, text: String): JsonObject {
        val once = migration.apply(json(text))
        assertEquals(once, migration.apply(once), "run twice, it gives what it gave once")
        return once
    }

    @Test
    fun `the session keeps only the timer, on its task or step, its piece's key gone`() {
        val session = moved(
            NoPlanMigration.SESSION,
            """{"version":5,"credit":{"day":"2026-10-18","earnedMs":600000},"slots":{"date":"2026-10-18"},"notes":{"k":"a note"},"pages":{},
               "timer":{"key":"teams:a#1","taskId":"teams:a","stepIndex":1,"step":"Questions","label":"A: Questions","minutes":30,"startedAt":5}}""",
        )
        assertEquals(setOf("timer", "version"), session.keys)
        assertEquals(setOf("taskId", "stepIndex", "step", "label", "minutes", "startedAt"), session.getValue("timer").jsonObject.keys)
        assertEquals(setOf("version"), moved(NoPlanMigration.SESSION, """{"version":5,"credit":{}}""").keys)
    }

    @Test
    fun `the log keeps its completions, check-ins and the weeks, without the slots, days, blocks and protection`() {
        val log = moved(
            NoPlanMigration.LOG,
            """{"version":4,"slots":[{"key":"k"}],"blocks":[{"at":1}],"protection":[{"at":2}],"days":[{"date":"2026-10-18"}],
               "completions":[{"taskId":"teams:a","photo":true,"doneAt":5}],"checkIns":[{"week":"2026-10-12"}],
               "reviews":[{"at":5,"lines":["a line"],"by":"rules","why":"Claude was off","changes":[],"settingsBefore":{},"summary":"a week","week":"2026-10-12","memoryTidy":null}],
               "weeks":[{"week":"2026-10-12","minutes":90,"finished":2,"onTime":1,"dated":1,"blocks":3,"fullDays":2,"slotsKept":4,"slotsMissed":1}]}""",
        )
        assertEquals(setOf("version", "completions", "checkIns", "reviews", "weeks"), log.keys)
        assertEquals(setOf("taskId", "doneAt"), log.getValue("completions").jsonArray.single().jsonObject.keys)
        assertEquals(setOf("at", "lines", "week", "memoryTidy"), log.getValue("reviews").jsonArray.single().jsonObject.keys)
        assertEquals(setOf("week", "finished", "onTime", "dated"), log.getValue("weeks").jsonArray.single().jsonObject.keys)
    }

    @Test
    fun `Anki's minutes for slots, the micro-plans, and the days' yields and margins go, the pace stays`() {
        assertEquals(setOf("version", "decks"), moved(NoPlanMigration.ANKI, """{"version":1,"ankiWorked":{"d":5},"decks":{}}""").keys)
        assertEquals(setOf("version", "calls"), moved(NoPlanMigration.MODEL, """{"version":1,"microPlans":{"k":{}},"calls":[]}""").keys)
        val learning = moved(
            NoPlanMigration.LEARNING,
            """{"version":1,"calibration":{"multipliers":{"Homework|":1.2},"yields":{"Weekend":0.5},"yieldDays":{"Weekend":9},"marginDays":{"Homework":2},"counted":true}}""",
        )
        assertEquals(setOf("multipliers", "counted"), learning.getValue("calibration").jsonObject.keys)
        assertEquals(json("""{"version":2}"""), NoPlanMigration.LEARNING.apply(json("""{"version":1}""")))
    }

    @Test
    fun `the calendar the slots were written to is cleared, with any still to clear, its fingerprints kept (D-43)`() {
        val calendar = moved(
            NoPlanMigration.CALENDAR,
            """{"version":2,"written":{"uri":"fingerprint"},"calendarWritten":{"k":7},"calendarWrittenTo":12,"calendarsToClear":[9],"eventAnswers":{}}""",
        )
        assertEquals(listOf(9, 12), calendar.getValue("calendarsToClear").jsonArray.map { it.jsonPrimitive.content.toInt() })
        assertEquals(json("""{"uri":"fingerprint"}"""), calendar["written"])
        assertFalse("calendarWritten" in calendar || "calendarWrittenTo" in calendar)
        // Written to one already to clear: once.
        assertEquals(listOf(12), moved(NoPlanMigration.CALENDAR, """{"version":2,"calendarWrittenTo":12,"calendarsToClear":[12]}""").getValue("calendarsToClear").jsonArray.map { it.jsonPrimitive.content.toInt() })
        // None written to: nothing to clear, nothing added.
        assertEquals(setOf("version", "eventAnswers"), moved(NoPlanMigration.CALENDAR, """{"version":2,"calendarWrittenTo":null,"eventAnswers":{}}""").keys)
    }

    @Test
    fun `the settings lose the planner's, the blocker's, free time's, protection's and the summary's, and keep the rest`() {
        val settings = moved(NoPlanMigration.SETTINGS, """{"version":4,"boxMin":30,"armed":true,"summaryEmail":"a@example.org","blockedApps":["x"],"felixName":"Fe","quietHours":{"start":1320,"end":420}}""")
        assertEquals(setOf("version", "blockedApps", "felixName", "quietHours"), settings.keys)
    }

    @Test
    fun `a task loses its photo-check minutes and its day or time pinned, the rest of what you set kept (D-4)`() {
        val tasks = moved(
            NoPlanMigration.TASKS,
            """{"version":6,"tasks":[{"id":"teams:a","photoMin":20,"photosCounted":2,"mine":{"onDay":{"value":"2026-10-20","by":"You"},"atTime":{"value":5,"by":"You"},"dueAt":{"value":9,"by":"You"}}}],
               "unrewarded":[{"id":"own:b","photoMin":10}]}""",
        )
        val task = tasks.getValue("tasks").jsonArray.single().jsonObject
        assertEquals(setOf("id", "mine"), task.keys)
        assertEquals(setOf("dueAt"), task.getValue("mine").jsonObject.keys)
        assertEquals(setOf("id"), tasks.getValue("unrewarded").jsonArray.single().jsonObject.keys)
    }

    @Test
    fun `an instruction loses its changes of types gone, and one left with none goes with them`() {
        val instructions = moved(
            NoPlanMigration.INSTRUCTIONS,
            """{"version":6,"instructions":[
                {"id":"i1","text":"Not much on Friday","changes":[{"type":"DayLimit","date":"2026-10-16","freeMin":60}]},
                {"id":"i2","text":"Due Friday, and at six","changes":[{"type":"DueBy","taskId":"teams:a","time":9,"weekday":null,"startMin":null},{"type":"AtTime","taskId":"teams:a","time":7}]},
                {"id":"i3","text":"Guitar","changes":[{"type":"Weekly","weekly":{"id":"g","title":"Guitar","minutes":180,"days":[2,4],"sessionMin":45}}]},
                {"id":"i4","text":"Being read","changes":[]}]}""",
        )
        val kept = instructions.getValue("instructions").jsonArray.map { it.jsonObject }
        assertEquals(listOf("i2", "i3", "i4"), kept.map { it.getValue("id").jsonPrimitive.content })
        assertEquals(json("""{"type":"DueBy","taskId":"teams:a","time":9}"""), kept[0].getValue("changes").jsonArray.single())
        assertEquals(setOf("id", "title", "minutes"), kept[1].getValue("changes").jsonArray.single().jsonObject.getValue("weekly").jsonObject.keys)
    }

    @Test
    fun `his slot messages are kept as notes, without their piece or button, and an act on a piece says what it did with nothing to undo`() {
        val text = """{"version":14,"messages":[
            {"id":"m1","kind":"SlotStart","pieceKey":"teams:a#1","text":"started?"},
            {"id":"m2","kind":"Review","opens":"review","text":"the week"},
            {"id":"m3","kind":"Chat","text":"kept it","acts":[{"line":"Kept the piece","action":{"type":"KeepPiece","taskId":"teams:a"},"before":{},"after":{}},{"line":"Ticked a step","action":{"type":"TickStep","taskId":"teams:a"}}],
             "proposals":[{"id":"p","changes":[{"type":"OnDay","taskId":"teams:a"},{"type":"Minutes","taskId":"teams:a","minutes":30,"freeMin":null}]}]}],
            "felix":{"draft":{"text":"ahead"},"nextCheckAt":5}}"""
        val chat = moved(NoPlanMigration.CHAT, text)
        val messages = chat.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(listOf("Note", "Note", "Chat"), messages.map { it.getValue("kind").jsonPrimitive.content })
        assertTrue(messages.none { "pieceKey" in it || "opens" in it })
        val acts = messages[2].getValue("acts").jsonArray.map { it.jsonObject }
        assertEquals(setOf("line"), acts[0].keys)
        assertEquals("TickStep", acts[1].getValue("action").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals(listOf(json("""{"type":"Minutes","taskId":"teams:a","minutes":30}""")), messages[2].getValue("proposals").jsonArray.single().jsonObject.getValue("changes").jsonArray.toList())
        assertEquals(setOf("nextCheckAt"), chat.getValue("felix").jsonObject.keys)
        // The archive's months alike.
        assertEquals("Note", moved(NoPlanMigration.ARCHIVE, """{"version":13,"messages":[{"id":"m","kind":"SlotEnd","pieceKey":"k"}]}""").getValue("messages").jsonArray.single().jsonObject.getValue("kind").jsonPrimitive.content)
    }

    @Test
    fun `a reminder at a slot's start is one at the moment it was for, cancelled where it was still to come`() {
        val felix = moved(
            NoPlanMigration.FELIX,
            """{"version":3,"reminders":[
                {"id":"r1","at":3,"due":{"kind":"SlotStart","at":8},"sentAt":null},
                {"id":"r2","at":4,"due":{"kind":"SlotStart","at":null},"sentAt":9},
                {"id":"r3","at":5,"due":{"kind":"At","at":10}}]}""",
        )
        val reminders = felix.getValue("reminders").jsonArray.map { it.jsonObject }
        assertEquals(json("""{"kind":"At","at":8}"""), reminders[0]["due"])
        assertEquals("3", reminders[0].getValue("cancelledAt").jsonPrimitive.content)
        // Sent already: closed, nothing cancelled; its moment when it was set, as none was kept.
        assertEquals(json("""{"kind":"At","at":4}"""), reminders[1]["due"])
        assertNull(reminders[1]["cancelledAt"])
        assertEquals(json("""{"id":"r3","at":5,"due":{"kind":"At","at":10}}"""), reminders[2])
    }

    @Test
    fun `a command waiting to go that no build makes now is let go, and the rest keep what they still mean`() {
        val outbox = moved(
            NoPlanMigration.OUTBOX,
            """{"version":1,"commands":[
                {"id":"c1","action":{"type":"KeepSlot","key":"k"}},
                {"id":"c2","action":{"type":"StartTimer","taskId":"teams:a","stepIndex":1,"key":"teams:a#1"}},
                {"id":"c3","action":{"type":"AddOwnChange","id":"i","text":"t","change":{"type":"AtTime","taskId":"teams:a"}}},
                {"id":"c4","action":{"type":"AddOwnChange","id":"i","text":"t","change":{"type":"DueBy","taskId":"teams:a","time":5,"weekday":null}}},
                {"id":"c5","action":{"type":"ChangeSettings","fields":{"boxMin":30}}},
                {"id":"c6","action":{"type":"ChangeSettings","fields":{"boxMin":30,"felixName":"Fe"}}},
                {"id":"c7","action":{"type":"SendMessage","text":"hi"}},
                {"id":"c8","action":{"type":"TakeBackQuick","taskId":"teams:a","kind":"AtTime"}},
                {"id":"c9","action":{"type":"TakeBackQuick","taskId":"teams:a","kind":"Minutes"}}]}""",
        )
        val commands = outbox.getValue("commands").jsonArray.map { it.jsonObject }
        assertEquals(listOf("c2", "c4", "c6", "c7", "c9"), commands.map { it.getValue("id").jsonPrimitive.content })
        assertFalse("key" in commands[0].getValue("action").jsonObject)
        assertEquals(json("""{"type":"DueBy","taskId":"teams:a","time":5}"""), commands[1].getValue("action").jsonObject["change"])
        assertEquals(json("""{"felixName":"Fe"}"""), commands[2].getValue("action").jsonObject["fields"])
    }
}
