package com.thomaswcode.decrastination.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.SyncState
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.sync.protocol.FinishOwnTask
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

/** All of your own [taskId] done: nothing to ask, so it's your say. [say] gives how it went. */
internal suspend fun allDone(graph: AppGraph, taskId: String, say: (String) -> Unit) {
    graph.act(FinishOwnTask(taskId))
    say("All of it done.")
}

/** [task] asked of its source (a sync of that source alone). [say] gives that it's asking, then what it says. */
internal suspend fun checkDone(graph: AppGraph, task: TaskItem, say: (String) -> Unit) {
    // The server's to read once the phone sends commands (D-133), every quarter hour: nothing's read here to say of it.
    if (graph.stores.sync.value.mode == SyncState.COMMANDS && task.source in Source.SERVERS) {
        say("The server reads ${task.source.label} itself, every quarter hour: it's checked then.")
        return
    }
    say("Asking ${task.source.label}…")
    graph.sync.sync(setOf(task.source))
    val still = graph.tasks.value.tasks.firstOrNull { it.id == task.id }?.isOpen == true
    say(
        when {
            !still -> "Done: ${task.source.label} agrees."
            task.source == Source.Teams -> "Teams still lists it as not handed in. If you've handed it in, tap Refresh Teams."
            else -> "${task.source.label} still lists it as open."
        },
    )
}
