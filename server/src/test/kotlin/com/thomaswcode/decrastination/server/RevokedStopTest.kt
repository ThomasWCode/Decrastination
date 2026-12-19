package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.Protocol
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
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
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class RevokedStopTest {
    private val dir = Files.createTempDirectory("revoked-stop").toFile()
    private val db = Database(":memory:").apply { setMeta("mode", ServerGraph.COMMANDS) }
    private val cipher = object : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(sealed: ByteArray) = sealed
    }
    private val graph = ServerGraph(db, dir, cipher, "test")
    private val github = object : GitHub {
        override fun authorizeUrl(state: String, challenge: String): String = error("no sign-in")
        override fun userId(code: String, verifier: String): Long = error("no sign-in")
    }

    @AfterTest
    fun close() {
        runBlocking { graph.stopForATest() }
        db.close()
        dir.deleteRecursively()
    }

    @Test
    fun `only the signed in owner can confirm the exact revoked run, with no repeat of an explicit task`() = testApplication {
        val sessions = Sessions(db, 1)
        application { api(Web(graph, github, sessions, secure = false)) }
        val cookie = "session=" + sessions.start()
        val path = "/api/devices/stops"
        fun pair(kind: String) = graph.devices.claim(DeviceClaim(graph.devices.pair(kind).code, "Test device"))!!
        val first = pair(Devices.WORKER)
        val next = pair(Devices.WORKER)
        val phone = pair(Devices.PHONE)
        val queue = graph.queue
        val payload = WorkPayload("instructions", prompt = "private task text", schema = JsonObject(emptyMap()))
        val job = queue.add("mail-draft", payload, false, emptyList(), 1)
        suspend fun list() = client.get(path) { header(HttpHeaders.Cookie, cookie) }
        suspend fun revoke(worker: String) = client.delete("/api/devices/$worker") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
        }.status
        suspend fun confirm(id: String, worker: String, since: Long, checked: Boolean = true) = client.post("$path/$id") {
            header(HttpHeaders.Cookie, cookie)
            header("X-Requested-With", "test")
            contentType(ContentType.Application.Json)
            setBody("""{"worker":"$worker","since":$since,"stoppedAndChecked":$checked}""")
        }.status

        assertEquals(job, queue.takeForPc(first.id, 2)?.id)
        queue.stopOnPc()
        assertEquals("[]", list().bodyAsText())
        assertEquals(HttpStatusCode.Conflict, confirm(job, first.id, 2))
        assertEquals(HttpStatusCode.NoContent, revoke(first.id))
        assertEquals(HttpStatusCode.Unauthorized, client.get(path).status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/worker/poll") { bearerAuth(first.token) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.get(path) { bearerAuth(next.token) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("$path/$job") {
            bearerAuth(phone.token)
            header(Protocol.HEADER, Protocol.VERSION.toString())
        }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("$path/$job") { header(HttpHeaders.Cookie, cookie) }.status)
        val response = list().bodyAsText()
        assertFalse("private task text" in response)
        assertFalse(queue.claim(first.id)!! in response)
        assertEquals(listOf(ServerGraph.RevokedStop(job, first.id, "Test device", 2, true)), Json.decodeFromString<List<ServerGraph.RevokedStop>>(response))
        assertEquals(HttpStatusCode.BadRequest, confirm(job, first.id, 2, checked = false))
        assertEquals(HttpStatusCode.Conflict, confirm("wrong", first.id, 2))
        assertEquals(HttpStatusCode.Conflict, confirm(job, first.id, 3))
        graph.switches.sleep(true)
        assertEquals(HttpStatusCode.ServiceUnavailable, list().status)
        assertEquals(HttpStatusCode.ServiceUnavailable, confirm(job, first.id, 2))
        graph.switches.sleep(false)
        assertNull(queue.takeForServer(3))
        assertEquals(HttpStatusCode.NoContent, confirm(job, first.id, 2))
        assertEquals(job, queue.takeForPc(next.id, 4)?.id)
        assertEquals(HttpStatusCode.NoContent, revoke(next.id))
        assertEquals("[]", list().bodyAsText())
        queue.stopOnPc()
        assertEquals(HttpStatusCode.Conflict, confirm(job, first.id, 2))
        assertEquals(HttpStatusCode.Conflict, confirm(job, first.id, 4))
        assertNull(queue.takeForServer(5))
        assertEquals(HttpStatusCode.NoContent, confirm(job, next.id, 4))
        assertEquals(job, queue.takeForServer(5)?.id)
        queue.done(job, "done", 6)

        val pc = pair(Devices.WORKER)
        val task = queue.add(PcWork.PC, payload, true, emptyList(), 7)
        assertEquals(task, queue.takeForPc(pc.id, 8)?.id)
        queue.stopOnPc()
        assertEquals(HttpStatusCode.NoContent, revoke(pc.id))
        assertFalse(graph.revokedStops().single().retry)
        assertEquals(HttpStatusCode.NoContent, confirm(task, pc.id, 8))
        assertEquals(HttpStatusCode.Conflict, confirm(task, pc.id, 8))
        assertTrue(graph.revokedStops().isEmpty())
        assertTrue(queue.completedBy(task, pc.id))
        assertNull(queue.takeForPc("another", 9))
        assertEquals(1, graph.stores.chat.value.messages.size)
    }
}
