package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.EmptyTimetable
import com.thomaswcode.decrastination.core.GmailWrite
import com.thomaswcode.decrastination.core.GmailWrites
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.SourceStatus
import com.thomaswcode.decrastination.data.SyncState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.enrich.AiUsage
import com.thomaswcode.decrastination.enrich.KeyProblem
import com.thomaswcode.decrastination.sync.ServiceKeys
import com.thomaswcode.decrastination.sync.protocol.AnswerTimetable
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** What Setup says of each part (UI-18), and when it needs you: the website's as well as the phone's. */
object SetupPage {
    /** A row: what it's of, whether it's done (null: not a thing to tick), what's said of it, and what can be answered there. */
    data class Line(val title: String, val done: Boolean?, val detail: String, val answers: List<Answer> = emptyList())

    /** An answer a row offers: its button's words, and what it sends. */
    data class Answer(val label: String, val action: AnswerTimetable)

    /** How hard Claude thinks, as Settings says it. */
    const val EFFORT_NOTE = "API jobs default to high effort. The PC worker runs Claude Code without an effort override."
    const val PROFILE_NOTE = "Most calls include your profile, school days and what Felix remembers. Web research omits the profile. " +
        "Felix's messages and chat omit your year group."
    const val CAP_NOTE = "The optional cap uses estimated costs. Actual charges can be higher. A spending alert alone never blocks a call."

    private val SourceStatus.works: Boolean get() = lastSuccessAt != null && error == null

    private fun sourceDetail(status: SourceStatus, otherwise: String): String =
        status.error?.let { "Last read failed: $it" } ?: if (status.lastSuccessAt != null) "Reading it works." else otherwise

    fun teams(status: SourceStatus) = Line(
        "Teams Assignments widget",
        status.works,
        sourceDetail(status, "Needs the widget, 0.3.1 or later, signed with the same key."),
    )

    fun powerPlanner(status: SourceStatus, saved: Boolean) = Line(
        "Power Planner login",
        saved && status.works,
        sourceDetail(status, if (saved) "Saved." else "Not saved."),
    )

    const val KEEP_TIMETABLE = "Keep the last one"
    const val TAKE_EMPTY_TIMETABLE = "Use the empty one"

    /**
     * The timetable's row while a read's one with no lessons is held back and the last is kept (D-165): asked, as it may be a
     * read gone wrong, till you say; once you've kept it, said plainly, with the way to take the empty one after all. Null with
     * none held back.
     */
    fun timetable(empty: EmptyTimetable?, now: Long, zone: ZoneId): Line? {
        empty ?: return null
        val since = Format.at(empty.since, now, zone)
        val take = Answer(TAKE_EMPTY_TIMETABLE, AnswerTimetable(keep = false))
        return if (empty.kept) {
            Line("Power Planner's timetable", null, "Kept as it was before $since, as you said: Power Planner's has no lessons.", listOf(take))
        } else {
            Line(
                "Power Planner's timetable",
                false,
                "Power Planner's has had no lessons since $since, which may be a read gone wrong, so the last one is kept. Keep it, or use the empty one?",
                listOf(Answer(KEEP_TIMETABLE, AnswerTimetable(keep = true)), take),
            )
        }
    }

    /** What the trouble card says while the empty timetable's still asked about, or null. */
    fun timetableTrouble(empty: EmptyTimetable?): String? =
        empty?.takeUnless { it.kept }?.let { "Power Planner's timetable came back with no lessons: the last one is kept till you say" }

    fun anki(status: SourceStatus, allowed: Boolean) = Line(
        "AnkiDroid access",
        allowed && status.works,
        if (allowed) sourceDetail(status, "Allowed.") else "AnkiDroid asks you to allow it once.",
    )

    fun gmail(status: SourceStatus, saved: Boolean, finishes: Boolean, givenUp: List<GmailWrite>) = Line(
        "Gmail app password",
        saved && status.works,
        // The star is the decision (DX-03): said where the account is set up.
        sourceDetail(status, if (saved) "Saved." else "Not saved. Nothing is ever sent, deleted or marked read.") +
            " Star an email to make its conversation a task. The server also checks recent inbox conversations for Needs you and can save a draft when you ask. It never sends mail." +
            " Unstar a finished task in Gmail or finish it here" +
            (if (finishes) ", which unstars and archives it in Gmail (Settings → Sources)." else ".") +
            givenUp.joinToString("") { " " + GmailWrites.failure(it) + " Its sheet's It's sorted clears this." },
    )

    /** A new key, for a server that asks Claude: it's the box's (W-12), and no page takes one. */
    const val BOX_KEY = "Set ANTHROPIC_API_KEY in the box's .env and recreate the server"

    /** In commands mode only the server knows whether it has the credentials. */
    data class Access(val onBox: Boolean, val keys: ServiceKeys?) {
        fun active(settings: Settings, problem: KeyProblem?): Boolean =
            settings.aiEnabled && (onBox || settings.aiKeyActive) && keys?.claude == true && problem == null

        fun problem(settings: Settings, problem: KeyProblem?): Boolean =
            settings.aiEnabled && (onBox || settings.aiKeyActive) && (problem != null || keys?.claude == false)

