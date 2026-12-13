package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.PaceWord
import com.thomaswcode.decrastination.data.WeekRollup
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the Stats tab shows (docs/spec/learning.md, D-176), from the activity log and the chat: each recent day's finished
 * work, the period's totals and the deadlines met or missed, the focus sessions' minutes by subject, Felix's messages by why
 * he wrote, and the pace in words with the answers it came from. Pure, for the tests.
 */
object Stats {
    /** How far back the tab looks. */
    const val DAYS = 14

    /** A day's finished work. */
    data class Day(val date: LocalDate, val completions: Int)

    /** The period's days, its work finished, and of that with a real deadline (PL-14), how much by it. */
    data class Summary(val days: List<Day>, val completions: Int, val dated: Int, val onTime: Int) {
        /** Of the work with a real deadline, how much was finished after it. */
        val late: Int get() = dated - onTime
    }

    /**
     * The [days] to [now] (PL-08): each day's finished work, and the totals, a week's rollup standing for its records where the
     * log no longer holds them (PL-10). Only real deadlines are met or missed (PL-14): a date the app or Claude set was a plan.
     */
    fun summary(log: ActivityLog, now: Long, zone: ZoneId, days: Int = DAYS): Summary {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = today.minusDays(days - 1L)
        fun dateOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        fun inRange(at: Long): Boolean = dateOf(at).let { !it.isBefore(first) && !it.isAfter(today) }
        // Weeks whose records the log has let go of: their rollups stand for them.
        val kept0 = Instant.ofEpochMilli(now - ActivityLog.KEEP_DAYS * DAY_MS).atZone(zone).toLocalDate()
        val older = log.weeks.filter { w -> LocalDate.parse(w.week).let { !it.isBefore(first) && it.isBefore(kept0) } }
        val rolled = older.map { LocalDate.parse(it.week) }
        fun rolledUp(date: LocalDate) = rolled.any { monday -> !date.isBefore(monday) && date.isBefore(monday.plusDays(7)) }
        val completions = log.completions.filter { inRange(it.doneAt) }
        val perDay = (0 until days).map { back -> today.minusDays(back.toLong()).let { date -> Day(date, completions.count { dateOf(it.doneAt) == date }) } }
        val done = completions.filterNot { rolledUp(dateOf(it.doneAt)) }
        val dated = done.filter { it.dueAt != null && it.hardDeadline }
        return Summary(
            days = perDay,
            completions = done.size + older.sumOf { it.finished },
            dated = dated.size + older.sumOf { it.dated },
            onTime = dated.count { it.doneAt <= it.dueAt!! } + older.sumOf { it.onTime },
        )
    }

