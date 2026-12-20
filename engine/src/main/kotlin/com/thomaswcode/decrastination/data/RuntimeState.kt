package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.block.TeamsAutoSync
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.learn.CheckIn
import kotlinx.serialization.Serializable

/**
 * What's left of the app's state from moment to moment once each owner has its own file: the
 * notifier's counts and held list, the daily runs, the last backup, Teams' syncs,
 * the files found unreadable. Kept in `runtime.json`.
 */
@Serializable
data class RuntimeState(
    /** The routine notifications gone today, by date (LR-07): only today's kept. */
    val notifiedToday: Map<String, Int> = emptyMap(),
    /** Those held back by the day's ceiling (LR-07), to go at the next briefing. */
    val heldNotifications: List<HeldNotification> = emptyList(),
    /** When each of the daily alarms (briefing and maintenance) last ran, so a late one isn't run twice. */
    val dailyRanAt: Map<String, Long> = emptyMap(),
    /** Daily alarms whose last run failed, to be tried again ([DailyRetry]). */
    val dailyRetries: Map<String, DailyRetry> = emptyMap(),
    val teamsAuto: TeamsAutoSync.State = TeamsAutoSync.State(),
    /** When the nightly backup was last written (AR-07): null before the first. */
    val lastBackupAt: Long? = null,
    /** Saved files found unreadable at a start (IMP-P1-003), till you've seen them in Setup. */
    val unreadable: List<JsonStore.Unreadable> = emptyList(),
    /**
     * The copies set aside of those you've seen: one still found at a start (secrets left in place
     * for a keystore that may come back) isn't said again.
     */
    val unreadableSeen: List<String> = emptyList(),
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 6,
) {
    /** With [found] (this start's) on Setup's list: each once, and none you've seen. */
    fun withUnreadable(found: List<JsonStore.Unreadable>): RuntimeState {
        val new = found.filterNot { f -> unreadable.any { it.file == f.file && it.copy == f.copy } || (f.copy != null && f.copy in unreadableSeen) }
        return copy(unreadable = (unreadable + new).takeLast(MAX_UNREADABLE))
    }

    /** [seen] off Setup's list, and not said again while its copy is what's found. */
    fun seenUnreadable(seen: JsonStore.Unreadable): RuntimeState =
        copy(unreadable = unreadable - seen, unreadableSeen = (unreadableSeen + listOfNotNull(seen.copy)).distinct().takeLast(MAX_UNREADABLE_SEEN))

    companion object {
        /** Unreadable files Setup lists at most: the latest. */
        const val MAX_UNREADABLE = 10


        /** Three copies kept of each of six files, with room. */
        const val MAX_UNREADABLE_SEEN = 24
    }
}

/**
 * What happened, for calibration and the stats (docs/spec/learning.md): completions, check-ins, the
 * weeks' records and their totals, and the focus sessions' minutes. Kept in `log.json`, trimmed to [KEEP_DAYS] days.
 */
@Serializable
data class ActivityLog(
    val completions: List<CompletionRecord> = emptyList(),
    val checkIns: List<CheckIn> = emptyList(),
    val reviews: List<WeeklyReview> = emptyList(),
    /** Memory tidies since D-203. No weekly report is needed to undo one. */
    val tidies: List<RecordedTidy> = emptyList(),
    /** Each recorded week's totals (PL-10), kept [WEEKS_KEPT] weeks, past the [KEEP_DAYS] the rest is kept: Stats' longer periods read them. */
    val weeks: List<WeekRollup> = emptyList(),
    /** Each focus session's minutes on its task (D-175), as the timer counted them: Stats' minutes by subject. */
    val sessions: List<SessionRecord> = emptyList(),
    /** What you've told Felix of your pace (D-186): the pace learns from it beside your answers. */
    val paces: List<PaceWord> = emptyList(),
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 8,
) {
    /** Include tidies saved with older reviews until those records expire. */
    fun memoryTidies(): List<RecordedTidy> = tidies + reviews.mapNotNull { review ->
        review.memoryTidy?.let { RecordedTidy(review.at, it) }
    }

    fun undoableTidy(facts: List<Fact>): RecordedTidy? = memoryTidies().filter { it.tidy.after == facts }.maxByOrNull { it.at }

    fun trimmed(now: Long): ActivityLog {
        val since = now - KEEP_DAYS * 24 * 3_600_000L
        return ActivityLog(
            completions = completions.filter { it.doneAt >= since },
            checkIns = checkIns.filter { it.at >= since },
            reviews = reviews.filter { it.at >= since },
            tidies = tidies.filter { it.at >= since },
            weeks = weeks.sortedBy { it.week }.takeLast(WEEKS_KEPT),
            sessions = sessions.filter { it.startedAt >= since },
            paces = paces.filter { it.at >= since },
            version = version,
        )
    }

    /**
     * What's here that [copied] doesn't hold: what came after a reset's copy was made, which the reset keeps. The records
     * added one by one, record for record; a week's totals, rewritten in place, by their week, so one the copy holds goes
     * however it changed since.
     */
    fun since(copied: ActivityLog): ActivityLog {
        val reviewed = copied.weeks.mapTo(HashSet()) { it.week }
        return ActivityLog(
            completions = completions - copied.completions.toSet(),
            checkIns = checkIns - copied.checkIns.toSet(),
            reviews = reviews - copied.reviews.toSet(),
            tidies = tidies - copied.tidies.toSet(),
            weeks = weeks.filterNot { it.week in reviewed },
            sessions = sessions - copied.sessions.toSet(),
            paces = paces - copied.paces.toSet(),
            version = version,
        )
    }

    companion object {
        const val KEEP_DAYS = 120L

        /** Two years of weeks. */
        const val WEEKS_KEPT = 104
    }
}