        fun source(line: Line, saved: Boolean?): Line {
            if (!onBox) return line
            val detail = when (saved) {
                true -> "Saved on the server. " + line.detail.removePrefix("Saved.").trimStart()
                false -> "The server needs this sign-in."
                null -> "The phone hasn't confirmed this sign-in on the server."
            }
            return line.copy(done = if (saved == true) line.done else saved, detail = "$detail Use Settings → Sources on the website.")
        }

        fun claudeLine(settings: Settings, usage: AiUsage): Line {
            if (onBox && keys == null) return Line("Claude", null, "The phone hasn't confirmed the server key. Check Setup on the website.")
            val line = claude(keys?.claude == true, settings, usage, onBox)
            return if (onBox) line.copy(detail = "Server key. " + line.detail) else line
        }
    }

    fun keyFix(problem: KeyProblem, onBox: Boolean): String = if (!onBox) problem.fix else when (problem) {
        KeyProblem.Rejected -> BOX_KEY
        KeyProblem.NotAllowed -> "Check the server key's workspace permissions"
        KeyProblem.NoCredit -> "Top up the server's account at console.anthropic.com"
    }

    fun chatGuide(onBox: Boolean): String = "Check Claude in Settings → Switches. " +
        (if (onBox) "The key belongs on the server. $BOX_KEY." else "Check the phone's key in Setup.") +
        " What you write here waits. New task in Work still works."

    /** Claude, from whether a key's held, as the month's [usage] stands. A key [onBox] is in use as it's there, whatever the phone's is. */
    fun claude(keyHeld: Boolean, settings: Settings, usage: AiUsage, onBox: Boolean = false): Line {
        val keyProblem = usage.keyProblem
        val lastError = usage.lastError
        return Line(
            "Claude",
            settings.aiEnabled && (onBox || settings.aiKeyActive) && keyHeld && usage.lastError == null && usage.keyProblem == null,
            when {
                !keyHeld && onBox -> "No API key. $BOX_KEY."
                !keyHeld -> "No API key: the rules do what they can, and nothing is sent to Claude."
                !onBox && !settings.aiKeyActive -> "Key saved, not in use yet: enter it again to use it."
                !settings.aiEnabled -> "Key saved; switched off in Settings, Switches, so nothing is sent."
                // The key or its account can't be used: said with what puts it right.
                keyProblem != null -> "${keyProblem.says}. ${keyFix(keyProblem, onBox)}. The rules stand in until the next try in an hour."
                // Its calls failing (a bad key, no connection): said, so it can be put right.
                lastError != null -> "On, but its last call failed (${lastError.take(80)}): the rules stand in, and it's tried again after an hour."
                else -> "On: $%.2f this month".format(Locale.UK, usage.spentUsd) + (settings.aiMonthlyCapUsd?.let { " of $$it" } ?: ", no cap: it stops when the account's credit runs out") + "."
            },
        )
    }

    /** What Setup would show in red, as a mark that opens it: a source failing, an empty timetable still asked about, what else is passed in; and, the first run, no source read yet. */
    fun attention(tasks: TaskState, gmailGivenUp: Boolean, keyProblem: Boolean, unreadable: Boolean, adrift: Boolean = false, drafts: Boolean = false): Boolean =
        Source.SYNCED.any { tasks.status(it).error != null } || tasks.emptyTimetable?.kept == false || gmailGivenUp || keyProblem || unreadable || adrift || drafts ||
            Source.SYNCED.all { tasks.status(it).lastSuccessAt == null && tasks.status(it).error == null }

    /** How long a change waits to reach the server before the Day says so: a fault, a release's bug, a command nothing can apply, the server gone. */
    const val HELD_MS = 3 * 60 * 60_000L

    /** How long with no exchange before the Day says so. */
    const val ADRIFT_MS = 7 * 24 * 60 * 60_000L

    /**
     * The Day's line on keeping in step, once the phone sends commands: the oldest change waiting, from [oldestWaiting], [HELD_MS]
     * or more, as it holds up what's after it and every pull (Setup lets it go); else a week with no exchange, what's changed on the
     * website not here. Null while mirroring, unpaired, or in step.
     */
    fun syncLine(sync: SyncState, oldestWaiting: Long?, paired: Boolean, now: Long, zone: ZoneId): String? {
        if (!paired || sync.mode != SyncState.COMMANDS) return null
        if (oldestWaiting != null && now - oldestWaiting >= HELD_MS) {
            return "A change made here ${Format.at(oldestWaiting, now, zone)} hasn't reached the server, and what's after it waits too: Setup says why."
        }
        val last = sync.lastSyncAt ?: return null
        return if (now - last >= ADRIFT_MS) "Not in step with the server for ${(now - last) / DAY_MS} days: what's changed on the website isn't here. Setup says why." else null
    }

    private const val DAY_MS = 24 * 60 * 60_000L

    /** A call to Claude on one line. */
    fun callLine(call: CallRecord, zone: ZoneId): String =
        listOfNotNull(Instant.ofEpochMilli(call.at).atZone(zone).toLocalTime().withSecond(0).withNano(0).toString(), call.job, call.title, call.outcome).joinToString(" · ") + " · $%.3f".format(Locale.UK, call.costUsd)
}
