package com.thomaswcode.decrastination.server

import com.sun.net.httpserver.HttpServer
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.TaskPhoto
import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.views.Asked
import com.thomaswcode.decrastination.data.SecretCipher
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a command sets off that reaches Claude waits for the command to close (docs/spec/server.md §Jobs): one that's rolled back
 * leaves nothing to ask, so nothing's paid for, and each retry of it pays nothing either. Claude's a stand-in that counts.
 */
class AfterCommandsTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val dir: File = Files.createTempDirectory("after").toFile()
    private val db = Database(File(dir, "test.db").path).apply { setMeta("mode", ServerGraph.COMMANDS) }

    /** Each request made of Claude, answered with a failure: whether one was made is all that's asked here, and what it sent. */
    private val asked = AtomicInteger()
    private val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val claude = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            sent += exchange.requestBody.readBytes().decodeToString()
            asked.incrementAndGet()
            exchange.sendResponseHeaders(400, -1)
            exchange.close()
        }
        start()
    }
    private val graph = ServerGraph(db, dir, Plain, "test", claudeKey = "a made-up key", claudeEndpoint = "http://127.0.0.1:${claude.address.port}")

    init {
        runBlocking { graph.stores.settings.update { it.copy(aiEnabled = true) } }
    }

    @AfterTest
    fun cleanUp() {
        // What's still asking Claude stopped first, or it would find its database closed.
        runBlocking { graph.stopForATest() }
        claude.stop(0)
        db.close()
        dir.deleteRecursively()
    }

    /**
     * Till Claude's asked: half a minute at most, as a first call can take many seconds to go out under a whole build's load, though
     * it takes two alone. Nothing else here asks in that time: the server's own sync is every 15 minutes.
     */
    private suspend fun reachesClaude() = withTimeout(30_000) { while (asked.get() == 0) delay(20) }

    /** [block] in a command that's rolled back, given time for whatever it set off to reach Claude before it is. */
    private suspend fun rolledBack(block: suspend () -> Unit) {
        assertFailsWith<IllegalStateException> {
            db.commandOr({ graph.stores.stored.forEach { it.reload() } }, { failed -> throw failed }) {
                block()
                withTimeoutOrNull(2_000) { while (asked.get() == 0) delay(20) }
                error("the commit fails")
            }
        }
        // What waited for it runs now.
        delay(500)
    }

    @Test
    fun `a phone's Read again is begun here on its own time, outside any command, and reaches Claude`() = runBlocking {
        graph.stores.tasks.update {
            it.copy(tasks = listOf(TaskItem(id = "teams:sheet", source = Source.Teams, sourceId = "sheet", title = "A made-up worksheet", dueAt = null, kind = Kind.Homework, firstSeenAt = 1, lastSeenAt = 1)))
        }
        assertEquals(Asked(true, "Asked of the server: its new reading comes as it's pulled"), graph.readAgain("teams:sheet"))
        reachesClaude()
    }

    @Test
    fun `a task's photo is read with it here, by its hash, wherever the phone keeps it`() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 9, 9, 9)
        assertTrue(graph.keepTaskPhoto(Photos.hashOf(jpeg), jpeg))
        val photo = TaskPhoto("/the/phone's/own/files/photos/teams_sheet.jpg", Photos.hashOf(jpeg), 1L)
        graph.stores.tasks.update {
            it.copy(tasks = listOf(TaskItem(id = "teams:sheet", source = Source.Teams, sourceId = "sheet", title = "A made-up worksheet", dueAt = null, kind = Kind.Homework, firstSeenAt = 1, lastSeenAt = 1, photo = photo)))
        }
        graph.readAgain("teams:sheet")
        reachesClaude()
        assertTrue(sent.any { Base64.getEncoder().encodeToString(jpeg) in it }, "the photo sent with the task")
    }

    @Test
    fun `a task's photo whose hash isn't one's shape names no file here, so nothing outside the photos is read`() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 7, 7, 7)
        File(dir, "outside.jpg").writeBytes(jpeg)
        val photo = TaskPhoto("/the/phone's/own/files/photos/teams_sheet.jpg", "../outside", 1L)
        graph.stores.tasks.update {
            it.copy(tasks = listOf(TaskItem(id = "teams:sheet", source = Source.Teams, sourceId = "sheet", title = "A made-up worksheet", dueAt = null, kind = Kind.Homework, firstSeenAt = 1, lastSeenAt = 1, photo = photo)))
        }
        graph.readAgain("teams:sheet")
        reachesClaude()
        assertTrue(sent.none { Base64.getEncoder().encodeToString(jpeg) in it }, "the task read without it")
    }

    @Test
    fun `a message sent in a command that's rolled back is never asked of Claude`() = runBlocking {
        rolledBack { graph.owners.conversation.ask("Plan my evening", id = "m-1") }
        assertEquals(0, asked.get())
        assertTrue(graph.stores.chat.value.messages.none { it.id == "m-1" })
    }

    @Test
    fun `an instruction written in a command that's rolled back is never read by Claude`() = runBlocking {
        rolledBack { graph.owners.instructions.addInstruction("Maths on Friday", About()) }
        assertEquals(0, asked.get())
        assertTrue(graph.stores.instructions.value.instructions.isEmpty())
    }

    @Test
    fun `a message that stands is asked of Claude once the command's closed`() = runBlocking {
        db.command { graph.owners.conversation.ask("Plan my evening", id = "m-1") }
        reachesClaude()
    }

    @Test
    fun `what a read sets off reaching Claude goes on its own time, so a read inside a command can't wait for itself`() = runBlocking {
        graph.owners.conversation.ask("Plan my evening", id = "m-1")
        // A read merged inside a command, as a phone's read sent as one will be: its after-work isn't waited for in it.
        withTimeout(10_000) { db.command { graph.owners.syncer.sync(emptySet()) } }
        reachesClaude()
    }

    @Test
    fun `a reply that leaves a turn of the chat is answered at once, as the phone's worker answers it`() = runBlocking {
        // Kept while Claude's off, so it waits for its answer, with nothing asked yet.
        graph.stores.settings.update { it.copy(aiEnabled = false) }
        graph.owners.conversation.ask("Plan my evening", id = "m-1")
        delay(500)
        assertEquals(0, asked.get())
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        graph.owners.ports.answerLater()
        reachesClaude()
    }

}
