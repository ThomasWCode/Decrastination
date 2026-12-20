package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.learn.Stats
import com.thomaswcode.decrastination.sync.protocol.ForgetCalibration
import com.thomaswcode.decrastination.ui.StatsPage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable

/** The Stats page as the website draws it (docs/spec/learning.md), the record of the chosen period, in the phone's words. */
@Serializable
data class StatsView(
    val periods: List<PeriodChoice>,
    val heading: String,
    val tiles: List<TileView>,
    val days: List<DayBar>,
    /** How many days show before the rest are folded. */
    val foldAfter: Int = StatsPage.WEEK,
    val subjects: List<String>,
    /** Each subject's focus sessions (D-175), and what's said with none. */
    val sessions: List<String> = emptyList(),
    val noSessions: String? = null,
    /** Felix's messages by why he wrote (A-11 of docs/plan_assistant). */
    val felix: List<String> = emptyList(),
    val learned: List<LearnedLine>,
    val nothingLearned: String? = null,
    val inFull: List<String>,
    val canChange: Boolean = false,
)

/** A period to show, named: the page can't ask for any other. */
@Serializable
data class PeriodChoice(val key: String, val label: String, val chosen: Boolean)

@Serializable
data class TileView(val label: String, val value: String, val note: String, val warn: Boolean = false)

/** A day's row: its work finished as a [share] of the busiest day's, and its line, faded where it was [quiet]. */
@Serializable
data class DayBar(val label: String, val today: Boolean, val share: Double, val line: String, val quiet: Boolean)

@Serializable
data class LearnedLine(val line: String, val forget: ChatButton? = null)

object StatsViews {
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /** The named periods: nothing but these reaches the record. */
    private val PERIODS = listOf("two" to Stats.DAYS, "six" to StatsPage.SIX_WEEKS, "term" to StatsPage.TERM)

    /** The record at [now], for [period] (the shortest, for one that isn't named), with Claude's month ([today]) and Felix's [messages], the chat's with its archive's. */
    fun of(log: ActivityLog, calibration: Calibration, school: SchoolCalendar, settings: Settings, today: StatsPage.Today, period: String?, now: Long, zone: ZoneId, writable: Boolean, messages: List<ChatMessage> = emptyList()): StatsView {
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val chosen = PERIODS.firstOrNull { it.first == period } ?: PERIODS.first()
        val days = StatsPage.days(chosen.second, date) { school.isSchoolDay(it) }
        val stats = Stats.summary(log, now, zone, days)
        val most = stats.days.maxOf { it.completions }.coerceAtLeast(1)
        val learned = Stats.calibrationRows(calibration, log.completions, log.paces)
        val sessions = Stats.sessionsBySubject(log, settings.classMap, now, zone, days).map(StatsPage::session)
        return StatsView(
            periods = PERIODS.map { (key, value) -> PeriodChoice(key, StatsPage.PERIODS.first { it.first == value }.second, key == chosen.first) },
            heading = "The last $days days",
            tiles = StatsPage.tiles(stats, today).map { TileView(it.label, it.value, it.note, it.warn) },
            days = stats.days.map { day ->
                DayBar(if (day.date == date) "Today" else day.date.format(DAY), day.date == date, day.completions / most.toDouble(), StatsPage.day(day), StatsPage.quiet(day))
            },
            subjects = Stats.bySubject(log, settings.classMap, now, zone, days).map(StatsPage::subject),
            sessions = sessions,
            noSessions = StatsPage.NO_SESSIONS.takeIf { sessions.isEmpty() },
            felix = Stats.felixByReason(messages, now, zone, days).map(StatsPage::felix),
            learned = learned.map { row ->
                LearnedLine(row.line, row.forget?.takeIf { writable }?.let { key -> ChatButton("Forget", ForgetCalibration(key), confirm = StatsPage.FORGET_TITLE, detail = StatsPage.forgetDetail(row), yes = "Forget", no = "Keep") })
            },
            nothingLearned = StatsPage.NOTHING_LEARNED.takeIf { learned.isEmpty() },
            inFull = StatsPage.inFull(stats, today, days, chosen.second == StatsPage.TERM),
            canChange = writable,
        )
    }
}
