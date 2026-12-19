package com.thomaswcode.decrastination.tasks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeWatcherTest {
    @Test
    fun `each burst waits from the last change and runs the hooks in order even after failure`() = runTest {
        val events = MutableSharedFlow<Int>()
        val calls = mutableListOf<String>()
        val job = ChangeWatcher(
            scope = backgroundScope,
            changes = events,
            hooks = listOf({ calls += "timer" }, { calls += "reminders"; error("offline") }, { calls += "widget" }),
            onFailure = { calls += "failed" },
            quietMs = 100,
        ).start()
        runCurrent()
        events.emit(1)
        runCurrent()
        advanceTimeBy(99)
        events.emit(2)
        runCurrent()
        advanceTimeBy(99)
        runCurrent()
        assertTrue(calls.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        val one = listOf("timer", "reminders", "failed", "widget")
        assertEquals(one, calls)
        events.emit(3)
        runCurrent()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(one + one, calls)
        job.cancel()
        runCurrent()
        events.emit(4)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(one + one, calls)
    }
}
