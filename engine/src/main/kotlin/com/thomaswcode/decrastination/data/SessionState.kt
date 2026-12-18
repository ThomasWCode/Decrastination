package com.thomaswcode.decrastination.data

import java.util.UUID
import kotlinx.serialization.Serializable

/** What the phone keeps from moment to moment: the timer (Focus's). Kept in `session.json`. */
@Serializable
data class SessionState(
    /** The timer on a task or a step (D-112), running or stopped by hand; none once its task or step is done. Not backed up: a running timer is this phone's moment. */
    val timer: TaskTimer? = null,
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 7,
)

/**
 * A timer on a task or one of its steps (D-112): the owner's word they're on it, running from [startedAt] for [minutes]; stopped by
 * hand, kept with [stoppedAt] till the next Start.
 */
@Serializable
data class TaskTimer(
    val taskId: String,
    /** Its step's place in its task's list; null for the task as a whole. */
    val stepIndex: Int?,
    /** The step's title as it was, so a step changed under it ends it. */
    val step: String?,
    /** "Task: step", as the notification and the card say it. */
    val label: String,
    val minutes: Int,
    val startedAt: Long,
    /** Its zero has been told (the "time's up" notification posted, the running one retitled). */
    val told: Boolean = false,
    val stoppedAt: Long? = null,
    /** A new start gets an ID from its command. A timer from before version 7 gets the same ID on every reader. */
    val sessionId: String = "legacy-" + UUID.nameUUIDFromBytes("$taskId:$stepIndex:$startedAt".toByteArray()),
) {
    val endsAt: Long get() = startedAt + minutes * 60_000L
    val running: Boolean get() = stoppedAt == null

    /** Its minutes left at [now], rounded up: none from its zero on. */
    fun leftMin(now: Long): Int = ((endsAt - now + 59_999L) / 60_000L).toInt().coerceAtLeast(0)

    /** The whole minutes it has run past its zero by [now]: none before it. */
    fun overMin(now: Long): Int = ((now - endsAt) / 60_000L).toInt().coerceAtLeast(0)

    /** The whole minutes it ran, from its start to [end] (its stop, or the moment its task or step was done). */
    fun ranMin(end: Long): Int = ((end - startedAt) / 60_000L).toInt().coerceAtLeast(0)
}
