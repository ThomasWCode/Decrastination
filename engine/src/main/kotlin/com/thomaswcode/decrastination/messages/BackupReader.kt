package com.thomaswcode.decrastination.messages

import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.KnownChat
import com.thomaswcode.decrastination.core.WhatsAppChat
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.core.WhatsAppMessage
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One of a backup's files as it was found: enough to know it's the one read before. */
@Serializable
data class BackupFile(val name: String, val size: Long, val at: Long)

/** A row of a query, its columns by their place: Android's cursor, or a test's. */
interface SqlRow {
    fun text(column: Int): String?

    fun number(column: Int): Long
}

/** [file], a SQLite database, opened to read and closed after [use]: what a platform has for it. */
fun interface SqlFile {
    fun open(file: File, use: (query: (String, (SqlRow) -> Unit) -> Unit) -> Unit)
}

/**
 * What a backup holds, as the newest whole database with each night's changes laid over it: every message, the chats with their
 * names, who the people in groups are, when its newest message was sent, and when the last of its files was written ([at]).
 * [missing] is the first difference between an increment's declared and actual row counts. Only a zero is safe to send.
 */
class BackupContents(
    val messages: List<WhatsAppMessage>,
    val chats: List<WhatsAppChat>,
    val people: Map<String, String>,
    val known: List<KnownChat>,
    val newest: Long,
    val at: Long,
    val missing: Int,
)

/**
 * WhatsApp's nightly backup read (docs/spec/messages.md §The backup, A-6): the newest whole database, written about every six days, and
 * the increments written each night between, each a zip of what changed since the one before, its messages in WhatsApp's history-sync
 * protobuf. Laid over the database's in order, by the row each has there. Everything's read by what the files were found to hold.
 */
