package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Note
import com.thomaswcode.decrastination.core.Notes
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.StartBy
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.left
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.felix.FelixWords
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.AddOwnChange
import com.thomaswcode.decrastination.sync.protocol.DeleteNote
import com.thomaswcode.decrastination.sync.protocol.DeleteOwnTask
import com.thomaswcode.decrastination.sync.protocol.FinishOwnTask
import com.thomaswcode.decrastination.sync.protocol.ReopenOwnTask
import com.thomaswcode.decrastination.sync.protocol.SendMessage
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.sync.protocol.TakeBackQuick
import com.thomaswcode.decrastination.sync.protocol.TickBlock
import com.thomaswcode.decrastination.ui.Format
import com.thomaswcode.decrastination.ui.OwnChange
import com.thomaswcode.decrastination.ui.TaskSheetModel
import com.thomaswcode.decrastination.ui.homeworkChange
import com.thomaswcode.decrastination.ui.ownChange
import com.thomaswcode.decrastination.ui.stepLine
import com.thomaswcode.decrastination.ui.timerText
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import com.thomaswcode.decrastination.tasks.TaskEdit
import kotlinx.serialization.Serializable

/**
 * A task's sheet as the website draws it (W-14). What can be done with it comes ready made: each a label, what it sends, and
 * the question to ask first if there's one, so the page draws buttons and sends what they carry, and no rule about what a
 * task allows is written twice. In mirror mode nothing can be: the phone's seeds are what change the state.
 */
@Serializable
data class TaskView(
    val id: String,
    val title: String,
    val detail: String,
    val line: String,
    val minutes: String,
    val due: String,
    val overdue: Boolean,
    val own: Boolean,
    val tags: List<String>,
    val fields: List<TaskField>,
    val steps: List<StepLine>,
    /** The changes in use on it, as you made them. */
    val instructions: List<String>,
    val notes: List<NoteLine>,
    val actions: List<TaskAction>,
    /** Whether a note can be added: an open task's. */
    val notable: Boolean,
    val maxNote: Int = Notes.MAX_TEXT,
    /** One of your own, to the form. */
    val edit: OwnTaskEdit? = null,
    /** Where yours can be done (PL-15), as it's said beside its switch. */
    val where: String? = null,
)

/** A value of a task's, as its sheet shows it: what it says now, whether it can be given here ([TaskAsk]), and the Clear or Undo that takes it back. */
@Serializable
data class TaskField(
    /** A [TaskAsk] kind: which value it is. */
    val kind: String,
    val label: String,
    val says: String,
    val note: String? = null,
    val changes: Boolean = false,
    val undo: TaskAction? = null,
)

@Serializable
data class StepLine(val line: String, val done: Boolean, val tick: Action? = null, val timer: TaskAction? = null)

@Serializable
data class NoteLine(val line: String, val delete: TaskAction? = null)

/**
 * A button: its words, what it does, and, where it can't be undone at a tap, the question first. It sends [action], or asks
 * [ask] of the server where that takes the server's rules; [undo] is what takes it back once it's gone through.
 */
@Serializable
data class TaskAction(
    val label: String,
    val action: Action? = null,
    val ask: TaskAsk? = null,
    val confirm: String? = null,
    val detail: String? = null,
    val undo: Action? = null,
    /** The page it goes to once it's gone through: the chat, for what's asked of him there. */
    val then: String? = null,
)

/** One of your own as the form opens it: saved under the same id, so it stays the one task. */
@Serializable
data class OwnTaskEdit(val sourceId: String, val task: OwnTask, val base: String? = null)

