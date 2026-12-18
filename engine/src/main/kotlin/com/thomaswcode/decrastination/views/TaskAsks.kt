package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.sync.protocol.AddOwnChange
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.sync.protocol.NoteActivity
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.tasks.TaskEdit
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.ui.OwnChange
import com.thomaswcode.decrastination.ui.dueChange
import com.thomaswcode.decrastination.ui.minutesChange
import com.thomaswcode.decrastination.ui.ownChange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable

/**
 * What a page asks of a task that takes the phone's rules to turn into commands: a value for one of its fields ([at] a moment,
 * [minutes], [date] a day), one taken off it, where it's done, or a timer on it or its [step]. The page says what you gave, and
 * what's made of it, in what words, is made once, here (D-137), of the task as it is then: a copy of it sent from a page drawn
 * before would put back what's changed since (D-4).
 */
@Serializable
data class TaskAsk(
    val kind: String,
    val at: Long? = null,
    val minutes: Int? = null,
    val date: String? = null,
    val step: Int? = null,
    val expected: String? = null,
    val stepKey: String? = null,
) {
    companion object {
        const val DUE = "due"
        const val MINUTES = "minutes"
        const val START = "start"
        const val CLEAR_DUE = "clearDue"
        const val CLEAR_START = "clearStart"
        const val HOME = "home"
        const val ANYWHERE = "anywhere"
        const val TIMER = "timer"
        const val SESSION = "session"

        /** A task's start-by day (D-173): shown, never given. */
        const val START_BY = "startBy"

        /** Whether it's done in its lesson (D-196): shown, with your word against it or that word's Undo. */
        const val LESSON = "lesson"
    }
}

/** What came of a [TaskAsk]: whether it went through, and what's said of it, why not if it didn't. */
@Serializable
data class Asked(val done: Boolean, val said: String? = null)

object TaskAsks {
    /** What's to be sent for an ask, or why it can't be. */
    data class Decided(val actions: List<Action> = emptyList(), val why: String? = null)

    /** [ask] of [task], as what's to be sent, or why it can't be. */
    fun decide(task: TaskItem, ask: TaskAsk, zone: ZoneId): Decided {
        val day = ask.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return when (ask.kind) {
            TaskAsk.DUE -> ask.at?.takeIf(InstructionRules::quickDate)?.let { at ->
                val (change, text) = dueChange(task, Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime(), zone)
                made(task, change, text)
            } ?: Decided(why = "That needs a date and a time")
            TaskAsk.MINUTES -> ask.minutes?.takeIf { it in OwnTaskRules.minutesFor(task) }?.let { minutes ->
                val (change, text) = minutesChange(task, minutes)
                made(task, change, text)
            } ?: OwnTaskRules.minutesFor(task).let { Decided(why = "Its minutes must be from ${it.first} to ${it.last}") }
            TaskAsk.START -> day?.takeIf { date ->
                InstructionRules.quickDate(runCatching { date.atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull())
            }?.let {
                val (change, text) = ownChange(task, OwnChange.StartFrom, it, zone)
                made(task, change, text)
            } ?: Decided(why = "That needs a date")
            TaskAsk.CLEAR_DUE -> cleared(task, ChangeType.DueBy)
            TaskAsk.CLEAR_START -> cleared(task, ChangeType.StartFrom)
            TaskAsk.HOME, TaskAsk.ANYWHERE -> if (task.source != Source.Own) NOT_ON_IT else Decided(
                actions = listOf(SaveOwnTask.of(task.sourceId, OwnTaskRules.draftOf(task).copy(where = if (ask.kind == TaskAsk.HOME) "home" else "anywhere"), TaskEdit.fingerprint(task))),
            )
            TaskAsk.TIMER -> Decided(why = "Refresh the task before starting a timer.")
            TaskAsk.SESSION -> Decided(actions = listOf(StartSession(task.id, ask.step, ask.expected, ask.stepKey), NoteActivity(listOf(task.id))))
            else -> Decided(why = "That can't be asked")
        }
    }

    /** [type]'s value taken off [task], yours. */
    private fun cleared(task: TaskItem, type: ChangeType): Decided =
        if (task.source != Source.Own) NOT_ON_IT else made(task, Change(type, taskId = task.id, time = null), "")

    /** [change] to [task], as its sheet makes one: yours changed itself, where the form would take the result; a source's given it as a quick change of yours, in [text]. */
    fun made(task: TaskItem, change: Change, text: String): Decided {
        if (task.source != Source.Own) return Decided(actions = listOf(AddOwnChange(Ids.next(), text, About(taskId = task.id, taskTitle = task.title), change)))
        val draft = OwnTaskRules.draftWith(task, change) ?: return NOT_ON_IT
        return OwnTaskRules.problem(draft)?.let { Decided(why = it) } ?: Decided(actions = listOf(SaveOwnTask.of(task.sourceId, draft, TaskEdit.fingerprint(task))))
    }

    private val NOT_ON_IT = Decided(why = "That can't be changed on it")
}
