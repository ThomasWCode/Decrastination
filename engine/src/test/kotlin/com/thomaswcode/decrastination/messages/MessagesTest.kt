package com.thomaswcode.decrastination.messages

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.DayMark
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.ScreenChat
import com.thomaswcode.decrastination.core.ScreenRow
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.core.WhatsAppDays
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.MessagesState
import com.thomaswcode.decrastination.messages.MadeUpBackup.Change
import com.thomaswcode.decrastination.messages.MadeUpBackup.Row
import com.thomaswcode.decrastination.messages.MadeUpBackup.says
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.net.HttpResponse
import com.thomaswcode.decrastination.ui.MessagesPage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** WhatsApp on the phone through [Messages] (docs/spec/messages.md, D-180, D-181), on a temporary store and a server made up here. */
class MessagesTest {
    private val dir: File = Files.createTempDirectory("messages").toFile()
    private val clock = FixedClock(Fixtures.at("2026-12-09T16:30"))
    private val store = JsonStore(File(dir, "messages.json"), MessagesState.serializer(), ::MessagesState)
    private val group = "111-222@g.us"
    private val sender = "440000000001@s.whatsapp.net"

    /** The server as these tests have it: the days it holds, what's heard, and each thing asked of it. */
    private inner class Server : Http {
        val days = sortedMapOf<Long, MessageDay>()
        val heard = LinkedHashMap<String, HeardMessage>()
        var names: MessageNames? = null
        val asked = mutableListOf<String>()
        var down = false
        var code = 200
        var canMerge = true

        /** What happens on the phone as a part of a backup's on its way, once. */
        var meanwhile: (() -> Unit)? = null

        /** And as a part of what's been heard is, once. */
        var duringHeard: (() -> Unit)? = null
        private val json = Json { encodeDefaults = true }

        fun marks() = days.map { (day, of) -> WhatsAppDays.mark(day, of.messages) }

        private fun held() = MessagesHeld(days.values.sumOf { it.messages.size }, WhatsAppDays.whole(marks()), days.values.flatMap { it.messages }.maxOfOrNull { it.at }, heard.size)

        override fun get(url: String, headers: Map<String, String>): HttpResponse = answer(url, headers) {
            if (url.endsWith("/days")) json.encodeToString(ListSerializer(DayMark.serializer()), marks()) else json.encodeToString(MessagesHeld.serializer(), held())
        }

        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse = if (body.toByteArray().size > MessagesWire.MAX_BYTES) HttpResponse(413, "") else answer(url, headers) {
            if (url.endsWith("/clear")) {
                days.clear()
                heard.clear()
            } else if (url.endsWith("/heard")) {
                json.decodeFromString(HeardBatch.serializer(), body).messages.forEach { heard[it.id] = it }
                duringHeard?.also { duringHeard = null }?.invoke()
            } else {
                val batch = json.decodeFromString(MessageBatch.serializer(), body)
                batch.days.forEach {
                    if (url.endsWith("/merge")) {
                        val old = days[it.day]?.messages.orEmpty()
                        days[it.day] = MessageDay(it.day, (it.messages + old).distinctBy { message -> Triple(message.chat, message.id, message.mine) })
                    } else if (it.messages.isEmpty()) days.remove(it.day) else days[it.day] = if (it.more) MessageDay(it.day, days.getValue(it.day).messages + it.messages) else it
                }
                batch.names?.let { named ->
                    names = named
                    heard.values.toList().also { heard.clear() }.map { HeardRules.placed(it, named.chats) }.forEach { heard[it.id] = it }
                }
                batch.through?.let { through -> heard.values.removeIf { HeardRules.covered(it.at, it.heardAt, through.newest, through.at) } }
                meanwhile?.also { meanwhile = null }?.invoke()
            }
            json.encodeToString(MessagesHeld.serializer(), held())
        }

        private fun answer(url: String, headers: Map<String, String>, of: () -> String): HttpResponse {
            if (down) throw IOException("down")
            assertEquals("Bearer token", headers["Authorization"])
            asked += url.substringAfter("/api/messages").ifEmpty { "held" }
            if (!canMerge && url.endsWith("/merge")) return HttpResponse(404, "")
            return if (code == 200) HttpResponse(200, of()) else HttpResponse(code, "")
        }
    }

