package com.thomaswcode.decrastination.tasks

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * Runs [hooks] in order once [changes] has been quiet for [quietMs].
 * If a hook fails, [onFailure] hears about it and the next hook still runs.
 */
@OptIn(FlowPreview::class)
class ChangeWatcher(
    private val scope: CoroutineScope,
    private val changes: Flow<*>,
    private val hooks: List<suspend () -> Unit>,
    private val onFailure: (Throwable) -> Unit = {},
    private val quietMs: Long = QUIET_MS,
) {
    /** Watches from now on: the hooks once things are quiet, then after each change. */
    fun start(watching: CoroutineScope = scope): Job = watching.launch {
        changes.debounce(quietMs).collect { run() }
    }

    private suspend fun run() {
        for (hook in hooks) runCatching { hook() }.onFailure(onFailure)
    }

    companion object {
        /** How long what's watched is quiet before the hooks run: a sync's writes come together. */
        const val QUIET_MS = 2_000L
    }
}
