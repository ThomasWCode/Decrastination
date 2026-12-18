package com.thomaswcode.decrastination.messages

import com.thomaswcode.decrastination.core.ScreenChat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenReadsTest {
    @Test
    fun `disable drops delayed reads and reset forgets the same open chat`() = runTest {
        val session = MutableStateFlow<Any?>(null)
        var seen = 0
        var heard = 0
        val reads = ScreenReads(backgroundScope, session, { currentTime }, {
            seen++
            ScreenChat("Group", emptyList())
        }) { _, _ -> heard++ }
        reads.changed()
        advanceTimeBy(2_000)
        session.value = Any()
        reads.changed()
        advanceTimeBy(200)
        session.value = null
        advanceTimeBy(2_000)
        assertEquals(0, seen)
        session.value = Any()
        repeat(2) {
            reads.changed()
            advanceTimeBy(2_000)
        }
        assertEquals(2, seen)
        assertEquals(1, heard)
        reads.changed()
        session.value = Any()
        runCurrent()
        reads.changed()
        advanceTimeBy(2_000)
        assertEquals(3, seen)
        assertEquals(2, heard)
    }
}