/**
 * What you told Felix of how long a task takes you (D-186): its kind and class, whose pace it moves, and by how much ([times]: 1.1
 * for "longer" with no figure, 2 for "twice as long"), from [at].
 */
@Serializable
data class PaceWord(val id: String, val taskId: String, val title: String, val kind: Kind, val className: String? = null, val at: Long, val times: Double)

/** A focus session's minutes on its task (D-175), as the timer counted them at its stop, its replacing or its task done. */
@Serializable
data class SessionRecord(
    val taskId: String,
    val title: String,
    val kind: Kind,
    val className: String? = null,
    val startedAt: Long,
    val minutes: Int,
)

@Serializable
data class CompletionRecord(
    val taskId: String,
    val title: String,
    val source: Source,
    val kind: Kind,
    val className: String? = null,
    /** The estimate it was made with, before calibration. */
    val estimateMin: Int,
    /** Minutes worked on it, as the timer counted them on weekly work. */
    val workedMin: Int,
    val dueAt: Long? = null,
    val firstSeenAt: Long,
    val doneAt: Long,
    /** Your answer to "how was it?": harder, as expected, easier. */
    val assessment: String? = null,
    /** And the line you added, if any. */
    val note: String? = null,
    /** Some of it ticked off by hand: its minutes aren't a measure of how long it took. */
    val byHand: Boolean = false,
    /**
     * Made with your own minutes (an instruction's, or a task of your own): not the app's
     * estimate, so it teaches nothing about how far off the app's estimates are.
     */
    val yourEstimate: Boolean = false,
    /** [dueAt] was a real deadline, not a date the app or Claude set (PL-14): only these count as on time or late. Records from before were. */
    val hardDeadline: Boolean = true,
)

@Serializable
data class RecordedTidy(val at: Long, val tidy: MemoryTidyRecord)

/** A historical review from before D-203. */
@Serializable
data class WeeklyReview(
    val at: Long,
    val lines: List<String>,
    /** The Monday of the recorded week. */
    val week: String? = null,
    /** What's remembered before and after the week's tidy, when there was one (AI-21): for Undo in Settings. */
    val memoryTidy: MemoryTidyRecord? = null,
)

/**
 * A week's totals (PL-10), written on its Sunday: what was finished, and of that with a real deadline,
 * how much by it. [week] is its Monday.
 */
@Serializable
data class WeekRollup(
    val week: String,
    val finished: Int,
    val onTime: Int,
    val dated: Int = 0,
)

/** The facts remembered before a weekly tidy, and after it (AI-21). */
@Serializable
data class MemoryTidyRecord(val before: List<Fact>, val after: List<Fact>)

/** A notification held back (LR-07): where it was to go, what it said, and its tap and buttons ([taps]), to be made again with. */
@Serializable
data class HeldNotification(val channel: String, val id: Int, val tag: String? = null, val at: Long, val title: String, val text: String, val taps: List<HeldTap> = emptyList())

/**
 * A held notification's tap (no [label]) or a button of it: an activity of the app's to open, or
 * ([broadcast]) a receiver of its to send to, as [intent] (`Intent.toUri`) with [requestCode].
 */
@Serializable
data class HeldTap(val label: String? = null, val broadcast: Boolean = false, val requestCode: Int = 0, val intent: String, val reply: HeldReply? = null)

/** A button's reply box (Felix's, AI-24): its key, what it says, and the replies it offers; its intent mutable, to take the words. */
@Serializable
data class HeldReply(val key: String, val label: String, val choices: List<String> = emptyList())

/** A daily alarm's run that failed: tried again [at], this being try [tries] (`Daily.failed`). */
@Serializable
data class DailyRetry(val at: Long, val tries: Int)
