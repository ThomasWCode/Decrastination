package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.DayMark
import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WhatsAppDays
import com.thomaswcode.decrastination.core.WhatsAppMessage
import com.thomaswcode.decrastination.data.Backups
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.ImportResult
import com.thomaswcode.decrastination.data.RestoreControls
import com.thomaswcode.decrastination.data.SpendingControls
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.messages.HeardBatch
import com.thomaswcode.decrastination.messages.MessageBatch
import com.thomaswcode.decrastination.messages.MessageDay
import com.thomaswcode.decrastination.messages.MessagesHeld
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sync.DeviceLine
import com.thomaswcode.decrastination.sync.DeviceToken
import com.thomaswcode.decrastination.sync.PairingCode
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.PushTried
import com.thomaswcode.decrastination.sync.SeedAnswer
import com.thomaswcode.decrastination.sync.SeedBatch
import com.thomaswcode.decrastination.sync.ServerVersion
import com.thomaswcode.decrastination.sync.StoreText
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.felix.PcJob
import com.thomaswcode.decrastination.views.Asked
import com.thomaswcode.decrastination.views.FilesView
import com.thomaswcode.decrastination.views.SettingsView
import com.thomaswcode.decrastination.views.SwitchesView
import com.thomaswcode.decrastination.views.TaskView
import com.thomaswcode.decrastination.views.WorkView
import io.ktor.client.plugins.sse.SSE as ClientSSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.setCookie
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.util.cio.ChannelWriteException
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeStringUtf8
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

class ApiTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** GitHub as a test has it: whoever signs in is [who]. */
    private class FakeGitHub(var who: Long?) : GitHub {
        var verifier: String? = null

        override fun authorizeUrl(state: String, challenge: String) = "https://github.example/login?state=$state&challenge=$challenge"

        override fun userId(code: String, verifier: String): Long? = who.also { this.verifier = verifier }
    }

    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val db = Database(":memory:")

    /** Firebase as these tests have it: what it took, by id. */
    private val firebase: MutableList<Pair<String, Long>> = Collections.synchronizedList(mutableListOf())
    private val dataDir = Files.createTempDirectory("api").toFile()
    /** Each ask to read a phone's sources, by where it went. */
    private val reads: MutableList<Pair<String, List<String>>> = Collections.synchronizedList(mutableListOf())
    private val graph = ServerGraph(
        db, dataDir, Plain, "test",
        phoneSender = object : PhonePushes.Sender {
            override fun send(fid: String, revision: Long) = firebase.add(fid to revision)

            override fun read(fid: String, sources: List<String>) = reads.add(fid to sources)
        },
    )
    private val github = FakeGitHub(ALLOWED)
    private val web = Web(graph, github, Sessions(db, ALLOWED), secure = false)

    @AfterTest
    fun closeServer() {
        db.close()
        dataDir.deleteRecursively()
    }

    private fun server(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { api(web) }
        block()
    }

    private fun ApplicationTestBuilder.plain(): HttpClient = createClient { followRedirects = false }

    /** Through the whole sign-in: its session cookie, ready to send. */
    private suspend fun ApplicationTestBuilder.signIn(): String {
        val client = plain()
        val start = client.get("/api/auth/github")
        assertEquals(HttpStatusCode.Found, start.status)
        val cookie = start.setCookie().single { it.name == "oauth" }
        val state = start.headers[HttpHeaders.Location]!!.substringAfter("state=").substringBefore("&")
        val back = client.get("/api/auth/callback?code=c&state=$state") { header(HttpHeaders.Cookie, "oauth=${cookie.value}") }
        assertEquals(HttpStatusCode.Found, back.status, back.bodyAsText())
        return "session=" + back.setCookie().single { it.name == "session" }.value
    }

    private suspend fun ApplicationTestBuilder.paired(): DeviceToken {
        val code = json.decodeFromString<PairingCode>(plain().post("/api/devices/pair") { header(HttpHeaders.Cookie, signIn()); header("X-Requested-With", "test") }.bodyAsText())
        val claim = plain().post("/api/devices/claim") {
            contentType(ContentType.Application.Json)
            setBody("""{"code":"${code.code}","name":"the phone"}""")
        }
        assertEquals(HttpStatusCode.OK, claim.status, claim.bodyAsText())
        return json.decodeFromString(claim.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.seed(token: String, stores: List<StoreText>): HttpResponse = plain().post("/api/stores/seed") {
        bearerAuth(token)
        header(Protocol.HEADER, Protocol.VERSION.toString())
        contentType(ContentType.Application.Json)
        setBody(json.encodeToString(SeedBatch("Europe/London", "5.0.0", stores)))
    }

    /** Every store of the shape now, as a phone would send them. */
    private fun shape(): List<StoreText> {
        val dir = Fixtures.storeShapes().last()
        return dir.listFiles()!!.filter { it.name in setOf("tasks.json", "settings.json", "session.json", "log.json", "instructions.json", "school.json", "model.json", "learning.json") }
            .map { file -> StoreText(file.name, JsonStore.json.parseToJsonElement(file.readText()).let { 1 }, file.readText()) }
    }

    @Test
    fun `the event stream says the revision it's at at once, then each new one`() = server {
        val session = signIn()
        val phone = paired()
        val events = createClient { install(ClientSSE) }
        withTimeout(10_000) {
            events.sse("/api/events", request = { header(HttpHeaders.Cookie, session) }) {
                val heard = mutableListOf<String>()
                incoming.filter { it.event == "revision" }.take(2).collect { event ->
                    heard += event.data.orEmpty()
                    if (heard.size == 1) seed(phone.token, listOf(StoreText("school.json", 1, """{"version":1}""")))
                }
                assertEquals(listOf("0", "1"), heard.toList())
            }
        }
    }

    @Test
    fun `a client gone mid-answer is no failure on the log, as that's how an event stream ends, and anything else still is`() = testApplication {
        val said = Collections.synchronizedList(mutableListOf<String>())
        val sink = Log.sink
        Log.sink = Log.Sink { _, _, message, _ -> said += message }
        try {
            application {
                api(web)
                routing {
                    get("/gone") { throw ChannelWriteException("made up", IOException("made up")) }
                    get("/broken") { error("made up") }
                }
            }
            client.get("/gone")
            assertEquals(emptyList(), said.filter { "A request failed" in it })
            assertEquals(HttpStatusCode.InternalServerError, client.get("/broken").status)
            assertEquals(1, said.count { "A request failed" in it })
        } finally {
            Log.sink = sink
        }
    }

    @Test
    fun `a store of an older shape stays as the phone sent it, read up to date, and costs one write`() = server {
        val phone = paired()
        val old = Fixtures.file("stores").resolve("2026-10-30-4.10.0/learning.json").readText()
        val store = StoreText("learning.json", versionOf(old), old)
        assertTrue(store.version < graph.stores.learning.value.version, "this fixture should be of an older shape")
        val answer = json.decodeFromString<SeedAnswer>(seed(phone.token, listOf(store)).bodyAsText())
        assertEquals(Protocol.hash(old), answer.holds["learning.json"], "the hash is of what was sent, or the phone sends it again")
        assertEquals(1L, answer.revision)
        val again = json.decodeFromString<SeedAnswer>(seed(phone.token, listOf(store)).bodyAsText())
        assertEquals(1L, again.revision)
        assertEquals(1, db.transactionless { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM store_history WHERE name = 'learning.json'").use { it.next(); it.getInt(1) } } })
    }

    @Test
    fun `a phone can't list or revoke devices`() = server {
        val phone = paired()
        fun HttpRequestBuilder.asPhone() {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        assertEquals(HttpStatusCode.Forbidden, plain().get("/api/devices") { asPhone() }.status)
        assertEquals(HttpStatusCode.Forbidden, plain().delete("/api/devices/${phone.id}") { asPhone() }.status)
    }

    /** A PC's worker paired, as the website's page pairs one: by a code asked for with its kind. */
    private suspend fun ApplicationTestBuilder.pairedWorker(): DeviceToken {
        val code = json.decodeFromString<PairingCode>(plain().post("/api/devices/pair?kind=worker") { header(HttpHeaders.Cookie, signIn()); header("X-Requested-With", "test") }.bodyAsText())
        val claim = plain().post("/api/devices/claim") {
            contentType(ContentType.Application.Json)
            setBody("""{"code":"${code.code}","name":"the PC"}""")
        }
        assertEquals(HttpStatusCode.OK, claim.status, claim.bodyAsText())
        return json.decodeFromString(claim.bodyAsText())
    }

    /** The job a poll's answer holds, or null where it holds none. */
    private fun jobOf(answer: String): JsonObject? = json.parseToJsonElement(answer).jsonObject["job"] as? JsonObject

    @Test
    fun `the PC's worker takes jobs and answers them, and its token opens nothing a phone's does`() = server {
        graph.commandsForATest()
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val phone = paired()
        val pc = pairedWorker()
        suspend fun poll(token: String, body: String = "{}") = plain().post("/api/worker/poll") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        // No job waits: it's there, and told so with none. It sends no protocol version, as it speaks none of the phone's.
        assertNull(jobOf(poll(pc.token).bodyAsText()))
        assertTrue(graph.mail.pcThere())
        assertTrue(graph.stores.needs.value.pc.there)
        // The school's mail queued for it: none while it's busy, then taken once, with what to run and nothing of what it's about.
        graph.mail.schoolDue()
        assertNull(jobOf(poll(pc.token, """{"busy":true}""").bodyAsText()))
        val job = assertNotNull(jobOf(poll(pc.token).bodyAsText()))
        assertEquals(MailWork.SCHOOL_MAIL, job.getValue("kind").jsonPrimitive.content)
        assertEquals("true", job.getValue("chrome").toString())
        assertFalse("about" in job)
        assertNull(jobOf(poll(pc.token).bodyAsText()))
        val id = job.getValue("id").jsonPrimitive.content
        suspend fun answer(token: String, job: String) = plain().post("/api/worker/jobs/$job") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody("""{"ok":true,"answer":"{\"signedIn\":true,\"read\":true,\"why\":\"\",\"conversations\":[]}","seconds":30}""")
        }
        assertEquals(HttpStatusCode.NoContent, answer(pc.token, id).status)
        assertNotNull(graph.stores.needs.value.school.readAt)
        // Answered already, or never its: not this worker's to answer.
        assertEquals(HttpStatusCode.NotFound, answer(pc.token, id).status)
        assertEquals(HttpStatusCode.NotFound, answer(pc.token, "no-such-job").status)
        // A phone and the website take no jobs; the worker reads no state, sends no command, and pairs nothing.
        assertEquals(HttpStatusCode.Forbidden, plain().post("/api/worker/poll") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()); contentType(ContentType.Application.Json); setBody("{}") }.status)
        assertEquals(HttpStatusCode.Forbidden, plain().post("/api/worker/poll") { header(HttpHeaders.Cookie, signIn()); header("X-Requested-With", "test"); contentType(ContentType.Application.Json); setBody("{}") }.status)
        for (path in listOf("/api/state", "/api/views/work", "/api/devices")) {
            assertEquals(HttpStatusCode.Forbidden, plain().get(path) { bearerAuth(pc.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.status, path)
        }
        assertEquals(HttpStatusCode.Forbidden, plain().post("/api/commands") { bearerAuth(pc.token); header(Protocol.HEADER, Protocol.VERSION.toString()); contentType(ContentType.Application.Json); setBody("""{"commands":[]}""") }.status)
        assertEquals(HttpStatusCode.Forbidden, plain().post("/api/devices/pair") { bearerAuth(pc.token) }.status)
        // What's listed says which each is, and the worker's being there is no word of the phone.
        val listed = json.decodeFromString<List<DeviceLine>>(plain().get("/api/devices") { header(HttpHeaders.Cookie, signIn()) }.bodyAsText())
        assertEquals(listOf("phone", "worker"), listed.map { it.kind })
        assertEquals(listed.single { it.kind == "phone" }.lastSeenAt, graph.devices.lastSeen())
        assertEquals(listed.single { it.kind == "worker" }.lastSeenAt, graph.devices.workerSeen())
    }

    /** The switches changed ([body]) from the website, under [cookie], or from a [phone]. */
    private suspend fun ApplicationTestBuilder.switch(body: String, cookie: String? = null, phone: DeviceToken? = null): SwitchesView {
        val answer = plain().post("/api/switches") {
            if (phone != null) {
                bearerAuth(phone.token)
                header(Protocol.HEADER, Protocol.VERSION.toString())
            } else {
                header(HttpHeaders.Cookie, cookie ?: signIn())
                header("X-Requested-With", "test")
            }
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        return json.decodeFromString(answer.bodyAsText())
    }

    /** A poll of the PC's worker [pc]'s: its answer. */
    private suspend fun ApplicationTestBuilder.poll(pc: DeviceToken, busy: Boolean = false): String = plain().post("/api/worker/poll") {
        bearerAuth(pc.token)
        contentType(ContentType.Application.Json)
        setBody("""{"busy":$busy}""")
    }.bodyAsText()

    /** The job a poll's answer says to stop, if any (D-189). */
    private fun stopOf(answer: String): String? = (json.parseToJsonElement(answer).jsonObject["stop"] as? JsonPrimitive)?.contentOrNull

    /** The PC's worker [pc]'s answer to job [id]: whether it was taken. */
    private suspend fun ApplicationTestBuilder.answered(pc: DeviceToken, id: String): HttpStatusCode = plain().post("/api/worker/jobs/$id") {
        bearerAuth(pc.token)
        contentType(ContentType.Application.Json)
        setBody("""{"ok":true,"answer":"{\"signedIn\":true,\"read\":true,\"why\":\"\",\"conversations\":[]}","seconds":30}""")
    }.status

    /** The server applying commands, Claude on, the PC's worker there with the school's mail taken: the worker and the job's id. */
    private suspend fun ApplicationTestBuilder.pcAtWork(): Pair<DeviceToken, String> {
        graph.commandsForATest()
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val pc = pairedWorker()
        assertNull(jobOf(poll(pc)))
        graph.mail.schoolDue()
        val job = assertNotNull(jobOf(poll(pc)))
        return pc to job.getValue("id").jsonPrimitive.content
    }

    @Test
    fun `authenticated state and setup report only whether each server sign-in is complete`() = server {
        graph.commandsForATest()
        graph.setCredentials(mapOf("GmailAddress" to "mail@example.org", "GmailAppPassword" to "synthetic-password", "PowerPlannerPassword" to "synthetic-password"))
        val phone = paired()
        for (path in listOf("/api/state", "/api/views/setup")) {
            val body = plain().get(path) {
                bearerAuth(phone.token)
                header(Protocol.HEADER, Protocol.VERSION.toString())
            }.bodyAsText()
            val keys = json.parseToJsonElement(body).jsonObject.getValue("keys").jsonObject
            assertEquals(mapOf("claude" to "false", "gmail" to "true", "powerPlanner" to "false"), keys.mapValues { it.value.jsonPrimitive.content })
            assertFalse("mail@example.org" in body || "synthetic-password" in body)
        }
    }

    @Test
    fun `asleep, the box answers a phone and the website only at the switches, and woken it answers again (Q211)`() = server {
        graph.commandsForATest()
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val cookie = signIn()
        val phone = paired()
        val pc = pairedWorker()
        assertNull(jobOf(poll(pc)))
        assertTrue(switch("""{"asleep":true}""", cookie).asleep)
        // All else is refused, saying why, the phone's and the website's alike; the switches aren't, from either.
        val work = plain().get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.ServiceUnavailable, work.status)
        assertTrue(ASLEEP in work.bodyAsText())
        assertEquals(HttpStatusCode.ServiceUnavailable, plain().get("/api/state") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.status)
        val read = plain().get("/api/switches") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }
        assertTrue(json.decodeFromString<SwitchesView>(read.bodyAsText()).asleep)
        // The worker can hear a stop. Its poll does not update presence, ask a question or grant file access.
        db.transaction { c -> c.createStatement().use { it.executeUpdate("UPDATE devices SET last_seen_at = 1 WHERE kind = 'worker'") } }
        assertNull(jobOf(poll(pc)))
        assertEquals(1L, graph.devices.workerSeen())
        assertEquals(HttpStatusCode.ServiceUnavailable, plain().post("/api/worker/asks") { bearerAuth(pc.token) }.status)
        assertEquals(HttpStatusCode.ServiceUnavailable, plain().get("/api/worker/files/a") { bearerAuth(pc.token) }.status)
        assertEquals(HttpStatusCode.ServiceUnavailable, plain().post("/api/devices/claim") {}.status)
        assertEquals(1L, graph.devices.workerSeen())
        // R2 switched off while it sleeps. The request isn't proof that the host has stopped the stream.
        val requested = switch("""{"r2":false}""", cookie)
        assertFalse(requested.r2)
        assertTrue("No recent reading" in assertNotNull(requested.r2Status))
        assertTrue(File(dataDir, Switches.R2_OFF).exists())
        assertTrue(switch("""{"r2":true}""", phone = phone).r2)
        assertFalse(File(dataDir, Switches.R2_OFF).exists())
        // Woken from the phone, all's answered again, and the job's given.
        assertFalse(switch("""{"asleep":false}""", phone = phone).asleep)
        assertEquals(HttpStatusCode.OK, plain().get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }.status)
        graph.mail.schoolDue()
        assertNotNull(jobOf(poll(pc)))
    }

    @Test
    fun `a reply to work let finish waits on the PC while asleep and can resume after sign-out`() = server {
        val (pc, id) = pcAtWork()
        val cookie = signIn()
        assertTrue(switch("""{"asleep":true,"running":"finish"}""", cookie).asleep)
        assertEquals(HttpStatusCode.ServiceUnavailable, answered(pc, id))
        assertNotNull(graph.queue.taken(id, pc.id))
        assertEquals(HttpStatusCode.OK, plain().post("/api/auth/logout") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }.status)
        assertTrue(graph.switches.asleep)
        assertEquals(HttpStatusCode.Unauthorized, plain().get("/api/switches") { header(HttpHeaders.Cookie, cookie) }.status)
        assertFalse(switch("""{"asleep":false}""", signIn()).asleep)
        assertEquals(HttpStatusCode.NoContent, answered(pc, id))
    }

    @Test
    fun `import keeps running work until the switch confirms both controls`() = server {
        val (pc, id) = pcAtWork()
        val cookie = signIn()
        graph.stores.settings.update { it.copy(aiMonthlyCapUsd = 4) }
        val source = assertNotNull(Backups.decode(assertNotNull(graph.backup()), graph.stores.shapes))
        val text = Backups.encode(source.copy(settings = source.settings.copy(aiEnabled = false, aiMonthlyCapUsd = null)))
        val response = plain().post("/api/backup/import/keep-controls") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
            contentType(ContentType.Application.OctetStream)
            setBody(text.encodeToByteArray())
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val preview = assertNotNull(json.decodeFromString<ImportResult>(response.bodyAsText()).controls)
        assertEquals(SpendingControls(true, 4), preview.current)
        assertEquals(SpendingControls(false, null), preview.saved)
        val restore = json.encodeToString(RestoreControls.serializer(), preview)
        assertTrue(switch("""{"restore":$restore}""", cookie).ask)
        assertEquals(preview.current, SpendingControls(graph.stores.settings.value))
        assertFalse(switch("""{"restore":$restore,"running":"finish"}""", cookie).ask)
        assertEquals(preview.saved, SpendingControls(graph.stores.settings.value))
        assertNull(stopOf(poll(pc, busy = true)))
        assertEquals(HttpStatusCode.NoContent, answered(pc, id))
        assertNotNull(switch("""{"restore":$restore}""", cookie).problem, "stale preview")
    }

    @Test
    fun `Claude switched off while the PC's job runs asks first, and let finish its answer's taken (D-189)`() = server {
        val (pc, id) = pcAtWork()
        val cookie = signIn()
        val asked = switch("""{"claude":false}""", cookie)
        assertTrue(asked.ask)
        assertTrue(asked.claude, "nothing's changed till you say")
        assertEquals(listOf("Your PC: reading school mail"), asked.running.map { it.words })
        // The box put to sleep asks it too.
        assertTrue(switch("""{"asleep":true}""", cookie).ask)
        assertFalse(graph.switches.asleep)
        val finished = switch("""{"claude":false,"running":"finish"}""", cookie)
        assertFalse(finished.claude)
        assertFalse(finished.ask)
        assertFalse(graph.stores.settings.value.aiEnabled)
        // No stop, no new job while Claude's off; and its answer is taken.
        val polled = poll(pc, busy = true)
        assertNull(stopOf(polled))
        assertNull(jobOf(polled))
        assertEquals(HttpStatusCode.NoContent, answered(pc, id))
        // With Claude off, nothing's asked: the box sleeps at once.
        assertTrue(switch("""{"asleep":true}""", cookie).asleep)
    }

    @Test
    fun `what's let finish can still be cut off, all off asking again while it runs (D-189)`() = server {
        val (pc, id) = pcAtWork()
        val cookie = signIn()
        assertTrue(switch("""{"claude":false,"running":"finish"}""", cookie).finishing, "the PC's job is said as let finish, with its Cut")
        val all = """{"claude":false,"asleep":true,"r2":false}"""
        val asked = switch(all, cookie)
        assertTrue(asked.ask)
        assertFalse(asked.asleep, "nothing's changed till you say")
        val cut = switch(all.dropLast(1) + ""","running":"cut"}""", cookie)
        assertTrue(cut.asleep)
        assertEquals(id, stopOf(poll(pc, busy = true)))
        assertEquals(HttpStatusCode.NotFound, answered(pc, id))
        assertEquals(HttpStatusCode.NoContent, plain().post("/api/worker/jobs/$id") {
            bearerAuth(pc.token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(WorkAnswer(false, ended = true, claim = graph.queue.claim(pc.id))))
        }.status)
        assertNull(stopOf(poll(pc)))
        assertTrue(graph.switches.asleep)
        assertTrue(switch("""{"r2":true}""", cookie).r2)
    }

    @Test
    fun `a cut waits for the matching acknowledgement before ordinary work can run again (D-189)`() = server {
        val (pc, id) = pcAtWork()
        val cookie = signIn()
        val cut = switch("""{"claude":false,"running":"cut"}""", cookie)
        assertFalse(cut.claude)
        assertTrue(cut.running.single().words.startsWith("Stopping"))
        assertFalse(cut.finishing)
        val told = poll(pc, busy = true)
        assertEquals(id, stopOf(told))
        assertNull(jobOf(told))
        // A lost reply, idle poll and an old worker's answer are no proof it stopped.
        assertEquals(id, stopOf(poll(pc, busy = true)))
        assertEquals(id, stopOf(poll(pc)))
        assertEquals(id, stopOf(poll(pc, busy = true)))
        assertEquals(HttpStatusCode.NotFound, answered(pc, id))
        assertTrue(switch("""{"claude":true}""", cookie).claude)
        assertNull(jobOf(poll(pc)))
        suspend fun ended(claim: String) = plain().post("/api/worker/jobs/$id") {
            bearerAuth(pc.token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(WorkAnswer(false, ended = true, claim = claim)))
        }.status
        assertEquals(HttpStatusCode.NotFound, ended("stale"))
        val claim = assertNotNull(graph.queue.claim(pc.id))
        assertEquals(HttpStatusCode.NoContent, ended(claim))
        assertNull(stopOf(poll(pc, busy = true)))
        assertEquals(id, assertNotNull(jobOf(poll(pc))).getValue("id").jsonPrimitive.content)
        assertEquals(HttpStatusCode.NotFound, ended(claim), "the previous claim can't settle this one")
    }

    @Test
    fun `a worker isn't given a job while the server mirrors, and a code is a phone's unless asked for a worker`() = server {
        val pc = pairedWorker()
        val polled = plain().post("/api/worker/poll") { bearerAuth(pc.token); contentType(ContentType.Application.Json); setBody("{}") }
        assertEquals(HttpStatusCode.OK, polled.status)
        assertNull(jobOf(polled.bodyAsText()))
        assertFalse(graph.stores.needs.value.pc.there, "nothing's written of it while the phone's the one that writes")
        assertNull(graph.devices.lastSeen(), "a worker seen is no phone seen")
        paired()
        assertEquals(listOf("worker", "phone"), graph.devices.list().map { it.kind })
        assertTrue(graph.devices.hasWorker())
    }

    @Test
    fun `a phone keeps where Firebase reaches it, which the website can't, and what isn't a token is refused`() = server {
        val phone = paired()
        fun HttpRequestBuilder.asPhone(body: String) {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertEquals(HttpStatusCode.NoContent, plain().post("/api/devices/push") { asPhone("""{"fid":"cMadeUpFid000000000aaa"}""") }.status)
        assertEquals(HttpStatusCode.BadRequest, plain().post("/api/devices/push") { asPhone("""{"fid":"not one"}""") }.status)
        val website = plain().post("/api/devices/push") {
            header(HttpHeaders.Cookie, signIn())
            header("X-Requested-With", "test")
            contentType(ContentType.Application.Json)
            setBody("""{"fid":"dMadeUpFid000000000bbb"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, website.status)
        val tried = plain().post("/api/devices/push/test") { asPhone("") }
        assertEquals(PushTried(true), json.decodeFromString<PushTried>(tried.bodyAsText()))
        assertEquals(listOf("cMadeUpFid000000000aaa" to db.currentRevision()), firebase.toList(), "the phone's kept, the website's not")
    }

    @Test
    fun `a seed's answer says what the server holds, by hash`() = server {
        val phone = paired()
        val text = """{"version":1}"""
        val answer = json.decodeFromString<SeedAnswer>(seed(phone.token, listOf(StoreText("school.json", 1, text))).bodyAsText())
        assertEquals(Protocol.hash(text), answer.holds["school.json"])
    }

    @Test
    fun `the state's revision is never past a store it doesn't return`() = server {
        val phone = paired()
        seed(phone.token, listOf(StoreText("school.json", 1, """{"version":1}""")))
        val first = graph.state(0)
        assertEquals(1L, first.revision)
        assertEquals(listOf("school.json"), first.stores.map { it.name })
        seed(phone.token, listOf(StoreText("school.json", 1, """{"version":1,"noSchool":[]}""")))
        val next = graph.state(first.revision)
        assertEquals(2L, next.revision)
        assertEquals(listOf("school.json"), next.stores.map { it.name })
        assertEquals(emptyList(), graph.state(next.revision).stores)
    }

    @Test
    fun `the history is let go of by its rule`() = server {
        val phone = paired()
        repeat(SqliteBackend.HISTORY_KEPT + 5) { seed(phone.token, listOf(StoreText("school.json", 1, """{"version":1,"at":$it}"""))) }
        fun rows() = db.transactionless { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM store_history").use { it.next(); it.getInt(1) } } }
        assertEquals(SqliteBackend.HISTORY_KEPT + 5, rows())
        graph.tidy()
        assertEquals(SqliteBackend.HISTORY_KEPT + 5, rows(), "none is old enough yet")
        // Each in an hour of its own, so thinning keeps all of them: only their 30 days lets them go.
        val monthAgo = System.currentTimeMillis() - 31 * 24 * 3_600_000L
        db.transactionless { c -> c.createStatement().use { it.execute("UPDATE store_history SET at = $monthAgo - rowid * 3600000") } }
        graph.tidy()
        assertEquals(SqliteBackend.HISTORY_KEPT, rows())
    }

    @Test
    fun `past a day the history is thinned by its rule to a row an hour`() = server {
        val phone = paired()
        repeat(SqliteBackend.HISTORY_KEPT + 5) { seed(phone.token, listOf(StoreText("school.json", 1, """{"version":1,"at":$it}"""))) }
        fun rows() = db.transactionless { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM store_history").use { it.next(); it.getInt(1) } } }
        // All in one hour two days back: inside the 30 days, past the day kept whole.
        val twoDaysAgo = System.currentTimeMillis() / 3_600_000L * 3_600_000L - 48 * 3_600_000L
        db.transactionless { c -> c.createStatement().use { it.execute("UPDATE store_history SET at = $twoDaysAgo + rowid") } }
        graph.tidy()
        assertEquals(SqliteBackend.HISTORY_KEPT, rows())
    }

    @Test
    fun `health and the version are open, and everything else isn't`() = server {
        assertEquals(HttpStatusCode.OK, plain().get("/api/health").status)
        val version = json.decodeFromString<ServerVersion>(plain().get("/api/version").bodyAsText())
        assertEquals(Protocol.VERSION, version.protocol)
        assertEquals("mirror", version.mode)
        assertTrue("tasks.json" in version.stores)
        for (path in listOf("/api/views/work", "/api/state", "/api/devices")) {
            assertEquals(HttpStatusCode.Unauthorized, plain().get(path).status, path)
        }
    }

    @Test
    fun `sign-in lets the one account in`() = server {
        val cookie = signIn()
        val me = plain().get("/api/me") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        assertTrue("true" in me, me)
        assertNotNull(github.verifier)
        assertEquals(HttpStatusCode.OK, plain().get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }.status)
    }

    @Test
    fun `another account is refused, and gets no session`() = server {
        github.who = 99
        val client = plain()
        val start = client.get("/api/auth/github")
        val cookie = start.setCookie().single { it.name == "oauth" }
        val state = start.headers[HttpHeaders.Location]!!.substringAfter("state=").substringBefore("&")
        val back = client.get("/api/auth/callback?code=c&state=$state") { header(HttpHeaders.Cookie, "oauth=${cookie.value}") }
        assertEquals(HttpStatusCode.Forbidden, back.status)
        assertTrue(back.setCookie().none { it.name == "session" && it.value.isNotEmpty() })
    }

    @Test
    fun `a callback that didn't start here is refused`() = server {
        val back = plain().get("/api/auth/callback?code=c&state=made-up") { header(HttpHeaders.Cookie, "oauth=real.verifier") }
        assertEquals(HttpStatusCode.BadRequest, back.status)
        assertNull(github.verifier)
    }

    @Test
    fun `what changes something needs the header a cross-site form can't send`() = server {
        val cookie = signIn()
        assertEquals(HttpStatusCode.Forbidden, plain().post("/api/devices/pair") { header(HttpHeaders.Cookie, cookie) }.status)
    }

    @Test
    fun `signing out ends the session`() = server {
        val cookie = signIn()
        plain().post("/api/auth/logout") { header(HttpHeaders.Cookie, cookie); header("X-Requested-With", "test") }
        assertEquals(HttpStatusCode.Unauthorized, plain().get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }.status)
    }

    @Test
    fun `a session's cookie lasts a month from its last use, as the session does, and a refused request changes nothing`() = server {
        val cookie = signIn()
        val again = plain().get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }.setCookie().single { it.name == "session" }
        assertEquals(cookie, "session=" + again.value)
        assertEquals((Sessions.LIFE_MS / 1000).toInt(), again.maxAge)
        assertTrue(plain().get("/api/views/work").setCookie().none { it.name == "session" })
        assertTrue(plain().post("/api/devices/pair") { header(HttpHeaders.Cookie, cookie) }.setCookie().none { it.name == "session" }, "what's refused isn't its use")
        assertTrue(plain().get("/api/views/work") { header(HttpHeaders.Cookie, "session=not-a-session") }.setCookie().none { it.name == "session" })
    }

    @Test
    fun `a fault of the box answers a 500, with nothing said of the command, and sent again it lands`() = server {
        val cookie = signIn()
        graph.commandsForATest()
        val batch = CommandBatch(listOf(Command("one", System.currentTimeMillis(), SaveOwnTask("s-Essay", OwnTask(title = "Essay")))))
        suspend fun sent() = plain().post("/api/commands") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CommandBatch.serializer(), batch))
        }
        db.transaction { c -> c.createStatement().use { it.execute("ALTER TABLE store_history RENAME TO store_history_gone") } }
        assertEquals(HttpStatusCode.InternalServerError, sent().status)
        db.transaction { c -> c.createStatement().use { it.execute("ALTER TABLE store_history_gone RENAME TO store_history") } }
        assertEquals(HttpStatusCode.OK, sent().status)
        assertEquals(listOf("Essay"), graph.stores.tasks.value.tasks.map { it.title })
    }

    @Test
    fun `a pairing code works once, and a wrong one not at all`() = server {
        val cookie = signIn()
        val code = json.decodeFromString<PairingCode>(plain().post("/api/devices/pair") { header(HttpHeaders.Cookie, cookie); header("X-Requested-With", "test") }.bodyAsText())
        val wrong = if (code.code == "000000") "000001" else "000000"
        suspend fun claim(with: String) = plain().post("/api/devices/claim") { contentType(ContentType.Application.Json); setBody("""{"code":"$with","name":"p"}""") }
        assertEquals(HttpStatusCode.Forbidden, claim(wrong).status)
        assertEquals(HttpStatusCode.OK, claim(code.code).status)
        assertEquals(HttpStatusCode.Forbidden, claim(code.code).status)
    }

    @Test
    fun `a token is held by its hash, and revoked it's refused`() = server {
        val phone = paired()
        val held = db.transactionless { c -> c.prepareStatement("SELECT token_hash FROM devices").use { q -> q.executeQuery().use { it.next(); it.getString(1) } } }
        assertFalse(held == phone.token)
        assertEquals(Tokens.hash(phone.token), held)
        assertEquals(HttpStatusCode.OK, seed(phone.token, emptyList()).status)
        plain().delete("/api/devices/${phone.id}") { header(HttpHeaders.Cookie, signIn()); header("X-Requested-With", "test") }
        assertEquals(HttpStatusCode.Unauthorized, seed(phone.token, emptyList()).status)
    }

    @Test
    fun `only a phone seeds`() = server {
        val cookie = signIn()
        val answer = plain().post("/api/stores/seed") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(SeedBatch("Europe/London", "x", emptyList())))
        }
        assertEquals(HttpStatusCode.Forbidden, answer.status)
    }

    @Test
    fun `a phone a protocol behind is still heard, one further behind or ahead is told so`() = server {
        val phone = paired()
        suspend fun at(version: Int?) = plain().post("/api/stores/seed") {
            bearerAuth(phone.token)
            version?.let { header(Protocol.HEADER, it.toString()) }
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(SeedBatch("Europe/London", "x", emptyList())))
        }.status
        assertEquals(HttpStatusCode.OK, at(Protocol.VERSION))
        assertEquals(HttpStatusCode.OK, at(Protocol.VERSION - 1))
        assertEquals(HttpStatusCode.Conflict, at(Protocol.VERSION - 2))
        assertEquals(HttpStatusCode.Conflict, at(Protocol.VERSION + 1))
        assertEquals(HttpStatusCode.Conflict, at(null))
    }

    @Test
    fun `a store a phone sends is kept whole, and read back above its revision`() = server {
        val phone = paired()
        val answer = json.decodeFromString<SeedAnswer>(seed(phone.token, listOf(StoreText("school.json", 1, """{"noSchool":[],"halfDays":[]}"""))).bodyAsText())
        assertEquals(1L, answer.revision)
        assertEquals(emptyList(), answer.refused)
        val all = plain().get("/api/state") { header(HttpHeaders.Cookie, signIn()) }.bodyAsText()
        assertTrue("school.json" in all, all)
        val none = plain().get("/api/state?since=1") { header(HttpHeaders.Cookie, signIn()) }.bodyAsText()
        assertFalse("school.json" in none, none)
    }

    @Test
    fun `the same text again takes no revision`() = server {
        val phone = paired()
        val store = StoreText("school.json", 1, """{"noSchool":[],"halfDays":[]}""")
        seed(phone.token, listOf(store))
        assertEquals(1L, json.decodeFromString<SeedAnswer>(seed(phone.token, listOf(store)).bodyAsText()).revision)
    }

    @Test
    fun `a store newer than this build, or one it doesn't keep, is refused and said`() = server {
        val phone = paired()
        val newest = graph.stores.tasks.version
        val answer = json.decodeFromString<SeedAnswer>(
            seed(phone.token, listOf(StoreText("tasks.json", newest + 1, "{}"), StoreText("runtime.json", 1, "{}"), StoreText("secrets.bin", 1, "x"))).bodyAsText(),
        )
        assertEquals(listOf("tasks.json", "runtime.json", "secrets.bin"), answer.refused)
        assertNull(graph.backend.read("tasks.json"))
        assertNull(graph.backend.read("secrets.bin"))
    }

    @Test
    fun `WhatsApp's messages are the phone's alone to send and to ask after, a day at a time`() = server {
        val phone = paired()
        val cookie = signIn()
        fun HttpRequestBuilder.asPhone() {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            contentType(ContentType.Application.Json)
        }
        val message = WhatsAppMessage("1@g.us", "a", false, "2@s.whatsapp.net", 86_400_000, text = "Made up")
        val batch = MessageBatch(listOf(MessageDay(1, listOf(message))))
        val sent = plain().post("/api/messages/days") { asPhone(); setBody(json.encodeToString(batch)) }
        assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
        val heard = HeardMessage("h", "1@g.us", "The group", at = 86_400_000, heardAt = 86_400_000, text = "Made up", by = HeardBy.Screen)
        assertEquals(MessagesHeld(1, WhatsAppDays.whole(listOf(WhatsAppDays.mark(1, listOf(message)))), 86_400_000, 1), json.decodeFromString(plain().post("/api/messages/heard") { asPhone(); setBody(json.encodeToString(HeardBatch(listOf(heard)))) }.bodyAsText()))
        assertEquals(1, json.decodeFromString<MessagesHeld>(plain().get("/api/messages") { asPhone() }.bodyAsText()).count)
        assertEquals(listOf(WhatsAppDays.mark(1, listOf(message))), json.decodeFromString<List<DayMark>>(plain().get("/api/messages/days") { asPhone() }.bodyAsText()))
        // Not a browser's, signed in or not.
        for (path in listOf("/api/messages", "/api/messages/days")) {
            assertEquals(HttpStatusCode.Forbidden, plain().get(path) { header(HttpHeaders.Cookie, cookie) }.status, path)
            assertEquals(HttpStatusCode.Unauthorized, plain().get(path).status, path)
        }
        for (path in listOf("/api/messages/days", "/api/messages/merge", "/api/messages/heard", "/api/messages/clear")) {
            assertEquals(HttpStatusCode.Forbidden, plain().post(path) { header(HttpHeaders.Cookie, cookie); header("X-Requested-With", "test"); contentType(ContentType.Application.Json); setBody("{}") }.status, path)
        }
        for (path in listOf("/api/messages/days", "/api/messages/merge", "/api/messages/heard")) {
            // One that says it's past what a part ever comes to isn't read.
            assertEquals(HttpStatusCode.PayloadTooLarge, plain().post(path) { asPhone(); setBody(TextContent(" ".repeat(16 * 1024 * 1024 + 1), ContentType.Application.Json)) }.status, path)
        }
        assertEquals(1, graph.messages.held().count)
        val merged = MessageBatch(listOf(MessageDay(1, listOf(message.copy(id = "b")))))
        val reply = plain().post("/api/messages/merge") { asPhone(); setBody(json.encodeToString(merged)) }
        assertEquals(HttpStatusCode.OK, reply.status)
        assertEquals(2, json.decodeFromString<MessagesHeld>(reply.bodyAsText()).count)
        assertNull(graph.backend.read("messages.json"), "no store holds them")
        // A phone's reset, in mirror mode too, where no command would reach the server.
        assertEquals(0, json.decodeFromString<MessagesHeld>(plain().post("/api/messages/clear") { asPhone(); setBody("{}") }.bodyAsText()).count)
        assertEquals(MessagesHeld(0, WhatsAppDays.whole(emptyList()), null, 0), graph.messages.held())
    }

    @Test
    fun `the zone a phone says is the server's`() = server {
        val phone = paired()
        plain().post("/api/stores/seed") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(SeedBatch("America/New_York", "x", emptyList())))
        }
        assertEquals("America/New_York", graph.clock.zone().id)
    }

    @Test
    fun `a phone's zone is heard with its pull and with its commands, and a website's isn't`() = server {
        val phone = paired()
        suspend fun pull(zone: String) = plain().get("/api/state") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            header(Protocol.ZONE_HEADER, zone)
        }
        assertEquals(HttpStatusCode.OK, pull("Asia/Tokyo").status)
        assertEquals("Asia/Tokyo", graph.clock.zone().id)
        plain().post("/api/commands") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            header(Protocol.ZONE_HEADER, "America/New_York")
            contentType(ContentType.Application.Json)
            setBody("""{"commands":[]}""")
        }
        assertEquals("America/New_York", graph.clock.zone().id, "before it's turned away in mirror mode, as it's the same either way")
        plain().get("/api/state") {
            header(HttpHeaders.Cookie, signIn())
            header(Protocol.ZONE_HEADER, "Asia/Tokyo")
        }
        assertEquals("America/New_York", graph.clock.zone().id)
    }

    @Test
    fun `a photo's read for the website or a phone, of a size, a JPEG, and not while mirroring`() = server {
        val cookie = signIn()
        val phone = paired()
        suspend fun upload(bytes: ByteArray, signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/photos/tasks") {
            signed()
            contentType(ContentType.Image.JPEG)
            setBody(bytes)
        }
        val website: HttpRequestBuilder.() -> Unit = {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        val byPhone: HttpRequestBuilder.() -> Unit = {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)
        assertEquals(HttpStatusCode.Conflict, upload(jpeg, website).status)
        assertEquals(HttpStatusCode.Conflict, upload(jpeg, byPhone).status)
        graph.commandsForATest()
        assertEquals(HttpStatusCode.UnsupportedMediaType, upload("not a photo".toByteArray(), website).status)
        assertEquals(HttpStatusCode.PayloadTooLarge, upload(ByteArray(4 * 1024 * 1024 + 1), website).status)
        assertEquals(HttpStatusCode.OK, upload(jpeg, website).status, "it's read, with no key saying so")
        // A phone's too, once it sends commands, as Claude's the server's to ask then (D-142).
        assertEquals(HttpStatusCode.OK, upload(jpeg, byPhone).status)
    }

    @Test
    fun `a phone must identify a prepared reset on both command routes`() = server {
        val phone = paired()
        graph.commandsForATest()
        suspend fun post(route: String, prepared: String?, protocol: Int) = plain().post(route) {
            bearerAuth(phone.token)
            header(Protocol.HEADER, protocol.toString())
            header(Protocol.MIN_REVISION, "0")
            if (prepared != null) header(Protocol.PREPARED_RESET, prepared)
            contentType(ContentType.Application.Json)
            setBody("""{"commands":[{"id":"one","at":${System.currentTimeMillis()},"action":{"type":"ResetData","what":"Calibration"}}]}""")
        }
        for (route in listOf("/api/commands", "/api/commands/checked", "/api/commands/checked-tasks")) {
            assertEquals(HttpStatusCode.Conflict, post(route, null, Protocol.VERSION - 1).status)
            assertEquals(HttpStatusCode.Conflict, post(route, "other", Protocol.VERSION).status)
        }
        assertEquals(0L, db.currentRevision())
        assertEquals(HttpStatusCode.OK, post("/api/commands/checked", "one", Protocol.VERSION).status)
        assertTrue(db.currentRevision() > 0)
    }

    @Test
    fun `the checked command route takes nothing behind the phone and requires its minimum revision`() = server {
        val phone = paired()
        graph.commandsForATest()
        db.setMeta("revision", "61")
        suspend fun post(minimum: String?, at: Long = System.currentTimeMillis(), id: String = "first", route: String = "/api/commands/checked") = plain().post(route) {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            if (minimum != null) header("X-Min-Revision", minimum)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CommandBatch.serializer(), CommandBatch(listOf(Command(id, at, SaveOwnTask("s", OwnTask(title = "Essay")))))))
        }
        assertEquals(HttpStatusCode.BadRequest, post(null).status)
        assertEquals(HttpStatusCode.BadRequest, post("-1").status)
        assertEquals(HttpStatusCode.BadRequest, post("61", id = "x".repeat(129)).status)
        assertEquals(HttpStatusCode.PreconditionFailed, post("100").status)
        assertEquals(HttpStatusCode.Conflict, post("61", 1L, "unknown").status)
        assertEquals(HttpStatusCode.Conflict, post(null, 1L, "unknown", "/api/commands").status)
        assertTrue(graph.stores.tasks.value.tasks.isEmpty())
        assertEquals(61L, db.currentRevision())
        assertEquals(HttpStatusCode.OK, post("61").status)
        assertEquals(listOf("Essay"), graph.stores.tasks.value.tasks.map { it.title })
    }

    @Test
    fun `commands bigger than a client ever sends at once, or that don't say their size, aren't read`() = server {
        val phone = paired()
        graph.commandsForATest()
        suspend fun send(body: OutgoingContent) = plain().post("/api/commands") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            setBody(body)
        }
        val empty = json.encodeToString(CommandBatch.serializer(), CommandBatch(emptyList()))
        assertEquals(HttpStatusCode.OK, send(TextContent(empty, ContentType.Application.Json)).status)
        // Streamed, its size unsaid: not read, as the photos' routes aren't.
        val streamed = object : OutgoingContent.WriteChannelContent() {
            override val contentType = ContentType.Application.Json
            override suspend fun writeTo(channel: ByteWriteChannel) = channel.writeStringUtf8(empty)
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, send(streamed).status)
        val padded = empty.dropLast(1) + "," + "\"x\":\"" + "x".repeat(32 * 1024 * 1024) + "\"}"
        assertEquals(HttpStatusCode.PayloadTooLarge, send(TextContent(padded, ContentType.Application.Json)).status)
    }

    @Test
    fun `a task's photo is a phone's, kept here by its hash, only where the hash is the photo's`() = server {
        val cookie = signIn()
        val phone = paired()
        suspend fun send(hash: String, bytes: ByteArray, signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/task-photos/$hash") {
            signed()
            contentType(ContentType.Image.JPEG)
            setBody(bytes)
        }
        val byPhone: HttpRequestBuilder.() -> Unit = {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)
        val hash = Photos.hashOf(jpeg)
        assertEquals(HttpStatusCode.Forbidden, send(hash, jpeg) { header(HttpHeaders.Cookie, cookie); header("X-Requested-With", "test") }.status)
        assertEquals(HttpStatusCode.BadRequest, send("NOT-A-HASH", "not a photo".toByteArray(), byPhone).status, "by its hash's shape, before what's sent is looked at")
        assertEquals(HttpStatusCode.UnsupportedMediaType, send(Photos.hashOf("not a photo".toByteArray()), "not a photo".toByteArray(), byPhone).status)
        assertEquals(HttpStatusCode.BadRequest, send("a1b2c3d4e5f60718", jpeg, byPhone).status, "not the photo its hash names")
        assertFalse(File(dataDir, "photos/a1b2c3d4e5f60718.jpg").exists())
        assertEquals(HttpStatusCode.NoContent, send(hash, jpeg, byPhone).status)
        assertTrue(File(dataDir, "photos/$hash.jpg").readBytes().contentEquals(jpeg))
    }

    @Test
    fun `a chat photo comes from the phone or the website, kept by its hash where the hash is the photo's, and fetched back by either`() = server {
        val cookie = signIn()
        val phone = paired()
        val byPhone: HttpRequestBuilder.() -> Unit = {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        val bySite: HttpRequestBuilder.() -> Unit = {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        suspend fun send(hash: String, bytes: ByteArray, signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/chat-photos/$hash") {
            signed()
            contentType(ContentType.Image.JPEG)
            setBody(bytes)
        }
        suspend fun fetch(hash: String, signed: HttpRequestBuilder.() -> Unit) = plain().get("/api/chat-photos/$hash") { signed() }
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 4, 5, 6)
        val hash = Photos.hashOf(jpeg)
        assertEquals(HttpStatusCode.BadRequest, send("NOT-A-HASH", jpeg, byPhone).status)
        assertEquals(HttpStatusCode.UnsupportedMediaType, send(Photos.hashOf("not a photo".toByteArray()), "not a photo".toByteArray(), bySite).status)
        assertEquals(HttpStatusCode.PayloadTooLarge, send(hash, ByteArray(5 * 1024 * 1024) { 0xFF.toByte() }, bySite).status)
        assertEquals(HttpStatusCode.BadRequest, send("a1b2c3d4e5f60718", jpeg, byPhone).status, "not the photo its hash names")
        assertEquals(HttpStatusCode.NotFound, fetch(hash, byPhone).status)
        assertEquals(HttpStatusCode.NoContent, send(hash, jpeg, bySite).status)
        assertTrue(File(dataDir, "photos/chat-$hash.jpg").readBytes().contentEquals(jpeg))
        assertTrue(fetch(hash, byPhone).readRawBytes().contentEquals(jpeg), "the website's, fetched by the phone")
        val other = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 7)
        assertEquals(HttpStatusCode.NoContent, send(Photos.hashOf(other), other, byPhone).status)
        assertEquals(ContentType.Image.JPEG, fetch(Photos.hashOf(other), bySite).contentType()?.withoutParameters())
    }

    @Test
    fun `Read again is begun by the server for a phone sending commands, saying where it can't be`() = server {
        val phone = paired()
        suspend fun again(id: String) = plain().post("/api/tasks/$id/read-again") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        assertEquals(HttpStatusCode.Conflict, again("own:s-Essay").status)
        graph.commandsForATest()
        assertEquals(Asked(false, "That task had gone"), json.decodeFromString(Asked.serializer(), again("own:s-Essay").bodyAsText()))
        graph.stores.tasks.update { it.copy(tasks = listOf(TaskItem(id = "own:s-Essay", source = Source.Own, sourceId = "s-Essay", title = "A made-up essay", dueAt = null, kind = Kind.Homework, firstSeenAt = 1, lastSeenAt = 1))) }
        // With no key on this box, nothing's sent, and it says so.
        assertEquals(Asked(false, "Claude can't be asked now: try again later"), json.decodeFromString(Asked.serializer(), again("own:s-Essay").bodyAsText()))
    }

    @Test
    fun `Felix's sync act on the server reads here what this reads, and asks the phone for what only it reads`() = server {
        val phone = paired()
        graph.commandsForATest()
        // No phone's Firebase id held yet: what's read here is all the same, and what only the phone reads isn't asked.
        assertTrue(graph.owners.readNow(setOf(Source.Gmail)))
        assertFalse(graph.owners.readNow(setOf(Source.Teams, Source.Gmail)))
        plain().post("/api/devices/push") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            contentType(ContentType.Application.Json)
            setBody("""{"fid":"cMadeUpFid000000000aaa"}""")
        }
        assertTrue(graph.owners.readNow(setOf(Source.Teams, Source.Anki, Source.Gmail)))
        graph.phones.asking?.join()
        assertEquals(listOf("cMadeUpFid000000000aaa" to listOf("Anki", "Teams")), reads.toList())
    }

    @Test
    fun `Try again asks again, at your word alone, and not while mirroring`() = server {
        val cookie = signIn()
        suspend fun again() = plain().post("/api/chat/try-again") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        assertEquals(HttpStatusCode.Conflict, again().status)
        graph.commandsForATest()
        // Answered with nothing usable, it waits for your word: with no key that's as far as the call gets, and it says so.
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("y", Speaker.You, "Well?", 1L, note = "Unreadable", stuck = true))) }
        assertEquals(HttpStatusCode.NoContent, again().status)
        withTimeout(5_000) { graph.stores.chat.state.first { chat -> !chat.messages.single().stuck } }
    }

    @Test
    fun `the record's the website's, a download nothing on the way keeps`() = server {
        assertEquals(HttpStatusCode.Unauthorized, plain().get("/api/record.zip").status)
        val phone = paired()
        val asPhone = plain().get("/api/record.zip") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        assertEquals(HttpStatusCode.Forbidden, asPhone.status)
        val record = plain().get("/api/record.zip") { header(HttpHeaders.Cookie, signIn()) }
        assertEquals(HttpStatusCode.OK, record.status)
        assertEquals("no-store", record.headers[HttpHeaders.CacheControl])
        assertTrue(assertNotNull(record.headers[HttpHeaders.ContentDisposition]).startsWith("attachment"))
    }

    @Test
    fun `a backup comes down to the website alone, nothing on the way keeping it`() = server {
        assertEquals(HttpStatusCode.Unauthorized, plain().get("/api/backup").status)
        val phone = paired()
        val asPhone = plain().get("/api/backup") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        assertEquals(HttpStatusCode.Forbidden, asPhone.status)
        val backup = plain().get("/api/backup") { header(HttpHeaders.Cookie, signIn()) }
        assertEquals(HttpStatusCode.OK, backup.status)
        assertEquals("no-store", backup.headers[HttpHeaders.CacheControl])
        assertEquals(graph.backupName(), assertNotNull(backup.headers[HttpHeaders.ContentDisposition]).substringAfter("filename=\"").substringBefore("\""))
        assertNotNull(Backups.decode(backup.bodyAsText(), graph.stores.shapes))
    }

    @Test
    fun `a backup's taken in from the website or a phone, not while mirroring, and not past what Import reads`() = server {
        val cookie = signIn()
        val phone = paired()
        val website: HttpRequestBuilder.() -> Unit = {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        suspend fun taken(body: ByteArray, signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/backup/import") {
            signed()
            contentType(ContentType.Application.OctetStream)
            setBody(body)
        }
        val made = plain().get("/api/backup") { header(HttpHeaders.Cookie, cookie) }.bodyAsText().toByteArray()
        assertEquals(HttpStatusCode.Conflict, taken(made, website).status)
        graph.commandsForATest()
        assertEquals(HttpStatusCode.PayloadTooLarge, taken(ByteArray(Backups.MAX_BYTES + 1), website).status)
        val answer = taken(made, website)
        assertEquals(HttpStatusCode.OK, answer.status)
        assertTrue("Restored the settings" in answer.bodyAsText())
        // The phone's Import goes here too once it's sending commands: one on the phone alone would go at its next pull.
        val fromPhone = taken(made) {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        assertEquals(HttpStatusCode.OK, fromPhone.status)
        assertTrue("Restored the settings" in fromPhone.bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, taken(made) {}.status, "but nobody else's")
    }

    @Test
    fun `a reset's copy is restored by the website alone, and not while mirroring`() = server {
        val cookie = signIn()
        val phone = paired()
        suspend fun copy(signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/backup/copy") {
            signed()
            contentType(ContentType.Application.Json)
            setBody("""{"name":"reset-made-up.json"}""")
        }
        val website: HttpRequestBuilder.() -> Unit = {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        assertEquals(HttpStatusCode.Conflict, copy(website).status)
        graph.commandsForATest()
        assertEquals(
            HttpStatusCode.Forbidden,
            copy {
                bearerAuth(phone.token)
                header(Protocol.HEADER, Protocol.VERSION.toString())
            }.status,
        )
        val answer = copy(website)
        assertEquals(HttpStatusCode.OK, answer.status)
        assertTrue("That copy isn't there." in answer.bodyAsText())
    }

    @Test
    fun `a browser's asking is the website's, and not while mirroring or with no keys`() = server {
        val cookie = signIn()
        val phone = paired()
        val website: HttpRequestBuilder.() -> Unit = {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        val asPhone: HttpRequestBuilder.() -> Unit = {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }
        suspend fun asks(endpoint: String, signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/push/subscription") {
            signed()
            contentType(ContentType.Application.Json)
            setBody("""{"endpoint":"$endpoint","p256dh":"${"A".repeat(87)}","auth":"${"A".repeat(22)}","channels":["felix"]}""")
        }
        suspend fun one(path: String, signed: HttpRequestBuilder.() -> Unit) = plain().post(path) {
            signed()
            contentType(ContentType.Application.Json)
            setBody("""{"endpoint":"https://fcm.googleapis.com/a"}""")
        }
        assertEquals(HttpStatusCode.Conflict, asks("https://fcm.googleapis.com/a", website).status)
        graph.commandsForATest()
        assertEquals(HttpStatusCode.Conflict, asks("https://fcm.googleapis.com/a", website).status, "no keys on this box")
        assertEquals(HttpStatusCode.Forbidden, asks("https://fcm.googleapis.com/a", asPhone).status)
        assertEquals(HttpStatusCode.Forbidden, one("/api/push/channels", asPhone).status)
        assertEquals(HttpStatusCode.Forbidden, one("/api/push/forget", asPhone).status)
        assertEquals(HttpStatusCode.OK, one("/api/push/channels", website).status)
        assertEquals(HttpStatusCode.NoContent, one("/api/push/forget", website).status)
    }

    @Test
    fun `with the box's keys a browser's taken, but not while mirroring, nor at an address that isn't a push service's`() = testApplication {
        val keyedDb = Database(":memory:")
        val keyed = ServerGraph(keyedDb, Files.createTempDirectory("keyed").toFile(), Plain, "test", pushSender = Pushes.Sender { _, _ -> true }, pushKey = "made-up")
        application { api(Web(keyed, github, Sessions(keyedDb, ALLOWED), secure = false)) }
        val cookie = signIn()
        suspend fun asks(endpoint: String) = plain().post("/api/push/subscription") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
            contentType(ContentType.Application.Json)
            setBody("""{"endpoint":"$endpoint","p256dh":"${"A".repeat(87)}","auth":"${"A".repeat(22)}","channels":["felix"]}""")
        }
        assertEquals(HttpStatusCode.Conflict, asks("https://fcm.googleapis.com/a").status)
        keyed.commandsForATest()
        assertEquals(HttpStatusCode.BadRequest, asks("https://push.example.com/a").status)
        assertEquals(HttpStatusCode.NoContent, asks("https://fcm.googleapis.com/a").status)
        assertEquals(setOf("felix"), keyed.pushes.channels("https://fcm.googleapis.com/a"))
        plain().post("/api/auth/logout") { header(HttpHeaders.Cookie, cookie); header("X-Requested-With", "test") }
        assertEquals(emptySet(), keyed.pushes.channels("https://fcm.googleapis.com/a"), "it goes with the session that asked")
    }

    @Test
    fun `Backup and Setup are a client's`() = server {
        val cookie = signIn()
        for (path in listOf("/api/views/backup", "/api/views/setup")) {
            assertEquals(HttpStatusCode.Unauthorized, plain().get(path).status, path)
            assertEquals(HttpStatusCode.OK, plain().get(path) { header(HttpHeaders.Cookie, cookie) }.status, path)
        }
    }

    @Test
    fun `a check-in's the website's, and not while mirroring`() = server {
        val cookie = signIn()
        val phone = paired()
        val week = graph.week().week
        suspend fun checkIn(signed: HttpRequestBuilder.() -> Unit) = plain().post("/api/week/check-in") {
            signed()
            contentType(ContentType.Application.Json)
            setBody("""{"week":"$week","feel":3}""")
        }
        val website: HttpRequestBuilder.() -> Unit = {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }
        assertEquals(HttpStatusCode.Conflict, checkIn(website).status)
        graph.commandsForATest()
        assertEquals(
            HttpStatusCode.Forbidden,
            checkIn {
                bearerAuth(phone.token)
                header(Protocol.HEADER, Protocol.VERSION.toString())
            }.status,
        )
        assertEquals(HttpStatusCode.OK, checkIn(website).status)
    }

    @Test
    fun `Stats, This week and the reviews are a client's`() = server {
        val cookie = signIn()
        for (path in listOf("/api/views/stats", "/api/views/stats?period=nonsense", "/api/views/week", "/api/views/reviews")) {
            assertEquals(HttpStatusCode.Unauthorized, plain().get(path).status, path)
            assertEquals(HttpStatusCode.OK, plain().get(path) { header(HttpHeaders.Cookie, cookie) }.status, path)
        }
    }

    @Test
    fun `the chat's views are a client's`() = server {
        assertEquals(HttpStatusCode.Unauthorized, plain().get("/api/views/chat").status)
        assertEquals(HttpStatusCode.Unauthorized, plain().get("/api/views/notices").status)
        val cookie = signIn()
        val chat = plain().get("/api/views/chat?earlier=not-a-number&reach=x") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.OK, chat.status, "a page's asking is taken as far as it makes sense")
        assertEquals(HttpStatusCode.OK, plain().get("/api/views/notices") { header(HttpHeaders.Cookie, cookie) }.status)
    }

    @Test
    fun `a task's sheet and Settings are there to read in mirror mode, and what's asked of a task is turned away`() = server {
        val phone = paired()
        seed(phone.token, shape().map { it.copy(version = versionOf(it.text)) })
        val cookie = signIn()
        val id = graph.stores.tasks.value.tasks.first().id
        val sheet = plain().get("/api/views/task/" + id.encodeURLPathPart()) { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.OK, sheet.status)
        assertTrue(json.decodeFromString<TaskView>(sheet.bodyAsText()).actions.isEmpty())
        assertEquals(HttpStatusCode.NotFound, plain().get("/api/views/task/nothing") { header(HttpHeaders.Cookie, cookie) }.status)
        val settings = plain().get("/api/views/settings") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.OK, settings.status)
        assertFalse(json.decodeFromString<SettingsView>(settings.bodyAsText()).canChange)
        val asked = plain().post("/api/tasks/" + id.encodeURLPathPart() + "/ask") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"done"}""")
        }
        assertEquals(HttpStatusCode.Conflict, asked.status)
        val fromPhone = plain().post("/api/tasks/" + id.encodeURLPathPart() + "/ask") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"done"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, fromPhone.status, "a phone sends commands of its own")
    }

    @Test
    fun `Work shows what the phone sent, in the phone's words`() = server {
        val phone = paired()
        val answer = json.decodeFromString<SeedAnswer>(seed(phone.token, shape().map { it.copy(version = versionOf(it.text)) }).bodyAsText())
        assertEquals(emptyList(), answer.refused)
        val cookie = signIn()
        val work = json.decodeFromString<WorkView>(plain().get("/api/views/work") { header(HttpHeaders.Cookie, cookie) }.bodyAsText())
        assertTrue(work.byDue.flatMap { it.tasks }.isNotEmpty() || work.finished.isNotEmpty())
        assertNotNull(work.asOf)
    }

    /** [text] put in Files as [name] by [phone], or by a website's session where [cookie]'s given; the answer. */
    private suspend fun ApplicationTestBuilder.putFile(name: String, text: String, phone: DeviceToken? = null, cookie: String? = null, path: String = "/api/files"): HttpResponse =
        plain().post(path + (if ('?' in path) "&" else "?") + "name=" + name.encodeURLPathPart()) {
            phone?.let { bearerAuth(it.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }
            cookie?.let { header(HttpHeaders.Cookie, it); header("X-Requested-With", "test") }
            setBody(TextContent(text, ContentType.Text.Plain))
        }

    @Test
    fun `Files, a file sent is listed, downloaded under its name, let go after a download that asks, and deleted (D-191)`() = server {
        val phone = paired()
        val cookie = signIn()
        val sent = putFile("notes one.txt", "hello", phone = phone)
        assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
        val file = json.decodeFromString<ChatFile>(sent.bodyAsText())
        assertEquals(ChatFile(file.id, "notes one.txt", 5, "text/plain"), file)
        val listed = json.decodeFromString<FilesView>(plain().get("/api/files") { header(HttpHeaders.Cookie, cookie) }.bodyAsText())
        assertEquals(listOf("notes one.txt" to "you"), listed.files.map { it.name to it.from })
        val got = plain().get("/api/files/${file.id}") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }
        assertEquals("hello", got.bodyAsText())
        assertTrue("filename*=UTF-8''notes%20one.txt" in got.headers[HttpHeaders.ContentDisposition].orEmpty(), got.headers[HttpHeaders.ContentDisposition])
        // Downloading never deletes it: Delete after downloading is the client's DELETE once its copy is whole.
        assertEquals("hello", plain().get("/api/files/${file.id}?then=delete") { header(HttpHeaders.Cookie, cookie) }.bodyAsText())
        assertEquals("hello", plain().get("/api/files/${file.id}") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.bodyAsText())
        assertEquals(HttpStatusCode.NoContent, plain().delete("/api/files/${file.id}") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.status)
        assertEquals(HttpStatusCode.NotFound, plain().get("/api/files/${file.id}") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.status)
        // From the website, and deleted.
        val other = json.decodeFromString<ChatFile>(putFile("marks.csv", "a,b", cookie = cookie).bodyAsText())
        assertEquals(HttpStatusCode.NoContent, plain().delete("/api/files/${other.id}") { header(HttpHeaders.Cookie, cookie); header("X-Requested-With", "test") }.status)
        assertEquals(HttpStatusCode.NotFound, plain().delete("/api/files/${other.id}") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.status)
        assertTrue(json.decodeFromString<FilesView>(plain().get("/api/files") { bearerAuth(phone.token); header(Protocol.HEADER, Protocol.VERSION.toString()) }.bodyAsText()).files.isEmpty())
        // Never the worker's: its own are only those of the job it holds.
        val pc = pairedWorker()
        assertEquals(HttpStatusCode.Forbidden, plain().get("/api/files") { bearerAuth(pc.token) }.status)
        assertEquals(HttpStatusCode.NotFound, putFile("out.txt", "x", phone = pc, path = "/api/worker/files?job=nothing").status)
    }

    @Test
    fun `a job on your PC, its worker asks you, sends and fetches files while it holds the job, and its answer is his message (D-190)`() = server {
        graph.commandsForATest()
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val phone = paired()
        val given = json.decodeFromString<ChatFile>(putFile("essay.docx", "words", phone = phone).bodyAsText())
        val pc = pairedWorker()
        assertNull(jobOf(poll(pc)))
        assertNull(graph.pc.queue(PcJob("put the essay on the desktop", "put my essay on my desktop", listOf(given.id), "m1")))
        val job = assertNotNull(jobOf(poll(pc)))
        val id = job.getValue("id").jsonPrimitive.content
        assertEquals(PcWork.PC, job.getValue("kind").jsonPrimitive.content)
        assertTrue(given.id in job.getValue("prompt").jsonPrimitive.content)
        // An older worker that sends overlong commands must never get an approval for their common prefix.
        for (tail in listOf("a", "b")) {
            val over = WorkerAsk(id, "Bash", "x".repeat(4_000) + tail)
            val refused = plain().post("/api/worker/asks") {
                bearerAuth(pc.token)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(over))
            }
            assertEquals(HttpStatusCode.BadRequest, refused.status)
        }
        assertTrue(graph.stores.chat.value.messages.none { it.ask?.job == id })
        // A step asked of you: waiting, then as you answered.
        val asking = json.encodeToString(WorkerAsk.serializer(), WorkerAsk(id, "Bash", "rm old.txt"))
        val ask = json.decodeFromString<WorkerAsked>(plain().post("/api/worker/asks") { bearerAuth(pc.token); contentType(ContentType.Application.Json); setBody(asking) }.bodyAsText()).id
        suspend fun state() = json.decodeFromString<WorkerAsked>(plain().post("/api/worker/asks/$ask") { bearerAuth(pc.token); contentType(ContentType.Application.Json); setBody("{}") }.bodyAsText()).state
        assertEquals("waiting", state())
        assertEquals("rm old.txt", graph.stores.chat.value.messages.single { it.id == ask }.ask?.what)
        assertTrue(graph.owners.conversation.answerPcAsk(ask, allow = true))
        assertEquals("allowed", state())
        // Its files, while it holds the job.
        val fetched = plain().get("/api/worker/files/${given.id}?job=$id") { bearerAuth(pc.token) }
        assertEquals("words", fetched.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, plain().get("/api/worker/files/${given.id}?job=another") { bearerAuth(pc.token) }.status)
        val back = json.decodeFromString<ChatFile>(putFile("essay.pdf", "a pdf", phone = pc, path = "/api/worker/files?job=$id").bodyAsText())
        assertEquals("your PC", graph.files.kept(back.id)?.from)
        // Its answer: his message, with the file it sent and its steps.
        val done = buildJsonObject {
            put("said", "done, it's on your desktop")
            putJsonArray("steps") { addJsonObject { put("tool", "Bash"); put("what", "rm old.txt"); put("how", "Allowed") } }
            putJsonArray("files") { add(back.id) }
        }.toString()
        val answered = plain().post("/api/worker/jobs/$id") {
            bearerAuth(pc.token)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(WorkAnswer.serializer(), WorkAnswer(true, done, 60)))
        }
        assertEquals(HttpStatusCode.NoContent, answered.status, answered.bodyAsText())
        val said = graph.stores.chat.value.messages.last { it.from == Speaker.Felix }
        assertEquals("done, it's on your desktop", said.text)
        assertEquals(listOf("essay.pdf"), said.files.map { it.name })
        assertEquals("You allowed: Bash: rm old.txt", said.steps.single().line)
        // Over, the job's files are no longer its worker's.
        assertEquals(HttpStatusCode.NotFound, putFile("more.txt", "x", phone = pc, path = "/api/worker/files?job=$id").status)
        assertEquals(PcWork.UNANSWERED, state())
    }

    private fun versionOf(text: String): Int = (JsonStore.json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)["version"]?.toString()?.toIntOrNull() ?: 1

    private companion object {
        const val ALLOWED = 42L
    }
}
