package com.thomaswcode.decrastination.tasks

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * What follows from the tasks, the settings, your instructions or Felix's reminders changing ([changes]), once they've been
 * quiet [quietMs], or when [poke]d: [hooks] run in order (your reminders and their alarm, the widget, Felix's next look). Each
 * runs whatever the one before came to. Android-free but for what it's given.
 */
@OptIn(FlowPreview::class)
class ChangeWatcher(
    private val scope: CoroutineScope,
    private val changes: Flow<*>,
    private val hooks: List<suspend () -> Unit>,
    private val onFailure: (Throwable) -> Unit = {},
    private val quietMs: Long = QUIET_MS,
) {
    private val pokes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Watches from now on: the hooks once things are quiet, then after each change. */
    fun start(watching: CoroutineScope = scope): Job = watching.launch {
        merge(changes.map { }, pokes).debounce(quietMs).collect { run() }
    }

    /** Runs the hooks again (once things are quiet), whatever's changed. */
    fun poke() {
        pokes.tryEmit(Unit)
    }

    private suspend fun run() {
        for (hook in hooks) runCatching { hook() }.onFailure(onFailure)
    }

    companion object {
        /** How long what's watched is quiet before the hooks run: a sync's writes come together. */
        const val QUIET_MS = 2_000L
    }
}