    private val server = Server()
    private var token: String? = "token"
    private var key: String? = MadeUpBackup.KEY
    private var folder: Map<BackupFile, ByteArray>? = emptyMap()
    private var soon = 0
    private var reads = 0

    private val ports = object : Messages.Ports {
        override fun files() = folder?.keys?.toList()
        override fun read(file: BackupFile): ByteArray = folder!!.getValue(file).also { reads++ }
        override fun key() = key
        override val reader = BackupReader(JdbcSql, File(dir, "open")) { emptyMap() }
        override fun sendSoon() { soon++ }
    }
    private val messages = Messages(store, clock, MessagesWire(server, { "https://server.example" }, { token }), ports)

    @AfterTest
    fun tidy() {
        dir.deleteRecursively()
    }

    private val day = 86_400_000L
    private val night = Fixtures.at("2026-12-09T02:00")

    private fun file(name: String, at: Long, bytes: ByteArray) = BackupFile(name, bytes.size.toLong(), at) to bytes

    /** Two days' messages in one group, the last of them a little before [night]. */
    private val rows = listOf(
        Row(2, group, "a", night - 2 * day, "Two days ago", sender = sender), Row(3, group, "b", night - day, "Yesterday", sender = sender), Row(4, group, "c", night - 60_000, "Last night", sender = sender),
    )

    private fun whole(rows: List<Row> = this.rows, at: Long = night) = file("msgstore.db.crypt15", at, MadeUpBackup.whole(rows, mapOf(group to "The netball group")))

    private fun notice(vararg lines: NoticeSeen.Line, tag: String? = HeardRules.tag(group), title: String = "The netball group", isGroup: Boolean = true) = NoticeSeen(tag, title, isGroup, lines.toList())

    private fun line(text: String, at: Long = clock.time, from: String? = "Aunt Example") = NoticeSeen.Line(from, text, at)

    @Test
    fun `a notification already posted cannot cross a switch or either kind of reset`() = runBlocking<Unit> {
        val pending = notice(line("Delayed"))
        val enabled = messages.activeRead
        messages.read(false)
        assertNull(messages.activeRead)
        messages.read(true)
        messages.heard(pending, enabled)
        val beforeClear = messages.activeRead
        messages.clear()
        messages.heard(pending, beforeClear)
        val beforeReset = messages.activeRead
        messages.resetByServer(clock.time)
        messages.heard(pending, beforeReset)
        assertTrue(store.value.heard.isEmpty())
        messages.heard(notice(line("Now")))
        assertEquals(listOf("Now"), store.value.heard.map { it.text })
    }

    @Test
    fun `a confirmed server reset cannot ask the server again or clear a newer notice`() = runBlocking<Unit> {
        messages.heard(notice(line("Before")))
        val reset = clock.time
        clock.time += 60_000
        messages.heard(notice(line("After")))
        repeat(2) { messages.resetByServer(reset) }
        assertFalse(store.value.clearing)
        assertEquals(listOf("After"), store.value.heard.map { it.text })
    }

