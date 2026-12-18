package com.thomaswcode.decrastination.messages

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.WhatsAppChat
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.messages.MadeUpBackup.Change
import com.thomaswcode.decrastination.messages.MadeUpBackup.Row
import com.thomaswcode.decrastination.messages.MadeUpBackup.says
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** WhatsApp's backup opened and read (docs/spec/messages.md §The backup), from files made up in the shapes its own have. */
class BackupReaderTest {
    private val temp: File = Files.createTempDirectory("backup").toFile()
    private val asked = mutableListOf<Set<String>>()
    private val reader = BackupReader(JdbcSql, File(temp, "open")) { numbers ->
        asked += numbers
        mapOf("440000000001" to "Aunt Example").filterKeys { it in numbers }
    }
    private val at = Fixtures.at("2026-12-07T18:30")

    @AfterTest
    fun tidy() {
        temp.deleteRecursively()
    }

    private fun read(vararg files: ByteArray): BackupContents {
        val named = files.mapIndexed { i, bytes ->
            val name = if (i == 0) "msgstore.db.crypt15" else "msgstore-increment-$i.db.crypt15"
            BackupFile(name, bytes.size.toLong(), 1_000L * (i + 1)) to bytes
        }
        return reader.read(named.map { it.first }, { file -> named.first { it.first == file }.second }, MadeUpBackup.KEY)
    }

    @Test
    fun `a sealed file is opened with its key, with or without its sum and its features byte, and with no other`() {
        val plain = ByteArray(200_000) { (it % 251).toByte() }
        for (summed in listOf(true, false)) for (features in listOf(true, false)) {
            assertContentEquals(plain, Crypt15.open(MadeUpBackup.seal(plain, summed = summed, features = features), MadeUpBackup.KEY), "$summed $features")
        }
        val sealed = MadeUpBackup.seal(plain)
        assertEquals("The key doesn't open WhatsApp's backup", assertFailsWith<BackupUnreadable> { Crypt15.open(sealed, MadeUpBackup.KEY.reversed()) }.message)
        // Cut short, changed, or no such file: said, never anything else thrown.
        for (broken in listOf(sealed.copyOf(sealed.size / 2), sealed.copyOf(10), sealed.copyOf(1), ByteArray(0), ByteArray(64), sealed.clone().also { it[300] = (it[300] + 1).toByte() })) {
            assertFailsWith<BackupUnreadable> { Crypt15.open(broken, MadeUpBackup.KEY) }
        }
    }

    @Test
    fun `a key's taken as you'd type it, and only where it is one`() {
        assertEquals(MadeUpBackup.KEY, Crypt15.key(MadeUpBackup.KEY.uppercase().chunked(4).joinToString(" ")))
        assertEquals(MadeUpBackup.KEY, Crypt15.key(MadeUpBackup.KEY.chunked(4).joinToString("-") + "\n"))
        assertNull(Crypt15.key(MadeUpBackup.KEY.dropLast(1)))
        assertNull(Crypt15.key(MadeUpBackup.KEY + "0"))
        assertNull(Crypt15.key(MadeUpBackup.KEY.dropLast(1) + "g"))
        assertNull(Crypt15.key(""))
    }

