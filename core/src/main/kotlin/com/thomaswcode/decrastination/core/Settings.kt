package com.thomaswcode.decrastination.core

import kotlinx.serialization.Serializable

/**
 * Everything you can change about the app. Kept in `settings.json`. Times of day are minutes after
 * midnight, local time.
 */
@Serializable
data class Settings(
    /** Which textbook's decks a German section number like "1.2" means (Q18): `Textbook 1::1.2`. */
    val ankiTextbook: Int = 1,
    /** The September you went into Year 12 (AI-06): the year group the model's told goes by it. */
    val yearGroupStart: Int = 2026,
    /** What you'd have the model know about you (AI-05), a line each. */
    val profileLines: List<String> = emptyList(),
    /** Your classes' codes, as the sources give them, to the subject each is (AI-05). */
    val classMap: Map<String, String> = emptyMap(),
    /** The voice of the app's messages (AI-22): his name, and the line that says who he is. */
    val felixName: String = "Felix",
    val felixLine: String = "your best mate, the one who keeps you on it",
    /** When he checks again if he doesn't say (Q-31), in minutes. */
    val felixDefaultCheckMin: Int = 20,
    /** Whether he may search the web from the chat when a message needs it (D-62): a search costs about 5¢. */
    val felixSearches: Boolean = true,
    /** Who he never speaks up about unasked (D-184): a sender's name or address, or a chat's name, as you told him or set it. */
    val felixLeaves: List<String> = emptyList(),
    /** The screens' first-run hints you've put away (UI-17), by name. */
    val hintsSeen: List<String> = emptyList(),

    /** The calendar the app's events are written to (NF-07), by its id on the phone: none till you pick one. */
    val calendarWriteId: Long? = null,
    /** Calendars not read for busy time (DX-13), by id: the one written to never is. */
    val calendarsExcluded: List<Long> = emptyList(),

    /** Apps covered by the block screen while a focus session blocks (Q8). */
    val blockedApps: List<String> = Blocklist.APPS,
    /** Sites covered in the browsers whose address bar is read: a host, or a host and path. */
    val blockedSites: List<String> = Blocklist.SITES,
    /** Browsers whose address bar is read, so only the blocked sites are covered (Chrome, Brave). */
    val checkedBrowsers: List<String> = Blocklist.CHECKED_BROWSERS,
    /** Browsers covered outright while a focus session blocks (Firefox, Tor). */
    val blockedBrowsers: List<String> = Blocklist.BLOCKED_BROWSERS,
    /** Sleep: Felix keeps quiet, and nothing is blocked (Q6). Crosses midnight. */
    val quietHours: Window = Window(22 * 60 + 30, 7 * 60),

    /**
     * Finishing a starred email's work here unstars and archives it in Gmail (D-7 as amended, D-106): on by
     * default, the very first finish waiting for your OK. Not one of Felix's settings: it writes to your mailbox.
     */
    val gmailFinishes: Boolean = true,

    /** How you write (D-179), in your own words: a reply drafted for you is written by it. Not one of Felix's settings. */
    val mailVoice: String = "",

    /** Automatic Teams syncs (Q21): on the first unlock after [teamsFirstUnlockMin], and every so often. */
    val teamsAutoSync: Boolean = true,
    val teamsFirstUnlockMin: Int = 16 * 60 + 45,
    val teamsSyncEveryMin: Int = 180,

    /**
     * Claude for email triage, assignment steps and estimates (docs/spec/readings.md): built, but
     * off until you switch it on and give it an API key. Without it, the rules do what they can.
     */
    val aiEnabled: Boolean = false,
    /**
     * Whether the saved API key may be used: set when a key is saved, at once, as switching Claude on is.
     */
    val aiKeyActive: Boolean = false,
    /**
     * The most the model may cost in a calendar month, in US dollars as the API bills; none by
     * default, as the account is prepaid with no card: its calls stop when its credit runs out, and
     * that's alerted ([com.thomaswcode.decrastination.enrich.KeyProblem.NoCredit]). An install from
     * before 1.2.0 had a cap of £200 (`aiMonthlyCapGbp`, no longer read); dropping it with the
     * upgrade was the owner's decision (D-91), made by installing it.
     */
    val aiMonthlyCapUsd: Int? = null,

    /** The morning briefing: 07:00 on a school day by the school calendar, 08:30 on any other, a weekday off included (D-74). */
    val briefingWeekdayMin: Int = 7 * 60,
    val briefingWeekendMin: Int = 8 * 60 + 30,
    /** The Sunday check-in's reminder. */
    val checkInMin: Int = 19 * 60 + 30,

    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 8,
)

/** A stretch of a day, in minutes after midnight; one that ends before it starts crosses midnight. */
@Serializable
data class Window(val startMin: Int, val endMin: Int) {
    val minutes: Int get() = if (endMin >= startMin) endMin - startMin else 24 * 60 - startMin + endMin

    operator fun contains(minuteOfDay: Int): Boolean =
        if (endMin >= startMin) minuteOfDay in startMin until endMin else minuteOfDay >= startMin || minuteOfDay < endMin
}