    @Test
    fun `a backup's sent a day at a time, then only the days that differ, and read once`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.step()
        assertNull(store.value.problem)
        assertEquals(listOf("Two days ago", "Yesterday", "Last night"), server.days.values.flatMap { it.messages }.map { it.text })
        assertEquals("The netball group", server.names?.chats?.single()?.name)
        assertEquals(3, store.value.backup?.count)
        assertEquals(1, reads)
        // Nothing new: a question of what's held, and no more.
        server.asked.clear()
        messages.step()
        assertEquals(listOf("held"), server.asked)
        assertEquals(1, reads)
        // The night after: one edited, one deleted, one new. The days they're of alone.
        clock.time += day
        folder = folder!! + file(
            "msgstore-increment-1.db.crypt15", night + day,
            MadeUpBackup.increment(listOf(Change(3, group, "b2", night - day, sender = sender, content = says("Yesterday, put right")), Change(5, group, "d", night + day - 60_000, mine = true, content = says("Tonight"))), holds = 4, deleted = listOf(2)),
        )
        val sent = mutableListOf<Long>()
        val before = server.days.toMap()
        messages.step()
        server.days.forEach { (at, of) -> if (before[at] != of) sent += at }
        assertEquals(listOf("Yesterday, put right", "Last night", "Tonight"), server.days.values.flatMap { it.messages }.map { it.text })
        assertEquals(listOf(WhatsAppDays.of(night - day), WhatsAppDays.of(night + day - 60_000)), sent)
    }

    @Test
    fun `a server that's lost what it held is filled again, from the same backup, and with what's been heard`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.heard(notice(line("Just now")))
        messages.step()
        assertEquals(1, server.heard.size)
        // Cleared at your word, or a box made afresh.
        server.days.clear()
        server.heard.clear()
        messages.step()
        assertEquals(3, server.days.values.sumOf { it.messages.size })
        assertEquals(listOf("Just now"), server.heard.values.map { it.text })
        assertEquals(2, reads)
        // And with none of it lost, read again only where it's asked.
        messages.step()
        assertEquals(2, reads)
        messages.step(again = true)
        assertEquals(3, reads)
    }

    @Test
    fun `what's too long to go at once goes in parts, a day's or what's been heard`() = runBlocking<Unit> {
        // One day of more than the server takes at once, and one after it.
        val long = (1..300).map { Row(it.toLong() + 10, group, "l$it", night - day + it * 1_000L, "$it ".padEnd(60_000, 'é'), sender = sender) }
        folder = mapOf(whole(rows + long))
        messages.heard(notice(*(1..300).map { line("$it ".padEnd(60_000, 'é'), at = clock.time - it * 1_000L) }.toTypedArray()))
        messages.step()
        assertNull(store.value.problem)
        assertEquals(303, server.days.values.sumOf { it.messages.size })
        assertEquals(300, server.heard.size)
        // What's held is the backup's, so nothing's sent again.
        server.asked.clear()
        messages.step()
        assertEquals(listOf("held"), server.asked)
    }

    @Test
    fun `what one backup stood for isn't heard again after the next, its chat still unread`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.step()
        val unread = line("Still unread", at = clock.time)
        messages.heard(notice(unread))
        // Two nights, each with a backup that has it.
        for (n in 1..2) {
            clock.time = night + n * day + 6 * 3_600_000
            folder = mapOf(whole(rows + Row(5, group, "u", unread.at, "Still unread", sender = sender) + Row(5L + n, group, "n$n", night + n * day - 60_000, "Night $n", sender = sender), at = night + n * day))
            messages.step()
            assertTrue(store.value.heard.isEmpty())
            // A new one in the chat, and WhatsApp says all that's unread in it again.
            messages.heard(notice(unread, line("New $n")))
            assertEquals(listOf("New $n"), store.value.heard.map { it.text })
        }
    }

    @Test
    fun `a backup takes the place of what was heard before it, here and on the server`() = runBlocking<Unit> {
        folder = mapOf(whole())
        clock.time = night - 60_000 + 5_000
        messages.heard(notice(line("Last night", at = night - 60_000), line("Two days ago", at = night - 2 * day)))
        clock.time = night + 6 * 3_600_000
        messages.heard(notice(line("This morning")))
        assertEquals(3, store.value.heard.size)
        messages.step()
        // The last night's is within the margin of the backup's newest, so it waits for the next; this morning's isn't in it.
        assertEquals(listOf("Last night", "This morning"), store.value.heard.map { it.text })
        assertEquals(listOf("Last night", "This morning"), server.heard.values.map { it.text })
        // Heard by the chat's name till the backup named it: the chat's now, here and there alike.
        assertEquals(store.value.heard.map { it.id }, server.heard.keys.toList())
        assertTrue(store.value.heard.all { it.chat == group })
        assertTrue(store.value.heard.all { it.sent })
        // WhatsApp lists a chat's unread messages again with each new one: what the backup stood for isn't heard afresh.
        messages.heard(notice(line("Two days ago", at = night - 2 * day), line("And another")))
        assertEquals(listOf("Last night", "This morning", "And another"), store.value.heard.map { it.text })
    }

    @Test
    fun `one heard by the chat's name and again by its tag is one once a backup names the chat, and is sent once`() = runBlocking<Unit> {
        // Two chats of one name in the first backup, told apart only by a notification's tag, till the second has one of them.
        val other = "3@g.us"
        val twins = mapOf(group to "The netball group", other to "The netball group")
        folder = mapOf(file("msgstore.db.crypt15", night, MadeUpBackup.whole(rows + Row(5, other, "x", night - 60_000, "Elsewhere", sender = sender), twins)))
        messages.step()
        messages.heard(notice(line("Hello"), tag = null))
        messages.heard(notice(line("Hello")))
        assertEquals(setOf("name:The netball group", group), store.value.heard.map { it.chat }.toSet())
        folder = mapOf(whole(at = night + 3_600_000))
        messages.step()
        assertEquals(listOf(group), store.value.heard.map { it.chat })
        assertEquals(1, server.heard.size)
        server.asked.clear()
        messages.step()
        assertEquals(listOf("held"), server.asked, "the two hold the same, so nothing's sent again")
    }

    @Test
    fun `a notification's messages are heard once, under the chat the backup named, yours as yours`() = runBlocking<Unit> {
        // Before any backup, by the chat's name, WhatsApp's count off it.
        messages.heard(notice(line("Hello"), title = "The netball group (3 messages)"))
        assertEquals("name:The netball group" to "The netball group", store.value.heard.single().let { it.chat to it.chatName })
        folder = mapOf(whole())
        messages.step()
        messages.heard(notice(line("Are you coming?", from = "~ Somebody"), line("Yes", from = null), line("  ")))
        val fresh = store.value.heard.filter { it.chat == group && it.text != "Hello" }
        assertEquals(listOf("Are you coming?|Somebody|false", "Yes||true"), fresh.map { "${it.text}|${it.sender}|${it.mine}" })
        assertTrue(fresh.all { it.group && it.by == HeardBy.Notification })
        // Posted again with nothing new: nothing written, nothing sent.
        val was = store.value
        val asked = soon
        messages.heard(notice(line("Are you coming?", from = "~ Somebody"), line("Yes", from = null)))
        assertEquals(was, store.value)
        assertEquals(asked, soon)
        // In a chat of two, who sent it is the chat's name.
        messages.heard(notice(line("Hi", from = "Aunt Example"), tag = null, title = "Aunt Example", isGroup = false))
        assertEquals("" to false, store.value.heard.single { it.text == "Hi" }.let { it.sender to it.group })
    }

    @Test
    fun `the screen's read with the notifications, one message heard twice kept once`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.step()
        messages.heard(notice(line("On my way", at = clock.time - 20_000)))
        messages.heard(ScreenChat("The netball group", listOf(ScreenRow(null, false, "Aunt Example", "16:29", text = "On my way"), ScreenRow(null, true, null, "16:30", text = "Great"))))
        assertEquals(listOf("On my way" to HeardBy.Notification, "Great" to HeardBy.Screen), store.value.heard.map { it.text to it.by })
        // Scrolled back to what the backup holds: not heard again.
        messages.heard(ScreenChat("The netball group", listOf(ScreenRow("Yesterday", false, null, "02:00", text = "Yesterday"), ScreenRow("Today", false, null, "01:59", text = "Last night"))))
        assertFalse(store.value.heard.any { it.text == "Yesterday" })
    }

    @Test
    fun `switched off, nothing's heard, sent or read, and nothing of it stays here`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.heard(notice(line("Hello")))
        messages.read(on = false)
        assertEquals(MessagesState(reading = false), store.value)
        messages.heard(notice(line("Hello")))
        messages.heard(ScreenChat("The netball group", listOf(ScreenRow("Today", true, null, "16:29", text = "Hello"))))
        messages.step()
        assertEquals(MessagesState(reading = false), store.value)
        assertTrue(server.asked.isEmpty())
        messages.read(on = true)
        messages.step()
        assertEquals(3, store.value.backup?.count)
    }

    @Test
    fun `switched off as a backup's on its way, no more of it goes and nothing's kept`() = runBlocking<Unit> {
        // Three days, a part each.
        folder = mapOf(whole((0 until 4_500L).map { Row(it + 2, group, "k$it", night - 9 * day + (it / 1500) * day + it % 1500 * 1000, "Message $it", sender = sender) }))
        server.meanwhile = { runBlocking { messages.read(on = false) } }
        messages.step()
        assertEquals(1_500, server.days.values.sumOf { it.messages.size }, "the first part was on its way")
        assertNull(server.names, "the last part never went")
        assertEquals(MessagesState(reading = false), store.value)
    }

    @Test
    fun `switched off as what's been heard is on its way, no more of it goes`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.heard(notice(*(1..1_200).map { line("Message $it", at = clock.time - it * 1000L) }.toTypedArray()))
        server.duringHeard = { runBlocking { messages.read(on = false) } }
        messages.step()
        assertEquals(500, server.heard.size, "the first part was on its way")
        assertEquals(0, reads, "nor is the backup opened")
        assertEquals(MessagesState(reading = false), store.value)
    }

    @Test
    fun `what no backup came for is let go after a fortnight, with nothing new heard, paired or not`() = runBlocking<Unit> {
        key = null
        messages.heard(notice(line("Hello")))
        messages.step()
        clock.time += HeardRules.KEPT_MS
        messages.step()
        assertEquals(1, store.value.heard.size)
        clock.time += 1_000
        token = null
        messages.step()
        assertTrue(store.value.heard.isEmpty())
    }

    @Test
    fun `a reset lets go of what's here, and the next read brings it back`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.heard(notice(line("Hello")))
        messages.step()
        val asked = soon
        messages.clear()
        assertEquals(MessagesState(clearing = true), store.value)
        assertEquals(asked + 1, soon)
        server.asked.clear()
        messages.step()
        assertEquals("/clear", server.asked.first(), "before anything's sent")
        assertEquals(3, server.days.values.sumOf { it.messages.size })
        assertTrue(server.heard.isEmpty() && !store.value.clearing)
    }

    @Test
    fun `a reset clears the server with the reading off, and once it can be reached`() = runBlocking<Unit> {
        folder = mapOf(whole())
        messages.step()
        // As the reset's own words say to be rid of them, and either way round.
        for (offFirst in listOf(true, false)) {
            server.down = true
            if (offFirst) messages.read(on = false)
            messages.clear()
            messages.read(on = false)
            messages.step()
            assertEquals(MessagesState(reading = false, clearing = true), store.value, "still to be done")
            assertEquals(3, server.days.values.sumOf { it.messages.size })
            server.down = false
            messages.step()
            assertTrue(server.days.isEmpty())
            assertEquals(MessagesState(reading = false), store.value)
            server.asked.clear()
            messages.step()
            assertTrue(server.asked.isEmpty(), "nothing more is asked of it")
            messages.read(on = true)
            messages.step()
        }
    }

    @Test
    fun `one on its way in as the reading's switched off isn't kept`() = runBlocking<Unit> {
        // Heard while it was on; switched off before it could be kept.
        val late = object : WallClock by clock {
            override fun now(): Long = clock.now().also { runBlocking { messages.read(on = false) } }
        }
        Messages(store, late, MessagesWire(server, { "https://server.example" }, { token }), ports).heard(notice(line("Hello")))
        assertEquals(MessagesState(reading = false), store.value)
    }

    @Test
    fun `a missing increment or a bad intermediate count leaves history and provisional messages until a retry`() = runBlocking<Unit> {
        val base = whole()
        val first = file("msgstore-increment-1.db.crypt15", night + day, MadeUpBackup.increment(emptyList(), holds = 4))
        val middle = file("msgstore-increment-2.db.crypt15", night + 2 * day, MadeUpBackup.increment(listOf(
            Change(5, group, "new", night + day, mine = true, content = says("Newer")),
        ), holds = 5))
        val last = file("msgstore-increment-3.db.crypt15", night + 3 * day, MadeUpBackup.increment(emptyList(), holds = 5))
        messages.heard(notice(line("Provisional", at = night - day)))
        clock.time += 3 * day
        folder = mapOf(base, first, last)
        messages.step()
        assertNotNull(store.value.problem)
        assertNull(store.value.backup)
        assertTrue(server.days.isEmpty())
        assertEquals(1, store.value.heard.size)
        assertEquals(1, server.heard.size)
        // The final count would fit, but the one before it does not.
        val wrong = file(first.first.name, night + day, MadeUpBackup.increment(emptyList(), holds = 7))
        folder = mapOf(base, wrong, middle, last)
        messages.step()
        assertNotNull(store.value.problem)
        assertNull(store.value.backup)
        assertTrue(server.days.isEmpty())
        folder = mapOf(base, first, middle, last)
        messages.step()
        assertNull(store.value.problem)
        assertEquals(4, store.value.backup?.count)
        assertTrue(server.days.values.flatMap { it.messages }.any { it.text == "Newer" })
        val before = server.days.toMap()
        folder = mapOf(base, first)
        messages.step()
        assertNotNull(store.value.problem)
        assertEquals(before, server.days)
    }

    @Test
    fun `a backup of far fewer messages than the server holds takes none of them away, and says so`() = runBlocking<Unit> {
        folder = mapOf(whole((2L..11L).map { Row(it, group, "k$it", night - 3 * day + it * 1000, "Message $it", sender = sender) }))
        messages.step()
        folder = mapOf(whole(listOf(Row(2, group, "new", night + day - 60_000, "Set up afresh", sender = sender)), at = night + day))
        clock.time += day
        messages.heard(notice(line("Not covered", at = night - day)))
        server.canMerge = false
        messages.step()
        assertNotNull(store.value.problem)
        assertEquals(10, server.days.values.sumOf { it.messages.size })
        assertEquals(10, store.value.backup?.count)
        server.canMerge = true
        messages.step()
        assertNull(store.value.problem)
        assertEquals(1, store.value.heard.size)
        assertEquals(1, server.heard.size)
        assertEquals(11, server.days.values.sumOf { it.messages.size })
        assertEquals(true, store.value.backup?.shrunk)
        assertTrue("/merge" in server.asked)
        assertTrue("far fewer" in MessagesPage.backup(store.value, hasKey = true, filesAllowed = true, paired = true, now = clock.time, zone = clock.zone()).detail)
    }

    @Test
    fun `what stops a read is said in words, and it's tried at the next`() = runBlocking<Unit> {
        val good = mapOf(whole())
        folder = good
        key = MadeUpBackup.KEY.reversed()
        messages.step()
        assertEquals("The key doesn't open WhatsApp's backup", store.value.problem)
        key = MadeUpBackup.KEY
        server.down = true
        messages.step()
        assertEquals("The server can't be reached", store.value.problem)
        server.down = false
        server.code = 404
        messages.step()
        assertEquals("The server is behind this app: it can't hold WhatsApp's messages yet", store.value.problem)
        server.code = 401
        messages.step()
        assertEquals("The server doesn't know this phone: pair it again", store.value.problem)
        server.code = 200
        folder = mapOf(file("msgstore.db.crypt14", night, ByteArray(10)))
        messages.step()
        assertEquals("WhatsApp's folder has no end-to-end encrypted backup in it", store.value.problem)
        folder = mapOf(file("msgstore.db.crypt15", night, MadeUpBackup.whole(emptyList())))
        messages.step()
        assertEquals("WhatsApp's backup holds no messages", store.value.problem)
        folder = good
        messages.step()
        assertNull(store.value.problem)
        assertNotNull(store.value.backup)
    }

    @Test
    fun `with no key, no folder to look in or no server, what can be done is`() = runBlocking<Unit> {
        key = null
        folder = null
        messages.heard(notice(line("Hello")))
        messages.step()
        assertEquals(listOf("Hello"), server.heard.values.map { it.text }, "what's heard goes whether or not the backup can be read")
        assertNull(store.value.problem)
        token = null
        server.asked.clear()
        messages.heard(notice(line("More")))
        messages.step()
        assertTrue(server.asked.isEmpty())
        assertEquals(2, store.value.heard.size)
    }

    @Test
    fun `a long backup goes in parts, no day split between two`() = runBlocking<Unit> {
        val many = (0 until 4_500L).map { Row(it + 2, group, "k$it", night - 9 * day + (it / 1500) * day + it % 1500 * 1000, "Message $it", sender = sender) }
        folder = mapOf(whole(many))
        messages.step()
        assertEquals(4_500, server.days.values.sumOf { it.messages.size })
        assertEquals(4, server.asked.count { it == "/days" } - 1, "three days' parts and the names, beside the question of what it holds")
    }
}