    @Test
    fun `the whole database's messages are read, with their kinds, words, sides and senders, and its notices left`() {
        val backup = read(
            MadeUpBackup.whole(
                listOf(
                    Row(2, "440000000001@s.whatsapp.net", "a", at + 400, "Are you coming?"),
                    Row(3, "440000000001@s.whatsapp.net", "b", at + 60_000, "Yes", mine = true),
                    Row(4, "111-222@g.us", "c", at + 120_000, "Bring the board", sender = "440000000001@s.whatsapp.net"),
                    Row(5, "111-222@g.us", "d", at + 130_000, "The court", sender = "440000000002:7@s.whatsapp.net", type = 1),
                    Row(6, "111-222@g.us", "e", at + 140_000, null, sender = "440000000002@s.whatsapp.net", type = 15),
                    // A document's words are its file's name and its caption, as a night's changes give both.
                    Row(7, "111-222@g.us", "f", at + 150_000, null, mine = true, type = 9, file = "rota.pdf", caption = "The rota"),
                    Row(8, "111-222@g.us", "g", at + 160_000, "rota.pdf", mine = true, type = 9, file = "rota.pdf"),
                    // A voice note's row can have words of WhatsApp's own: none are kept.
                    Row(9, "111-222@g.us", "h", at + 170_000, "x", mine = true, type = 2),
                    Row(10, "111-222@g.us", "i", at + 180_000, mine = true, type = 12345),
                    // A group's notice, an album's cover, and one with no time: no messages.
                    Row(11, "111-222@g.us", "j", at + 190_000, "x", type = 7),
                    Row(12, "111-222@g.us", "k", at + 190_000, type = 99),
                    Row(13, "111-222@g.us", "l", 0, "x"),
                    Row(14, "111-222@g.us", "m", at, "x", type = null),
                    // Neither a channel's nor the statuses' are messages to anyone.
                    Row(15, "1@newsletter", "n", at, "News"), Row(16, "status@broadcast", "o", at, "A status"),
                ),
                subjects = mapOf("111-222@g.us" to "The netball group"),
            ),
        )
        assertEquals(
            listOf(
                "a Text false  Are you coming?", "b Text true  Yes", "c Text false 440000000001@s.whatsapp.net Bring the board",
                "d Photo false 440000000002@s.whatsapp.net The court", "e Deleted false 440000000002@s.whatsapp.net ", "f Document true  rota.pdf\nThe rota", "g Document true  rota.pdf",
                "h Voice true  ", "i Other true  ",
            ),
            backup.messages.sortedBy { it.id }.map { "${it.id} ${it.kind} ${it.mine} ${it.sender} ${it.text}" },
        )
        // To the second, as a night's changes have it.
        assertEquals(at, backup.messages.single { it.id == "a" }.at)
        assertEquals(at + 180_000, backup.newest)
        assertEquals(0, backup.missing)
        assertEquals(1_000, backup.at)
        // Named by your contacts, else by number; the chats that hold a message alone.
        assertEquals(setOf(WhatsAppChat("440000000001@s.whatsapp.net", "Aunt Example"), WhatsAppChat("111-222@g.us", "The netball group", group = true)), backup.chats.toSet())
        assertEquals(mapOf("440000000001@s.whatsapp.net" to "Aunt Example", "440000000002@s.whatsapp.net" to "+440000000002"), backup.people)
        assertEquals(listOf(setOf("440000000001", "440000000002")), asked)
        // Every chat is known by its notifications' tag, those left too, so they're left when they're heard.
        assertEquals(mapOf("1@newsletter" to true, "status@broadcast" to true, "111-222@g.us" to false, "440000000001@s.whatsapp.net" to false), backup.known.associate { it.chat to it.left })
        assertTrue(backup.known.all { HeardRules.tag(it.chat) in it.tags })
        assertTrue(File(temp, "open").listFiles().isNullOrEmpty(), "the database is let go once it's read")
    }

    @Test
    fun `a person under WhatsApp's own id for them is the one their number is, in their chat and in a group`() {
        val backup = read(
            MadeUpBackup.whole(
                listOf(
                    Row(2, "900000000000001@lid", "a", at, "By their id"), Row(3, "440000000001@s.whatsapp.net", "b", at, "By their number"),
                    Row(4, "111-222@g.us", "c", at, "In the group", sender = "900000000000001@lid"), Row(5, "900000000000002@lid", "d", at, "Nobody known"),
                ),
                lids = mapOf("900000000000001@lid" to "440000000001@s.whatsapp.net"),
            ),
        )
        assertEquals(listOf("440000000001@s.whatsapp.net", "440000000001@s.whatsapp.net", "111-222@g.us", "900000000000002@lid"), backup.messages.sortedBy { it.id }.map { it.chat })
        assertEquals("440000000001@s.whatsapp.net", backup.messages.single { it.id == "c" }.sender)
        val known = backup.known.single { it.chat == "440000000001@s.whatsapp.net" }
        assertEquals(setOf(HeardRules.tag("900000000000001@lid"), HeardRules.tag("440000000001@s.whatsapp.net")), known.tags.toSet())
        assertEquals("Someone not in your contacts", backup.known.single { it.chat == "900000000000002@lid" }.name)
    }

    @Test
    fun `a night's changes are laid over the whole, by row - new, edited, taken back and deleted - in as many chunks as they come in`() {
        val group = "111-222@g.us"
        val whole = MadeUpBackup.whole((2L..6L).map { Row(it, group, "k$it", at + it * 1000, "Message $it", sender = "440000000001@s.whatsapp.net") }, subjects = mapOf(group to "Old name"))
        val first = MadeUpBackup.increment(
            listOf(
                // Edited: the same row, under a key of its own.
                Change(3, group, "k3-edited", at + 3000, sender = "440000000001@s.whatsapp.net", content = says("Message 3, put right")),
                Change(4, group, "k4", at + 4000, sender = "440000000001@s.whatsapp.net", stub = 1),
                Change(7, group, "k7", at + 90_000, mine = true, content = says("New")),
                // A group's notice: a row, and no message.
                Change(8, group, "k8", at + 91_000, stub = 22),
            ),
            // The first row, 2 to 6 and 7 and 8, less the one deleted.
            holds = 7, deleted = listOf(5), subjects = mapOf(group to "New name"), parts = 2,
        )
        val second = MadeUpBackup.increment(listOf(Change(7, group, "k7b", at + 90_000, mine = true, content = says("New, put right"))), holds = 7)
        val backup = read(whole, first, second)
        assertEquals(
            listOf("k2 Text Message 2", "k3-edited Text Message 3, put right", "k4 Deleted ", "k6 Text Message 6", "k7b Text New, put right"),
            backup.messages.sortedBy { it.id }.map { "${it.id} ${it.kind} ${it.text}" },
        )
        assertEquals("New name", backup.chats.single().name)
        assertEquals(0, backup.missing)
        assertEquals(3_000, backup.at)
        // Its own count says where a change wasn't understood.
        assertEquals(2, read(whole, MadeUpBackup.increment(emptyList(), holds = 8)).missing)
    }

