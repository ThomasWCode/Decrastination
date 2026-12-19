package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatArchive
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.SeedAnswer
import com.thomaswcode.decrastination.sync.SeedBatch
import com.thomaswcode.decrastination.sync.StoreText
import com.thomaswcode.decrastination.sync.SwitchSeed
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.crypto.AEADBadTagException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class RecoveryTest {
    private val dir = Files.createTempDirectory("recovery").toFile()
    private val path = File(dir, "test.db").path
    private val cipher = key(1)
    private val json = Json { encodeDefaults = true }

    private fun key(byte: Byte) = MasterKeyCipher(Base64.getEncoder().encodeToString(ByteArray(32) { byte }))

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
    }

    @Test
    fun `a valid new key cannot stand in for the old one or verify an empty database`() {
        Database(path).use { db ->
            db.setMeta("mode", ServerGraph.COMMANDS)
            assertFailsWith<IllegalStateException> { Recovery.checkCopy(db, dir, cipher) }
            db.setCredentials("secrets.bin", cipher.encrypt("{}".toByteArray()), 1)
            assertFailsWith<AEADBadTagException> { Recovery.checkCopy(db, dir, key(2)) }
            Recovery.checkCopy(db, dir, cipher)
            File(dir, "secrets.bin").writeBytes(cipher.encrypt("{}".toByteArray()))
            assertFailsWith<IllegalStateException> { Recovery.checkCopy(db, dir, cipher) }
            assertEquals(ServerGraph.COMMANDS, db.meta("mode"))
        }
    }

    @Test
    fun `an extended year is a live month but its recovery copies cannot be seeded or cleared`() = runBlocking {
        Database(path).use { db ->
            Recovery.prepare(db)
            val graph = ServerGraph(db, dir, cipher, "test", recovering = true)
            val month = "chat-archive-+10000-03.json"
            val copies = listOf("$month.v11", "$month.unreadable-1234")
            val stores = (copies + month).map { StoreText(it, ChatArchive().version, json.encodeToString(ChatArchive())) }
            val answer = graph.seed(SeedBatch("Europe/London", "test", stores), "phone")
            assertEquals(copies, answer!!.refused)
            assertTrue(graph.backend.holds(month))
            for (copy in copies) {
                assertFalse(graph.backend.holds(copy))
                graph.backend.keep(copy, 1, "saved copy")
                assertFailsWith<IllegalStateException> { Recovery.confirmClear(db, copy) }
            }
            Recovery.confirmClear(db, month)
            for (copy in copies) assertEquals("saved copy", graph.backend.read(copy))
        }
    }

    @Test
    fun `an empty month may be absent but a missing older conversation needs explicit reconciliation`() = runBlocking {
        Database(path).use { db ->
            Recovery.prepare(db)
            val graph = ServerGraph(db, dir, cipher, "test", recovering = true)
            val stores = (graph.stores.mirrored + graph.calendarRead).map { StoreText(it.name, it.version, it.text()) }
            val full = SeedBatch("Europe/London", "test", stores)
            val file = "chat-archive-2001-03.json"
            val empty = StoreText(file, ChatArchive().version, json.encodeToString(ChatArchive()))
            val previous = """{"version":1,"messages":[]}"""
            graph.backend.keep(file, 1, previous)
            assertTrue(Recovery.whole(full, graph.backend))
            assertFalse(Protocol.hash(previous) == Protocol.hash(empty.text))
            val original = json.encodeToString(ChatArchive(listOf(ChatMessage("id", Speaker.You, "Note", 1))))
            graph.backend.keep(file, empty.version, original)
            val gone = full.copy(stores = stores + empty)
            assertFalse(Recovery.whole(full, graph.backend))
            assertFalse(Recovery.whole(gone, graph.backend))
            assertEquals(listOf(file), graph.seed(gone, "phone")!!.refused)
            assertEquals(original, graph.backend.read(file))
            assertFailsWith<IllegalStateException> { Recovery.confirmClear(db, "chat.json") }
            Recovery.confirmClear(db, file)
            assertEquals(empty.text, graph.backend.read(file))
            assertTrue(Recovery.whole(full, graph.backend))
            assertTrue(graph.switchOver(SwitchSeed("id", full), "phone") is ServerGraph.Switched.Over)
            assertFailsWith<IllegalStateException> { Recovery.confirmClear(db, file) }
            Recovery.verify(graph)
            graph.stopForATest()
        }
    }

    @Test
    fun `only a paired phone can seed and switch, and no command or worker can run even after switching`() {
        Database(path).use { db ->
            db.setMeta("mode", ServerGraph.COMMANDS)
            db.setMeta("revision", "61")
            db.setMeta("switch", "old answer")
            db.setCredentials("secrets.bin", cipher.encrypt("{}".toByteArray()), 1)
            Recovery.checkCopy(db, dir, cipher)
            Recovery.prepare(db)
        }
        val sent = Database(path).use { db ->
            val graph = ServerGraph(db, dir, cipher, "test", recovering = true)
            assertEquals("mirror", graph.mode)
            assertNull(db.meta("switch"))
            assertFailsWith<IllegalStateException> { Recovery.verify(graph) }
            val phone = graph.devices.claim(DeviceClaim(graph.devices.pair().code, "phone"))!!
            val worker = graph.devices.claim(DeviceClaim(graph.devices.pair(Devices.WORKER).code, "worker"))!!
            val texts = (graph.stores.mirrored + graph.calendarRead).map { StoreText(it.name, it.version, it.text()) }
            val seed = SeedBatch("Europe/London", "test", texts)
            val last = SwitchSeed("new", seed)
            testApplication {
                application { recoveryApi(graph) }
                suspend fun send(path: String, body: String, token: String = phone.token) = client.post("/api/$path") {
                    bearerAuth(token)
                    header(Protocol.HEADER, Protocol.VERSION.toString())
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
                assertEquals(HttpStatusCode.OK, client.get("/api/version").status)
                assertEquals(HttpStatusCode.NotFound, client.get("/api/auth/github").status)
                assertEquals(HttpStatusCode.NotFound, client.get("/api/state").status)
                assertEquals(HttpStatusCode.Forbidden, send("stores/seed", json.encodeToString(seed), worker.token).status)
                assertEquals(HttpStatusCode.Forbidden, send("stores/seed", json.encodeToString(seed), "unknown").status)
                assertEquals(HttpStatusCode.NotFound, send("commands", "{}").status)
                assertEquals(61L, db.currentRevision())
                assertEquals(HttpStatusCode.OK, send("stores/seed", json.encodeToString(seed)).status)
                val incomplete = last.copy(seed = seed.copy(stores = texts.drop(1)))
                assertEquals(HttpStatusCode.Conflict, send("stores/switch", json.encodeToString(incomplete)).status)
                val answer = send("stores/switch", json.encodeToString(last))
                assertEquals(HttpStatusCode.OK, answer.status)
                assertEquals(texts.associate { it.name to Protocol.hash(it.text) }, json.decodeFromString<SeedAnswer>(answer.bodyAsText()).holds)
                assertEquals(ServerGraph.COMMANDS, graph.mode)
                assertFalse(graph.backend.writable)
                assertEquals(HttpStatusCode.NotFound, send("commands", "{}").status)
                assertEquals(HttpStatusCode.NotFound, send("worker/poll", "{}", worker.token).status)
                assertFailsWith<IllegalStateException> { runBlocking { graph.start(this) } }
            }
            runBlocking { graph.stopForATest() }
            last
        }
        // The final answer lost and the recovery process restarted. A second switch must not start anything.
        Database(path).use { db ->
            Recovery.checkCopy(db, dir, cipher)
            val graph = ServerGraph(db, dir, cipher, "test", recovering = true)
            val replay = runBlocking { graph.switchOver(sent, "phone") } as ServerGraph.Switched.Over
            assertEquals(62L, replay.answer.revision)
            assertFalse(graph.backend.writable)
            Recovery.verify(graph)
            val id = graph.queue.add(PcWork.PC, WorkPayload("example", prompt = "", schema = JsonObject(emptyMap())), true, emptyList(), 0)
            assertFailsWith<IllegalStateException> { Recovery.verify(graph) }
            graph.queue.failed(id, "reconciled", 1)
            Recovery.verify(graph)
            graph.backend.keep("school.json", 1, "{}")
            assertFailsWith<IllegalStateException> { Recovery.verify(graph) }
            runBlocking { graph.stopForATest() }
        }
    }
}
