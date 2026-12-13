package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.learn.Stats
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The Stats page's words and rules (docs/spec/learning.md), the same on the phone and on the website. A screen draws them. */
object StatsPage {
    /** The days shown before the rest are folded. */
    const val WEEK = 7

    /** The periods but two weeks (PL-10): six weeks, and this term (its days counted as the calendar has them). */
    const val SIX_WEEKS = 42
    const val TERM = -1

    val PERIODS: List<Pair<Int, String>> = listOf(Stats.DAYS to "2 weeks", SIX_WEEKS to "6 weeks", TERM to "This term")

    const val NOTHING_LEARNED = "Nothing yet: it learns from your answers to how work went, each Sunday."

    /** One number to skim: what it is, the number, and a word on it, [warn] where it needs a look. */
    data class Tile(val label: String, val value: String, val note: String, val warn: Boolean = false)

    /** What's said beside the record: Claude's month. */
    data class Today(val spentUsd: Double, val calls: Int, val capUsd: Int?, val claudeOff: Boolean)

    /** How many days [period] is at [today]: a term's as the calendar has them. */
    fun days(period: Int, today: LocalDate, isSchoolDay: (LocalDate) -> Boolean): Int =
        if (period == TERM) (ChronoUnit.DAYS.between(Stats.termStart(today, isSchoolDay), today) + 1).toInt().coerceAtLeast(1) else period

    private fun plural(n: Int) = if (n == 1) "" else "s"

    fun tiles(stats: Stats.Summary, today: Today): List<Tile> = listOf(
        Tile("Finished", "${stats.completions}", if (stats.dated > 0) "${stats.onTime} on time, ${stats.late} late" else "none with a deadline", warn = stats.late > 0),
        Tile(
            "Claude this month",
            if (today.claudeOff) "Off" else "$%.2f".format(Locale.UK, today.spentUsd),
            if (today.claudeOff) "nothing sent" else "${today.calls} call${plural(today.calls)}" + (today.capUsd?.let { ", cap $$it" } ?: ""),
        ),
    )

    /** A subject's line (PL-08): its work finished, and the deadlines met. */
    fun subject(row: Stats.SubjectRow): String =
        "${row.subject}: ${row.finished} finished" + if (row.dated > 0) ", ${row.onTime} of ${row.dated} on time" else ""

    /** A subject's focus sessions (D-175): "Maths: 1 h 20 min in 3 sessions". */
    fun session(row: Stats.SessionRow): String = "${row.subject}: ${Format.minutes(row.minutes)} in ${row.sessions} session${plural(row.sessions)}"

    /** Why Felix wrote, as Stats names it. */
    fun reason(kind: MessageKind): String = when (kind) {
        MessageKind.Chat -> "Answers to you"
        MessageKind.Morning -> "Mornings"
        MessageKind.Question -> "Questions on a task"
        MessageKind.Completions -> "How work went"
        MessageKind.CheckIn -> "The check-in"
        MessageKind.EventQuestion -> "Questions on an event"
        MessageKind.Reminder -> "Your reminders"
        MessageKind.Note -> "Notes"
        MessageKind.Week -> "Notes on the week"
        MessageKind.Start -> "The day to start something"
        MessageKind.Moved -> "Deadlines moved"
        MessageKind.Needs -> "New things that need you"
        MessageKind.Pc -> "What your PC did"
        MessageKind.Ask -> "Your PC asking"
    }

    /** A reason's line (A-11 of docs/plan_assistant): "Mornings: 14". */
    fun felix(row: Stats.ReasonRow): String = "${reason(row.reason)}: ${row.messages}"

    const val NO_SESSIONS = "No focus sessions: a timer started on a task is one, blocking while it runs."

    /** A day's line under its bar. */
    fun day(day: Stats.Day): String = "${day.completions} done"

    /** Whether [day] had nothing in it: it fades back, so the days with something stand out. */
    fun quiet(day: Stats.Day): Boolean = day.completions == 0

    /** The sentences behind the tiles. */
    fun inFull(stats: Stats.Summary, today: Today, days: Int, term: Boolean): List<String> = listOf(
        "${stats.completions} finished" + if (stats.dated > 0) "; of the ${stats.dated} with a deadline, ${stats.onTime} by it and ${stats.late} after it." else ".",
        "Shown: the last $days days" + if (term) ", this term." else ".",
        "Claude this month: " + if (today.claudeOff) {
            "off: nothing sent."
        } else {
            "$%.2f".format(Locale.UK, today.spentUsd) + (today.capUsd?.let { " of $$it" } ?: "") + " in ${today.calls} call${plural(today.calls)}."
        },
    )

    const val FORGET_TITLE = "Forget this?"

    fun forgetDetail(row: Stats.CalibrationRow): String = "${row.line.substringBefore(':')}: what the app has learned goes, and its work so far won't teach it again. Its kind's figure stands for it meanwhile."
}
