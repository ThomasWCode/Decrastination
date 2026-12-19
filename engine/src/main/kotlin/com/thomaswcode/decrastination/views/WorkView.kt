package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.calendar.DeadlineEvents
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Duplicates
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.StartBy
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.longFinished
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.sources.gmail.GmailThreads
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.AddOwnChange
import com.thomaswcode.decrastination.sync.protocol.NotSame
import com.thomaswcode.decrastination.ui.Format
import com.thomaswcode.decrastination.ui.Groups
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.Serializable

/** The Work page as the website draws it (W-14): every open task by when it's due and by subject, in the phone's words. */
@Serializable
data class WorkView(
    /** The sources' labels, for the filter, each a task's [TaskTile.source]. */
    val sources: List<String>,
    val byDue: List<TaskGroup>,
    val bySubject: List<TaskGroup>,
    val hidden: List<TaskTile>,
    val finished: List<TaskTile>,
    val read: List<SourceLine>,
    /** When the phone last told the server anything. */
    val asOf: Long? = null,
    /** Whether anything can be changed here: the server applies commands. */
    val canChange: Boolean = false,
    /** What the form for a task of your own takes, while one can be made here. */
    val form: OwnTaskFormView? = null,
    /** The longest side a photo of homework is sent at, while one can be read here. */
    val photoSide: Int? = null,
    /** What's waiting on you in your mail, over the tasks (D-178). */
    val needs: NeedsView? = null,
)

/** A photo read into tasks to check, each as the form opens it; what couldn't be kept; Claude's question; or why there's nothing. */
@Serializable
data class PhotoRead(val tasks: List<OwnTaskEdit>, val leftOut: List<String> = emptyList(), val question: String? = null, val why: String? = null)

/** The form for a task of your own: its kinds and limits, so the page holds none of them (D-137). */
@Serializable
data class OwnTaskFormView(
    val kinds: List<KindChoice>,
    val maxTitle: Int,
    val maxClass: Int,
    val maxNotes: Int,
    val maxSteps: Int,
    val defaultMinutes: Int,
    val eventMinutes: Int,
    val minMinutes: Int,
    val maxMinutes: Int,
)

@Serializable
data class KindChoice(val name: String, val label: String, val event: Boolean)

@Serializable
data class TaskGroup(val title: String, val tasks: List<TaskTile>)

/** A task as a tile: its name, minutes and when it's due, where it's from, and what's out of the ordinary as tags. */
@Serializable
data class TaskTile(
    val id: String,
    val title: String,
    val minutes: String,
    val due: String,
    val overdue: Boolean,
    val source: String,
    val line: String,
    val tags: List<String> = emptyList(),
    /** Its start-by day (D-173): "Start by Thu", or "Start-by day was Tue"; null where it has none, or it's overdue. */
    val startBy: String? = null,
    /** Another task it looks like the same work as, "“x” from Teams". */
    val sameAs: String? = null,
    /** What saying it's the same, and that it isn't, send. */
    val same: Action? = null,
    val different: Action? = null,
)

/** How a source was last read. */
@Serializable
data class SourceLine(val source: String, val read: String, val open: Int, val error: String? = null, val note: String? = null)

object WorkViews {
    internal val FORM = OwnTaskFormView(
        OwnTaskRules.KINDS.map { KindChoice(it.name, it.label, it == Kind.Event) },
        OwnTaskRules.MAX_TITLE, OwnTaskRules.MAX_CLASS, OwnTaskRules.MAX_NOTES, OwnTaskRules.MAX_STEPS, Kind.Homework.defaultEffortMin,
        DeadlineEvents.EVENT_MIN, OwnTaskRules.MINUTES.first, OwnTaskRules.MINUTES.last,
    )

