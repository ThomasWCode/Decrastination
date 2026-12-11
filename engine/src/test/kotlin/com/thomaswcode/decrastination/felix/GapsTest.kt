package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Act
import com.thomaswcode.decrastination.core.ChatAction
import com.thomaswcode.decrastination.core.ChatActs
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.ChatSummary
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * The gaps closed in the chat (docs/spec/felix.md §What he can do), through the Conversation on
 * temporary stores, his answers from a stand-in for Claude's API ([FelixHarness]): a source read now (G2), and a task
 * opened where it lives (G3).
 */
class GapsTest {
    private val felix = FelixHarness("2026-10-20T17:00")
    private val conversation = felix.conversation
    private val stores = felix.stores
    private val now = felix.clock.now()

    @AfterTest
    fun close() = felix.close()

    /** A Teams worksheet due tomorrow morning, half an hour with no steps. */
    private val sheet = TaskItem(
        id = "teams:sheet", source = Source.Teams, sourceId = "sheet", title = "Forces worksheet", dueAt = Fixtures.at("2026-10-21T09:00"),
        kind = Kind.Homework, sourceEffortMin = 30, firstSeenAt = now, lastSeenAt = now,
    )

    private fun answer(reply: String, actions: List<String> = emptyList()) =
        """{"reply":"$reply","newTasks":[],"changes":[],"memories":[],"suggestedReplies":[],"actions":[${actions.joinToString(",")}],"research":"","details":[]}"""

    private fun action(type: String, taskId: String = "", value: String = "") = """{"type":"$type","taskId":"$taskId","stepIndex":-1,"setting":"","value":"$value"}"""

    /** His answer to [words], made, and the message it is. */
    private fun asked(words: String, answer: String): ChatMessage = runBlocking {
        felix.answers(answer)
        assertTrue(conversation.ask(words))
        felix.settle()
        stores.chat.value.messages.last { it.from == Speaker.Felix }
    }

    private fun canUndo(message: ChatMessage, i: Int): Boolean {
        val m = stores.chat.value.messages.first { it.id == message.id }
        return ChatActs.canUndo(m.acts[i], stores.tasks.value.tasks, stores.settings.value, stores.chat.value.messages)
    }

    /** His sync action (G2): [source] read, about [taskId]. */
    private fun sync(source: String, taskId: String = "") = """{"type":"sync","taskId":"$taskId","stepIndex":-1,"setting":"$source","value":""}"""

