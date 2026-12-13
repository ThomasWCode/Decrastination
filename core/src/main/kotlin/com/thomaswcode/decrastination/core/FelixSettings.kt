package com.thomaswcode.decrastination.core

import java.util.Locale

/**
 * The settings Felix may change from the chat (D-61): those about the work and about him, never the
 * blocker's own (what's blocked, the quiet hours), nor Claude's (its key, its cap), the calendars, your
 * classes, what Claude's told of you or the Teams syncs.
 * Each by its name in [Settings], its value as he gives it: a number as one, a time of day as
 * HH:MM, words as they are. Pure.
 */
object FelixSettings {

    /** How a value is written. */
    enum class Shape { Number, Time, Words }

    /** One setting: its [name] in [Settings], its [label] as Felix and the chat say it, and its value read and set as text. */
    class Field(val name: String, val label: String, val shape: Shape, val get: (Settings) -> String, val set: (Settings, String) -> Settings?)

    private fun number(name: String, label: String, range: IntRange, get: (Settings) -> Int, set: (Settings, Int) -> Settings) =
        Field(name, label, Shape.Number, { get(it).toString() }) { s, v -> v.trim().toIntOrNull()?.takeIf { it in range }?.let { set(s, it) } }

    private fun time(name: String, label: String, get: (Settings) -> Int, set: (Settings, Int) -> Settings) =
        Field(name, label, Shape.Time, { clock(get(it)) }) { s, v -> minute(v)?.let { set(s, it) } }

    private fun words(name: String, label: String, max: Int, get: (Settings) -> String, set: (Settings, String) -> Settings) =
        Field(name, label, Shape.Words, get) { s, v -> v.trim().takeIf { it.isNotEmpty() && it.length <= max }?.let { set(s, it) } }

    val FIELDS: List<Field> = listOf(
        words("felixName", "Felix's name", SettingsLimits.MAX_NAME, { it.felixName }) { s, v -> s.copy(felixName = v) },
        words("felixLine", "Who Felix is", SettingsLimits.MAX_FELIX_LINE, { it.felixLine }) { s, v -> s.copy(felixLine = v) },
        number("felixDefaultCheckMin", "Felix checks again after (minutes)", SettingsLimits.FELIX_CHECK_MIN, { it.felixDefaultCheckMin }) { s, v -> s.copy(felixDefaultCheckMin = v) },
        time("briefingWeekdayMin", "Morning briefing, school days", { it.briefingWeekdayMin }) { s, v -> s.copy(briefingWeekdayMin = v) },
        time("briefingWeekendMin", "Morning briefing, weekends and days off", { it.briefingWeekendMin }) { s, v -> s.copy(briefingWeekendMin = v) },
        time("checkInMin", "Sunday check-in", { it.checkInMin }) { s, v -> s.copy(checkInMin = v) },
        // A list, said in words: the names with commas between them, or "nobody".
        Field("felixLeaves", "Who Felix doesn't message you about unasked (senders' or chats' names, commas between; \"nobody\" for none)", Shape.Words, { it.felixLeaves.joinToString(", ").ifEmpty { NOBODY } }) { s, v ->
            s.copy(felixLeaves = names(v))
        },
        number("ankiTextbook", "Current German textbook", SettingsLimits.TEXTBOOK, { it.ankiTextbook }) { s, v -> s.copy(ankiTextbook = v) },
    )

    /** How an empty list of names is said. */
    const val NOBODY = "nobody"

    /** [text] as a list of names, each once: what's between its commas and its lines. */
    fun names(text: String): List<String> =
        text.split(',', '\n').map(String::trim).filter { it.isNotEmpty() && !it.equals(NOBODY, ignoreCase = true) }.distinctBy(String::lowercase)

    fun field(name: String): Field? = FIELDS.firstOrNull { it.name == name.trim() }

    /**
     * [settings] with [name] set to [value], and its line ("Felix checks again after (minutes): 20 → 30"); null
     * if it can't be: a setting he may not change, a value that doesn't read or is out of range, or
     * one that leaves the settings as the Settings screen wouldn't take them ([SettingsLimits.problems]).
     */
    fun set(settings: Settings, name: String, value: String): Pair<Settings, String>? {
        val field = field(name) ?: return null
        val next = field.set(settings, value) ?: return null
        if ((SettingsLimits.problems(next) - SettingsLimits.problems(settings).toSet()).isNotEmpty()) return null
        return next to "${field.label}: ${field.get(settings)} → ${field.get(next)}"
    }

    /** Each setting he may change, as the chat tells him of them: "name | what it is | its value now". */
    fun describe(settings: Settings): List<String> = FIELDS.map { "${it.name} | ${it.label} | ${it.get(settings)}" }

    private fun clock(minute: Int): String = "%02d:%02d".format(Locale.UK, minute / 60, minute % 60)

    private fun minute(text: String): Int? {
        val parts = text.trim().split(':')
        if (parts.size != 2) return null
        val hour = parts[0].trim().toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val min = parts[1].trim().toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return hour * 60 + min
    }
}
