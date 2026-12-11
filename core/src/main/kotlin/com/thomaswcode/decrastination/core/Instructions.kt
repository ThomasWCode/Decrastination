package com.thomaswcode.decrastination.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * One instruction you've written, in your words, about a task, a calendar event, a day, or
 * nothing in particular ("I can't do anything on Saturday", "this email is just an email"). Claude
 * reads it into [changes] (enrich/InstructionReader.kt), applied as soon as they're read (D-67) or
 * refused saying why, and laid over the tasks until you take it back.
 */
@Serializable
data class Instruction(
    val id: String,
    val text: String,
    val about: About = About(),
    val at: Long,
    val state: InstructionStatus = InstructionStatus.Reading,
    val changes: List<Change> = emptyList(),
    /** Why it's waiting to be read, why it couldn't be, or what Claude found unclear. */
    val note: String? = null,
    val appliedAt: Long? = null,
    /**
     * A quick change made on a task, with no Claude ([com.thomaswcode.decrastination.ui.OwnChange]):
     * a newer one of the same kind for the same task replaces it, so they don't pile up.
     */
    val quick: Boolean = false,
    /**
     * Your answer to Felix's question about its task (AI-10), kept with the task too, which is read
     * again with it: one Claude can't make a change of (it tells, rather than changes) is let go,
     * not left for you to check.
     */
    val answer: Boolean = false,
    /**
     * Who set what it changes: you (the instructions screen, a sheet's quick change, your answer to
     * Felix's question) or Felix (a card of his in the chat). It only labels (D-4).
     */
    val by: By = By.You,
)

@Serializable
enum class InstructionStatus {
    /** Waiting for Claude to read it (it may be off, resting, or capped: [Instruction.note] says). */
    Reading,

    /** Read: applied at once (D-67); one left here (a stop between, say) waits for Apply or Discard. */
    Understood,

    /** Claude couldn't turn it into changes: [Instruction.note] says why. */
    Unclear,

    /** In use. */
    Applied,
}

/** What an instruction was written about: a task, a calendar event (by name), a day, or none of them. */
@Serializable
data class About(
    val taskId: String? = null,
    val taskTitle: String? = null,
    /** The event's name as its answers are kept ([com.thomaswcode.decrastination.learn.EventJudge.key]). */
    val eventKey: String? = null,
    val eventTitle: String? = null,
    val eventStart: Long? = null,
    /** A day, as YYYY-MM-DD. */
    val day: String? = null,
)

@Serializable
enum class ChangeType {
    /** The task isn't work to do: off the list, like an email that's only to read. */
    NotATask,

    /** The task can't be started before [Change.time]. */
    StartFrom,

    /** The task can't be started until [Change.afterTaskId] is done. */
    After,

    /** The task is due by [Change.time] instead. */
    DueBy,

    /** The whole task takes [Change.minutes], as you reckon it. */
    Minutes,

    /** Every event named [Change.eventKey] takes [Change.eventAnswer] of your time ("free", "busy", "load:<minutes>"). */
    EventTime,

    /** No school from [Change.date] to [Change.endDate] (PL-16): kept in the school calendar, not the instruction. */
    NoSchool,

    /** School on [Change.date] ends at [Change.endMin] (PL-16): kept in the school calendar too. */
    HalfDay,

    /**
     * A task's steps replaced with [Change.steps] (AI-19; any task's, but Anki's, which
     * are its cards): made on one of your own, laid over another's; its ticks kept by name.
     */
    Steps,

    /** The task is the same work as another listed one ([Change.afterTaskId]), which is kept (DX-15): this one's hidden. */
    SameAs,

    /** The task's name in the app is [Change.title]: made on one of your own; over another's, its source keeping its own. */
    Rename,

    /** Work every week, as [Change.weekly] says (D-124): a rule of that id already there is replaced. */
    Weekly,

    /** [Change.weekly]'s rule ended (D-124). */
    WeeklyEnd,
}