object TaskViews {
    /** [task]'s sheet at [now], with what's in use on it. [writable]: the server applies commands, so it can be changed here. */
    fun of(task: TaskItem, byId: Map<String, TaskItem>, settings: Settings, applied: List<Instruction>, notes: List<Note>, now: Long, zone: ZoneId, writable: Boolean, timer: TaskTimer? = null, calibration: Calibration = Calibration()): TaskView {
        val own = task.source == Source.Own
        val changeable = writable && task.isOpen && !task.derived
        val about = About(taskId = task.id, taskTitle = task.title)
        val tile = WorkViews.tile(task, now, zone, byId, null)
        val estimates = Focus.stepEstimates(task)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val actions = buildList {
            if (!writable) return@buildList
            // A task with no steps: a timer on the task (D-112); with steps, each has its own.
            timerAction(task, timer, null, now)?.let { add(it) }
            // Help starting it (D-185): asked of him in the chat, about it.
            if (writable && task.isOpen && !task.hidden && task.kind != Kind.Event) add(TaskAction(FelixWords.HELP, SendMessage(FelixWords.HELP_ASK, about, Ids.next()), then = "/"))
            if (own && task.isOpen) add(TaskAction("All of it done", FinishOwnTask(task.id)))
            if (own && task.status == Status.Done) add(TaskAction("Not done", ReopenOwnTask(task.id)))
            if (changeable && task.mine.notATask == null) {
                val (change, text) = ownChange(task, OwnChange.NotATask, today, zone)
                add(TaskAction("Not a task", AddOwnChange(Ids.next(), text, about, change), confirm = "Not a task?", detail = "“${task.title}” comes off the list, as an email that's only to read does. Find it under “Hidden, as you said”. To undo this, open Your changes in the chat."))
            }
            if (own && changeable) add(if (home(task)) TaskAction("Anywhere", ask = TaskAsk(TaskAsk.ANYWHERE)) else TaskAction("Home only", ask = TaskAsk(TaskAsk.HOME)))
            if (own) add(TaskAction("Delete", DeleteOwnTask(task.id), confirm = "Delete “${task.title}”?", detail = "It goes from the list."))
        }
        return TaskView(
            id = task.id,
            title = task.title,
            detail = task.detail,
            line = tile.line,
            minutes = tile.minutes,
            due = tile.due,
            overdue = tile.overdue,
            own = own,
            tags = tile.tags,
            fields = fields(task, applied, changeable, now, zone, calibration),
            steps = task.subSteps.mapIndexed { index, step ->
                StepLine(
                    stepLine(step.title, estimates[index], step.from, step.dueAt, step.anyOrder, now, zone),
                    step.done,
                    if (writable && Focus.tickable(task) && task.isOpen && !step.done) TickBlock(task.id, index, step.title) else null,
                    if (writable) timerAction(task, timer, index, now) else null,
                )
            },
            instructions = TaskSheetModel.instructions(applied, task.id),
            notes = TaskSheetModel.notes(task, notes, settings.classMap, settings.felixName, now, zone).map { note ->
                val delete = TaskAction("Delete", DeleteNote(note.id), confirm = note.every?.let { "Delete the note for $it?" }, detail = note.every?.let { "It goes from every task it's for, not only this one." })
                NoteLine(note.line, delete.takeIf { writable })
            },
            actions = actions,
            notable = writable && task.isOpen,
            edit = if (writable && own && task.isOpen) OwnTaskEdit(task.sourceId, OwnTaskRules.draftOf(task), TaskEdit.fingerprint(task)) else null,
            where = if (own && changeable) (if (home(task)) "You need to be at home for this task." else "You can do this task anywhere.") else null,
        )
    }

    private fun home(task: TaskItem) = OwnTaskRules.draftOf(task).where == "home"

    /**
     * Whether [task] is done in its lesson (D-196), as its sheet shows it: read so or said so, with *It's homework* where it can
     * be changed here; homework with steps of a lesson's among it, which are named, as their minutes aren't in its day to start
     * by; or homework by a quick change of yours, with its Undo. None for any other task.
     */
    fun lesson(task: TaskItem, applied: List<Instruction>, changeable: Boolean): TaskField? {
        if (!task.isOpen || task.kind == Kind.Event) return null
        val quick = task.source != Source.Own && changeable
        if (task.mine.inLesson?.value == false) {
            if (!quick || !InstructionRules.quickInForce(applied, task.id, ChangeType.Homework)) return null
            return TaskField(TaskAsk.LESSON, LESSON, "Homework, as you said", undo = TaskAction("Undo", TakeBackQuick(task.id, ChangeType.Homework)))
        }
        val (change, text) = homeworkChange(task)
        val homework = TaskAction(HOMEWORK, AddOwnChange(Ids.next(), text, About(taskId = task.id, taskTitle = task.title), change)).takeIf { quick }
        if (!task.inLesson) {
            val steps = task.subSteps.filter { it.inLesson && !it.done }
            if (steps.isEmpty()) return null
            val says = if (steps.size == 1) "“${steps.single().title}” is done in its lesson, as its text says" else "${steps.size} steps are done in a lesson, as its text says"
            return TaskField(TaskAsk.LESSON, LESSON, says, note = "Not counted in the day to start by.", undo = homework)
        }
        return TaskField(
            TaskAsk.LESSON, LESSON, if (task.mine.inLesson != null) "Done in its lesson, as you said" else "Done in its lesson, as its text says",
            note = "Not homework: nothing to start, and not listed as due before its day.",
            undo = homework,
        )
    }

    /** The lesson field's label, and its button's (D-196). */
    const val LESSON = "Lesson work"
    const val HOMEWORK = "It's homework"

