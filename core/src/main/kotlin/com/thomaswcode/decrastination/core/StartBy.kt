package com.thomaswcode.decrastination.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A dated task's start-by day (A-3 of docs/plan_assistant, D-173): its due day less the days its minutes left need at
 * [MIN_PER_DAY] a day, rounded up, one day at least. Each task alone, as if it were the only work: nothing is added up across
 * tasks, so it's advice, never a plan. Pure.
 */
object StartBy {
    /** The work a task is taken to get a day, on its own (your word, 11 Dec 2026). */
    const val MIN_PER_DAY = 60

    /**
     * [task]'s start-by day at [now], its minutes left at your pace by [calibration]; null for one that's done, has no due
     * day, is an event (it happens at a time), is AnkiDroid's daily cards (each day's own, due by its end), or is done in its
     * lesson (D-196: nothing of it to start before then). Steps done in the lesson among homework aren't counted in its
     * minutes; and never before the day it can first be started ([canStartFrom]), nor after its due day.
     */
    fun day(task: TaskItem, calibration: Calibration, now: Long, zone: ZoneId): LocalDate? {
        if (!task.isOpen || task.kind == Kind.Event || dailyCards(task) || task.inLesson) return null
        val due = task.deadlineAt(now) ?: task.dueAt ?: return null
        val left = (task.left(calibration.multiplierFor(task), calibration.stepMultiplierFor(task)) - lessonLeft(task, calibration.stepMultiplierFor(task))).roundToInt()
        val dueDay = Instant.ofEpochMilli(due).atZone(zone).toLocalDate()
        val day = dueDay.minusDays(days(left).toLong())
        val from = canStartFrom(task)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: return day
        return maxOf(day, minOf(from, dueDay))
    }

    /** When [task] can first be started, where something says: the latest of its source's or reading's date, yours, and its own. */
    fun canStartFrom(task: TaskItem): Long? = listOfNotNull(task.availableFrom, task.mine.from?.value, task.notBefore).maxOrNull()

    /**
     * The minutes left of [task]'s steps read as done in a lesson, as they're counted in what's left of it ([left]): each its
     * share of the task as it stands ([TaskItem.plannedStepMinutes]), so minutes you gave the whole task aren't shared out
     * again over its homework alone. None where you've said it's all homework.
     */
    private fun lessonLeft(task: TaskItem, stepMultiplier: Double): Int =
        if (task.mine.inLesson != null) 0
        else task.plannedStepMinutes(stepMultiplier).withIndex().filter { (i, _) -> task.subSteps[i].let { it.inLesson && !it.done } }.sumOf { (i, m) -> (m - task.subSteps[i].timedMin).coerceAtLeast(0) }

    /** The days [minutesLeft] take at [MIN_PER_DAY] a day, rounded up: one at least. */
    fun days(minutesLeft: Int): Int = ceil(minutesLeft.coerceAtLeast(0) / MIN_PER_DAY.toDouble()).toInt().coerceAtLeast(1)

    /** Whether nothing of [task] has been done yet: no minutes worked on it, no step ticked, and nothing its source counts as done. */
    fun untouched(task: TaskItem): Boolean = task.workedMin == 0 && task.subSteps.none { it.done } && task.sourceProgress <= 0.0

    /** Whether [task] is past its start-by day at [now] with nothing of it done ([untouched]), and not yet overdue: the one the morning names. */
    fun late(task: TaskItem, calibration: Calibration, now: Long, zone: ZoneId): Boolean {
        val day = day(task, calibration, now, zone) ?: return false
        val due = task.deadlineAt(now) ?: task.dueAt ?: return false
        return untouched(task) && due >= now && day < Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    }

    /** AnkiDroid's daily cards: due by each day's end, so a day before is never theirs. */
    private fun dailyCards(task: TaskItem): Boolean = task.source == Source.Anki && task.sourceId.startsWith(AnkiRules.QUOTA_PREFIX)
}