class BackupReader(
    private val sql: SqlFile,
    /** Where the database is unpacked while it's read, gone after. */
    private val temp: File,
    /** Your contacts' names by phone number, digits alone: those of [numbers] you have. */
    private val names: (numbers: Set<String>) -> Map<String, String>,
) {
    /** A message as a row of WhatsApp's: people by their ids there, before they're made one person's ([one]). */
    private class Row(val chat: String, val id: String, val mine: Boolean, val sender: String, val at: Long, val kind: WhatsAppKind, val text: String)

    /** A database unpacked by a read that was stopped part-way, let go: never called while one's read. */
    fun tidy() {
        temp.listFiles().orEmpty().forEach { it.delete() }
    }

    /** [files], as [current] gives them, read with [key]. Throws [BackupUnreadable]. */
    fun read(files: List<BackupFile>, bytes: (BackupFile) -> ByteArray, key: String): BackupContents {
        val whole = files.firstOrNull() ?: throw BackupUnreadable("There's no backup to read")
        // Each row of the whole database by its number there; null for one that's no message (a group's notice, an album's cover).
        val rows = HashMap<Long, Row?>()
        val subjects = HashMap<String, String>()
        val chats = LinkedHashSet<String>()
        val numbers = HashMap<String, String>()
        val unpacked = File(temp, UNPACKED)
        try {
            temp.mkdirs()
            unpacked.outputStream().buffered().use { Crypt15.open(bytes(whole), key, it) }
            sql.open(unpacked) { query ->
                query(LIDS) { r -> numbers[r.text(0) ?: return@query] = r.text(1) ?: return@query }
                query(CHATS) { r ->
                    val chat = r.text(0) ?: return@query
                    chats += chat
                    r.text(1)?.let { subjects[chat] = it }
                }
                query(MESSAGES) { r ->
                    val kind = kindOf(r.number(4).toInt())
                    val text = if (kind == WhatsAppKind.Document) named(r.text(8) ?: r.text(5), r.text(9)) else r.text(5).orEmpty()
                    rows[r.number(0)] = if (kind == null || r.number(3) <= 0) null else Row(
                        r.text(6).orEmpty(), r.text(1).orEmpty(), r.number(2) == 1L, r.text(7).orEmpty(), r.number(3), kind, if (kind in WORDLESS) "" else text,
                    )
                }
            }
        } finally {
            unpacked.delete()
            File(unpacked.path + "-journal").delete()
        }
        var missing = 0
        for ((index, file) in files.drop(1).withIndex()) {
            val number = INCREMENT.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull()
            if (number != index + 1) throw BackupUnreadable("A night's changes are missing from WhatsApp's backup. It will be tried again.")
            val expected = increment(Crypt15.open(bytes(file), key), rows, subjects, chats)
            missing = expected - rows.size
            // A later count can agree by accident after another edit or deletion. Keep the first known failure.
            if (missing != 0) break
        }
        return contents(rows.values.filterNotNull(), chats, subjects, numbers, files.last().at, missing)
    }

    /** The night's changes [zip] holds laid over [rows]; how many rows the database has with them, by its own count. */
    private fun increment(zip: ByteArray, rows: HashMap<Long, Row?>, subjects: HashMap<String, String>, chats: MutableSet<String>): Int {
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(zip.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { entries[it.name] = z.readBytes() } }
        val added = json(entries[HEADER] ?: throw BackupUnreadable("A night's changes in WhatsApp's backup couldn't be read")).jsonObject["added_messages"]?.jsonObject
        // What went first: a row deleted is never one this same file adds.
        entries.filterKeys { it.startsWith("deletedMessages") }.values.forEach { file -> json(file).jsonObject["deleted_ids"]?.jsonArray?.forEach { rows.remove(it.jsonPrimitive.long) } }
        for ((_, file) in entries.filterKeys { it.startsWith("messages") && it.endsWith(".bin") }.toSortedMap()) {
            for (chunk in Proto.stream(file)) for (conversation in chunk.messages(2)) {
                val chat = conversation.text(1) ?: continue
                chats += chat
                conversation.text(13)?.takeIf { it.isNotEmpty() }?.let { subjects[chat] = it }
                for (message in conversation.messages(2)) rows[message.number(2) ?: continue] = message.message(1)?.let { row(chat, it) }
            }
        }
        return added?.get("messages_count_on_backup")?.jsonPrimitive?.int?.takeIf { it >= 0 }
            ?: throw BackupUnreadable("A night's message count is missing from WhatsApp's backup. It will be tried again.")
    }

    /** A message of the history-sync kind ([info], a `WebMessageInfo`) as a row; null for one that's no message. */
    private fun row(chat: String, info: Proto): Row? {
        val key = info.message(1) ?: return null
        val at = (info.number(3) ?: return null) * 1000
        val mine = key.number(2) == 1L
        val (kind, text) = when (info.number(24)) {
            null -> content(info.message(2) ?: return null) ?: return null
            STUB_REVOKED -> WhatsAppKind.Deleted to ""
            STUB_WAITING -> WhatsAppKind.Other to ""
            // A group's or the chat's own notice.
            else -> return null
        }
        return Row(chat, key.text(3).orEmpty(), mine, key.text(4) ?: info.text(5).orEmpty(), at, kind, text)
    }

    /** What a message's content is, and its words; null for what's no message of its own: an album's cover, a key, a setting. */
    private fun content(m: Proto): Pair<WhatsAppKind, String>? {
        m.text(1)?.let { return WhatsAppKind.Text to it }
        m.message(6)?.let { return WhatsAppKind.Text to it.text(1).orEmpty() }
        m.message(3)?.let { return WhatsAppKind.Photo to it.text(3).orEmpty() }
        m.message(9)?.let { return WhatsAppKind.Video to it.text(7).orEmpty() }
        m.message(66)?.let { return WhatsAppKind.Video to it.text(7).orEmpty() }
        m.message(7)?.let { return WhatsAppKind.Document to named(it.text(8) ?: it.text(3), it.text(20)) }
        if (8 in m.numbers) return WhatsAppKind.Voice to ""
        if (26 in m.numbers || 74 in m.numbers) return WhatsAppKind.Sticker to ""
        if (5 in m.numbers || 18 in m.numbers) return WhatsAppKind.Place to ""
        if (4 in m.numbers || 13 in m.numbers) return WhatsAppKind.Contact to ""
        if (69 in m.numbers || 10 in m.numbers) return WhatsAppKind.Call to ""
        POLLS.firstNotNullOfOrNull(m::message)?.let { return WhatsAppKind.Poll to it.text(2).orEmpty() }
        // Edited, with what it now says; or taken back.
        m.message(12)?.let { protocol ->
            return when (protocol.number(2)) {
                EDITED -> protocol.message(14)?.let(::content)
                null, 0L -> WhatsAppKind.Deleted to ""
                else -> null
            }
        }
        // One message inside another: seen once, disappearing, a document with a caption, an album's photo.
        WRAPPED.firstNotNullOfOrNull(m::message)?.let { return it.message(1)?.let(::content) }
        return if ((m.numbers - NOT_CONTENT).isEmpty()) null else WhatsAppKind.Other to ""
    }

    /** A document's words: its file's name, and its caption under it. */
    private fun named(file: String?, caption: String?): String = listOfNotNull(file, caption).filter { it.isNotBlank() }.joinToString("\n")

    private fun contents(rows: List<Row>, chats: Set<String>, subjects: Map<String, String>, numbers: Map<String, String>, at: Long, missing: Int): BackupContents {
        /** One id for one person: their phone number's where WhatsApp says which it is of the id it uses in its place. */
        fun one(id: String): String = bare(id).let { numbers[it] ?: it }
        val messages = rows.filter { server(it.chat) in TAKEN }.map { r ->
            val chat = one(r.chat)
            val sender = if (r.mine || server(chat) != GROUP) "" else one(r.sender)
            WhatsAppMessage(chat, r.id, r.mine, sender, r.at / 1000 * 1000, r.kind, r.text)
        }
        val people = (messages.map { it.sender } + chats.map(::one).filter { server(it) != GROUP }).filterTo(LinkedHashSet()) { it.isNotEmpty() }
        val contacts = names(people.filter { server(it) == NUMBER }.mapTo(HashSet()) { it.substringBefore('@') })
        fun nameOf(id: String) = contacts[id.substringBefore('@')] ?: if (server(id) == NUMBER) "+${id.substringBefore('@')}" else UNKNOWN
        val aliases = numbers.entries.groupBy({ it.value }, { it.key })
        val all = chats.map { bare(it) }.groupBy(::one).map { (chat, ids) ->
            val group = server(chat) == GROUP
            KnownChat(
                chat, HeardRules.name(if (group) subjects[ids.first()].orEmpty() else nameOf(chat)), group,
                tags = (ids + chat + aliases[chat].orEmpty()).distinct().map(HeardRules::tag), left = server(chat) !in TAKEN,
            )
        }
        val held = messages.mapTo(HashSet()) { it.chat }
        return BackupContents(
            messages, all.filter { it.chat in held }.map { WhatsAppChat(it.chat, it.name, it.group) },
            messages.mapTo(HashSet()) { it.sender }.filter { it.isNotEmpty() }.associateWith(::nameOf), all,
            messages.maxOfOrNull { it.at } ?: 0, at, missing,
        )
    }

    companion object {
        private const val WHOLE = "msgstore.db.crypt15"
        private val INCREMENT = Regex("""msgstore-increment-(\d+)\.db\.crypt15""")
        private const val UNPACKED = "whatsapp-backup.db"
        private const val HEADER = "header.json"

        /** How long a file is left after it's written: WhatsApp may still be at it. */
        const val SETTLED_MS = 2 * 60_000L

        /**
         * The files of the newest backup among [files], the whole database first and then each night's changes since, in order; none
         * where there's no whole one, or a file was written so lately that WhatsApp may not have finished ([now]). The backups
         * before it have dates in their names, and changes older than the whole are another's.
         */
        fun current(files: List<BackupFile>, now: Long): List<BackupFile> {
            val whole = files.firstOrNull { it.name == WHOLE } ?: return emptyList()
            val since = files.mapNotNull { file -> INCREMENT.matchEntire(file.name)?.let { it.groupValues[1].toInt() to file } }.filter { it.second.at > whole.at }.sortedBy { it.first }.map { it.second }
            return (listOf(whole) + since).takeUnless { all -> all.any { now - it.at < SETTLED_MS } }.orEmpty()
        }

        private fun json(bytes: ByteArray): JsonElement = Json.parseToJsonElement(bytes.decodeToString())

        /** [id] with no device: `441234:5@s.whatsapp.net` is the same person as `441234@s.whatsapp.net`. */
        private fun bare(id: String): String = id.substringBefore('@').substringBefore(':').substringBefore('.') + "@" + server(id)

        private fun server(id: String): String = id.substringAfter('@', "")

        private const val GROUP = "g.us"
        private const val NUMBER = "s.whatsapp.net"

        /** Chats of messages: a number's, one by WhatsApp's own id for a person, and a group's. Not a channel's, nor the statuses'. */
        private val TAKEN = setOf(GROUP, NUMBER, "lid")

        private const val UNKNOWN = "Someone not in your contacts"

        /** The `message_type`s of the database, as they were found: null for a group's or the chat's own notices (7) and an album's cover (99). */
        private fun kindOf(type: Int): WhatsAppKind? = when (type) {
            0 -> WhatsAppKind.Text
            1, 42 -> WhatsAppKind.Photo
            2, 82 -> WhatsAppKind.Voice
            3, 13, 43, 81 -> WhatsAppKind.Video
            4, 14 -> WhatsAppKind.Contact
            5, 16 -> WhatsAppKind.Place
            9 -> WhatsAppKind.Document
            10, 90 -> WhatsAppKind.Call
            15 -> WhatsAppKind.Deleted
            20 -> WhatsAppKind.Sticker
            66 -> WhatsAppKind.Poll
            NO_TYPE, 7, 99 -> null
            else -> WhatsAppKind.Other
        }

        private const val NO_TYPE = -1

        /** Kinds whose rows say nothing in words that a night's changes say too. */
        private val WORDLESS = setOf(WhatsAppKind.Voice, WhatsAppKind.Sticker, WhatsAppKind.Place, WhatsAppKind.Contact, WhatsAppKind.Call, WhatsAppKind.Deleted, WhatsAppKind.Other)

        private const val STUB_REVOKED = 1L
        private const val STUB_WAITING = 2L
        private const val EDITED = 14L
        private val POLLS = listOf(49, 60, 64, 111, 119)
        private val WRAPPED = listOf(37, 40, 53, 55, 58, 59, 62, 67, 91, 93)

        /** What goes with a message and isn't one: a group's key (2, 15) and the message's context (35). */
        private val NOT_CONTENT = setOf(2, 15, 35)

        private const val LIDS = "SELECT l.user || '@' || l.server, p.user || '@' || p.server FROM jid_map m JOIN jid l ON l._id = m.lid_row_id JOIN jid p ON p._id = m.jid_row_id"
        private const val CHATS = "SELECT j.user || '@' || j.server, c.subject FROM chat c JOIN jid j ON j._id = c.jid_row_id"
        private const val MESSAGES = "SELECT m._id, m.key_id, m.from_me, COALESCE(m.timestamp, 0), COALESCE(m.message_type, $NO_TYPE), m.text_data, cj.user || '@' || cj.server, sj.user || '@' || sj.server, d.media_name, d.media_caption " +
            "FROM message m LEFT JOIN message_media d ON d.message_row_id = m._id AND m.message_type = 9 LEFT JOIN chat c ON c._id = m.chat_row_id LEFT JOIN jid cj ON cj._id = c.jid_row_id LEFT JOIN jid sj ON sj._id = m.sender_jid_row_id"
    }
}