    /**
     * This week so far and last week in figures, as Felix is told them when he asks (G6): each week's work finished and the
     * real deadlines among it met (PL-14), then its subjects, as [bySubject] names them; [MAX_WEEK_LINES] lines at most, each
     * week an even share of them: past its share, its last line says how many more subjects there are.
     */
    fun weekLines(log: ActivityLog, classMap: Map<String, String>, now: Long, zone: ZoneId): List<String> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val weeks = listOf(Triple("This week so far", monday, today), Triple("Last week", monday.minusDays(7), monday.minusDays(1)))
        // A week's own line, then its subjects in what's left of its share.
        val each = MAX_WEEK_LINES / weeks.size - 1
        return weeks.flatMap { (label, first, last) ->
            fun inWeek(date: LocalDate) = !date.isBefore(first) && !date.isAfter(last)
            val done = log.completions.filter { inWeek(Instant.ofEpochMilli(it.doneAt).atZone(zone).toLocalDate()) }
            val dated = done.filter { it.dueAt != null && it.hardDeadline }
            val head = "$label (${first.format(WEEK_DAY)} to ${last.format(WEEK_DAY)}): ${done.size} finished, ${dated.count { it.doneAt <= it.dueAt!! }} of ${dated.size} deadlines met"
            fun subject(className: String?) = className?.trim()?.takeIf { it.isNotEmpty() }?.let { classMap[it]?.trim()?.takeIf { s -> s.isNotEmpty() } ?: it } ?: OTHER
            val subjects = done.groupingBy { subject(it.className) }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            // Past its share, one line fewer of them, so the count of the rest fits too.
            val shown = if (subjects.size <= each) subjects else subjects.take(each - 1)
            listOf(head) + shown.map { (s, finished) -> "  - $s: $finished finished" } +
                listOfNotNull((subjects.size - shown.size).takeIf { it > 0 }?.let { "  - and $it more subjects" })
        }
    }

    /** The most lines [weekLines] gives. */
    const val MAX_WEEK_LINES = 20

    private val WEEK_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /** A subject's period (PL-08): its work finished, and its deadlines met of those it had. */
    data class SubjectRow(val subject: String, val finished: Int, val dated: Int, val onTime: Int)

    /**
     * Each subject's numbers over the [days] to [now] (PL-08), most finished first. A subject is the class map's name for a
     * class, or the class as it is; work with neither is [OTHER].
     */
    fun bySubject(log: ActivityLog, classMap: Map<String, String>, now: Long, zone: ZoneId, days: Int = DAYS): List<SubjectRow> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = today.minusDays(days - 1L)
        fun inRange(date: LocalDate) = !date.isBefore(first) && !date.isAfter(today)
        fun subject(className: String?) = className?.trim()?.takeIf { it.isNotEmpty() }?.let { classMap[it]?.trim()?.takeIf { s -> s.isNotEmpty() } ?: it } ?: OTHER
        val done = log.completions.filter { inRange(Instant.ofEpochMilli(it.doneAt).atZone(zone).toLocalDate()) }
        return done.groupBy { subject(it.className) }.map { (s, finished) ->
            val dated = finished.filter { it.dueAt != null && it.hardDeadline }
            SubjectRow(s, finished.size, dated.size, dated.count { it.doneAt <= it.dueAt!! })
        }.sortedWith(compareByDescending<SubjectRow> { it.finished }.thenBy { it.subject })
    }

    /** A subject's focus sessions over a period (D-175): their minutes and how many. */
    data class SessionRow(val subject: String, val minutes: Int, val sessions: Int)

    /** Each subject's focus sessions over the [days] to [now], most minutes first, a subject named as [bySubject] names it. */
    fun sessionsBySubject(log: ActivityLog, classMap: Map<String, String>, now: Long, zone: ZoneId, days: Int = DAYS): List<SessionRow> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = today.minusDays(days - 1L)
        fun inRange(date: LocalDate) = !date.isBefore(first) && !date.isAfter(today)
        fun subject(className: String?) = className?.trim()?.takeIf { it.isNotEmpty() }?.let { classMap[it]?.trim()?.takeIf { s -> s.isNotEmpty() } ?: it } ?: OTHER
        return log.sessions.filter { inRange(Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate()) }
            .groupBy { subject(it.className) }
            .map { (s, sessions) -> SessionRow(s, sessions.sumOf { it.minutes }, sessions.size) }
            .sortedWith(compareByDescending<SessionRow> { it.minutes }.thenBy { it.subject })
    }

    /** The newest messages of the chat's archive read for [felixByReason], beside the chat's own: a term's at most, in practice. */
    const val ARCHIVE_READ = 3_000

    /** How many messages Felix wrote for one reason over a period (A-11 of docs/plan_assistant). */
    data class ReasonRow(val reason: MessageKind, val messages: Int)

    /**
     * Felix's messages over the [days] to [now] by why he wrote (his own, unasked, and his answers to you), from [messages], the
     * chat's with what its archive holds: those with words, each once; most first.
     */
    fun felixByReason(messages: List<ChatMessage>, now: Long, zone: ZoneId, days: Int = DAYS): List<ReasonRow> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first = today.minusDays(days - 1L)
        fun inRange(date: LocalDate) = !date.isBefore(first) && !date.isAfter(today)
        return messages.distinctBy { it.id }
            .filter { it.from == Speaker.Felix && it.text.isNotBlank() && inRange(Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate()) }
            .groupingBy { it.kind }.eachCount()
            .map { (kind, n) -> ReasonRow(kind, n) }
            .sortedWith(compareByDescending<ReasonRow> { it.messages }.thenBy { it.reason.ordinal })
    }

    /** The week from [monday] in totals (PL-10), as its record writes them down. */
    fun rollup(log: ActivityLog, monday: LocalDate, zone: ZoneId): WeekRollup {
        val dates = (0L..6L).map { monday.plusDays(it).toString() }.toSet()
        fun inWeek(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString() in dates
        val done = log.completions.filter { inWeek(it.doneAt) }
        val dated = done.filter { it.dueAt != null && it.hardDeadline }
        return WeekRollup(week = monday.toString(), finished = done.size, onTime = dated.count { it.doneAt <= it.dueAt!! }, dated = dated.size)
    }

    /**
     * When this term began (PL-10's period), as the school calendar has it: the day after the last
     * run of [HOLIDAY_DAYS] or more days without school before [today], a weekend included; with
     * none in [TERM_LOOK_BACK] days, that far back. The days off today is in are this term's break,
     * not the one before it: they're passed first.
     */
    fun termStart(today: LocalDate, isSchoolDay: (LocalDate) -> Boolean): LocalDate {
        var first = 1
        if (!isSchoolDay(today)) {
            while (first < TERM_LOOK_BACK && !isSchoolDay(today.minusDays(first.toLong()))) first++
        }
        var run = 0
        for (back in first..TERM_LOOK_BACK) {
            val date = today.minusDays(back.toLong())
            if (isSchoolDay(date)) {
                if (run >= HOLIDAY_DAYS) return date.plusDays(run + 1L)
                run = 0
            } else {
                run++
            }
        }
        return if (run >= HOLIDAY_DAYS) today.minusDays(TERM_LOOK_BACK - run + 1L) else today.minusDays(TERM_LOOK_BACK.toLong())
    }

    /**
     * [log]'s week rollups, those of weeks the log still holds whole made again from its records
     * (PL-10): a week's is written on its Sunday evening, before the week's end, so what came in after it is taken in while
     * the records are there.
     */
    fun refreshedWeeks(log: ActivityLog, now: Long, zone: ZoneId): List<WeekRollup> {
        val cut = Instant.ofEpochMilli(now - ActivityLog.KEEP_DAYS * DAY_MS).atZone(zone).toLocalDate()
        return log.weeks.map { w -> LocalDate.parse(w.week).let { monday -> if (monday.isAfter(cut)) rollup(log, monday, zone) else w } }
    }

    /** Work with no class, by subject. */
    const val OTHER = "Other"

    private const val HOLIDAY_DAYS = 5
    private const val TERM_LOOK_BACK = 120
    private const val DAY_MS = 24 * 3_600_000L

    /** A line of what's been learned (LR-06), and the kind or class it's of where it can be forgotten. */
    data class CalibrationRow(val line: String, val forget: String? = null)

    /** The calibration in words, a line a value: what the app now assumes about your work. */
    fun calibrationLines(calibration: Calibration): List<String> = calibrationRows(calibration).map { it.line }

    /**
     * [calibrationLines] as rows (LR-06), each class's figure (and one still coming) with its key, so
     * it can be forgotten ([Calibration.forgotten]), starting afresh from its kind's. A figure from your answers says which,
     * as [completions] still hold them, and how many times you told Felix of it ([paces], D-186): the pace with what you said that
     * made it (D-176).
     */
    /** A figure as Stats and Felix say it: to two places, with none it doesn't need ("1.35×", "1.1×", "2×"). */
    fun times(value: Double): String = "%.2f".format(Locale.UK, value).trimEnd('0').trimEnd('.') + "×"

    fun calibrationRows(calibration: Calibration, completions: List<CompletionRecord> = emptyList(), paces: List<PaceWord> = emptyList()): List<CalibrationRow> {
        fun what(key: String): String {
            val kind = key.substringBefore('|')
            val className = key.substringAfter('|', "")
            val label = Kind.entries.firstOrNull { it.name == kind }?.label ?: kind
            return if (className.isEmpty()) label else "$label, $className"
        }
        // What each figure rests on (IMP-P2-016): its timed pieces, or only your answers.
        fun pieces(n: Int) = "$n timed piece${if (n == 1) "" else "s"}"
        fun forgettable(key: String) = key.takeIf { it.substringAfter('|').isNotEmpty() }
        // Your answers each figure came from, as the log still holds them: those the pace learns from (Calibrator).
        val answered = Calibrator.remembered(completions, calibration).filter { it.estimateMin > 0 && !it.yourEstimate }
        fun answers(key: String): String {
            val of = answered.filter { Calibration.key(it.kind, if (key.substringAfter('|').isEmpty()) null else it.className) == key }
            val said = listOf(Calibrator.HARDER, Calibrator.EASIER).mapNotNull { a -> of.count { it.assessment == a }.takeIf { it > 0 }?.let { "$it $a" } }
            // What you told Felix, each as you said it: the figure is those on what it stood at, so 1.5× of 0.9× is 1.35×.
            val told = Calibrator.rememberedPaces(paces, calibration).filter { Calibration.key(it.kind, it.className) == key }
            return listOfNotNull(
                if (said.isEmpty()) "your answers".takeIf { told.isEmpty() } else "your answers: " + said.joinToString(", "),
                told.takeIf { it.isNotEmpty() }?.let { words -> "what you told Felix: " + words.joinToString(", ") { times(it.times) } },
            ).joinToString("; ")
        }
        val multipliers = calibration.multipliers.entries.sortedBy { it.key }.map { (key, value) ->
            val n = calibration.timed[key] ?: 0
            CalibrationRow("${what(key)}: takes ${times(value)} the estimate" + if (n > 0) " (from ${pieces(n)})" else " (from ${answers(key)})", forgettable(key))
        }
        // A class with some timed pieces, not yet enough for its own figure.
        val coming = calibration.timed.entries.filter { (key, n) -> key.substringAfter('|').isNotEmpty() && key !in calibration.multipliers && n > 0 }
            .sortedBy { it.key }
            .map { (key, n) -> CalibrationRow("${what(key)}: ${pieces(n)} so far; its own figure counts from ${Calibrator.MIN_CLASS_TIMED}", key) }
        return multipliers + coming
    }

}
