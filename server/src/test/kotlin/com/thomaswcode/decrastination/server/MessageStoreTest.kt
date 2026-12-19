package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.DayMark
import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.WhatsAppChat
import com.thomaswcode.decrastination.core.WhatsAppDays
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.core.WhatsAppMessage
import com.thomaswcode.decrastination.felix.FoundMessage
import com.thomaswcode.decrastination.messages.BackupThrough
import com.thomaswcode.decrastination.messages.MessageBatch
import com.thomaswcode.decrastination.messages.MessageDay
import com.thomaswcode.decrastination.messages.MessageNames
import com.thomaswcode.decrastination.messages.MessagesHeld
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** WhatsApp's messages on the server (docs/spec/messages.md §The server's copy, D-181): days taken whole, what's heard, and a clear. */
class MessageStoreTest {
    private val dir: File = Files.createTempDirectory("messages").toFile()
    private val file = File(dir, "messages.db")
    private val store = MessageStore(file)
    private val noon = Fixtures.at("2026-12-09T12:00")
    private val day = WhatsAppDays.of(noon)

    @AfterTest
    fun tidy() {
        runCatching { store.closeForATest() }
        dir.deleteRecursively()
    }

    private fun message(id: String, at: Long = noon, text: String = "Message $id") = WhatsAppMessage("1@g.us", id, false, "2@s.whatsapp.net", at, text = text)

    @Test
    fun `unsaved contact labels stay neutral across direct chats groups and live messages`() {
        val id = "440000000001@s.whatsapp.net"
        val direct = message("d").copy(chat = id, sender = "")
        val group = message("g").copy(sender = id)
        val name = "+440000000001"
        store.take(MessageBatch(listOf(MessageDay(day, listOf(direct, group))), names = MessageNames(
            listOf(WhatsAppChat(id, name), WhatsAppChat("1@g.us", "Group 1", true)), mapOf(id to name),
        )))
        store.hear(listOf(heard("just in").copy(sender = "+44 000 000 0001")))
        val label = store.chats(0).first { it.chat == id }.now.name
        assertTrue(label.startsWith("Unknown contact "))
        assertEquals(listOf(id to label), store.named(label))
        assertEquals(label, store.last(id, 1).single().chat)
        assertEquals(listOf(label, label), store.last("1@g.us", 2).map { it.sender })
        assertEquals(listOf("Group 1", "Group 1"), store.last("1@g.us", 2).map { it.chat })
    }

    private fun heard(text: String, at: Long = noon, heardAt: Long = at) =
        HeardMessage(HeardRules.id("1@g.us", false, "", at, WhatsAppKind.Text, text), "1@g.us", "The group", true, at = at, heardAt = heardAt, text = text, by = HeardBy.Notification)

    /** What a table holds, asked of the file itself. */
    private fun count(table: String): Int = DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM $table").use { it.next(); it.getInt(1) } } }

    @Test
    fun `a chat stands as its newest messages each way leave it, and whether WhatsApp told you of it outlives what was heard (D-183)`() {
        val mine = WhatsAppMessage("1@g.us", "m", true, "", noon + 1_000, text = "ok")
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a"), mine))), names = MessageNames(listOf(WhatsAppChat("1@g.us", "The group", true)), mapOf("2@s.whatsapp.net" to "A friend"))))
        var chat = store.chats(since = 0).single()
        assertEquals(listOf("1@g.us", "The group", noon, noon + 1_000, 0L, 0L), listOf(chat.chat, chat.now.name, chat.now.theirs, chat.now.mine, chat.now.notified, chat.now.shown))
        assertTrue("1@g.us" !in chat.now.key && chat.now.key.startsWith("whatsapp:"))
        store.hear(listOf(heard("later", at = noon + 600_000), heard("seen", at = noon + 700_000).copy(by = HeardBy.Screen)))
        // A backup stands for both: they go, and when they were heard stays.
        store.take(MessageBatch(through = BackupThrough(noon + 86_400_000, noon + 86_400_000)))
        assertEquals(0, count("heard"))
        chat = store.chats(since = 0).single()
        assertEquals(noon to (noon + 600_000 to noon + 700_000), chat.now.theirs to (chat.now.notified to chat.now.shown))
        assertEquals(emptyList(), store.chats(since = noon + 2_000))
        store.clear()
        assertEquals(0, count("live"))
    }

