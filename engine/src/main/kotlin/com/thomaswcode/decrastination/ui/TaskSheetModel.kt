package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.Note
import com.thomaswcode.decrastination.core.Notes
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.remaining
import com.thomaswcode.decrastination.sources.gmail.GmailThreads
import java.time.ZoneId
import kotlin.math.roundToInt

/** What a task's sheet says beyond its fields (UI-09): its notes, its next step and the instructions on it. Pure. */
object TaskSheetModel {
    /** A note's words, at most, as the sheet's box takes them. */
    const val MAX_NOTE = Notes.MAX_TEXT

    /**
     * One of a task's notes as its sheet lists it: its words, who wrote it and when, and the tasks a standing one is for,
     * [every] for that one ("every Physics task"), as its delete takes it from all of them, so asks first.
     */
    data class Noted(val id: String, val line: String, val every: String? = null)

    /**
     * [task]'s notes, its own then the standing ones it matches ([Notes.forTask]), each a line: "Felix,
     * today 17:00: use the second source"; "Note for every Chemistry task: on sheets (yours, Mon)". [felix] his name.
     */
    fun notes(task: TaskItem, notes: List<Note>, classMap: Map<String, String>, felix: String, now: Long, zone: ZoneId): List<Noted> =
        Notes.forTask(task, notes, classMap).map { n ->
            val who = if (n.by == By.Felix) felix else "You"
            val at = Format.at(n.at, now, zone)
            val every = n.scope?.let(Notes::scopeLine)
            Noted(n.id, every?.let { "Note for $it: ${n.text} (${if (n.by == By.Felix) felix else "yours"}, $at)" } ?: "$who, $at: ${n.text}", every)
        }

    /**
     * [task]'s next step as its sheet says it, while it's open: for a task with steps, the first still
     * to do, as they're ticked (none once all are); without, its reading's suggestion, or its email's, as
     * it was read. A task finished (handed in with steps not ticked here) has none.
     */
    fun nextStep(task: TaskItem): String? = when {
        !task.isOpen -> null
        task.subSteps.isNotEmpty() -> task.subSteps.firstOrNull { !it.done }?.title
        else -> Enrichments.current(task)?.nextStep ?: task.extra[GmailThreads.EXTRA_NEXT_STEP]
    }

    /** The words of the instructions in force on [taskId], about it or changing it: the newest first. */
    fun instructions(applied: List<Instruction>, taskId: String): List<String> =
        applied.filter { i -> i.about.taskId == taskId || i.changes.any { it.taskId == taskId } }
            .sortedByDescending { it.appliedAt ?: it.at }
            .map { it.text }
}

/**
 * Whether all of [task]'s work is done: every step ticked, or its minutes worked, what's left rounding to none
 * ([remaining]).
 */
fun worked(task: TaskItem, multiplier: Double): Boolean =
    if (task.subSteps.isNotEmpty()) task.subSteps.all { it.done } else task.remaining(multiplier).roundToInt() <= 0