/** One change an instruction makes. Which fields mean anything depends on [type]. */
@Serializable
data class Change(
    val type: ChangeType,
    val taskId: String? = null,
    /** [ChangeType.StartFrom]'s start, or [ChangeType.DueBy]'s deadline. */
    val time: Long? = null,
    val afterTaskId: String? = null,
    val eventKey: String? = null,
    val eventTitle: String? = null,
    /** As event answers are kept: "free", "busy" or "load:<minutes>". */
    val eventAnswer: String? = null,
    /** A day, as YYYY-MM-DD. */
    val date: String? = null,
    /** [ChangeType.NoSchool]'s last day, as YYYY-MM-DD. */
    val endDate: String? = null,
    /** [ChangeType.Minutes]'s estimate of the whole task. */
    val minutes: Int? = null,
    /** [ChangeType.HalfDay]'s end, in minutes after midnight. */
    val endMin: Int? = null,
    /** [ChangeType.Steps]'s steps, in order (AI-19). */
    val steps: List<OwnStep>? = null,
    /** [ChangeType.Rename]'s new name. */
    val title: String? = null,
    /**
     * [ChangeType.Minutes]'s total is the app's own estimate at your pace, as Felix worked it out,
     * not your own reckoning; this is that estimate of the app's, its minutes then. Planned as given,
     * but what's finished still teaches the pace, measured against this, while the task is as it was
     * then ([pacedHash], [TaskItem.pacedTeaches]).
     */
    val pacedFrom: Int? = null,
    /** The task's content when it was paced ([Enrichments.inputHash]): read again for newer prompts alone, it's the same. */
    val pacedHash: String? = null,
    /** [ChangeType.Weekly]'s rule, or the one [ChangeType.WeeklyEnd] ends, as it was (D-124). */
    val weekly: WeeklyRule? = null,
)

/** Your instructions. Kept in `instructions.json`. */
@Serializable
data class InstructionState(
    val instructions: List<Instruction> = emptyList(),
    /** The shape this is in ([com.thomaswcode.decrastination.data.Migration]): raised with each change of it. */
    val version: Int = 7,
) {
    /** Every step a change holds with an id ([withIds]): given as it's first stored, so the task steps it's laid as keep it. */
    fun withStepIds(): InstructionState {
        fun Change.ided(): Change = steps?.withIds()?.takeIf { it !== steps }?.let { copy(steps = it) } ?: this
        fun Instruction.ided(): Instruction = changes.map { it.ided() }.let { c -> if (c.indices.all { c[it] === changes[it] }) this else copy(changes = c) }
        val all = instructions.map { it.ided() }
        return if (all.indices.all { all[it] === instructions[it] }) this else copy(instructions = all)
    }

    /** Those in use, in the order they were applied: a later one's change wins over an earlier's. */
    val applied: List<Instruction> get() = instructions.filter { it.state == InstructionStatus.Applied }.sortedBy { it.appliedAt ?: it.at }
}

/**
 * Your instructions' changes, as the rest of the app takes them: a task's on the task itself (so a
 * sync keeps them, and every screen sees them), an event's with the calendar's answers, and a day's
 * with the school calendar. Pure.
 */
object InstructionRules {

    /**
     * Whether what's in force for [taskId]'s [type] comes from a quick change ([Instruction.quick]):
     * the last of [applied] (in the order they were applied) to change it.
     */
    fun quickInForce(applied: List<Instruction>, taskId: String, type: ChangeType): Boolean =
        applied.lastOrNull { i -> i.changes.any { it.type == type && it.taskId == taskId } }?.let { it.quick && it.changes.size == 1 } == true

    /**
     * Whether [task] waits, as you said, for another still open ([byId]: every task). Never for one
     * that, along its own waits, comes back to it: tasks waiting on each other in a circle would
     * never be started, so neither waits.
     */
    fun waiting(task: TaskItem, byId: Map<String, TaskItem>): Boolean {
        val first = task.mine.after?.value ?: return false
        // Done, gone, or one you said isn't a task (it may stay open for ever): nothing to wait for.
        if (byId[first]?.let { it.isOpen && !it.hidden } != true) return false
        val seen = hashSetOf(task.id)
        var next: String? = first
        while (next != null) {
            if (!seen.add(next)) return next != task.id
            next = byId[next]?.takeIf { it.isOpen && !it.hidden }?.mine?.after?.value
        }
        return true
    }

    /**
     * Whether [changes], with those already [applied], would have tasks wait for each other in a
     * circle: then it isn't applied.
     */
    fun makesCircle(changes: List<Change>, applied: List<Instruction>): Boolean {
        val after = HashMap<String, String>()
        (applied.flatMap { it.changes } + changes).filter { it.type == ChangeType.After && it.taskId != null && it.afterTaskId != null }
            .forEach { after[it.taskId!!] = it.afterTaskId!! }
        for (start in after.keys) {
            val seen = hashSetOf(start)
            var next = after[start]
            while (next != null) {
                if (next == start) return true
                if (!seen.add(next)) break
                next = after[next]
            }
        }
        return false
    }

