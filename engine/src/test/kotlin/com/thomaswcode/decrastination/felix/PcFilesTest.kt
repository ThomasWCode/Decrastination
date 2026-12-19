package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.PcStep
import com.thomaswcode.decrastination.core.Speaker
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Felix on your PC and Files (D-190, D-191; docs/spec/felix.md §Your PC, §Files): a job asked of the PC from your own words, its asks
 * and what it did in the chat; a file read, sent with his round, and an email's attachments put in Files, each through his answer as
 * the app reads it ([FelixHarness]).
 */
class PcFilesTest {
    private val felix = FelixHarness(start = "2026-12-13T17:00").apply { reach.there = true }
    private val stores = felix.stores

    @AfterTest
    fun close() = felix.close()

    private fun last() = stores.chat.value.messages.last { it.from == Speaker.Felix }

    private fun pc(brief: String, files: String = "") = """{"type":"Pc","title":"$brief","eventKey":"$files","taskId":""}"""

    private val essay = ChatFile("0a1b2c3d4e5f6a7b8c9d", "essay.docx", 48_213, "application/vnd.openxmlformats-officedocument.wordprocessingml.document")

    @Test
    fun `a file or an email's attachments are looked at by their own words`() {
        assertEquals(LookUp.File("0a1b2c3d4e5f6a7b8c9d"), LookUp.of("file: 0A1B2C3D4E5F6A7B8C9D"))
        assertEquals(LookUp.Attachments("1789012345"), LookUp.of("attach:gmail:1789012345"))
        for (word in listOf("file:", "file:notes.pdf", "file:0123", "attach:", "attach:abc")) assertNull(LookUp.of(word), word)
        for (look in listOf(LookUp.File("0a1b2c3d4e5f6a7b8c9d"), LookUp.Attachments("12"))) assertEquals(look, LookUp.of(look.word))
    }

    @Test
    fun `a job for your PC is asked from your own words, given them beside his brief and the files it needs`() = runBlocking {
        felix.answers(felix.chatAnswer("asking your pc", changes = "[${pc("save the essay to Documents as a PDF", "files:0a1b2c3d4e5f6a7b8c9d, nonsense")}]"))
        assertTrue(felix.conversation.ask("save my essay to documents as a pdf", files = listOf(essay)))
        felix.settle()
        val job = felix.reach.pcs.single()
        assertEquals("save the essay to Documents as a PDF", job.brief)
        assertEquals("[file: essay.docx] save my essay to documents as a pdf", job.said)
        assertEquals(listOf(essay.id), job.files)
        assertEquals(stores.chat.value.messages.last { it.from == Speaker.You }.id, job.messageId)
        assertTrue(last().acts.any { it.line.startsWith("Asked your PC: “save the essay to Documents as a PDF”") })
        // The file that isn't one in Files is left out, and said.
        assertTrue("a file for the PC's job that isn't one in Files" in last().note.orEmpty(), last().note)
        // Your message keeps its file, named for him.
        assertEquals(listOf(essay), stores.chat.value.messages.last { it.from == Speaker.You }.files)
    }

    @Test
    fun `a job the PC can't take is said as not made, and one a message is the most`() = runBlocking {
        felix.reach.noPc = "a file it needs isn't in Files any more"
        felix.answers(felix.chatAnswer("asking", changes = "[${pc("tidy downloads")},${pc("and the desktop")}]"))
        assertTrue(felix.conversation.ask("tidy my downloads and my desktop"))
        felix.settle()
        assertEquals(listOf("tidy downloads"), felix.reach.pcs.map { it.brief })
        val refused = last().acts.single { it.problem }
        assertTrue("a file it needs isn't in Files any more" in refused.line, refused.line)
    }

    @Test
    fun `a PDF looked at goes with his next round as a document`() = runBlocking {
        val id = "fedcba9876543210fedc"
        val bytes = "%PDF-1.4 made up".toByteArray()
        felix.reach.brings["file:$id"] = ReachText.fileAttached("notes.pdf", pdf = true)
        felix.reach.attachedFiles[id] = Attached(id, "notes.pdf", pdf = true, bytes)
        felix.answers(felix.chatAnswer("reading it", details = """["file:$id"]"""))
        felix.answers(felix.chatAnswer("it says friday"))
        assertTrue(felix.conversation.ask("what does the notes file say about the deadline?"))
        felix.settle()
        felix.server.takeRequest()
        val second = felix.server.takeRequest().body.readUtf8()
        assertTrue("\"document\"" in second && Base64.getEncoder().encodeToString(bytes) in second)
        assertEquals("it says friday", last().text)
    }

