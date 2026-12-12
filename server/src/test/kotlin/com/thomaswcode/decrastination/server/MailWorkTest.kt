package com.thomaswcode.decrastination.server

import com.sun.net.httpserver.HttpServer
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.Window
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.needs.NeedsPrompts
import com.thomaswcode.decrastination.sources.gmail.MailDrafts
import com.thomaswcode.decrastination.enrich.Pricing
import com.thomaswcode.decrastination.sources.gmail.MailReader
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.DeviceToken
import com.thomaswcode.decrastination.sync.protocol.AskDraft
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.DismissNeed
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.ReadSchoolMail
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.ZoneId
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject

/**
 * The mail's work on the server (docs/spec/needs.md, D-177 to D-179): Gmail read for what's waiting on you, the readings and
 * drafts queued, run by the PC's worker while it's there and by the server itself otherwise, and the school's mail the PC's
 * alone. Gmail and Claude are stand-ins that keep what they're asked.
 */
class MailWorkTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    /** Gmail, faked: the conversations a read finds, and the drafts put into it. */
    private class FakeMail : MailReader, MailDrafts {
        var threads: List<MailThread> = emptyList()
        var conversation: String? = "From them: can you come on Saturday?"
        val textsAskedOf: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val drafts: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
        var refuses = false

        // As the real one: only a conversation that's wanted comes with who it's from and its text.
        override suspend fun read(ask: MailReader.Ask): List<MailThread> = threads.map { thread ->
            if (ask.wanted(thread)) thread.also { textsAskedOf += it.key } else thread.copy(who = "", address = null, subject = "", automated = null, text = null)
        }

        override suspend fun conversation(threadId: String, zone: ZoneId): String? = conversation

        override suspend fun reply(threadId: String, body: String) {
            if (refuses) throw IOException("refused")
            drafts += threadId to body
        }

        override suspend fun fresh(to: String, subject: String, body: String) = Unit
    }

    private val dir: File = Files.createTempDirectory("mail-work").toFile()
    private val db = Database(File(dir, "test.db").path).apply { setMeta("mode", ServerGraph.COMMANDS) }
    private val mail = FakeMail()

    /** Claude, faked: each request kept, each answered with [answer] as a reading's text. */
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var answer = """{"conversations":[{"n":1,"waiting":true,"what":"Confirm you can come","by":"2026-12-18","quote":"Can you make it?"}]}"""
    private val claude = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            asked += exchange.requestBody.readBytes().decodeToString()
            val text = kotlinx.serialization.json.JsonPrimitive(answer).toString()
            val body = """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[{"type":"text","text":$text}],"stop_reason":"end_turn","stop_sequence":null,"usage":{"input_tokens":100,"output_tokens":20}}""".encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    private fun graph(key: String? = null) = ServerGraph(db, dir, Plain, "test", claudeKey = key, claudeEndpoint = "http://127.0.0.1:${claude.address.port}", mailReader = { mail }, mailDrafts = { mail })
    private var made: ServerGraph? = null
    private val graph: ServerGraph get() = made ?: graph().also { made = it }

    @AfterTest
    fun cleanUp() {
        runBlocking { made?.stopForATest() }
        claude.stop(0)
        db.close()
        dir.deleteRecursively()
    }

    private val now = System.currentTimeMillis()

    private fun thread(id: String = "1", version: String = "m1", mine: Boolean = false, inbox: Boolean = true) =
        MailThread("gmail:$id", Place.Gmail, version, "A club organiser", "organiser@example.org", "Saturday's session", now - 3_600_000, mine, inbox, starred = false, automated = false, text = "Can you make it on Saturday?")

    private suspend fun signedIn() = graph.stores.secrets.put(mapOf(Secret.GmailAddress to "me@example.com", Secret.GmailAppPassword to "a made-up password"))

    /** A PC's worker paired, as the website's code for one pairs it. */
    private fun worker(): DeviceToken = assertNotNull(graph.devices.claim(DeviceClaim(graph.devices.pair(Devices.WORKER).code, "the PC")))

    /** The worker [pc] asking for a job, as its token's check and its poll do: seen, and given the oldest waiting unless it's [busy]. */
    private suspend fun poll(pc: DeviceToken, busy: Boolean = false): WorkJob? {
        assertEquals(Device(pc.id, Devices.WORKER), graph.devices.check(pc.token))
        return graph.polled(pc.id, busy)
    }

    /** The next job, once what queues it on its own time has. */
    private suspend fun next(pc: DeviceToken): WorkJob = withTimeout(10_000) {
        var job: WorkJob? = null
        while (job == null) {
            job = poll(pc)
            if (job == null) delay(20)
        }
        job
    }

    private suspend fun fromThePhone(id: String, action: com.thomaswcode.decrastination.sync.protocol.Action) =
        assertEquals(Outcome.APPLIED, graph.applier.apply(CommandBatch(listOf(Command(id, System.currentTimeMillis(), action))), "phone").single().state)

    private val needs get() = graph.stores.needs.value

    private val triage = """{"conversations":[{"n":1,"waiting":true,"what":"Confirm you can come","by":"2026-12-18","quote":"Can you make it?"}]}"""

    /** One open item, made by a read and the worker's reading of it. */
    private suspend fun waiting(pc: DeviceToken) {
        mail.threads = listOf(thread())
        graph.mail.readGmail()
        val job = assertNotNull(poll(pc))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, triage, seconds = 4)))
    }

    @Test
    fun `with no sign-in Gmail isn't read, and says so`() = runBlocking {
        graph.mail.readGmail()
        assertEquals("Gmail's inbox isn't read: no sign-in is saved on the website", needs.gmail.note)
    }

    @Test
    fun `a conversation that may be waiting is read by the PC's worker, and its answer makes the item`() = runBlocking {
        signedIn()
        val pc = worker()
        mail.threads = listOf(thread("1"), thread("2", mine = true), thread("3", inbox = false))
        graph.mail.readGmail()
        // Only the one that may be waiting had its text fetched; a second read queues nothing more of it.
        assertEquals(listOf("gmail:1"), mail.textsAskedOf)
        graph.mail.readGmail()
        assertEquals(listOf("gmail:1"), mail.textsAskedOf)
        val job = assertNotNull(poll(pc))
        assertEquals(MailWork.TRIAGE, job.kind)
        assertEquals(NeedsPrompts.TRIAGE, job.system)
        assertTrue("Can you make it on Saturday?" in job.prompt)
        assertFalse(job.chrome)
        assertEquals("object", job.schema["type"]?.toString()?.trim('"'))
        assertNotNull(job.schema["properties"]?.jsonObject?.get("conversations"))
        // One job at a time, and none while it's busy.
        assertNull(poll(pc))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, triage, seconds = 4)))
        val need = needs.needs.single()
        assertEquals("gmail:1", need.key)
        assertEquals("Confirm you can come", need.what)
        assertEquals("A club organiser", need.who)
        assertTrue(needs.pc.there)
        // On record beside Claude's calls, at no cost; answered twice, the second is nobody's.
        val call = graph.stores.model.value.calls.last()
        assertEquals(CallRecord.PC_JOB, call.job)
        assertEquals("used", call.outcome)
        assertEquals(0.0, call.costUsd)
        assertFalse(graph.mail.answered(job.id, pc.id, WorkAnswer(true, triage)))
        // Judged, it isn't read again as it is; your reply seen closes it.
        graph.mail.readGmail()
        assertNull(poll(pc))
        mail.threads = listOf(thread("1", version = "m2", mine = true))
        graph.mail.readGmail()
        assertEquals(Need.Closed.Replied, needs.needs.single().closed)
    }

    @Test
    fun `an email that's a task already is never a second copy, and with nothing to read it nothing's queued`() = runBlocking {
        signedIn()
        graph.stores.tasks.update { it.copy(tasks = listOf(TaskItem(id = "gmail:1", source = Source.Gmail, sourceId = "1", title = "A made-up email", dueAt = null, kind = Kind.Admin, firstSeenAt = 1, lastSeenAt = 1))) }
        mail.threads = listOf(thread("1"), thread("2"))
        // No worker paired and Claude off: no text is fetched, as nothing could read it.
        graph.mail.readGmail()
        assertTrue(mail.textsAskedOf.isEmpty())
        val pc = worker()
        graph.mail.readGmail()
        assertEquals(listOf("gmail:2"), mail.textsAskedOf)
        assertTrue("## 2" !in assertNotNull(poll(pc)).prompt)
    }

    @Test
    fun `a reading's answer is held against what the mail's shown since it was asked`() = runBlocking {
        signedIn()
        val pc = worker()
        mail.threads = (1..6).map { thread("$it") }
        graph.mail.readGmail()
        val job = assertNotNull(poll(pc))
        // Before its answer comes: one's replied to, one's archived, one has a newer message, one's made a task, and one's starred.
        mail.threads = listOf(thread("1", version = "m2", mine = true), thread("2", inbox = false), thread("3", version = "m2"), thread("4"), thread("5"), thread("6").copy(starred = true))
        graph.mail.readGmail()
        graph.stores.tasks.update { it.copy(tasks = listOf(TaskItem(id = "gmail:4", source = Source.Gmail, sourceId = "4", title = "A made-up email", dueAt = null, kind = Kind.Admin, firstSeenAt = 1, lastSeenAt = 1))) }
        val all = (1..6).joinToString(",", """{"conversations":[""", "]}") { """{"n":$it,"waiting":true,"what":"Confirm you can come","by":"","quote":"Can you make it?"}""" }
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, all)))
        assertEquals(listOf("gmail:5"), needs.needs.map { it.key })
        assertEquals(setOf("gmail:5"), needs.judged.keys)
        // The newer message is asked of afresh by the next read, and nothing else is.
        graph.mail.readGmail()
        val next = assertNotNull(poll(pc))
        assertTrue("## 1" in next.prompt && "## 2" !in next.prompt)
    }

    @Test
    fun `an answer that comes before any read since a restart is taken as asked, but for a task`() = runBlocking {
        signedIn()
        val pc = worker()
        mail.threads = listOf(thread("1"), thread("2"))
        graph.mail.readGmail()
        val job = assertNotNull(poll(pc))
        graph.stopForATest()
        made = graph()
        graph.stores.tasks.update { it.copy(tasks = listOf(TaskItem(id = "gmail:2", source = Source.Gmail, sourceId = "2", title = "A made-up email", dueAt = null, kind = Kind.Admin, firstSeenAt = 1, lastSeenAt = 1))) }
        val both = (1..2).joinToString(",", """{"conversations":[""", "]}") { """{"n":$it,"waiting":true,"what":"Confirm you can come","by":"","quote":"Can you make it?"}""" }
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, both)))
        assertEquals(listOf("gmail:1"), needs.needs.map { it.key })
    }

    @Test
    fun `long conversations go a few a job, each job short enough for a call to hold whole`() = runBlocking {
        signedIn()
        val pc = worker()
        mail.threads = (1..8).map { thread("$it").copy(text = "word ".repeat(2_400) + "Its last words, $it.") }
        graph.mail.readGmail()
        val prompts = mutableListOf<String>()
        while (true) {
            val job = poll(pc) ?: break
            prompts += job.prompt
            assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"conversations":[]}""")))
        }
        // Three jobs, in no order the queue promises: every conversation in one of them, whole.
        assertEquals(listOf(3, 3, 2), prompts.map { prompt -> (1..8).count { "Its last words, $it." in prompt } }.sortedDescending())
        assertEquals(8, (1..8).count { n -> prompts.count { "Its last words, $n." in it } == 1 })
        // Short ones: eight a job at most.
        mail.threads = (11..19).map { thread("$it") }
        graph.mail.readGmail()
        val short = mutableListOf<String>()
        while (true) {
            val job = poll(pc) ?: break
            short += job.prompt
            assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"conversations":[]}""")))
        }
        assertEquals(listOf(8, 1), short.map { Regex("(?m)^## ").findAll(it).count() }.sortedDescending())
        assertTrue(prompts.all { it.length <= Pricing.MAX_INPUT_CHARS })
    }

    @Test
    fun `a draft asked for is written by the worker and put into Gmail's drafts by the server, never sent`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        graph.stores.settings.update { it.copy(mailVoice = "Short and plain.") }
        fromThePhone("c-1", AskDraft("gmail:1"))
        val job = next(pc)
        assertEquals(MailWork.DRAFT, job.kind)
        assertEquals(NeedsPrompts.DRAFT, job.system)
        assertTrue("How they write:\nShort and plain." in job.second)
        assertTrue("From them: can you come on Saturday?" in job.prompt)
        assertEquals(NeedDraft.State.Asked, needs.needs.single().draft?.state)
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"body":"Hi,\n\nYes, I can come."}""", seconds = 9)))
        assertEquals(listOf("1" to "Hi,\n\nYes, I can come."), mail.drafts)
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        assertEquals("Hi,\n\nYes, I can come.", needs.needs.single().draft?.text)
        // Asked again of one that's saved: refused, and nothing queued.
        val again = graph.applier.apply(CommandBatch(listOf(Command("c-2", System.currentTimeMillis(), AskDraft("gmail:1")))), "phone").single()
        assertEquals(Outcome.REFUSED, again.state)
    }

    @Test
    fun `a draft Gmail won't take, or a worker that can't write one twice, says so on the item`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("c-1", AskDraft("gmail:1"))
        suspend fun job() = next(pc)
        // The worker fails once: the job waits again; twice: given up, and the item says why.
        val first = job()
        assertTrue(graph.mail.answered(first.id, pc.id, WorkAnswer(false, why = "Claude Code isn't signed in")))
        assertEquals(NeedDraft.State.Asked, needs.needs.single().draft?.state)
        val second = job()
        assertEquals(first.id, second.id)
        assertTrue(graph.mail.answered(second.id, pc.id, WorkAnswer(false, why = "Claude Code isn't signed in")))
        assertEquals(NeedDraft.State.Failed, needs.needs.single().draft?.state)
        assertEquals("claude Code isn't signed in", needs.needs.single().draft?.why)
        assertEquals("failed", graph.stores.model.value.calls.last().outcome)
        // Asked again, written, and Gmail refuses it.
        mail.refuses = true
        fromThePhone("c-2", AskDraft("gmail:1"))
        val third = job()
        assertTrue(graph.mail.answered(third.id, pc.id, WorkAnswer(true, """{"body":"Yes."}""")))
        assertEquals("Gmail didn't take it", needs.needs.single().draft?.why)
        assertTrue(mail.drafts.isEmpty())
    }

    @Test
    fun `with the PC away the server runs the reading itself, through Claude's API and on its record`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        signedIn()
        mail.threads = listOf(thread())
        graph.mail.readGmail()
        assertEquals(listOf("gmail:1"), mail.textsAskedOf)
        graph.mail.runHere()
        assertEquals("Confirm you can come", needs.needs.single().what)
        assertTrue(NeedsPrompts.TRIAGE.take(60) in asked.single().replace("\\n", "\n"))
        val call = graph.stores.model.value.calls.last()
        assertEquals("Mail", call.job)
        assertEquals("used", call.outcome)
        assertFalse(needs.pc.there)
        // A draft too: written here, put into Gmail.
        answer = """{"body":"Yes, I can come."}"""
        fromThePhone("c-1", AskDraft("gmail:1"))
        withTimeout(10_000) {
            while (needs.needs.single().draft?.state != NeedDraft.State.Saved) { graph.mail.runHere(); delay(50) }
        }
        assertEquals(listOf("1" to "Yes, I can come."), mail.drafts)
    }

    @Test
    fun `with the PC there the server leaves the job to it, and takes none that only the PC can run`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        signedIn()
        val pc = worker()
        mail.threads = listOf(thread())
        graph.mail.readGmail()
        // The worker's said it's there: the server leaves it a job only just queued.
        assertNull(poll(pc, busy = true))
        graph.mail.runHere()
        assertTrue(asked.isEmpty())
        assertTrue(needs.needs.isEmpty())
        assertEquals(MailWork.TRIAGE, poll(pc)?.kind)
    }

    @Test
    fun `a job the PC's left waiting too long, busy or paused, the server runs itself`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val pc = worker()
        assertNull(poll(pc, busy = true))
        // Queued four minutes ago, with the PC there all the while.
        graph.queue.add(MailWork.TRIAGE, WorkPayload(NeedsPrompts.TRIAGE, "", "## 1", MailWork.schema(NeedsPrompts.TRIAGE_SCHEMA)), needsPc = false, keys = listOf("gmail:1"), now = System.currentTimeMillis() - MailWork.LEFT_TO_PC_MS - 60_000)
        // And one only the PC can run, however long it's waited: never the server's.
        graph.queue.add(MailWork.SCHOOL_MAIL, WorkPayload(NeedsPrompts.SCHOOL_READ, "", "x", MailWork.schema(NeedsPrompts.SCHOOL_READ_SCHEMA), chrome = true), needsPc = true, keys = emptyList(), now = 1)
        graph.mail.runHere()
        assertEquals(1, asked.size)
        assertFalse(graph.queue.any(MailWork.TRIAGE))
        assertEquals(MailWork.SCHOOL_MAIL, poll(pc)?.kind)
    }

    @Test
    fun `a reading given up leaves an open item as it is, and isn't asked of again till a new message`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        // A new message in it: read again, and the worker fails it twice.
        mail.threads = listOf(thread(version = "m2"))
        graph.mail.readGmail()
        repeat(2) {
            val job = assertNotNull(poll(pc))
            assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(false, why = "no")))
        }
        assertTrue(needs.needs.single().open, "nothing was learned of it, so it stays listed")
        assertEquals("m2", needs.judged["gmail:1"])
        graph.mail.readGmail()
        assertNull(poll(pc))
    }

    @Test
    fun `the school's mail is read by the PC alone, when asked for and by its usual times, and its answer is taken in`() = runBlocking {
        // No worker paired: nothing's queued, however it's asked.
        graph.mail.schoolDue()
        assertFalse(graph.queue.any(MailWork.SCHOOL_MAIL))
        val pc = worker()
        // In quiet hours it isn't read by itself: it has the PC's browser for minutes.
        graph.stores.settings.update { it.copy(quietHours = Window(0, 24 * 60)) }
        graph.mail.schoolDue()
        assertFalse(graph.queue.any(MailWork.SCHOOL_MAIL))
        graph.stores.settings.update { it.copy(quietHours = Window(0, 0)) }
        graph.mail.schoolDue()
        val job = assertNotNull(poll(pc))
        assertEquals(MailWork.SCHOOL_MAIL, job.kind)
        assertTrue(job.chrome)
        assertEquals(NeedsPrompts.SCHOOL_READ, job.system)
        val read = """{"signedIn":true,"read":true,"why":"","conversations":[{"from":"A teacher","subject":"The trip's form","received":"2026-12-10 15:10","mine":false,"waiting":true,"what":"Send back the form","by":"","quote":"Please return it."}]}"""
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, read, seconds = 200)))
        val need = needs.needs.single()
        assertEquals(Place.School, need.place)
        assertEquals("Send back the form", need.what)
        assertNotNull(needs.school.readAt)
        // Read lately, it isn't queued again by itself; asked for, it is, at once, and told what's judged already.
        graph.mail.schoolDue()
        assertFalse(graph.queue.any(MailWork.SCHOOL_MAIL))
        fromThePhone("c-1", ReadSchoolMail)
        val asked = next(pc)
        assertTrue("- A teacher | The trip's form | 2026-12-10 15:10 | waiting: Send back the form" in asked.prompt)
        // Signed out there: the read fails in words, what's listed stays, and nothing's waiting.
        assertTrue(graph.mail.answered(asked.id, pc.id, WorkAnswer(true, """{"signedIn":false,"read":false,"why":"","conversations":[]}""")))
        assertEquals("Outlook is signed out in Chrome on the PC: sign in there", needs.school.note)
        assertNull(needs.school.askedAt)
        assertTrue(needs.needs.single().open)
        // A draft in it is the PC's too, which writes it there itself.
        fromThePhone("c-2", AskDraft(need.key))
        val draft = next(pc)
        assertEquals(MailWork.SCHOOL_DRAFT, draft.kind)
        assertTrue(draft.chrome)
        assertTrue(graph.mail.answered(draft.id, pc.id, WorkAnswer(true, """{"saved":true,"body":"Dear Sir,\n\nHere it is.","why":""}""")))
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        // Put away by hand: a command, as on the phone.
        fromThePhone("c-3", DismissNeed(need.key))
        assertEquals(Need.Closed.Dismissed, needs.needs.single().closed)
    }
}
