package com.thomaswcode.decrastination.core

/**
 * What each setting may be: the Settings screen takes nothing else, and a backup with anything
 * else isn't restored ([problems]), so a damaged or edited file can't put the app somewhere the
 * screen never could.
 */
object SettingsLimits {
    val CAP_USD = 1..10_000
    val TEAMS_EVERY_MIN = 30..24 * 60
    val TEXTBOOK = 1..9
    const val MAX_CALENDARS_EXCLUDED = 100
    val YEAR_GROUP_START = 2000..2100
    const val MAX_PROFILE_LINES = 20
    const val MAX_PROFILE_LINE = 200
    const val MAX_CLASSES = 40
    const val MAX_FELIX_LINE = 200
    const val MAX_HINTS = 20
    val FELIX_CHECK_MIN = 5..240
    const val MAX_NAME = 60
    const val MAX_VOICE = 12_000
    const val MAX_LEAVES = 40
    const val MAX_LEAVE = 80

    private val MINUTE_OF_DAY = 0 until 24 * 60

    /** A window that ends the day it starts, or one that may cross midnight ([overnight]), as quiet hours do. */
    fun window(window: Window, overnight: Boolean): Boolean =
        window.startMin in MINUTE_OF_DAY && window.endMin in MINUTE_OF_DAY && window.startMin != window.endMin && (overnight || window.endMin > window.startMin)

    /** What's out of range in [settings], in words; empty if nothing is. */
    fun problems(settings: Settings): List<String> = buildList {
        fun check(name: String, ok: Boolean) {
            if (!ok) add(name)
        }
        with(settings) {
            check("the Anki textbook", ankiTextbook in TEXTBOOK)
            check("the year you went into Year 12", yearGroupStart in YEAR_GROUP_START)
            check("what you'd have Claude know", profileLines.size <= MAX_PROFILE_LINES && profileLines.all { it.length <= MAX_PROFILE_LINE })
            check("your classes", classMap.size <= MAX_CLASSES && classMap.all { (code, subject) -> code.length <= MAX_NAME && subject.length <= MAX_NAME })
            check("Felix's name and line", felixName.isNotBlank() && felixName.length <= MAX_NAME && felixLine.isNotBlank() && felixLine.length <= MAX_FELIX_LINE)
            check("when Felix checks again", felixDefaultCheckMin in FELIX_CHECK_MIN)
            check("who Felix doesn't message you about", felixLeaves.size <= MAX_LEAVES && felixLeaves.all { it.isNotBlank() && it.length <= MAX_LEAVE })
            check("how you write", mailVoice.length <= MAX_VOICE)
            check("the hints seen", hintsSeen.size <= MAX_HINTS && hintsSeen.all { it.length <= MAX_NAME })
            check("the calendars", (calendarWriteId == null || calendarWriteId > 0) && calendarsExcluded.size <= MAX_CALENDARS_EXCLUDED && calendarsExcluded.all { it > 0 })
            check("the quiet hours", window(quietHours, overnight = true))
            check("the first-unlock Teams sync time", teamsFirstUnlockMin in MINUTE_OF_DAY)
            check("how often Teams syncs", teamsSyncEveryMin in TEAMS_EVERY_MIN)
            check("the monthly cap", aiMonthlyCapUsd == null || aiMonthlyCapUsd in CAP_USD)
            check("the briefing's times", briefingWeekdayMin in MINUTE_OF_DAY && briefingWeekendMin in MINUTE_OF_DAY)
            check("the check-in's time", checkInMin in MINUTE_OF_DAY)
        }
    }
}