    @Test
    fun `what was heard before chats were read for what needs you counts as told of`() {
        store.hear(listOf(heard("theirs"), heard("seen", at = noon + 60_000).copy(by = HeardBy.Screen), heard("mine", at = noon + 120_000).copy(mine = true)))
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c -> c.createStatement().use { it.execute("DROP TABLE live") } }
        store.closeForATest()
        val again = MessageStore(file)
        try {
            assertEquals(noon to noon + 60_000, again.chats(since = 0).single().now.let { it.notified to it.shown })
        } finally {
            again.closeForATest()
        }
    }

    @Test
    fun `a chat's read by its name, newest last, and messages are found by every word, a wildcard taken as itself`() {
        val names = MessageNames(listOf(WhatsAppChat("1@g.us", "The netball group", true), WhatsAppChat("3@g.us", "Netball committee", true)), mapOf("2@s.whatsapp.net" to "A friend"))
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a", text = "Bring 50% of it"), message("b", at = noon + 60_000, text = "bring the rest"), message("c", at = noon + 120_000, text = "fine").copy(chat = "3@g.us"))), MessageDay(day - 1, listOf(message("old", at = noon - 86_400_000, text = "yesterday")))), names = names))
        store.hear(listOf(heard("bring it now", at = noon + 180_000)))
        assertEquals(listOf("bring it now" to true, "bring the rest" to false, "Bring 50% of it" to false), store.search(listOf("bring"), 10).map { it.text to it.live })
        assertEquals(listOf("Bring 50% of it"), store.search(listOf("IT", "50%"), 10).map { it.text })
        assertEquals(emptyList(), store.search(listOf("5_%"), 10))
        assertEquals(emptyList(), store.search(emptyList(), 10))
        assertEquals(1, store.search(listOf("bring"), 1).size)
        assertEquals(FoundMessage("The netball group", true, "A friend", false, noon + 60_000, WhatsAppKind.Text, "bring the rest"), store.search(listOf("rest"), 1).single())
        assertEquals(listOf("The netball group"), store.named("the netball GROUP").map { it.second })
        assertEquals(listOf("The netball group", "Netball committee"), store.named("netball").map { it.second }, "the one spoken in last first")
        assertEquals(emptyList(), store.named("hockey") + store.named("🏐"))
        assertEquals(listOf("bring the rest", "bring it now"), store.last("1@g.us", 2).map { it.text })
        assertEquals(listOf("yesterday"), store.last("1@g.us", 9, before = noon - 1, from = noon - 2 * 86_400_000).map { it.text })
    }

    @Test
    fun `a day's taken whole in place of what was held of it, and an empty one is a day gone`() {
        assertEquals(MessagesHeld(0, WhatsAppDays.whole(emptyList()), null, 0), store.held())
        val first = listOf(message("a"), message("b"))
        val next = listOf(message("c", at = noon + 86_400_000))
        val held = store.take(MessageBatch(listOf(MessageDay(day, first), MessageDay(day + 1, next))))
        assertEquals(3, held.count)
        assertEquals(noon + 86_400_000, held.newest)
        // The digests the phone makes of the same days, so the two can be told the same.
        val marks = listOf(WhatsAppDays.mark(day, first), WhatsAppDays.mark(day + 1, next))
        assertEquals(marks, store.days())
        assertEquals(WhatsAppDays.whole(marks), held.mark)
        // One edited, one deleted.
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a", text = "Put right"))))))
        assertEquals(2, store.held().count)
        assertEquals(listOf(DayMark(day, 1, WhatsAppDays.hash(listOf(message("a", text = "Put right")))), marks[1]), store.days())
        store.take(MessageBatch(listOf(MessageDay(day + 1))))
        assertEquals(listOf(day), store.days().map { it.day })
        assertEquals(1, count("messages"))
    }

    @Test
    fun `the rest of a day too long to go at once is beside what came first, the day's digest all of it`() {
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("old"))))))
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a"))))))
        assertEquals(WhatsAppDays.mark(day, listOf(message("a"))), store.days().single())
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("b"), message("c", text = "")), more = true))))
        assertEquals(WhatsAppDays.mark(day, listOf(message("a"), message("b"), message("c", text = ""))), store.days().single())
        assertEquals(3, store.held().count)
    }

    @Test
    fun `a message under another day than its own isn't kept there`() {
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a"), message("b", at = noon - 86_400_000))))))
        assertEquals(WhatsAppDays.mark(day, listOf(message("a"))), store.days().single())
    }

    @Test
    fun `a small backup merges disjoint ids even on overlapping days and retains names and provisional messages`() {
        val original = listOf(message("a"), message("b"))
        val old = MessageNames(listOf(WhatsAppChat("1@g.us", "Old group", true)), mapOf("2@s.whatsapp.net" to "A friend"))
        val fresh = MessageNames(listOf(WhatsAppChat("3@g.us", "New group", true)), emptyMap())
        for (size in 1..3) {
            store.take(MessageBatch(listOf(MessageDay(day, original)), names = old))
            store.hear(listOf(heard("Earlier", at = noon - 3_600_000)))
            val additions = (1..size).map { message("new-$it") }
            val batch = MessageBatch(listOf(MessageDay(day, additions)), names = fresh, through = BackupThrough(noon, noon))
            repeat(2) { store.take(batch, merge = true) }
            assertEquals(WhatsAppDays.mark(day, original + additions), store.days().single())
            assertEquals(2, count("chats"))
            assertEquals(1, count("people"))
            assertEquals(1, store.held().heard)
            assertEquals("Old group", store.chats(since = 0).single().now.name)
            // A later, complete history can still propagate real deletions.
            store.take(batch)
            assertEquals(WhatsAppDays.mark(day, additions), store.days().single())
            assertEquals(1, count("chats"))
            assertEquals(0, count("people"))
            assertEquals(0, store.held().heard)
        }
    }

    @Test
    fun `the names are the last backup's alone`() {
        store.take(MessageBatch(names = MessageNames(listOf(WhatsAppChat("1@g.us", "Old name", true), WhatsAppChat("3@g.us", "Gone", true)), mapOf("2@s.whatsapp.net" to "Aunt Example"))))
        store.take(MessageBatch(names = MessageNames(listOf(WhatsAppChat("1@g.us", "New name", true)), emptyMap())))
        assertEquals(1, count("chats"))
        assertEquals(0, count("people"))
    }

    @Test
    fun `what's heard stays till a backup stands for it, one sent twice kept once`() {
        val old = heard("Old", at = noon - 3_600_000)
        val late = heard("Late", at = noon - 3_600_000, heardAt = noon + 60_000)
        val new = heard("New", at = noon - 60_000)
        assertEquals(3, store.hear(listOf(old, late, new)).heard)
        assertEquals(3, store.hear(listOf(old)).heard)
        // The backup's newest at noon, written a minute before the late one reached the phone.
        assertEquals(2, store.take(MessageBatch(through = BackupThrough(noon, noon + 30_000))).heard)
    }

    @Test
    fun `what no backup ever stood for goes after a fortnight, as it does on the phone`() {
        store.hear(listOf(heard("Old"), heard("New", at = noon + 1)))
        store.tidy(noon + HeardRules.KEPT_MS)
        assertEquals(2, store.held().heard)
        store.tidy(noon + HeardRules.KEPT_MS + 1)
        assertEquals(listOf("New"), store.heard().map { it.text })
        // And past the most the phone keeps, the oldest.
        store.hear((1..HeardRules.MAX_KEPT).map { heard("$it", at = noon + 1_000 + it) })
        store.tidy(noon)
        assertEquals(HeardRules.MAX_KEPT to "1", store.heard().let { it.size to it.first().text })
    }

    @Test
    fun `what was heard by a chat's name goes under the chat once a backup names it, as the phone puts it`() {
        val byName = heard("Hello").let { it.copy(id = "by-name", chat = "name:The group", sender = "Aunt Example") }
        val twins = heard("Hi").let { it.copy(id = "twins", chat = "name:Twins", chatName = "Twins") }
        store.hear(listOf(byName, twins))
        val chats = listOf(WhatsAppChat("1@g.us", "The group", true), WhatsAppChat("2@g.us", "Twins", true), WhatsAppChat("3@g.us", "Twins", true))
        store.take(MessageBatch(names = MessageNames(chats, emptyMap())))
        val held = store.heard()
        // As it'd be heard now; of two chats of one name, neither's taken for it.
        assertEquals(setOf(HeardRules.placed(byName, chats).copy(sent = true), twins.copy(sent = true)), held.toSet())
        assertEquals("1@g.us" to HeardRules.id("1@g.us", false, "Aunt Example", noon, WhatsAppKind.Text, "Hello"), held.single { it.text == "Hello" }.let { it.chat to it.id })
    }

    @Test
    fun `a part that fails leaves everything as it was`() {
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a"))))))
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c -> c.createStatement().use { it.execute("CREATE TRIGGER no BEFORE INSERT ON people BEGIN SELECT RAISE(ABORT, 'no'); END") } }
        val before = store.held()
        assertTrue(runCatching { store.take(MessageBatch(listOf(MessageDay(day, listOf(message("b"), message("c")))), MessageNames(emptyList(), mapOf("x" to "y")))) }.isFailure)
        assertEquals(before, store.held())
    }

    @Test
    fun `cleared, nothing's left in any table, and the file's room is given back`() {
        val text = "Words that take room ".repeat(40)
        store.take(MessageBatch(listOf(MessageDay(day, (1..2_000).map { message("$it", text = text) })), MessageNames(listOf(WhatsAppChat("1@g.us", "The group", true)), mapOf("2" to "Aunt Example"))))
        store.hear(listOf(heard("Hello")))
        val was = store.bytes
        store.clear()
        assertEquals(MessagesHeld(0, WhatsAppDays.whole(emptyList()), null, 0), store.held())
        for (table in listOf("messages", "days", "chats", "people", "heard")) assertEquals(0, count(table), table)
        assertTrue(store.bytes < was / 10, "${store.bytes} of $was")
        assertTrue("Words that take room" !in file.readText(Charsets.ISO_8859_1), "nothing of them is left in the file")
    }

    @Test
    fun `what's held is there at the next start, and a file that isn't a database is begun again`() {
        store.take(MessageBatch(listOf(MessageDay(day, listOf(message("a"))))))
        store.closeForATest()
        val again = MessageStore(file)
        assertEquals(1, again.held().count)
        again.closeForATest()
        listOf("-wal", "-shm").forEach { File(file.path + it).delete() }
        file.writeText("not a database, whatever it was before ".repeat(200))
        val fresh = MessageStore(file)
        assertEquals(0, fresh.held().count)
        assertEquals(1, fresh.take(MessageBatch(listOf(MessageDay(day, listOf(message("a")))))).count)
        fresh.closeForATest()
    }
}
