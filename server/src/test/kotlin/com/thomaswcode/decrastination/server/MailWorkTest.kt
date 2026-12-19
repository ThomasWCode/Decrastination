package com.thomaswcode.decrastination.server

import com.sun.net.httpserver.HttpServer
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.Reset
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.enrich.Pricing
import com.thomaswcode.decrastination.felix.DraftAsk
import com.thomaswcode.decrastination.felix.FoundMail
import com.thomaswcode.decrastination.felix.LookUp
import com.thomaswcode.decrastination.needs.NeedsPrompts
import com.thomaswcode.decrastination.sources.SourceUnavailable
import com.thomaswcode.decrastination.sources.gmail.DraftThere
import com.thomaswcode.decrastination.sources.gmail.MailDrafts
import com.thomaswcode.decrastination.sources.gmail.MailReader
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.DeviceToken
import com.thomaswcode.decrastination.sync.protocol.AskDraft
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.DismissNeed
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.ReadSchoolMail
import com.thomaswcode.decrastination.views.SwitchesChange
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

        /** The conversation holds a draft already. */
        var held = false

        /** What happens while a read is under way. */
        var during: (suspend () -> Unit)? = null

        /** Gmail failing some way nobody wrote for. */
        var breaks = false

        /** Held shut, a draft's being put into Gmail waits on it: a slow session. [putting] says one's begun. */
        var slow: CompletableDeferred<Unit>? = null
        val putting = CompletableDeferred<Unit>()

        // As the real one: only a conversation that's wanted comes with who it's from and its text.
        override suspend fun read(ask: MailReader.Ask): List<MailThread> = threads.also { during?.invoke() }.map { thread ->
            if (ask.wanted(thread)) thread.also { textsAskedOf += it.key } else thread.copy(who = "", address = null, subject = "", automated = null, text = null)
        }

        override suspend fun conversation(threadId: String, zone: ZoneId): String? = if (held) throw DraftThere() else conversation

        override suspend fun reply(threadId: String, body: String) {
            if (held) throw DraftThere()
            if (refuses) throw IOException("refused")
            if (breaks) throw IllegalStateException("broken")
            putting.complete(Unit)
            slow?.await()
            drafts += threadId to body
        }

        /** Fresh emails put into its drafts (D-182): who to, the subject and the words. */
        val fresh: MutableList<Triple<String, String, String>> = Collections.synchronizedList(mutableListOf())

        override suspend fun fresh(to: String, subject: String, body: String) {
            if (refuses) throw IOException("refused")
            fresh += Triple(to, subject, body)
        }

        /** No sign-in saved, as a look finds it. */
        var signedOut = false
        val searched: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override suspend fun search(words: String): List<FoundMail> {
            if (signedOut) throw SourceUnavailable("No Gmail address and app password saved")
            searched += words
            return listOf(FoundMail("1789", "Miss Hart <hart@example.org>", "Trip form", 0, mine = false))
        }

        override suspend fun whole(threadId: String, zone: ZoneId): Pair<String, String>? = conversation?.let { "Trip form" to it }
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
        // Claude on, as the PC's jobs are Claude's too (D-189): with no key here, the server still runs none itself.
        if (!graph.stores.settings.value.aiEnabled) graph.stores.settings.update { it.copy(aiEnabled = true) }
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

    private val notes get() = graph.stores.chat.value.messages.filter { it.kind == MessageKind.Note }.map { it.text }

    /** WhatsApp's messages heard [hoursAgo] by a notification, the chat's by its name till a backup names it. */
    private fun heard(text: String, hoursAgo: Long, mine: Boolean = false, by: HeardBy = HeardBy.Notification, chat: String = "1@g.us") {
        val at = now - hoursAgo * 3_600_000
        graph.messages.hear(listOf(HeardMessage(HeardRules.id(chat, mine, "", at, WhatsAppKind.Text, text), chat, "The lot", true, mine, if (mine) "" else "A friend", at, at, text = text, by = by)))
    }

    private val chatItem = """{"chats":[{"n":1,"item":true,"task":true,"what":"Bring the speaker on Friday","know":"","by":"2026-12-18","quote":"can you bring the speaker"}]}"""

    /** A disposable, consistent copy of the replicated database, including the queue. */
    private fun snapshot(name: String): String {
        val copy = File(dir, "$name.db")
        db.transactionless { c -> c.prepareStatement("VACUUM INTO ?").use { it.setString(1, copy.path); it.execute() } }
        return copy.readBytes().decodeToString()
    }

    @Test
    fun `chat work keeps only references in snapshots and reconstructs the text on claim`() = runBlocking {
        val pc = worker()
        val raw = "raw-marker-only-in-WhatsApp"
        val quotation = "deliberate-quotation-in-chat"
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("quote", Speaker.You, quotation, now))) }
        heard(raw, 5)
        heard("can you bring the speaker", 4)
        graph.mail.readChats()
        val queued = snapshot("queued")
        assertFalse(raw in queued)
        assertFalse("A friend" in queued)
        assertTrue(quotation in queued)
        assertFalse(raw in assertNotNull(graph.backup()))
        val job = assertNotNull(poll(pc))
        assertTrue(raw in job.prompt)
        assertFalse(raw in snapshot("running"))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, chatItem)))
        val done = snapshot("completed")
        assertFalse(raw in done)
        assertTrue("Bring the speaker on Friday" in done)
        assertTrue("can you bring the speaker" in done)
        val backups = graph.owners.backups
        backups.prepareReset(Reset.Chat)
        val reset = assertNotNull(backups.resetCopy(backups.resetCopies().single()).first)
        for (copy in listOf(reset, assertNotNull(graph.backup()))) {
            assertFalse(raw in copy)
            assertTrue(quotation in copy)
            assertFalse("Bring the speaker on Friday" in copy)
        }
    }

    @Test
    fun `a chat gone before execution is never sent or marked judged and can return`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        heard("gone first", 5)
        graph.mail.readChats()
        graph.messages.clear()
        graph.mail.runHere()
        assertTrue(asked.isEmpty())
        assertTrue(needs.judged.isEmpty())
        assertTrue(graph.queue.pending(MailWork.CHATS).isEmpty())
        heard("here now", 5)
        graph.mail.readChats()
        assertTrue("here now" in assertNotNull(graph.mail.forPc("reader")).prompt)
    }

    @Test
    fun `busy chats have the same bounded input on either runner with neutral names and no lost references`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val number = "+44 (000) 000-0001"
        val input = (1..6).flatMap { n ->
            val chat = if (n == 1) "440000000001@s.whatsapp.net" else "${n}@g.us"
            val group = n != 1
            (1..25).map { i ->
                val at = now - 4 * 3_600_000 - n * 60_000 + i * 1_000
                val words = "marker-$n-$i-".padEnd(500, 'y')
                HeardMessage("row-$n-$i", chat, if (group) "Group $n" else number, group, false, if (group) number else "", at, at, text = words, by = HeardBy.Notification)
            }
        }
        graph.messages.hear(input)
        graph.mail.readChats()
        val jobs = (1..3).map { assertNotNull(graph.mail.forPc("worker-$it")) }
        assertTrue(jobs.all { it.maxTurns == 3 })
        assertNull(graph.mail.forPc("another"))
        val label = graph.messages.chats(0).first().now.name
        assertTrue(label.startsWith("Unknown contact "))
        assertEquals(label, graph.messages.search(listOf("marker-2-1-"), 1).single().sender)
        assertEquals(input.first().chat, graph.messages.named(label).single().first)
        val reach = graph.mail.reach
        for (look in listOf(LookUp.Recent, LookUp.Chat(label, null), LookUp.Chats("marker-2-1-"))) {
            val found = reach.look(look)
            assertTrue(label in found)
            assertFalse(number in found)
        }
        for (job in jobs) {
            assertTrue(job.prompt.length <= Pricing.MAX_INPUT_CHARS)
            assertFalse(number in job.prompt)
            assertTrue(label in job.prompt)
            assertNotNull(job.claim)
            graph.queue.release(job.id)
        }
        for (row in input) assertEquals(1, jobs.count { row.text in it.prompt })
        answer = """{"chats":[{"n":1,"item":false},{"n":2,"item":false}]}"""
        graph.mail.runHere()
        val here = asked.map { body ->
            val content = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray.single().jsonObject.getValue("content")
            if (content is JsonArray) content.single().jsonObject.getValue("text").jsonPrimitive.content else content.jsonPrimitive.content
        }
        assertEquals(jobs.map { it.prompt }.sorted(), here.sorted())
        assertEquals(6, needs.judged.size)
    }

    @Test
    fun `a chat too large to read alone has a visible problem and no partial judgement`() = runBlocking {
        val pc = worker()
        graph.stores.tasks.update {
            it.copy(tasks = listOf(TaskItem("own:1", Source.Own, "1", "X".repeat(Pricing.MAX_INPUT_CHARS), kind = Kind.Homework, firstSeenAt = 0, lastSeenAt = 0)))
        }
        heard("cannot fit", 5)
        graph.mail.readChats()
        assertTrue("too long" in needs.chats.note.orEmpty())
        assertNull(poll(pc))
        assertTrue(needs.judged.isEmpty())
    }

    @Test
    fun `a chat left a few hours is read beside the calendar and the tasks, and an item of it made, told to Felix (D-183)`() = runBlocking {
        val pc = worker()
        graph.stores.tasks.update { it.copy(tasks = listOf(TaskItem("own:1", Source.Own, "1", "Essay plan", kind = Kind.Homework, dueAt = now, firstSeenAt = 0, lastSeenAt = 0))) }
        heard("anyone about friday?", 5)
        heard("can you bring the speaker", 4)
        graph.mail.readChats()
        val job = assertNotNull(poll(pc))
        assertEquals(MailWork.CHATS, job.kind)
        assertTrue("Group: The lot" in job.prompt && "A friend: can you bring the speaker" in job.prompt && "- Essay plan, due " in job.prompt, job.prompt)
        assertFalse("1@g.us" in job.prompt, "no id of WhatsApp's goes")
        // Looked over again while it's being read: not queued twice.
        graph.mail.readChats()
        assertNull(poll(pc))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, chatItem, seconds = 3)))
        val need = needs.needs.single()
        assertEquals(listOf(Place.WhatsApp, "The lot", "Bring the speaker on Friday", "2026-12-18", true), listOf(need.place, need.who, need.what, need.by, need.task))
        assertFalse("1@g.us" in need.key)
        assertEquals(listOf(need.key), graph.stores.chat.value.felix.events.map { it.ref })
        // Judged as it stands: nothing more's queued till somebody writes again, and it's left a while.
        graph.mail.readChats()
        assertNull(poll(pc))
        heard("actually I've got one", 3)
        graph.mail.readChats()
        assertNotNull(poll(pc))
        Unit
    }

    @Test
    fun `a chat's answer is nothing once somebody's written since, and one wanting only a reply makes no item`() = runBlocking {
        val pc = worker()
        heard("you free saturday?", 5)
        graph.mail.readChats()
        val job = assertNotNull(poll(pc))
        heard("never mind", 1)
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, chatItem)))
        assertTrue(needs.needs.isEmpty())
        assertTrue(needs.judged.isEmpty(), "read again once it's been left")
        heard("what about sunday", 4, chat = "2@g.us")
        graph.mail.readChats()
        val other = assertNotNull(poll(pc))
        assertTrue(graph.mail.answered(other.id, pc.id, WorkAnswer(true, """{"chats":[{"n":1,"item":true,"task":false,"what":"Say if you're free","know":"","by":"","quote":"what about sunday"}]}""")))
        assertTrue(needs.needs.isEmpty())
        assertEquals(1, needs.judged.size)
    }

    @Test
    fun `with no message held, or nothing that can read one, no chat's read`() = runBlocking {
        graph.mail.readChats()
        assertNull(needs.chats.readAt)
        heard("hello", 4)
        graph.mail.readChats()
        assertFalse(graph.queue.any(MailWork.CHATS))
        assertNotNull(needs.chats.readAt)
        Unit
    }

    @Test
    fun `Felix's looks read Gmail and the messages, a failure said in what they bring`() = runBlocking {
        heard("bring the speaker friday", 2)
        heard("ok", 1, mine = true)
        val reach = graph.mail.reach
        assertTrue("- 1789 | Miss Hart <hart@example.org> | Trip form" in reach.look(LookUp.Mail("trip form")))
        assertTrue("From them: can you come on Saturday?" in reach.look(LookUp.Email("1789")))
        mail.conversation = null
        assertTrue("isn't in their Gmail" in reach.look(LookUp.Email("1789")))
        mail.signedOut = true
        assertTrue("couldn't be looked at (No Gmail address and app password saved)" in reach.look(LookUp.Mail("x")))
        assertTrue("A friend: bring the speaker friday (heard live)" in reach.look(LookUp.Chats("SPEAKER friday")))
        assertTrue("(none" in reach.look(LookUp.Chats("speaker monday")))
        val chat = reach.look(LookUp.Chat("the lot", null))
        assertTrue(chat.indexOf("bring the speaker") in 1 until chat.indexOf("them, the student: ok"), chat)
        assertTrue("No WhatsApp chat of theirs is called “nobody”" in reach.look(LookUp.Chat("nobody", null)))
        heard("long gone", 5 * 24, chat = "3@g.us")
        val recent = reach.look(LookUp.Recent)
        assertTrue("“The lot”:" in recent && "bring the speaker friday" in recent && "long gone" !in recent, recent)
    }

    private val found = """{"signedIn":true,"read":true,"why":"","found":[{"from":"A teacher","subject":"Forms","received":"2026-12-09 10:00","text":"By Friday 18 December."},{"from":"x","subject":"y","received":"","text":" "}]}"""

    @Test
    fun `the school's mail is searched by the PC, once for one asking, and what it found waits for Felix`() = runBlocking {
        val pc = worker()
        assertFalse(graph.mail.reach.askSchool("forms", "m1", "when's it due?"), "the PC isn't on")
        assertFalse(graph.mail.reach.askSchool("forms", "m1", "when's it due?"))
        val job = assertNotNull(poll(pc))
        assertEquals(MailWork.SCHOOL_SEARCH to true, job.kind to job.chrome)
        assertTrue("Search for: forms" in job.prompt && "when's it due?" in job.prompt)
        assertNull(poll(pc))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, found)))
        val find = graph.stores.chat.value.felix.found.single()
        assertEquals(listOf("m1", "forms", "when's it due?", "From A teacher, “Forms”, 2026-12-09 10:00:\nBy Friday 18 December."), listOf(find.messageId, find.words, find.question, find.text))
        assertTrue(notes.isEmpty())
        assertTrue(graph.mail.reach.askSchool("more", "m2", "?"), "the PC's just been heard from")
        val second = assertNotNull(poll(pc))
        assertTrue(graph.mail.answered(second.id, pc.id, WorkAnswer(true, """{"signedIn":false,"read":false,"why":"","found":[]}""")))
        assertEquals("Your school email couldn't be searched for “more”: Outlook is signed out in Chrome on the PC.", notes.single())
    }

    @Test
    fun `a search the PC never came for is let go after two days, and said`() = runBlocking {
        worker()
        graph.mail.reach.askSchool("forms", "m1", "?")
        graph.mail.oldSearches()
        assertTrue(graph.queue.any(MailWork.SCHOOL_SEARCH))
        db.transaction { c -> c.createStatement().use { it.executeUpdate("UPDATE work SET created_at = created_at - ${MailWork.SEARCH_KEPT_MS + 60_000}") } }
        graph.mail.oldSearches()
        assertFalse(graph.queue.any(MailWork.SCHOOL_SEARCH))
        assertTrue("the PC hasn't been on for two days" in notes.single())
    }

    @Test
    fun `a listed item's draft asked for through Felix is written from what he says, and said in the chat`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        assertNull(graph.mail.reach.draft(DraftAsk(Place.Gmail, replyTo = "gmail:1", say = "say yes, but late")))
        val job = next(pc)
        assertTrue("What it's to say, as the student put it: say yes, but late" in job.prompt, job.prompt)
        assertEquals("one's being written for it already", graph.mail.reach.draft(DraftAsk(Place.Gmail, replyTo = "gmail:1")))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"body":"Hi,\n\nYes."}""")))
        assertEquals(listOf("1" to "Hi,\n\nYes."), mail.drafts.toList())
        assertTrue(notes.single().startsWith("The draft's saved in Gmail, in the conversation") && notes.single().endsWith("Hi,\n\nYes."), notes.toString())
        assertEquals("there's one saved for it already: open it in your mail", graph.mail.reach.draft(DraftAsk(Place.Gmail, replyTo = "gmail:1")))
        assertEquals(1, notes.size)
    }

    @Test
    fun `a draft asked for by its button says nothing in the chat, as its item does`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("ask", AskDraft("gmail:1"))
        val job = next(pc)
        assertFalse("What it's to say" in job.prompt)
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"body":"Yes."}""")))
        assertEquals(1, mail.drafts.size)
        assertTrue(notes.isEmpty())
    }

    @Test
    fun `a conversation that isn't listed, and a new email, are drafted by a job of their own, what came of each said`() = runBlocking {
        val pc = worker()
        assertNull(graph.mail.reach.draft(DraftAsk(Place.Gmail, replyTo = "gmail:1789", say = "")))
        val reply = next(pc)
        assertTrue("A reply in the conversation \"Trip form\"" in reply.prompt && "What it's to say: what the conversation calls for." in reply.prompt)
        assertTrue(graph.mail.answered(reply.id, pc.id, WorkAnswer(true, """{"body":"Thanks."}""")))
        assertEquals(listOf("1789" to "Thanks."), mail.drafts.toList())
        assertNull(graph.mail.reach.draft(DraftAsk(Place.Gmail, to = "office@example.org", say = "ask when the trip is")))
        val fresh = next(pc)
        assertTrue("Give the email's `subject`" in fresh.system && "A new email, not a reply, to office@example.org." in fresh.prompt)
        assertTrue(graph.mail.answered(fresh.id, pc.id, WorkAnswer(true, """{"subject":"Trip\ndate","body":"When is it?"}""")))
        assertEquals(Triple("office@example.org", "Trip date", "When is it?"), mail.fresh.single())
        assertNull(graph.mail.reach.draft(DraftAsk(Place.School, to = "Miss Hart", say = "thank her")))
        val school = next(pc)
        assertTrue(school.chrome && "A new email, to Miss Hart" in school.prompt)
        assertTrue(graph.mail.answered(school.id, pc.id, WorkAnswer(true, """{"saved":false,"body":"Thank you","why":"Two people by that name."}""")))
        assertEquals(3, notes.size)
        assertTrue(notes[0].startsWith("The draft's saved in Gmail, in the conversation. It's yours"), notes[0])
        assertTrue(notes[1].startsWith("The draft's saved in Gmail (office@example.org). It's yours"), notes[1])
        assertEquals("That draft to Miss Hart didn't get made: two people by that name.", notes[2])
        assertEquals("that conversation isn't waiting on you any more", graph.mail.reach.draft(DraftAsk(Place.School, replyTo = "school:zz")))
    }

    @Test
    fun `a conversation with a draft in it already, and one Gmail won't take, are said, and nothing's written twice`() = runBlocking {
        val pc = worker()
        mail.held = true
        assertNull(graph.mail.reach.draft(DraftAsk(Place.Gmail, replyTo = "gmail:1789")))
        withTimeout(10_000) { while (notes.isEmpty()) delay(20) }
        assertFalse(graph.queue.any(MailWork.DRAFT))
        mail.held = false
        mail.refuses = true
        assertNull(graph.mail.reach.draft(DraftAsk(Place.Gmail, to = "office@example.org", say = "hello")))
        val job = next(pc)
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"subject":"Hi","body":"Hello"}""")))
        assertEquals("That draft to office@example.org didn't get made: gmail didn't take it.", notes.last())
        assertNull(poll(pc))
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
    fun `a draft written for messages no longer the newest is nobody's, and the asking made again has a job of its own`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("c-1", AskDraft("gmail:1"))
        val old = next(pc)
        // While it's written they write again: the item's of the newer message, with no draft asked of it.
        mail.threads = listOf(thread(version = "m2"))
        graph.mail.readGmail()
        val other = worker()
        assertNull(poll(pc), "this worker still holds the draft")
        val reading = assertNotNull(poll(other))
        assertTrue(graph.mail.answered(reading.id, other.id, WorkAnswer(true, triage)))
        assertNull(needs.needs.single().draft)
        // Asked again, it's queued beside the old job; the old job's words aren't put into Gmail or onto the item.
        fromThePhone("c-2", AskDraft("gmail:1"))
        val new = next(other)
        assertTrue(old.id != new.id)
        assertTrue(graph.mail.answered(old.id, pc.id, WorkAnswer(true, """{"body":"An answer to what they first wrote."}""")))
        assertTrue(mail.drafts.isEmpty())
        assertEquals(NeedDraft.State.Asked, needs.needs.single().draft?.state)
        // Nor does the old job's failing fail the new asking.
        assertTrue(graph.mail.answered(new.id, other.id, WorkAnswer(true, """{"body":"An answer to what they wrote last."}""")))
        assertEquals(listOf("1" to "An answer to what they wrote last."), mail.drafts)
        assertEquals("An answer to what they wrote last.", needs.needs.single().draft?.text)
    }

    @Test
    fun `a draft's job overtaken before it's run is let go, never run, and its giving up fails nothing`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("c-1", AskDraft("gmail:1"))
        // Put away before the worker takes it: nothing's given to run, and the job's let go.
        withTimeout(10_000) { while (!graph.queue.any(MailWork.DRAFT)) delay(20) }
        fromThePhone("c-2", DismissNeed("gmail:1"))
        assertNull(poll(pc))
        assertFalse(graph.queue.any(MailWork.DRAFT))
        // One the worker's taken, overtaken as it's written, then failed by it twice: the item's draft isn't said to have failed.
        graph.stores.needs.update { state -> state.copy(needs = state.needs.map { it.copy(closed = null, closedAt = null, draft = null) }) }
        fromThePhone("c-3", AskDraft("gmail:1"))
        val job = next(pc)
        mail.threads = listOf(thread(version = "m2"))
        graph.mail.readGmail()
        val other = worker()
        assertNull(poll(pc), "this worker still holds the draft")
        val reading = assertNotNull(poll(other))
        assertTrue(graph.mail.answered(reading.id, other.id, WorkAnswer(true, triage)))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(false, why = "no")))
        assertNull(poll(pc), "failed once it waits again, but overtaken it's let go, not handed out")
        assertNull(needs.needs.single().draft)
        // One taken a second time, then overtaken and asked again, then failed for good: the new asking isn't the one that failed.
        fromThePhone("c-4", AskDraft("gmail:1"))
        val first = next(pc)
        assertTrue(graph.mail.answered(first.id, pc.id, WorkAnswer(false, why = "no")))
        assertEquals(first.id, next(pc).id)
        mail.threads = listOf(thread(version = "m3"))
        graph.mail.readGmail()
        val third = assertNotNull(poll(other))
        assertTrue(graph.mail.answered(third.id, other.id, WorkAnswer(true, triage)))
        fromThePhone("c-5", AskDraft("gmail:1"))
        assertTrue(graph.mail.answered(first.id, pc.id, WorkAnswer(false, why = "no")))
        assertEquals(NeedDraft.State.Asked, needs.needs.single().draft?.state)
    }

    @Test
    fun `Claude switched back on answers the message that waited for it (D-189)`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("m-1", Speaker.You, "When's the trip?", now))) }
        graph.switch(SwitchesChange(claude = false))
        assertTrue(asked.isEmpty())
        graph.switch(SwitchesChange(claude = true))
        withTimeout(10_000) { while (asked.isEmpty()) delay(20) }
        assertTrue("When's the trip?" in asked.first())
    }

    @Test
    fun `the server runs no draft that's been overtaken`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        signedIn()
        mail.threads = listOf(thread())
        graph.mail.readGmail()
        graph.mail.runHere()
        assertEquals(1, asked.size)
        fromThePhone("c-1", AskDraft("gmail:1"))
        withTimeout(10_000) { while (!graph.queue.any(MailWork.DRAFT)) delay(20) }
        fromThePhone("c-2", DismissNeed("gmail:1"))
        graph.mail.runHere()
        assertEquals(1, asked.size, "Claude wasn't asked for words nobody wants")
        assertFalse(graph.queue.any(MailWork.DRAFT))
        assertTrue(mail.drafts.isEmpty())
    }

    @Test
    fun `a draft asked for is queued once, again after a stop that lost its job, and not at all where its conversation can't be read`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("c-1", AskDraft("gmail:1"))
        val job = next(pc)
        // Its job's there: a start's look for askings with none queues no second, which would be written beside the first.
        graph.mail.rearm()
        assertNull(poll(pc))
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"body":"Yes."}""")))
        // An asking whose job a stop lost (kept on the item, nothing in the queue) is queued by the start's look.
        val now = System.currentTimeMillis()
        graph.stores.needs.update { state -> state.copy(needs = state.needs.map { it.copy(draft = NeedDraft(NeedDraft.State.Asked, now)) }) }
        assertFalse(graph.queue.any(MailWork.DRAFT))
        graph.mail.rearm()
        assertEquals(MailWork.DRAFT, assertNotNull(poll(pc)).kind)
        // The conversation gone from Gmail as the draft's asked for: said on the item, and nothing queued.
        graph.stores.needs.update { state -> state.copy(needs = state.needs.map { it.copy(key = "gmail:9", draft = null) }) }
        mail.conversation = null
        fromThePhone("c-2", AskDraft("gmail:9"))
        withTimeout(10_000) { while (needs.needs.single().draft?.state != NeedDraft.State.Failed) delay(20) }
        assertEquals("its conversation couldn't be read in Gmail", needs.needs.single().draft?.why)
    }

    @Test
    fun `an answer sent again while the first is still being taken in is nobody's, so one draft goes into Gmail`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("c-1", AskDraft("gmail:1"))
        val job = next(pc)
        mail.slow = CompletableDeferred()
        val answer = WorkAnswer(true, """{"body":"Yes, I can come."}""")
        val first = async(Dispatchers.Default) { graph.mail.answered(job.id, pc.id, answer) }
        withTimeout(10_000) { mail.putting.await() }
        // The worker's given up waiting and sends it again, as it does: not taken, and nothing's put there twice.
        assertFalse(withTimeout(5_000) { graph.mail.answered(job.id, pc.id, answer) })
        assertNotNull(mail.slow).complete(Unit)
        assertTrue(first.await())
        assertEquals(listOf("1" to "Yes, I can come."), mail.drafts)
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        // And once it's taken in, a late copy is nobody's either.
        assertFalse(graph.mail.answered(job.id, pc.id, answer))
        assertEquals(1, mail.drafts.size)
    }

    @Test
    fun `an answer that can't be taken in fails its job, the PC's or the server's own, never leaving it taken`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        signedIn()
        mail.threads = listOf(thread())
        graph.mail.readGmail()
        graph.mail.runHere()
        // The server's own run: Gmail breaks as the draft's put there, twice, and the item says it wasn't made.
        answer = """{"body":"Yes, I can come."}"""
        mail.breaks = true
        fromThePhone("c-1", AskDraft("gmail:1"))
        withTimeout(10_000) {
            while (needs.needs.single().draft?.state != NeedDraft.State.Failed) { graph.mail.runHere(); delay(50) }
        }
        assertEquals("its answer couldn't be taken in", needs.needs.single().draft?.why)
        assertFalse(graph.queue.any(MailWork.DRAFT))
        // The PC's: the same, with its answer still said to be taken.
        val pc = worker()
        fromThePhone("c-2", AskDraft("gmail:1"))
        repeat(2) { assertTrue(graph.mail.answered(next(pc).id, pc.id, WorkAnswer(true, answer))) }
        assertEquals("its answer couldn't be taken in", needs.needs.single().draft?.why)
        assertFalse(graph.queue.any(MailWork.DRAFT))
        assertTrue(mail.drafts.isEmpty())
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
    fun `a conversation that holds a draft already gets no other, asked for or come while one's written, and the item says so`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        // One's there as the draft's asked for: nothing's queued, so nothing's written.
        mail.held = true
        fromThePhone("c-1", AskDraft("gmail:1"))
        withTimeout(10_000) { while (needs.needs.single().draft?.state != NeedDraft.State.Failed) delay(20) }
        assertEquals(NeedRules.DRAFT_THERE, needs.needs.single().draft?.why)
        assertFalse(graph.queue.any(MailWork.DRAFT))
        // Gone, and asked again: written; but one comes before it's put there, and stays the only one.
        mail.held = false
        fromThePhone("c-2", AskDraft("gmail:1"))
        val job = next(pc)
        mail.held = true
        assertTrue(graph.mail.answered(job.id, pc.id, WorkAnswer(true, """{"body":"Yes."}""")))
        assertEquals(NeedDraft.State.Failed, needs.needs.single().draft?.state)
        assertEquals(NeedRules.DRAFT_THERE, needs.needs.single().draft?.why)
        assertTrue(mail.drafts.isEmpty())
        // And with none there, it's saved.
        mail.held = false
        fromThePhone("c-3", AskDraft("gmail:1"))
        assertTrue(graph.mail.answered(next(pc).id, pc.id, WorkAnswer(true, """{"body":"Yes."}""")))
        assertEquals(listOf("1" to "Yes."), mail.drafts)
    }

    @Test
    fun `a draft gone from Gmail is taken off its item at the next read, the refusal for one there too, and it can be asked for again`() = runBlocking {
        signedIn()
        val pc = worker()
        waiting(pc)
        fromThePhone("c-1", AskDraft("gmail:1"))
        assertTrue(graph.mail.answered(next(pc).id, pc.id, WorkAnswer(true, """{"body":"Yes."}""")))
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        // The read finds it in the conversation: as it was. Then it's deleted in Gmail, and the next read finds none.
        delay(20)
        mail.threads = listOf(thread().copy(draft = true, ownDraft = true))
        graph.mail.readGmail()
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        mail.threads = listOf(thread().copy(draft = false, ownDraft = false))
        graph.mail.readGmail()
        assertEquals(null, needs.needs.single().draft)
        // Asked again, and saved while a read is under way that listed the conversation without it: that read can't say it's gone.
        fromThePhone("c-1b", AskDraft("gmail:1"))
        val late = next(pc)
        mail.during = { assertTrue(graph.mail.answered(late.id, pc.id, WorkAnswer(true, """{"body":"Yes."}"""))) }
        graph.mail.readGmail()
        mail.during = null
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        delay(20)
        graph.mail.readGmail()
        assertEquals(null, needs.needs.single().draft)
        // Asked again with another's draft there: refused; that one sent or deleted, the refusal goes.
        mail.held = true
        fromThePhone("c-2", AskDraft("gmail:1"))
        withTimeout(10_000) { while (needs.needs.single().draft?.state != NeedDraft.State.Failed) delay(20) }
        mail.held = false
        delay(20)
        graph.mail.readGmail()
        assertEquals(null, needs.needs.single().draft)
        fromThePhone("c-3", AskDraft("gmail:1"))
        assertEquals(NeedDraft.State.Asked, needs.needs.single().draft?.state)
    }

    @Test
    fun `with the PC away the server runs the reading itself, through Claude's API and on its record`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        // No worker is paired, so a wake doesn't delay the server's own work.
        graph.queue.woke(now, emptyList())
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
    fun `a stopped reading older than the wake grace still goes back to the PC before any paid call`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val pc = worker()
        val beforeSleep = now - 3_600_000L
        val id = graph.queue.add(MailWork.TRIAGE, WorkPayload(NeedsPrompts.TRIAGE, "", "## 1", MailWork.schema(NeedsPrompts.TRIAGE_SCHEMA)),
            needsPc = false, keys = listOf("gmail:1"), now = beforeSleep)
        assertEquals(id, poll(pc)?.id)
        val before = needs.pc
        assertTrue(before.there)
        assertTrue(graph.switch(SwitchesChange(asleep = true, running = SwitchesChange.CUT)).asleep)
        assertTrue(graph.queue.releaseStopped(id, pc.id))
        // An hour asleep. No worker poll updated last_seen_at during it.
        graph.queue.slept(beforeSleep)
        db.transaction { c -> c.createStatement().use { it.executeUpdate("UPDATE devices SET last_seen_at = $beforeSleep WHERE kind = 'worker'") } }
        assertFalse(graph.switch(SwitchesChange(asleep = false)).asleep)
        graph.mail.presence()
        graph.mail.runHere()
        assertEquals(before, needs.pc)
        assertEquals(beforeSleep, graph.devices.workerSeen())
        assertTrue(asked.isEmpty())
        assertEquals(id, poll(pc)?.id)
    }

    @Test
    fun `an old reading waits through wake grace even if the paired worker polls busy`() = runBlocking {
        made = graph(key = "a made-up key")
        graph.stores.settings.update { it.copy(aiEnabled = true) }
        val pc = worker()
        graph.queue.add(MailWork.TRIAGE, WorkPayload(NeedsPrompts.TRIAGE, "", "## 1", MailWork.schema(NeedsPrompts.TRIAGE_SCHEMA)),
            needsPc = false, keys = listOf("gmail:1"), now = now - 3_600_000L)
        graph.queue.woke(now, emptyList())
        assertNull(poll(pc, busy = true))
        graph.mail.runHere()
        assertTrue(asked.isEmpty())
        val end = now + MailWork.LEFT_TO_PC_MS
        assertTrue(graph.queue.reconnecting(end - 1, MailWork.LEFT_TO_PC_MS))
        assertFalse(graph.queue.reconnecting(end, MailWork.LEFT_TO_PC_MS))
        graph.queue.woke(now - MailWork.LEFT_TO_PC_MS, emptyList())
        graph.mail.runHere()
        assertEquals(1, asked.size)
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
        // Read by itself at any hour (D-194).
        graph.mail.schoolDue()
        // One read waiting is enough: asked for meanwhile, no second is queued.
        graph.mail.schoolDue()
        fromThePhone("c-0", ReadSchoolMail)
        withTimeout(10_000) { while (needs.school.askedAt == null) delay(20) }
        graph.mail.schoolDue()
        assertEquals(1, graph.queue.waitingForPc())
        val job = assertNotNull(poll(pc))
        assertEquals(MailWork.SCHOOL_MAIL, job.kind)
        assertNull(poll(pc))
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
        val stale = next(pc)
        assertEquals(MailWork.SCHOOL_DRAFT, stale.kind)
        assertTrue(stale.chrome)
        // The same asking's job isn't queued twice by a start's look.
        graph.mail.rearm()
        assertNull(poll(pc))
        // While the PC writes it they write again, and a draft's asked of the newer message: the old job's words aren't that draft.
        fromThePhone("c-2a", ReadSchoolMail)
        val other = worker()
        assertNull(poll(pc), "this worker still holds the draft")
        val reread = next(other)
        assertTrue(graph.mail.answered(reread.id, other.id, WorkAnswer(true, read.replace("15:10", "16:40"))))
        assertNull(needs.needs.single().draft)
        fromThePhone("c-2b", AskDraft(need.key))
        val draft = next(other)
        assertTrue(graph.mail.answered(stale.id, pc.id, WorkAnswer(true, """{"saved":true,"body":"An answer to what they first wrote.","why":""}""")))
        assertEquals(NeedDraft.State.Asked, needs.needs.single().draft?.state)
        assertTrue(graph.mail.answered(draft.id, other.id, WorkAnswer(true, """{"saved":true,"body":"Dear Sir,\n\nHere it is.","why":""}""")))
        assertEquals(NeedDraft.State.Saved, needs.needs.single().draft?.state)
        assertEquals("Dear Sir,\n\nHere it is.", needs.needs.single().draft?.text)
        // Put away by hand: a command, as on the phone.
        fromThePhone("c-3", DismissNeed(need.key))
        assertEquals(Need.Closed.Dismissed, needs.needs.single().closed)
        // A read the PC can't do twice is given up: said, with nothing left waiting.
        fromThePhone("c-4", ReadSchoolMail)
        repeat(2) { assertTrue(graph.mail.answered(next(pc).id, pc.id, WorkAnswer(false, why = "Chrome isn't open"))) }
        assertEquals("The school's mail couldn't be read: chrome isn't open", needs.school.note)
        assertNull(needs.school.askedAt)
    }

    @Test
    fun `the PC's there while its worker's been heard from in the last few minutes`() = runBlocking {
        val pc = worker()
        assertFalse(graph.mail.pcThere())
        poll(pc, busy = true)
        val now = System.currentTimeMillis()
        assertTrue(graph.mail.pcThere(now))
        assertTrue(graph.mail.pcThere(now + MailWork.PC_AWAY_MS - 30_000))
        assertFalse(graph.mail.pcThere(now + MailWork.PC_AWAY_MS + 30_000))
    }
}
