package com.thomaswcode.decrastination.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The app without its timed plan (7.0.0, stage 1 of docs/plan_assistant): what was the planner's, the slots', the blocker's
 * own, earned free time's, protection's, the week's review's changes, the photo check's and the home summary's taken out of
 * every store that held it, the rest as it was. What goes is named in that plan; a backup made before the install keeps it.
 * Each is idempotent, and leaves alone what isn't there, as a backup's parts hold only some of a store's fields.
 */
object NoPlanMigration {
    /** session.json from version 5: the timer alone, on its task or step, no longer on a piece. */
    val SESSION = Migration(5) { obj ->
        val timer = (obj["timer"] as? JsonObject)?.let { it - "key" }
        JsonObject(listOfNotNull(timer?.let { "timer" to it }).toMap())
    }

    /** log.json from version 4: the slots', days', blocks' and protection's records gone; what's left of the weeks' records and totals. */
    val LOG = Migration(4) { obj ->
        obj.minus(setOf("slots", "blocks", "protection", "days"))
            .mapIn("completions") { it - "photo" }
            .mapIn("reviews") { it.minus(setOf("by", "why", "changes", "settingsBefore", "summary")) }
            .mapIn("weeks") { it.minus(setOf("minutes", "blocks", "fullDays", "slotsKept", "slotsMissed")) }
    }

    /** anki.json from version 1: AnkiDroid's minutes kept towards a deck's slot gone. */
    val ANKI = Migration(1) { it - "ankiWorked" }

    /** model.json from version 1: the micro-plans gone. */
    val MODEL = Migration(1) { it - "microPlans" }

    /** learning.json from version 1: the days' yields and the margins learned gone, the pace kept. */
    val LEARNING = Migration(1) { obj ->
        val calibration = obj["calibration"] as? JsonObject ?: return@Migration obj
        JsonObject(obj + ("calibration" to calibration.minus(setOf("yields", "yieldDays", "marginDays"))))
    }

    /**
     * calendar.json from version 2: the calendar the slots were written to joins those still to clear, so its events are taken
     * out (D-43), the fingerprints kept for the copies a sync brings back; where each event was written gone.
     */
    val CALENDAR = Migration(2) { obj ->
        val toClear = (obj["calendarsToClear"] as? JsonArray).orEmpty() + listOfNotNull(obj["calendarWrittenTo"]?.takeUnless { it is JsonNull })
        val out = obj.minus(setOf("calendarWritten", "calendarWrittenTo"))
        if (toClear.isEmpty() && obj["calendarsToClear"] == null) out else JsonObject(out + ("calendarsToClear" to JsonArray(toClear.distinct())))
    }

    /** The settings that were the planner's, the blocker's own, earned free time's, protection's and the home summary's. */
    val SETTINGS_GONE = setOf(
        "summaryEmail", "felixGraceMin", "dayHourDp", "weekdayHours", "weekendHours", "studyPeriodName", "breakWindow", "lunchWindows",
        "minSchoolSlotMin", "boxMin", "slotBreakMin", "slotLongBreakMin", "slotLongBreakAfterMin", "outsideBreaks", "outsideBreakMin",
        "outsideTimes", "photoFromMin", "freeAllowanceMin", "marginDays", "softDeadlineDays", "softMinPerDay", "weekdayBlockFromMin",
        "weekendBlockFromMin", "workMinPerFreeMin", "armed", "loosenDelayHours",
    )

    /** settings.json from version 4. */
    val SETTINGS = Migration(4) { it.minus(SETTINGS_GONE) }

    /** tasks.json from version 6: each task's photo-check minutes and its day or time pinned gone. */
    val TASKS = Migration(6) { obj -> obj.mapIn("tasks", ::task).mapIn("unrewarded", ::task) }

    /** The changes of types that only ever fed the planner (the owner's word, 10 Dec 2026). */
    val CHANGES_GONE = setOf("DayLimit", "BusyTime", "OnDay", "AtTime", "DayOnly", "OutsideAt", "NoOutside", "OutsideAdded")

    /** instructions.json from version 6: those changes gone, and an instruction left with none of its own gone with them. */
    val INSTRUCTIONS = Migration(6) { obj ->
        val instructions = obj["instructions"] as? JsonArray ?: return@Migration obj
        JsonObject(obj + ("instructions" to JsonArray(instructions.mapNotNull { if (it is JsonObject) instruction(it) else it })))
    }

    /** chat.json from version 14: the messages as [message] leaves them, and his message written ahead for a slot's start gone. */
    val CHAT = Migration(14) { obj -> obj.mapIn("messages", ::message).mapField("felix") { (it as? JsonObject)?.minus("draft") ?: it } }

    /** A month of the chat's archive from version 13, as [CHAT]. */
    val ARCHIVE = Migration(13) { obj -> obj.mapIn("messages", ::message) }

    /** felix.json from version 3: each reminder as [reminder] leaves it. */
    val FELIX = Migration(3) { obj -> obj.mapIn("reminders", ::reminder) }

    /** The commands no build has now: the slots', protection's, free time's and the review's changes'. */
    val ACTIONS_GONE = setOf("LaterToday", "KeepSlot", "UndoKeep", "ParentCodeSet", "UseParentCode", "ApplyChangeNow", "CancelChange", "UndoReviewChange", "RecordBlock", "SpendFreeTime", "RecordProtection")