    /** [task]'s start-by day (D-173) as its sheet shows it, with what it comes from; none where it has none, or it's overdue. */
    fun startBy(task: TaskItem, calibration: Calibration, now: Long, zone: ZoneId): TaskField? {
        val day = StartBy.day(task, calibration, now, zone) ?: return null
        if (task.hardAt(now) && (task.deadlineAt(now) ?: return null) < now) return null
        val left = task.left(calibration.multiplierFor(task), calibration.stepMultiplierFor(task)).roundToInt()
        val gone = day < Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return TaskField(
            TaskAsk.START_BY,
            "Start by",
            Format.day(day, now, zone).replaceFirstChar(Char::uppercase) + if (gone) ", gone by" else "",
            note = "${Format.minutes(left)} left at your pace, at an hour a day",
        )
    }

    /** Stop is available until the running session ends, even if its task has become hidden. */
    private fun timerAction(task: TaskItem, timer: TaskTimer?, step: Int?, now: Long): TaskAction? {
        val running = timer?.takeIf { it.running }
        if (running?.taskId == task.id && running.stepIndex?.takeIf { it in task.subSteps.indices } == step) {
            return TaskAction("Stop (${timerText(running, now).removePrefix("Timer: ")})", StopSession(running.sessionId))
        }
        if (step == null && task.subSteps.isNotEmpty() || !Focus.canTime(task, step)) return null
        return TaskAction("Start", ask = TaskAsk(TaskAsk.SESSION, step = step, expected = running?.sessionId, stepKey = Focus.timerStepKey(task, step)))
    }

    /** Its values as the sheet has them: an event by its time; the rest by when it's due, how long it takes and when it can start. */
    private fun fields(task: TaskItem, applied: List<Instruction>, changeable: Boolean, now: Long, zone: ZoneId, calibration: Calibration): List<TaskField> {
        val own = task.source == Source.Own
        if (task.kind == Kind.Event) return listOf(TaskField(TaskAsk.DUE, "When", task.dueAt?.let { Format.at(it, now, zone) } ?: "No time", changes = own && changeable))
        fun quick(type: ChangeType) = !own && changeable && InstructionRules.quickInForce(applied, task.id, type)
        fun undo(type: ChangeType) = TaskAction("Undo", TakeBackQuick(task.id, type))
        fun clear(kind: String) = TaskAction("Clear", ask = TaskAsk(kind))
        val due = task.deadlineAt(now) ?: task.dueAt
        val start = if (own) task.notBefore else task.mine.from?.value
        val hiddenUntil = task.availableFrom?.takeIf { it > now && !own }
        return listOf(
            TaskField(
                TaskAsk.DUE,
                "Due",
                when {
                    due == null -> "No due date"
                    // Done in its lesson (D-196): a day, not a deadline to work towards.
                    task.lessonAhead(now) -> Format.inClass(due, now, zone)
                    // A date the app or Claude set moves on; only a real deadline is overdue (PL-14).
                    due >= now || task.hardAt(now) -> (if (due < now) "Overdue: " else "") + Format.at(due, now, zone).replaceFirstChar(Char::uppercase)
                    else -> "Its date, a plan, has gone by: it was " + Format.at(due, now, zone)
                },
                note = listOfNotNull(
                    if (!own && task.mine.dueAt?.value != null) "Yours: ${task.source.label} says ${task.sourceValues?.dueAt?.let { Format.at(it, now, zone) } ?: "no date"}" else null,
                    Enrichments.current(task)?.reason?.let { "Claude: “$it” in ${if (task.source == Source.Gmail) "the email" else "the instructions"}" },
                ).joinToString(". ").takeIf { it.isNotEmpty() },
                changes = changeable,
                undo = when {
                    own && changeable && task.dueAt != null -> clear(TaskAsk.CLEAR_DUE)
                    quick(ChangeType.DueBy) -> undo(ChangeType.DueBy)
                    else -> null
                },
            ),
        ) + listOfNotNull(lesson(task, applied, changeable), startBy(task, calibration, now, zone)) + listOf(
            TaskField(
                TaskAsk.MINUTES,
                "Takes",
                "${Format.minutes(task.effortMin)} in all" + if (task.workedMin > 0) ", ${Format.minutes(task.workedMin)} worked" else "",
                changes = changeable,
                undo = if (quick(ChangeType.Minutes)) undo(ChangeType.Minutes) else null,
            ),
            TaskField(
                TaskAsk.START,
                "Can't start before",
                start?.takeIf { it > now }?.let { Format.at(it, now, zone) } ?: "Any time",
                note = hiddenUntil?.let { "Hidden from the list until ${Format.at(it, now, zone)}, ${task.source.label} says" },
                changes = changeable,
                undo = when {
                    own && changeable && task.notBefore != null -> clear(TaskAsk.CLEAR_START)
                    quick(ChangeType.StartFrom) -> undo(ChangeType.StartFrom)
                    else -> null
                },
            ),
        )
    }
}