    @Test
    fun `what a night's change says is read whichever way it's wrapped`() {
        val chat = "440000000001@s.whatsapp.net"
        fun of(content: ProtoOut.() -> Unit) = read(MadeUpBackup.whole(emptyList()), MadeUpBackup.increment(listOf(Change(2, chat, "k", at, content = content)), holds = 2)).messages.singleOrNull()?.let { "${it.kind} ${it.text}" }
        assertEquals("Text Plain", of { text(1, "Plain") })
        assertEquals("Text With a link", of { message(6) { text(1, "With a link") }; message(35) { number(1, 1) } })
        assertEquals("Photo Caption", of { message(3) { text(3, "Caption") } })
        assertEquals("Photo ", of { message(3) { text(1, "not its caption") } })
        assertEquals("Video Clip", of { message(9) { text(7, "Clip") } })
        assertEquals("Document notes.pdf\nMy notes", of { message(7) { text(3, "a title"); text(8, "notes.pdf"); text(20, "My notes") } })
        assertEquals("Voice ", of { message(8) { text(1, "x") } })
        assertEquals("Sticker ", of { message(26) { text(1, "x") } })
        assertEquals("Place ", of { message(5) { text(3, "x") } })
        assertEquals("Contact ", of { message(4) { text(1, "x") } })
        assertEquals("Poll Which day?", of { message(64) { text(2, "Which day?") } })
        assertEquals("Call ", of { message(69) { number(1, 1) } })
        // Disappearing, seen once, and edited, inside its edit.
        assertEquals("Text Gone in a day", of { message(40) { message(1) { text(1, "Gone in a day") } } })
        assertEquals("Photo Once", of { message(55) { message(1) { message(3) { text(3, "Once") } } } })
        assertEquals("Text Put right", of { message(58) { message(1) { message(12) { number(2, 14); message(14) { text(1, "Put right") } } } } })
        assertEquals("Deleted ", of { message(12) { number(2, 0) } })
        // Something new of WhatsApp's is a message of no kind known; what only goes with one is none.
        assertEquals("Other ", of { message(500) { text(1, "x") } })
        assertNull(of { message(35) { number(1, 1) } })
        assertNull(of { message(12) { number(2, 5) } })
    }

    @Test
    fun `the newest backup is the undated whole and the nights since it, in order, once they're finished`() {
        val now = 1_000_000_000L
        fun file(name: String, ago: Long) = BackupFile(name, 10, now - ago * 3_600_000)
        val files = listOf(
            file("msgstore-increment-10.db.crypt15", 1), file("msgstore-increment-2.db.crypt15", 30), file("msgstore.db.crypt15", 72), file("msgstore-increment-1.db.crypt15", 54),
            // The set before it, dated; another's leavings; and none of either.
            file("msgstore-2026-12-04.1.db.crypt15", 200), file("msgstore-increment-1-2026-12-05.1.db.crypt15", 180), file("msgstore-increment-3.db.crypt15", 100), file("msgstore.db.crypt14", 2),
        )
        assertEquals(listOf("msgstore.db.crypt15", "msgstore-increment-1.db.crypt15", "msgstore-increment-2.db.crypt15", "msgstore-increment-10.db.crypt15"), BackupReader.current(files, now).map { it.name })
        assertTrue(BackupReader.current(files.filterNot { it.name == "msgstore.db.crypt15" }, now).isEmpty())
        // One WhatsApp may still be writing.
        val writing = files + BackupFile("msgstore-increment-11.db.crypt15", 10, now - 30_000)
        assertTrue(BackupReader.current(writing, now).isEmpty())
        assertFalse(BackupReader.current(writing, now + BackupReader.SETTLED_MS).isEmpty())
    }

    @Test
    fun `a night's changes that can't be read are said, not left out`() {
        val whole = MadeUpBackup.whole(listOf(Row(2, "440000000001@s.whatsapp.net", "a", at, "Hello")))
        assertFailsWith<BackupUnreadable> { read(whole, MadeUpBackup.seal("not a zip".toByteArray())) }
        assertFailsWith<BackupUnreadable> { reader.read(emptyList(), { ByteArray(0) }, MadeUpBackup.KEY) }
    }

    @Test
    fun `a database left unpacked by a read that was stopped is let go`() {
        File(temp, "open").mkdirs()
        File(temp, "open/whatsapp-backup.db").writeText("left")
        reader.tidy()
        assertTrue(File(temp, "open").listFiles().isNullOrEmpty())
        // Nothing to let go: nothing done.
        BackupReader(JdbcSql, File(temp, "never made")) { emptyMap() }.tidy()
    }
}
