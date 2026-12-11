package com.thomaswcode.decrastination.sync.protocol

import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.data.SyncState
import com.thomaswcode.decrastination.sources.SourceRead
import com.thomaswcode.decrastination.tasks.TasksHarness
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What only the phone can know, as commands (W-24): the outbox's own rules for them. */
class ObservationsTest {
    private val h = TasksHarness()

    @AfterTest
    fun cleanUp() = h.close()

    /** Sending commands. */
    private fun sendingCommands() = runBlocking { h.stores.sync.update { it.copy(mode = SyncState.COMMANDS) } }

    @Test
    fun `a command made while another's applied is made once that closes, as one of its own, with no wait on itself`() = runBlocking {
        sendingCommands()
        // What follows a read sends another, as an event's question found by the calendar read a sync sets off does.
        h.sources.addAfterEverySync { h.commands.send(NoteSource(Source.Teams, "after the read")) }
        withTimeout(5_000) { h.commands.act(ObserveSources(listOf(SourceObserved(Source.Teams, h.clock.now(), SourceRead(emptyList()))))) }
        assertEquals(listOf("ObserveSources", "NoteSource"), h.stores.outbox.value.commands.map { it.action::class.simpleName })
        assertEquals("after the read", h.stores.tasks.value.status(Source.Teams).note)
    }

    @Test
    fun `a command made once another closes that fails takes neither that one's place nor those after it`() = runBlocking {
        sendingCommands()
        h.sources.addAfterEverySync {
            // No conversation here: it throws as it's applied.
            h.commands.send(AskAboutEvent("an event", "An event", "Monday", h.clock.now(), listOf("Busy", "Free")))
            h.commands.send(NoteSource(Source.Teams, "after the read"))
        }
        withTimeout(5_000) { h.commands.act(ObserveSources(listOf(SourceObserved(Source.Teams, h.clock.now(), SourceRead(emptyList()))))) }
        assertEquals(listOf("ObserveSources", "AskAboutEvent", "NoteSource"), h.stores.outbox.value.commands.map { it.action::class.simpleName })
        assertEquals("after the read", h.stores.tasks.value.status(Source.Teams).note)
    }

    @Test
    fun `while mirroring, what's seen is applied here alone, as before`() = runBlocking {
        h.commands.send(NoteSource(Source.Teams, "seen here"))
        assertEquals(emptyList(), h.stores.outbox.value.commands)
        assertEquals("seen here", h.stores.tasks.value.status(Source.Teams).note)
    }
}
