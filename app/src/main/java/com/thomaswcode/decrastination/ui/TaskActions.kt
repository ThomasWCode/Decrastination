package com.thomaswcode.decrastination.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.data.TaskTimer
import kotlinx.coroutines.delay

/**
 * The clock [timer]'s time is told by on screen: read afresh at each of its whole minutes from its start, as its
 * minutes left turn then, rather than the screen's own minute, which can be from before the Start.
 */
@Composable
internal fun rememberTimerNow(graph: AppGraph, timer: TaskTimer?): Long {
    val now by produceState(graph.clock.now(), timer) {
        while (true) {
            value = graph.clock.now()
            val t = timer ?: break
            delay(60_000L - Math.floorMod(value - t.startedAt, 60_000L))
        }
    }
    return now
}
