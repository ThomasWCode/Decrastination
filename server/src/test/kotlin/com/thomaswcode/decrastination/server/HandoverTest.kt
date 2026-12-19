package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.OutboxState
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SyncState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.net.HttpResponse
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.DeviceToken
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.Replica
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.ReadSchoolMail
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.tasks.TasksHarness
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject

/** A point-in-time SQLite copy and a phone's own stores. Only the in-process Ktor test application handles requests. */
class HandoverTest {
    private val root = Files.createTempDirectory("handover").toFile()
    private val original = File(root, "before").apply { mkdir() }
    private val restored = File(root, "after").apply { mkdir() }
    private val phone = TasksHarness().apply { clock.time = System.currentTimeMillis() }
    private val seed = File(phone.dir, "switch-seed.json")
    private val cipher = MasterKeyCipher(Base64.getEncoder().encodeToString(ByteArray(32) { 3 }))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @AfterTest
    fun clean() {
        phone.close()
        root.deleteRecursively()
    }

    private object Offline : GitHub {
        override fun authorizeUrl(state: String, challenge: String): String = error("No external sign-in")
        override fun userId(code: String, verifier: String): Long = error("No external sign-in")
    }

    /** Lose a request before dispatch, a successful reply after commit, or return an earlier state once. */
    private class Wire(val client: HttpClient) : Http {
        var before: String? = null
        var after: String? = null
        var stale: String? = null

        override fun get(url: String, headers: Map<String, String>): HttpResponse = runBlocking {
            val path = url.substringAfter("/api/")
            if (path.startsWith("state?")) stale?.let {
                stale = null
                return@runBlocking HttpResponse(200, it)
            }
            val result = client.get("/api/$path") { for ((name, value) in headers) header(name, value) }
            HttpResponse(result.status.value, result.bodyAsText())
        }

        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse = runBlocking {
            val path = url.substringAfter("/api/")
            if (before == path) {
                before = null
                throw IOException("Stopped before dispatch")
            }
            val result = client.post("/api/$path") {
                for ((name, value) in headers) header(name, value)
                setBody(body)
            }
            val text = result.bodyAsText()
            if (after == path && result.status == HttpStatusCode.OK) {
                after = null
                throw IOException("Stopped after commit")
            }
            HttpResponse(result.status.value, text)
        }
    }

