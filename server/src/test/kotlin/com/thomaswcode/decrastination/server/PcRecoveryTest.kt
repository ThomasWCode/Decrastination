package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.felix.PcJob
import com.thomaswcode.decrastination.views.SwitchesChange
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class PcRecoveryTest {
    private val dir = Files.createTempDirectory("pc-stop").toFile()
    private val path = dir.resolve("queue.db").path
    private val cipher = object : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(sealed: ByteArray) = sealed
    }

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
    }

    private suspend fun opened(block: suspend (ServerGraph) -> Unit) {
        Database(path).use { db ->
            db.setMeta("mode", ServerGraph.COMMANDS)
            val graph = ServerGraph(db, dir, cipher, "test")
            try {
                block(graph)
            } finally {
                graph.stopForATest()
            }
        }
    }

    private suspend fun take(graph: ServerGraph): Work {
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        assertNull(graph.pc.queue(PcJob("a task", "please do this", emptyList(), "source")))
        return assertNotNull(graph.queue.takeForPc("pc", graph.clock.now()))
    }

    @Test
    fun `a lost stop survives a restart and an acknowledgement while asleep waits for wake before delivery`() = runBlocking {
        lateinit var id: String
        lateinit var claim: String
        opened { graph ->
            id = take(graph).id
            claim = assertNotNull(graph.queue.claim("pc"))
            graph.switch(SwitchesChange(claude = false, asleep = true, running = SwitchesChange.CUT))
            assertEquals(id, graph.stopFor("pc", id))
        }
        opened { graph ->
            assertNull(graph.polled("pc", false))
            assertNull(graph.stopFor("another", id))
            assertNull(graph.stopFor("pc", "another"))
            assertEquals(id, graph.stopFor("pc", id))
            assertTrue(graph.switchesView().running.single().words.startsWith("Stopping"))
            assertFalse(graph.answered(id, "pc", WorkAnswer(false)))
            assertNull(graph.pc.ask("pc", WorkerAsk(id, "Bash", "an action")))
            val stopped = WorkAnswer(false, ended = true, claim = claim)
            assertTrue(graph.answered(id, "pc", stopped))
            assertTrue(graph.answered(id, "pc", stopped))
            assertNull(graph.stopFor("pc", id))
            assertNull(graph.polled("pc", false))
            assertTrue(graph.stores.chat.value.messages.isEmpty())
            assertEquals(listOf(id), graph.queue.pendingResults())
        }
        opened { graph ->
            graph.switch(SwitchesChange(asleep = false))
            graph.pc.gate()
            assertNull(graph.queue.takeForPc("pc", graph.clock.now()))
            assertTrue("confirmed" in graph.stores.chat.value.messages.single().text)
            assertEquals(1, graph.stores.model.value.calls.size)
        }
    }

    @Test
    fun `an approved job let finish gets its reconnect grace after a long sleep`() = runBlocking {
        opened { graph ->
            val id = take(graph).id
            val result = WorkAnswer(true, """{"said":"Finished"}""", claim = graph.queue.claim("pc"))
            val beforeSleep = graph.clock.now()
            graph.switch(SwitchesChange(asleep = true, running = SwitchesChange.FINISH))
            assertTrue(graph.db.meta("worker-sleep")!!.toLong() in beforeSleep..graph.clock.now())
            assertFailsWith<ServerGraph.DeferAnswer> { graph.answered(id, "pc", result) }
            graph.db.transaction { c -> c.createStatement().use { it.executeUpdate("UPDATE work SET taken_at = 0") } }
            graph.switch(SwitchesChange(asleep = false))
            assertTrue(graph.queue.late(PcWork.PC, graph.clock.now()).isEmpty())
            assertEquals(id, graph.queue.late(PcWork.PC, graph.clock.now() + 180_000).single().id)
            assertTrue(graph.answered(id, "pc", result))
            assertEquals("Finished", graph.stores.chat.value.messages.single().text)
        }
    }

    @Test
    fun `a cleared chat does not recover a pending result after a later retry`() = runBlocking {
        opened { graph ->
            val id = take(graph).id
            val result = WorkAnswer(true, """{"said":"Finished"}""", ended = true, claim = graph.queue.claim("pc"))
            graph.switch(SwitchesChange(asleep = true, running = SwitchesChange.CUT))
            assertTrue(graph.answered(id, "pc", result))
            assertEquals(listOf(id), graph.queue.pendingResults())
            graph.backend.letGoOfCopies { it == "chat.json" }
            assertNull(graph.queue.result(id))
            graph.switch(SwitchesChange(asleep = false))
            assertTrue(graph.answered(id, "pc", result))
            graph.pc.gate()
            assertTrue(graph.stores.chat.value.messages.isEmpty())
        }
    }

    @Test
    fun `a failure between chat and the call record retries delivery alone as one transaction`() = runBlocking {
        lateinit var id: String
        val result = WorkAnswer(true, """{"said":"Finished"}""")
        opened { graph ->
            id = take(graph).id
            graph.db.transaction { c ->
                c.createStatement().use { it.execute("CREATE TRIGGER fail_record BEFORE INSERT ON stores WHEN NEW.name = 'model.json' BEGIN SELECT RAISE(ABORT, 'test'); END") }
            }
            assertFailsWith<IllegalStateException> { graph.answered(id, "pc", result) }
            assertTrue(graph.stores.chat.value.messages.isEmpty())
            assertEquals(listOf(id), graph.queue.pendingResults())
            graph.db.transaction { c -> c.createStatement().use { it.execute("DROP TRIGGER fail_record") } }
        }
        opened { graph ->
            assertNull(graph.queue.takeForPc("pc", graph.clock.now()))
            graph.pc.gate()
            assertTrue(graph.answered(id, "pc", result))
            graph.pc.gate()
            assertEquals("Finished", graph.stores.chat.value.messages.single { it.kind == MessageKind.Pc }.text)
            assertEquals(1, graph.stores.model.value.calls.size)
            assertTrue(graph.queue.pendingResults().isEmpty())
            assertNull(graph.queue.takeForPc("pc", graph.clock.now()))
        }
    }
}