    @Test
    fun `asked to check Teams with the chat on screen, its widget's sync is asked too, and a refusal is said`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        conversation.chatInFront = true
        val his = asked("I've handed it in, check Teams", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        assertEquals(1 to listOf(setOf(Source.Teams)), felix.teamsSyncs to felix.synced.toList())
        assertEquals(FelixWords.TEAMS_SYNCING, his.acts.single().line)
        // Refused (its service off, already syncing): what the widget has, and why.
        felix.teamsRefusal = "The Teams widget is already syncing"
        val again = asked("check Teams again", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        assertEquals("Asked Teams to read what the Teams widget has: its sync didn't start (the Teams widget is already syncing)", again.acts.single().line)
        // Another source is only read, its own way.
        val gmail = asked("check Gmail", answer("Reading Gmail.", listOf(sync("Gmail", ""))))
        assertEquals("Asked Gmail to read", gmail.acts.single().line)
        assertEquals(2, felix.teamsSyncs)
    }

    @Test
    fun `asked to check the school's email, the PC is asked to read it now, and told where it isn't on`() = runBlocking {
        felix.pcThere = true
        val his = asked("check my school email", answer("Reading it.", listOf(sync("Outlook"))))
        assertEquals(1, felix.schoolReads)
        assertEquals(FelixWords.SCHOOL_READING, his.acts.single().line)
        assertFalse(his.acts.single().problem)
        assertTrue(felix.synced.isEmpty(), "no source of tasks is read for it")
        // By another name of it, and with the PC off: asked for all the same, and said to be waiting.
        felix.pcThere = false
        val waits = asked("and again", answer("Reading it.", listOf(sync("school mail"))))
        assertEquals(2, felix.schoolReads)
        assertEquals(Act.NOT_MADE + FelixWords.SCHOOL_WAITS, waits.acts.single().line)
        assertTrue(waits.acts.single().problem)
    }

    @Test
    fun `asked to check Teams on the server, it's the phone's to read, and its widget's sync the phone's to start`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        felix.teamsOnPhone = true
        conversation.chatInFront = true
        val his = asked("I've handed it in, check Teams", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        assertEquals(listOf(setOf(Source.Teams)), felix.synced.toList())
        assertEquals(0, felix.teamsSyncs, "not started from here, whatever chat's on screen")
        assertEquals(FelixWords.TEAMS_ON_PHONE, his.acts.single().line)
    }

    @Test
    fun `asked to check a source on the server with no phone to reach, it's said not made, not asked`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        felix.teamsOnPhone = true
        felix.syncAsked = false
        val his = asked("I've handed it in, check Teams", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        assertEquals(listOf(setOf(Source.Teams)), felix.synced.toList())
        assertEquals("Not made: asking the phone to read Teams: it couldn't be reached, so it reads it at its own sync.", his.acts.single().line)
        assertTrue(his.acts.single().problem)
        val anki = asked("check Anki", answer("Reading Anki.", listOf(sync("Anki", ""))))
        assertEquals(Act.NOT_MADE + FelixWords.notAsked("Anki"), anki.acts.single().line)
        assertEquals("1 not made", ChatSummary.line(anki).wrong)
    }

    @Test
    fun `asked to check a source, it's read now, said with no Undo, and his note says how the task he was asked about changed`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        val his = asked("I've handed it in, check Teams", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        assertEquals(listOf(setOf(Source.Teams)), felix.synced)
        // The chat not on screen: what the widget has, its sync not started (D-11), and said.
        assertEquals("Asked Teams to read what the Teams widget has: the chat wasn't on screen to start its sync", his.acts.single().line)
        assertEquals(0, felix.teamsSyncs)
        assertNull(his.acts.single().action)
        // A read that changes nothing says nothing, and he keeps watching.
        conversation.afterSync()
        assertTrue(stores.chat.value.messages.none { it.kind == MessageKind.Note })
        // Teams' read finds it handed in: his note says so, once. (A quota missed, not done, says nothing: Merge's Missed.)
        stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(status = Status.Done, doneAt = now) }) }
        conversation.afterSync()
        conversation.afterSync()
        val note = stores.chat.value.messages.single { it.kind == MessageKind.Note }
        assertEquals("Teams says “Forces worksheet” is handed in.", note.text)
        assertTrue(note.byApp && note.about.taskId == sheet.id)
    }

    @Test
    fun `a change made here while the read was asked for isn't said as the source's, only what the source says`() = runBlocking {
        val given = sheet.copy(sourceValues = SourceValues(Kind.Homework, sheet.dueAt, null, sheet.title))
        stores.tasks.update { it.copy(tasks = listOf(given)) }
        asked("check Teams", answer("Reading Teams.", listOf(sync("Teams", given.id))))
        // A due date of yours laid over it meanwhile, and a name of yours: the source's own unchanged, nothing said.
        stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(dueAt = Fixtures.at("2026-10-22T09:00"), title = "My worksheet") }) }
        conversation.afterSync()
        assertTrue(stores.chat.value.messages.none { it.kind == MessageKind.Note })
        // Teams' own deadline moved: said.
        stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(sourceValues = it.sourceValues!!.copy(dueAt = Fixtures.at("2026-10-23T09:00"))) }) }
        conversation.afterSync()
        val note = stores.chat.value.messages.single { it.kind == MessageKind.Note }
        assertTrue(note.text.startsWith("Teams says “My worksheet” is due"), note.text)
    }

    @Test
    fun `a change first seen by a read after the watch is over says nothing`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        asked("check Teams", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        // No read till past the quarter of an hour, which then finds it handed in.
        felix.clock.time = now + 20 * 60_000L
        stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(status = Status.Done, doneAt = felix.clock.time) }) }
        conversation.afterSync()
        assertTrue(stores.chat.value.messages.none { it.kind == MessageKind.Note })
    }

    @Test
    fun `a read of one source about another's task is made, but the task isn't watched`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        val his = asked("check Gmail for the worksheet", answer("Reading Gmail.", listOf(sync("Gmail", sheet.id))))
        assertEquals(listOf(setOf(Source.Gmail)), felix.synced)
        assertTrue(his.note!!.contains("it's from Teams"), his.note)
        stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(status = Status.Done, doneAt = now) }) }
        conversation.afterSync()
        assertTrue(stores.chat.value.messages.none { it.kind == MessageKind.Note })
    }

    @Test
    fun `a read past the watch says nothing, and a source the app doesn't read is refused`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        asked("check Teams", answer("Reading Teams.", listOf(sync("Teams", sheet.id))))
        felix.clock.time = now + 20 * 60_000L
        conversation.afterSync()
        stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(dueAt = Fixtures.at("2026-10-23T09:00")) }) }
        conversation.afterSync()
        assertTrue(stores.chat.value.messages.none { it.kind == MessageKind.Note })
        val refused = asked("check Moodle", answer("Can't.", listOf(sync("Moodle"))))
        assertTrue(refused.acts.isEmpty() && refused.note!!.contains("Moodle"))
        assertEquals(1, felix.synced.size)
    }

    @Test
    fun `asked to open a task where it lives, it's opened at once with no card and said, and one of your own has its page here`() = runBlocking {
        val own = OwnTaskRules.create(OwnTask(title = "Poster"), "p", now)
        stores.tasks.update { it.copy(tasks = listOf(sheet, own)) }
        conversation.chatInFront = true
        val his = asked("open them in their apps", answer("Opening it in Teams.", listOf(action("open", sheet.id, "source"), action("open", own.id, "source"))))
        assertEquals(listOf(sheet.id), felix.ports.opened)
        assertEquals("Opened in Teams: Forces worksheet", his.acts.single().line)
        assertNull(his.acts.single().action)
        assertEquals(listOf(own.id), his.proposals.mapNotNull { it.open })
    }

    @Test
    fun `the chat left while a task opened where it lives, its card is there too`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        conversation.chatInFront = true
        felix.ports.whileOpening = { conversation.chatInFront = false }
        val his = asked("open it in Teams", answer("Opening it in Teams.", listOf(action("open", sheet.id, "source"))))
        assertEquals(listOf(sheet.id), felix.ports.opened)
        assertEquals(listOf(sheet.id), his.proposals.mapNotNull { it.open })
        assertTrue(his.acts.single().line.startsWith("Opened in Teams: Forces worksheet") && "its card's here" in his.acts.single().line, his.acts.toString())
    }

    @Test
    fun `with the chat not on screen, a task to open where it lives comes on a card instead, and says why`() = runBlocking {
        stores.tasks.update { it.copy(tasks = listOf(sheet)) }
        conversation.chatInFront = false
        val his = asked("open it in Teams", answer("Opening it in Teams.", listOf(action("open", sheet.id, "source"))))
        assertTrue(felix.ports.opened.isEmpty())
        assertEquals(listOf(sheet.id), his.proposals.mapNotNull { it.open })
        assertEquals("On its card, not opened in Teams: the chat wasn't on screen.", his.acts.single().line)
    }

}