    /** Each task's values of yours from [applied] (in order: a later one's wins), each with who set it ([Instruction.by]). */
    fun taskOverrides(applied: List<Instruction>): Map<String, Mine> {
        val out = HashMap<String, Mine>()
        for (instruction in applied) for (change in instruction.changes) {
            val id = change.taskId ?: continue
            val by = instruction.by
            fun <T> set(value: T?): SetBy<T>? = value?.let { SetBy(it, by) }
            val o = out[id] ?: Mine.NONE
            out[id] = when (change.type) {
                ChangeType.NotATask -> o.copy(notATask = set(true))
                ChangeType.StartFrom -> o.copy(from = set(change.time))
                ChangeType.After -> o.copy(after = set(change.afterTaskId))
                ChangeType.DueBy -> o.copy(dueAt = set(change.time))
                ChangeType.Minutes -> o.copy(minutes = change.minutes?.let { SetMinutes(it, by, change.pacedFrom?.let { from -> Paced(from, change.pacedHash) }) })
                ChangeType.SameAs -> o.copy(sameAs = set(change.afterTaskId))
                ChangeType.Steps -> o.copy(steps = change.steps?.let { SetSteps(it, by) })
                ChangeType.Rename -> o.copy(title = set(change.title))
                else -> o
            }
        }
        // The same as one that's itself the same as another (or as this): not hidden, so no two
        // said the same as each other are both off the list.
        val laid = out.toMap()
        for ((id, o) in laid) {
            val kept = o.sameAs?.value ?: continue
            if (kept == id || laid[kept]?.sameAs != null) out[id] = o.copy(sameAs = null)
        }
        return out
    }

