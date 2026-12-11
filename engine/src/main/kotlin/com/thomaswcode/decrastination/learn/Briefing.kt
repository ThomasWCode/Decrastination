package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.RuntimeState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.felix.Conversation
import com.thomaswcode.decrastination.felix.FelixPrompts
import com.thomaswcode.decrastination.felix.Looks
import com.thomaswcode.decrastination.felix.WeekNote
import com.thomaswcode.decrastination.notify.Notices
import com.thomaswcode.decrastination.ports.Log
import java.time.ZoneId

/**
 * The morning briefing, at 07:00 on a school day by the school calendar and 08:30 on any other (D-74): Felix's message on
 * what's due (LR-04), or what's due in his name in the app's words, in the chat and his notification, made again with what
 * waited overnight; and a Teams sync offered at the next unlock.
 */
class Briefing(
    private val tasks: JsonStore<TaskState>,
    private val runtime: JsonStore<RuntimeState>,
    private val clock: WallClock,
    private val notices: Notices,
    /** The calendar read first, where it can be: the phone's. */
    private val readCalendar: suspend () -> Unit,
    private val looks: Looks,
    private val conversation: Conversation,
    /** Whether the server says the morning in Felix's name, the phone keeping in step by commands (D-142): the rest is the phone's still. */
    private val byServer: () -> Boolean = { false },
    /** What's learned of your pace: the start-by days the list names go by it (D-173). */
    private val calibration: () -> Calibration = { Calibration() },
) {
    suspend fun run() {
        // What the night held back (LR-07), first thing.
        runCatching { notices.postHeld() }.onFailure { Log.w(Log.TAG, "Posting what was held back failed", it) }
        // The calendar read first: woken by its alarm, the app has had no time to read it yet.
        readCalendar()
        val now = clock.now()
        runtime.update { it.copy(teamsAuto = it.teamsAuto.copy(morningUntil = now + MORNING_OFFER_MS)) }
        // His morning, the server's to say: it reaches the chat here as it's pulled, and his notification with it.
        if (byServer()) return
        val (title, lines) = summary(tasks.value.tasks, now, clock.zone(), calibration())
        // Felix's sentence or two on what's due in place of the list (LR-04); without it, the list
        // in his name, in the app's words: every morning is in the chat.
        val his = runCatching { looks.morning(now) }.onFailure { Log.w(Log.TAG, "Felix's morning message failed", it) }.getOrDefault(false)
        // Either way his notification's made again with it, and with what waited overnight for the
        // morning (LR-07), quiet hours that outlast the briefing or not ([Outbox.notice]).
        if (!his) conversation.morningList(title, lines)
    }

    companion object {
        /** How long after the briefing an unlock still brings the morning's Teams sync. */
        private const val MORNING_OFFER_MS = 90 * 60_000L

        /** The most tasks the morning's list names. */
        private const val LIST = 6

        /**
         * The morning's list from [tasks] at [now], its title and lines, where he has no words for it: what's due today and
         * tomorrow, and what's overdue ([FelixPrompts.dueSoon]); then what's past its start-by day with nothing of it done
         * ([WeekNote.lateStarts], D-173), but what's named as due soon already. Pure, for the tests.
         */
        fun summary(tasks: List<TaskItem>, now: Long, zone: ZoneId, calibration: Calibration = Calibration()): Pair<String, List<String>> {
            val soon = FelixPrompts.dueSoon(tasks, now, zone)
            val late = WeekNote.lateStarts(tasks.filter { FelixPrompts.dueSoon(listOf(it), now, zone).isEmpty() }, calibration, now, zone)
            if (soon.isEmpty() && late.isEmpty()) return "nothing due today or tomorrow" to emptyList()
            val title = listOfNotNull(
                if (soon.isEmpty()) "nothing due today or tomorrow" else "due soon: ${soon.size} thing${if (soon.size == 1) "" else "s"}",
                late.takeIf { it.isNotEmpty() }?.let { "${it.size} to start" },
            ).joinToString("; ")
            return title to soon.take(LIST) + listOfNotNull((soon.size - LIST).takeIf { it > 0 }?.let { "and $it more" }) + late.take(LIST).map { "not started: $it" }
        }
    }
}