    private inner class Host(val graph: ServerGraph, val wire: Wire, val sessions: Sessions) {
        val replica = Replica(phone.stores, wire, phone.clock, "test", { CalendarRead() }, phone.commands, seedFile = seed)
        val db get() = graph.db
        val titles get() = graph.stores.tasks.value.tasks.map { it.title }
        val client get() = wire.client

        suspend fun state(token: DeviceToken, protocol: Int) = client.get("/api/state?since=0") {
            bearerAuth(token.token)
            header(Protocol.HEADER, protocol.toString())
        }

        /** Both modes through the same website route, with a real session and a made-up command. */
        suspend fun web(writable: Boolean) {
            val cookie = "session=" + sessions.start()
            val work = client.get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }
            assertEquals(HttpStatusCode.OK, work.status)
            val form = json.parseToJsonElement(work.bodyAsText()).jsonObject["form"]
            assertEquals(writable, form != null && form != JsonNull)
            val command = Command("site", phone.clock.now(), SaveOwnTask("site", OwnTask("Before the copy")))
            val result = client.post("/api/commands") {
                header(HttpHeaders.Cookie, cookie)
                header("X-Requested-With", "test")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(CommandBatch(listOf(command))))
            }
            assertEquals(if (writable) HttpStatusCode.OK else HttpStatusCode.Conflict, result.status)
            if (writable) assertEquals(Outcome.APPLIED, json.decodeFromString<List<Outcome>>(result.bodyAsText()).single().state)
        }

        fun workRows(): Int = db.read { c ->
            c.createStatement().use { q -> q.executeQuery("SELECT COUNT(*) FROM work").use { it.next(); it.getInt(1) } }
        }
    }

    /** Closing the graph and database between phases catches any reliance on a previous process's in-memory state. */
    private fun host(folder: File, recovering: Boolean = false, exercise: suspend Host.() -> Unit) {
        Database(File(folder, "state.db").path).use { db ->
            if (recovering) Recovery.checkCopy(db, folder, cipher)
            val graph = ServerGraph(db, folder, cipher, "test", http = Http { _, _, _ -> error("No network") }, recovering = recovering)
            val sessions = Sessions(db, 1)
            try {
                testApplication {
                    application {
                        if (recovering) recoveryApi(graph) else api(Web(graph, Offline, sessions, secure = false))
                    }
                    startApplication()
                    val host = Host(graph, Wire(client), sessions)
                    withContext(Dispatchers.IO) { host.exercise() }
                }
            } finally {
                runBlocking { graph.stopForATest() }
            }
        }
    }

    @Test
    fun `a restored server takes the newer phone safely across two interruptions and a lost job acknowledgement`() {
        host(original) {
            web(writable = false)
            assertTrue(titles.isEmpty())
            db.setMeta("mode", ServerGraph.COMMANDS)
            db.setCredentials("secrets.bin", cipher.encrypt("{}".toByteArray()), 1)
        }
        lateinit var token: DeviceToken
        lateinit var worker: DeviceToken
        lateinit var pending: Command
        val expected = listOf("Before the copy", "Newer", "Waiting")
        host(original) {
            web(writable = true)
            token = assertNotNull(graph.devices.claim(DeviceClaim(graph.devices.pair().code, "phone")))
            worker = assertNotNull(graph.devices.claim(DeviceClaim(graph.devices.pair(Devices.WORKER).code, "worker")))
            phone.stores.secrets.put(Secret.DeviceToken, token.token)
            phone.stores.sync.update { it.copy(mode = SyncState.COMMANDS, server = "https://server.example") }
            assertTrue(replica.upload())
            val old = state(token, Protocol.VERSION - 1)
            assertEquals(HttpStatusCode.OK, old.status)
            val older = old.bodyAsText()
            assertEquals(HttpStatusCode.Conflict, state(token, Protocol.VERSION - 2).status)
            db.transactionless { c ->
                c.prepareStatement("VACUUM INTO ?").use { it.setString(1, File(restored, "state.db").path); it.execute() }
            }
            assertTrue(phone.commands.act(SaveOwnTask("newer", OwnTask("Newer"))))
            assertTrue(replica.upload())
            val revision = phone.stores.sync.value.minimum
            wire.stale = older
            assertFalse(replica.upload())
            assertNull(wire.stale)
            assertEquals(revision, phone.stores.sync.value.minimum)
            assertEquals(expected.take(2), phone.stores.tasks.value.tasks.map { it.title })
            assertTrue(phone.commands.act(SaveOwnTask("waiting", OwnTask("Waiting"))))
            pending = phone.stores.outbox.value.commands.single()
            wire.after = "commands/checked-tasks"
            assertFalse(replica.upload())
            assertNull(wire.after)
            assertEquals(expected, titles)
            assertEquals(pending, phone.stores.outbox.value.commands.single())
        }

        Database(File(restored, "state.db").path).use { db ->
            Recovery.checkCopy(db, restored, cipher)
            assertTrue(db.currentRevision() < phone.stores.sync.value.minimum)
            Recovery.prepare(db)
        }
        val morning = phone.clock.now()
        var switchId = ""
        host(restored, recovering = true) {
            assertEquals(listOf(expected.first()), titles)
            assertEquals(HttpStatusCode.NotFound, state(token, Protocol.VERSION - 1).status)
            assertEquals(HttpStatusCode.NotFound, client.get("/api/views/work").status)
            assertFalse(replica.upload())
            assertFalse(replica.mirrorAgain())
            assertFalse(replica.reconciled("wrong"))
            assertEquals(pending, phone.stores.outbox.value.commands.single())
            assertEquals(expected, phone.stores.tasks.value.tasks.map { it.title })
            // The offline copy has the effect already. Reconcile only that id before a full seed.
            val copy = File(root, "phone-before")
            assertTrue(phone.dir.copyRecursively(copy))
            val saved = File(copy, "tasks.json").readText()
            val waiting = json.decodeFromString<OutboxState>(File(copy, "outbox.json").readText())
            assertEquals(expected, json.decodeFromString<TaskState>(saved).tasks.map { it.title })
            assertEquals(pending, waiting.commands.single())
            assertEquals("waiting", (pending.action as SaveOwnTask).sourceId)
            assertTrue(replica.reconciled(pending.id))
            assertTrue(replica.mirrorAgain())
            assertTrue(replica.upload())
            assertEquals(Protocol.hash(saved), graph.backend.hashes()["tasks.json"])
            wire.before = "stores/switch"
            assertNotNull(replica.switchOver(backup = { saved == phone.stores.tasks.text() }, ran = mapOf("morning" to morning)))
            assertNull(wire.before)
            assertEquals(SyncState.MIRROR, graph.mode)
            switchId = assertNotNull(phone.stores.sync.value.switching)
            assertTrue(seed.isFile)
            assertEquals(0, workRows())
        }

        var switchedAt = 0L
        lateinit var ask: Command
        host(restored, recovering = true) {
            assertEquals(SyncState.MIRROR, graph.mode)
            assertEquals(switchId, json.decodeFromString<SyncState>(File(phone.dir, "sync.json").readText()).switching)
            assertEquals(expected, titles)
            wire.after = "stores/switch"
            assertFalse(replica.upload())
            assertNull(wire.after)
            assertEquals(switchId, phone.stores.sync.value.switching)
            assertEquals(SyncState.COMMANDS, graph.mode)
            switchedAt = db.currentRevision()
            Recovery.verify(graph)
            phone.commands.act(ReadSchoolMail)
            ask = phone.stores.outbox.value.commands.single()
        }
        host(restored, recovering = true) {
            Recovery.verify(graph)
            assertFalse(replica.upload(), "The switch can be acknowledged but job commands remain blocked")
            assertNull(phone.stores.sync.value.switching)
            assertFalse(seed.exists())
            assertEquals(switchedAt, db.currentRevision())
            assertEquals(switchedAt, phone.stores.sync.value.seedRevision)
            assertEquals(morning.toString(), db.meta("job:morning"))
            assertEquals(ask, phone.stores.outbox.value.commands.single())
            assertEquals(0, workRows())
            Recovery.verify(graph)
        }

        var doneAt = 0L
        host(restored) {
            wire.after = "commands/checked"
            assertFalse(replica.upload())
            assertNull(wire.after)
            assertEquals(ask, phone.stores.outbox.value.commands.single())
            assertEquals(ask, json.decodeFromString<OutboxState>(File(phone.dir, "outbox.json").readText()).commands.single())
            withTimeout(10_000) { while (!graph.queue.any(MailWork.SCHOOL_MAIL)) delay(10) }
            val job = assertNotNull(graph.mail.forPc(worker.id))
            assertEquals(MailWork.SCHOOL_MAIL, job.kind)
            val answer = """{"signedIn":true,"read":true,"why":"","conversations":[]}"""
            assertTrue(graph.mail.answered(job.id, worker.id, WorkAnswer(true, answer, claim = job.claim)))
            assertNull(graph.stores.needs.value.school.askedAt)
            assertNotNull(graph.stores.needs.value.school.readAt)
            assertEquals(1, workRows())
            doneAt = db.currentRevision()
        }
        host(restored) {
            assertTrue(replica.upload())
            assertTrue(phone.stores.outbox.value.commands.isEmpty())
            assertEquals(expected, phone.stores.tasks.value.tasks.map { it.title })
            assertEquals(expected, titles)
            assertNull(phone.stores.needs.value.school.askedAt)
            assertNotNull(phone.stores.needs.value.school.readAt)
            // A supported older phone retries the same id on the original route after the job has finished.
            val retry = client.post("/api/commands") {
                bearerAuth(token.token)
                header(Protocol.HEADER, (Protocol.VERSION - 1).toString())
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(CommandBatch(listOf(ask))))
            }
            assertEquals(HttpStatusCode.OK, retry.status)
            val receipt = json.decodeFromString<List<Outcome>>(retry.bodyAsText()).single()
            assertEquals(ask.id, receipt.id)
            assertEquals(Outcome.APPLIED, receipt.state)
            assertEquals(doneAt, db.currentRevision())
            assertEquals(doneAt, phone.stores.sync.value.revision)
            assertNull(graph.stores.needs.value.school.askedAt)
            assertEquals(1, workRows())
            assertNull(graph.mail.forPc(worker.id))
        }
    }
}
