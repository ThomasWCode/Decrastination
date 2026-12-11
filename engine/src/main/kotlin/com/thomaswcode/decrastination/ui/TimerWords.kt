package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.data.TaskTimer

/** What's said at a timer's zero. */
fun timerOverTitle(timer: TaskTimer): String = "Time's up: ${timer.label}"

fun timerOverText(timer: TaskTimer): String = "${Format.minutes(timer.minutes)} on it. Tick it when it's done, or stop the timer."

/** A running [timer]'s time at [now], as its task or step shows it: "Timer: 12 min left", "Timer: time's up", "Timer: 5 min over". */
fun timerText(timer: TaskTimer, now: Long): String = when {
    timer.leftMin(now) > 0 -> "Timer: ${Format.minutes(timer.leftMin(now))} left"
    timer.overMin(now) == 0 -> "Timer: time's up"
    else -> "Timer: ${Format.minutes(timer.overMin(now))} over"
}