    /** The page at [now], of [state], your classes in [settings], your pace in [calibration]. [writable]: the server applies commands, so it can be changed here. */
    fun of(state: TaskState, settings: Settings, now: Long, zone: ZoneId, asOf: Long?, writable: Boolean = false, readsPhotos: Boolean = false, calibration: Calibration = Calibration(), needs: NeedsState? = null): WorkView {
        val byId = state.tasks.associateBy { it.id }
        val pairs = Duplicates.candidates(state.tasks, settings.classMap, state.notSame)
        val alike = pairs.flatMap { (a, b) -> listOf(a.id to b, b.id to a) }.groupBy({ it.first }, { it.second })
        fun tile(task: TaskItem) = tile(task, now, zone, byId, alike[task.id]?.firstOrNull(), writable, calibration)
        val open = state.tasks.filter { it.isOpen && !it.hidden }
        val hidden = state.tasks.filter { it.isOpen && (it.mine.notATask != null || it.mine.sameAs?.value != null) }.sortedBy { it.title.lowercase(Locale.UK) }
        val finished = state.tasks.filter { !it.isOpen && !it.hidden && !it.longFinished(now) }.sortedByDescending { it.doneAt ?: it.lastSeenAt }
        return WorkView(
            sources = (Source.SYNCED + Source.Own).map { it.label },
            byDue = Groups.byDue(open, now, zone).map { (group, tasks) -> TaskGroup(group.title, tasks.map(::tile)) },
            bySubject = Groups.bySubject(open, settings.classMap, now).map { (title, tasks) -> TaskGroup(title, tasks.map(::tile)) },
            hidden = hidden.map(::tile),
            finished = finished.map(::tile),
            read = Source.SYNCED.map { source ->
                val status = state.status(source)
                val read = status.lastSuccessAt?.let { "Read ${Format.ago(it, now)}" } ?: "Not read yet"
                SourceLine(source.label, read + status.dataAsOf?.let { " · its data from ${Format.ago(it, now)}" }.orEmpty(), state.tasks.count { it.source == source && it.isOpen && !it.hidden }, status.error, status.note)
            },
            asOf = asOf,
            canChange = writable,
            form = if (writable) FORM else null,
            photoSide = Photos.MAX_SIDE.takeIf { readsPhotos },
            needs = needs?.let { NeedsViews.of(it, now, zone, writable) },
        )
    }

    internal fun tile(task: TaskItem, now: Long, zone: ZoneId, byId: Map<String, TaskItem>, alike: TaskItem?, writable: Boolean = false, calibration: Calibration = Calibration()): TaskTile {
        val due = task.deadlineAt(now) ?: task.dueAt
        val hard = task.hardAt(now)
        val overdue = task.isOpen && hard && due?.let { it < now } == true
        val hiddenUntil = task.availableFrom?.takeIf { it > now }
        val startsAt = (if (task.source == Source.Own) task.notBefore else task.mine.from?.value)?.takeIf { task.isOpen && it > now }
        val steps = task.subSteps.takeIf { it.isNotEmpty() && task.isOpen }
        val tags = buildList {
            if (!task.isOpen) return@buildList
            if (task.mine.notATask != null) add("Not a task")
            task.mine.sameAs?.value?.let { byId[it] }?.let { add("Same as “${it.title}”") }
            if (Enrichments.current(task)?.dropped != null) add("Claude's plan dropped")
            hiddenUntil?.let { add("Hidden till ${Format.at(it, now, zone)}") }
            if (task.mine.after?.value != null && InstructionRules.waiting(task, byId)) add("Waits for another task")
            if (task.mine.dueAt?.value != null) add("Due date yours")
            if (task.mine.minutes?.minutes != null) add(if (task.pacedMinutes) "Minutes at your pace" else "Minutes yours")
            startsAt?.let { add("Starts ${Format.at(it, now, zone)}") }
            steps?.let { s -> add("${s.count { it.done }}/${s.size} steps") }
        }
        return TaskTile(
            id = task.id,
            title = task.title,
            minutes = Format.minutes(task.effortMin),
            due = if (!task.isOpen) task.status.name else if (due != null && task.lessonAhead(now)) Format.inClass(due, now, zone) else Format.due(due, hard, now, zone),
            overdue = overdue,
            source = task.source.label,
            line = listOfNotNull(task.source.label, task.kind.label, task.className, task.extra[GmailThreads.EXTRA_FROM]).joinToString(" · "),
            tags = tags,
            startBy = StartBy.day(task, calibration, now, zone)?.takeIf { !overdue && !task.hidden }?.let { Format.startBy(it, now, zone) },
            sameAs = alike?.let { "“${it.title}” from ${it.source.label}" },
            same = alike?.takeIf { writable }?.let { AddOwnChange(Ids.next(), "Same as “${it.title}”", About(taskId = task.id, taskTitle = task.title), Change(ChangeType.SameAs, taskId = task.id, afterTaskId = it.id)) },
            different = alike?.takeIf { writable }?.let { NotSame(task.id, it.id) },
        )
    }
}