    /**
     * outbox.json from version 1: a command no build has now let go, as the server's own run of it would find no owner; one that
     * makes a change of a type gone, or takes one back, likewise; the timer's Start no longer on a piece; a settings change without the settings gone.
     */
    val OUTBOX = Migration(1) { obj ->
        val commands = obj["commands"] as? JsonArray ?: return@Migration obj
        JsonObject(obj + ("commands" to JsonArray(commands.mapNotNull { if (it is JsonObject) command(it) else it })))
    }

    private fun command(c: JsonObject): JsonObject? {
        val action = c["action"] as? JsonObject ?: return c
        val type = action.string("type")
        if (type in ACTIONS_GONE) return null
        val kept = when (type) {
            "StartTimer" -> action - "key"
            "AddOwnChange" -> if ((action["change"] as? JsonObject)?.string("type") in CHANGES_GONE) return null else action.mapField("change") { change(it as JsonObject) }
            "TakeBackQuick" -> if (action.string("kind") in CHANGES_GONE) return null else action
            "ChangeSettings" -> (action["fields"] as? JsonObject)?.let { fields -> fields.minus(SETTINGS_GONE).takeIf { it.isNotEmpty() }?.let { JsonObject(action + ("fields" to it)) } ?: return null } ?: action
            else -> action
        }
        return JsonObject(c + ("action" to kept))
    }

    private fun task(t: JsonObject): JsonObject {
        val out = t.minus(setOf("photoMin", "photosCounted"))
        val mine = out["mine"] as? JsonObject ?: return out
        return JsonObject(out + ("mine" to mine.minus(setOf("onDay", "atTime"))))
    }

    /** A change without the fields only those types had, a weekly rule's days and sessions among them; null for one of a type gone. */
    private fun change(c: JsonObject): JsonObject? {
        if (c.string("type") in CHANGES_GONE) return null
        return c.minus(setOf("weekday", "freeMin", "startMin", "alsoAllow", "outsideMin")).mapField("weekly") { (it as? JsonObject)?.minus(setOf("days", "sessionMin")) ?: it }
    }

    private fun instruction(i: JsonObject): JsonObject? {
        val changes = i["changes"] as? JsonArray ?: return i
        val kept = changes.mapNotNull { if (it is JsonObject) change(it) else it }
        // One whose every change was of a type gone has nothing left to say: gone with them.
        if (changes.isNotEmpty() && kept.isEmpty()) return null
        return JsonObject(i + ("changes" to JsonArray(kept)))
    }

    /** The kinds of message whose reasons went with the slots and the review: their messages kept, as notes. */
    private val KINDS_GONE = setOf("SlotStart", "SlotEnd", "SlotKept", "DayDone", "Review", "Summary")

    /** The chat's actions no build has now: a piece kept or taken back, and a photo check. */
    private val ACTS_GONE = setOf("KeepPiece", "UnkeepPiece", "CheckPhotos")

    /**
     * A message as it's kept now: one of a kind gone a note; its piece's key and its button gone; an act of an action gone said
     * by its line alone, with nothing to undo; a card's changes of types gone left out, and one left with none said by its lines.
     */
    private fun message(m: JsonObject): JsonObject {
        var out = m.minus(setOf("pieceKey", "opens"))
        if (out.string("kind") in KINDS_GONE) out = JsonObject(out + ("kind" to JsonPrimitive("Note")))
        return out.mapIn("acts", ::act).mapIn("proposals", ::proposal)
    }

    private fun act(a: JsonObject): JsonObject {
        val type = (a["action"] as? JsonObject)?.string("type")
        val out = if (type in ACTS_GONE) a.minus(setOf("action", "before", "after")) else a
        return out.mapField("was") { (it as? JsonObject)?.let(::task) ?: it }.mapField("reminder") { (it as? JsonObject)?.let(::reminder) ?: it }
    }

    private fun proposal(p: JsonObject): JsonObject {
        val changes = p["changes"] as? JsonArray ?: return p
        return JsonObject(p + ("changes" to JsonArray(changes.mapNotNull { if (it is JsonObject) change(it) else it })))
    }

    /** A reminder at a slot's start, as there are none: one at the moment it was set for, cancelled where it was still to come, never sent. */
    private fun reminder(r: JsonObject): JsonObject {
        val due = r["due"] as? JsonObject ?: return r
        if (due.string("kind") != "SlotStart") return r
        val at = due["at"]?.takeUnless { it is JsonNull } ?: r["at"] ?: JsonNull
        val closed = listOf("sentAt", "doneAt", "cancelledAt", "letGoAt").any { r[it] != null && r[it] !is JsonNull }
        val out = JsonObject(r + ("due" to JsonObject(mapOf("kind" to JsonPrimitive("At"), "at" to at))))
        return if (closed) out else JsonObject(out + ("cancelledAt" to (r["at"] ?: JsonPrimitive(0))))
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun JsonObject.minus(keys: Set<String>): JsonObject = if (keys.none { it in this }) this else JsonObject(filterKeys { it !in keys })

    private operator fun JsonObject.minus(key: String): JsonObject = minus(setOf(key))

    /** [this] with the list at [key] made what [f] makes of each object in it, one it drops (null) left out. */
    private fun JsonObject.mapIn(key: String, f: (JsonObject) -> JsonObject?): JsonObject {
        val list = this[key] as? JsonArray ?: return this
        return JsonObject(this + (key to JsonArray(list.mapNotNull { if (it is JsonObject) f(it) else it })))
    }

    /** [this] with the value at [key] made what [f] makes of it, where it's there and not null. */
    private fun JsonObject.mapField(key: String, f: (JsonElement) -> JsonElement?): JsonObject {
        val value = this[key]?.takeUnless { it is JsonNull } ?: return this
        return JsonObject(this + (key to (f(value) ?: JsonNull)))
    }
}