    @Test
    fun `PDFs past what one round can carry are said to him as not sent, not sent`() = runBlocking {
        val big = ByteArray(15 * 1024 * 1024) { 'a'.code.toByte() }
        val first = "aaaaaaaaaaaaaaaaaaa1"
        val second = "aaaaaaaaaaaaaaaaaaa2"
        for (id in listOf(first, second)) {
            felix.reach.brings["file:$id"] = ReachText.fileAttached("$id.pdf", pdf = true)
            felix.reach.attachedFiles[id] = Attached(id, "$id.pdf", pdf = true, big)
        }
        felix.answers(felix.chatAnswer("reading them", details = """["file:$first","file:$second"]"""))
        felix.answers(felix.chatAnswer("read the first"))
        assertTrue(felix.conversation.ask("read both pdfs"))
        felix.settle()
        felix.server.takeRequest()
        val second2 = felix.server.takeRequest().body.readUtf8()
        assertEquals(1, Regex("\"document\"").findAll(second2).count())
        assertTrue("$second.pdf” couldn't be read here: only one PDF fits per message" in second2)
        assertTrue("ask them to send it in a separate message" in second2)
    }

    @Test
    fun `an email's attachments put in Files come with his answer, to download`() = runBlocking {
        val form = ChatFile("abcdefabcdefabcdef12", "trip-form.pdf", 2_048, "application/pdf")
        felix.reach.puts["1789"] = Put(ReachText.attachments("1789", listOf(form), emptyList()), listOf(form))
        felix.answers(felix.chatAnswer("getting it", details = """["attach:1789"]"""))
        felix.answers(felix.chatAnswer("it's in files"))
        assertTrue(felix.conversation.ask("can you get me the trip form from that email?"))
        felix.settle()
        assertTrue("attach:1789" in felix.reach.looked)
        assertEquals(listOf(form), last().files)
        assertEquals(listOf("Looked for an email's attachments.", "Put in Files: “trip-form.pdf”."), last().acts.map { it.line })
        felix.server.takeRequest()
        assertTrue(form.id in felix.server.takeRequest().body.readUtf8())
    }

    @Test
    fun `an email with no attachments is said as looked at, never as put in Files`() = runBlocking {
        felix.reach.puts["1790"] = Put(ReachText.attachments("1790", emptyList(), emptyList()), emptyList())
        felix.answers(felix.chatAnswer("looking", details = """["attach:1790"]"""))
        felix.answers(felix.chatAnswer("that one's got no attachments"))
        assertTrue(felix.conversation.ask("put that email's attachments in files"))
        felix.settle()
        assertEquals(listOf("Looked for an email's attachments."), last().acts.map { it.line })
        assertTrue(last().files.isEmpty())
    }

    @Test
    fun `what the PC asks waits for your answer, kept once, and what it did is his message with its files and steps`() = runBlocking {
        val id = felix.conversation.askPc(PcAsk("job-1", PcAsk.Kind.Step, "rm old.txt", "Bash", until = felix.clock.now() + PcAsk.STEP_MS))
        val asked = stores.chat.value.messages.single { it.id == id }
        assertEquals(MessageKind.Ask, asked.kind)
        assertTrue(asked.ask!!.waiting(felix.clock.now()))
        // Past its five minutes your answer isn't taken, as its worker has stopped waiting for it.
        val late = felix.conversation.askPc(PcAsk("job-1", PcAsk.Kind.Step, "rm late.txt", "Bash", until = felix.clock.now() + PcAsk.STEP_MS))
        felix.clock.time += PcAsk.STEP_MS
        assertFalse(felix.conversation.answerPcAsk(late, allow = true))
        assertEquals(PcAsk.State.Unanswered, stores.chat.value.messages.single { it.id == late }.ask!!.state)
        felix.clock.time -= PcAsk.STEP_MS
        assertTrue(felix.conversation.answerPcAsk(id, allow = true))
        assertFalse(felix.conversation.answerPcAsk(id, allow = false), "answered once")
        assertEquals(PcAsk.State.Allowed, stores.chat.value.messages.single { it.id == id }.ask!!.state)
        felix.conversation.pcDone("done, it's on your desktop", listOf(essay), listOf(PcStep("Bash", "rm old.txt", PcStep.How.Allowed)))
        val done = last()
        assertEquals(MessageKind.Pc, done.kind)
        assertEquals(listOf(essay), done.files)
        assertEquals("You allowed: Bash: rm old.txt", done.steps.single().line)
    }
}