    /** The calendar answers [applied] gives, by event name, over your answers to its questions. */
    fun eventAnswers(applied: List<Instruction>): Map<String, String> =
        applied.flatMap { it.changes }.filter { it.type == ChangeType.EventTime && it.eventKey != null && it.eventAnswer != null }
            .associate { it.eventKey!! to it.eventAnswer!! }

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val DAY_TIME = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.UK)

    /**
     * [change] in words, as it's said once made, with its Undo (D-60, D-67) ([tasks]: to name them, and say
     * what a date was before).
     */
    fun describe(change: Change, tasks: Map<String, TaskItem>, zone: ZoneId): String {
        fun title(id: String?) = "“" + (id?.let { tasks[it]?.title } ?: "a task no longer listed") + "”"
        fun at(time: Long?) = time?.let { Instant.ofEpochMilli(it).atZone(zone) }
        fun day(c: Change) = c.date?.let { d -> date(d)?.format(DAY) ?: d } ?: "A day"
        return when (change.type) {
            ChangeType.NotATask -> "${title(change.taskId)}: not a task, so off the list"
            ChangeType.StartFrom -> {
                val start = at(change.time)
                val shown = start?.let { if (it.hour == 0 && it.minute == 0) it.format(DAY) else it.format(DAY_TIME) } ?: "a date"
                "${title(change.taskId)}: can't be started before $shown"
            }
            ChangeType.After -> "${title(change.taskId)}: waits until ${title(change.afterTaskId)} is done"
            ChangeType.DueBy -> {
                val task = change.taskId?.let { tasks[it] }
                // Against the date as it is now; once this is the date in use, against the source's.
                val inUse = task?.mine?.dueAt != null && task.mine.dueAt.value == change.time
                val was = if (inUse) task?.sourceValues?.dueAt else task?.dueAt
                "${title(change.taskId)}: due ${at(change.time)?.format(DAY_TIME) ?: "on another date"}" +
                    when {
                        was == null -> " (it has no due date)"
                        inUse -> " (its source says ${at(was)!!.format(DAY_TIME)})"
                        else -> " (now ${at(was)!!.format(DAY_TIME)})"
                    }
            }
            ChangeType.Minutes -> {
                val task = change.taskId?.let { tasks[it] }
                // Against the estimate as it is now; once this is the one in use, against the app's own.
                val inUse = task?.mine?.minutes != null && task.mine.minutes.minutes == change.minutes
                val was = if (inUse) task?.appEffortMin else task?.effortMin
                "${title(change.taskId)}: takes ${hours(change.minutes ?: 0)} in all" + (if (change.pacedFrom != null) " at your pace" else "") +
                    when {
                        was == null -> ""
                        inUse -> " (the app's estimate: ${hours(was)})"
                        else -> " (now ${hours(was)})"
                    }
            }
            ChangeType.EventTime -> {
                val name = "“" + (change.eventTitle ?: change.eventKey ?: "an event") + "”"
                when {
                    change.eventAnswer == "free" -> "$name: you can work through it"
                    change.eventAnswer == "busy" -> "$name: takes all its time"
                    change.eventAnswer?.startsWith("load:") == true -> "$name: takes ${hours(change.eventAnswer.removePrefix("load:").toIntOrNull() ?: 0)} of its time"
                    else -> "$name: ${change.eventAnswer}"
                }
            }
            ChangeType.NoSchool -> {
                val first = date(change.date)
                val last = date(change.endDate) ?: first
                when {
                    first == null -> "No school on a day"
                    last == null || last == first -> "No school on ${first.format(DAY)}"
                    else -> "No school from ${first.format(DAY)} to ${last.format(DAY)}"
                }
            }
            ChangeType.HalfDay -> "Half-day on ${day(change)}, ends ${clock(change.endMin)}"
            ChangeType.Steps -> "${title(change.taskId)} in steps: " + change.steps.orEmpty().joinToString(", ") { "${it.title} (${it.minutes} min${if (it.anyOrder) ", in any order" else ""})" }
            ChangeType.SameAs -> "${title(change.taskId)} is the same work as ${title(change.afterTaskId)}: only that one is listed"
            ChangeType.Rename -> {
                val task = change.taskId?.let { tasks[it] }
                // Against its name as it is now; once this is the name in use, against its source's.
                val was = task?.let { t -> t.sourceValues?.title?.takeIf { t.mine.title != null && t.mine.title.value == change.title } ?: t.title } ?: "a task no longer listed"
                "“$was” renamed “${change.title}”"
            }
            ChangeType.Weekly -> change.weekly?.let(::weeklyLine) ?: "Work every week"
            ChangeType.WeeklyEnd -> "“${change.weekly?.title ?: "A weekly rule"}” no longer comes round every week"
        }
    }

    /** What [change] puts in the school calendar (PL-16), or null for one of another kind or without its dates. */
    fun schoolEntry(change: Change): Any? = when (change.type) {
        ChangeType.NoSchool -> change.date?.let { from -> NoSchool(from, maxOf(from, change.endDate ?: from)) }
        ChangeType.HalfDay -> change.date?.let { date -> change.endMin?.let { HalfDay(date, it) } }
        else -> null
    }

    /** [rule] in a line: what, how much a week, and where. */
    fun weeklyLine(rule: WeeklyRule): String = buildString {
        append("“${rule.title}”: ${hours(rule.minutes)} a week")
        if (rule.where == "home") append(", at home")
    }

    private fun clock(minutes: Int?): String = minutes?.let { "%02d:%02d".format(Locale.UK, it / 60, it % 60) } ?: "?"

    private fun hours(minutes: Int): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }

    private fun date(text: String?): LocalDate? = text?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}

/**
 * The task with [o] as its instructions' say: kept on it, and laid over what the source and the
 * enrichment say at every merge ([enriched]). The source's own values are kept first, if they
 * weren't yet, so taking an instruction back restores them. Steps and a name are laid over a
 * source's task, never one derived from Anki's counts (its steps are its cards, its name their
 * count); one of your own has them made on it ([OwnTaskRules.MADE_ON_IT]).
 */
fun TaskItem.withMine(o: Mine): TaskItem {
    val laidOver = source != Source.Own && !derived
    val steps = o.steps?.takeIf { laidOver && it.steps.isNotEmpty() }
    val laid = copy(
        sourceValues = (sourceValues ?: SourceValues(kind, dueAt, availableFrom)).let { if (it.title == null) it.copy(title = title) else it },
        mine = o.copy(steps = steps, title = o.title?.takeIf { laidOver }),
    )
    // Your steps taken back: the enrichment's come back, as they're laid where there are none, their ticks kept by name.
    if (mine.steps == null || steps != null) return laid.enriched()
    return laid.copy(subSteps = emptyList()).enriched().let { it.copy(subSteps = carryMarks(it.subSteps, subSteps)) }
}
