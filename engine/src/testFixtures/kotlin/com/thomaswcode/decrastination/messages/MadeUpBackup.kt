package com.thomaswcode.decrastination.messages

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A protobuf message written by its fields' numbers. */
class ProtoOut {
    private val out = ByteArrayOutputStream()

    private fun varint(value: Long) {
        var left = value
        while (left and 0x7fL.inv() != 0L) {
            out.write(((left and 0x7f) or 0x80).toInt())
            left = left ushr 7
        }
        out.write(left.toInt())
    }

    fun number(field: Int, value: Long) = apply {
        varint((field shl 3).toLong())
        varint(value)
    }

    fun bytes(field: Int, value: ByteArray) = apply {
        varint((field shl 3 or 2).toLong())
        varint(value.size.toLong())
        out.write(value)
    }

    fun text(field: Int, value: String) = bytes(field, value.toByteArray())

    fun message(field: Int, value: ProtoOut.() -> Unit) = bytes(field, ProtoOut().apply(value).done())

    fun done(): ByteArray = out.toByteArray()

    companion object {
        /** [messages] one after another, each with its length before it. */
        fun stream(messages: List<ByteArray>): ByteArray = ByteArrayOutputStream().apply {
            for (one in messages) {
                val size = ProtoOut().apply { varint(one.size.toLong()) }.done()
                write(size)
                write(one)
            }
        }.toByteArray()
    }
}

/**
 * WhatsApp backups made up for a test, in the shapes its own were found to have (docs/spec/messages.md §The backup): the whole database
 * and a night's changes, each sealed as WhatsApp seals them, under [KEY].
 */
object MadeUpBackup {
    /** Made up: nobody's. */
    const val KEY = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"

    /** A row of the whole database's `message` table. */
    class Row(
        val id: Long, val chat: String, val key: String, val at: Long, val text: String? = null, val mine: Boolean = false, val sender: String? = null,
        val type: Int? = 0, val file: String? = null, val caption: String? = null,
    )

    /** A row of a night's changes: the whole of its message as WhatsApp's protobuf has it ([content]), or a notice ([stub]). */
    class Change(
        val id: Long, val chat: String, val key: String, val at: Long, val mine: Boolean = false, val sender: String? = null, val stub: Long? = null,
        val content: (ProtoOut.() -> Unit)? = null,
    )

    /** What says [text], as a night's changes have it. */
    fun says(text: String): ProtoOut.() -> Unit = { text(1, text) }

    /** The whole database, sealed: [rows], its chats with the groups' [subjects], and which number each of WhatsApp's own ids stands for ([lids]). */
    fun whole(rows: List<Row>, subjects: Map<String, String> = emptyMap(), lids: Map<String, String> = emptyMap(), moreChats: List<String> = emptyList()): ByteArray {
        val file = Files.createTempFile("msgstore", ".db").toFile()
        try {
            DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
                // The fixture is read only when complete. Flush the whole database once, not once per message.
                c.autoCommit = false
                c.createStatement().use { s ->
                    s.execute("CREATE TABLE jid(_id INTEGER PRIMARY KEY, user TEXT, server TEXT, raw_string TEXT)")
                    s.execute("CREATE TABLE jid_map(lid_row_id INTEGER PRIMARY KEY, jid_row_id INTEGER)")
                    s.execute("CREATE TABLE chat(_id INTEGER PRIMARY KEY, jid_row_id INTEGER, subject TEXT, chat_lock INTEGER)")
                    s.execute("CREATE TABLE message(_id INTEGER PRIMARY KEY, chat_row_id INTEGER, from_me INTEGER, key_id TEXT, sender_jid_row_id INTEGER, timestamp INTEGER, message_type INTEGER, text_data TEXT)")
                    s.execute("CREATE TABLE message_media(message_row_id INTEGER PRIMARY KEY, media_name TEXT, media_caption TEXT)")
                    // The first row every one of WhatsApp's has: no message.
                    s.execute("INSERT INTO message VALUES(1, -1, 0, '-1', -1, NULL, NULL, NULL)")
                }
                val jids = HashMap<String, Long>()
                fun jid(id: String): Long = jids.getOrPut(id) {
                    c.prepareStatement("INSERT INTO jid VALUES(?, ?, ?, ?)").use { q ->
                        q.setLong(1, jids.size + 1L)
                        q.setString(2, id.substringBefore('@'))
                        q.setString(3, id.substringAfter('@'))
                        q.setString(4, id)
                        q.executeUpdate()
                    }
                    jids.size + 1L
                }
                val chats = (rows.map { it.chat } + subjects.keys + moreChats).distinct().withIndex().associate { (i, id) -> id to i + 1L }
                for ((id, row) in chats) c.prepareStatement("INSERT INTO chat VALUES(?, ?, ?, 0)").use { q ->
                    q.setLong(1, row)
                    q.setLong(2, jid(id))
                    q.setString(3, subjects[id])
                    q.executeUpdate()
                }
                for ((lid, number) in lids) c.prepareStatement("INSERT INTO jid_map VALUES(?, ?)").use { q ->
                    q.setLong(1, jid(lid))
                    q.setLong(2, jid(number))
                    q.executeUpdate()
                }
                for (r in rows) {
                    c.prepareStatement("INSERT INTO message VALUES(?, ?, ?, ?, ?, ?, ?, ?)").use { q ->
                        q.setLong(1, r.id)
                        q.setLong(2, chats.getValue(r.chat))
                        q.setInt(3, if (r.mine) 1 else 0)
                        q.setString(4, r.key)
                        q.setLong(5, r.sender?.let(::jid) ?: 0)
                        q.setLong(6, r.at)
                        r.type?.let { q.setInt(7, it) }
                        q.setString(8, r.text)
                        q.executeUpdate()
                    }
                    if (r.file != null || r.caption != null) c.prepareStatement("INSERT INTO message_media VALUES(?, ?, ?)").use { q ->
                        q.setLong(1, r.id)
                        q.setString(2, r.file)
                        q.setString(3, r.caption)
                        q.executeUpdate()
                    }
                }
                c.commit()
            }
            return seal(file.readBytes())
        } finally {
            file.delete()
        }
    }

    /** A night's changes, sealed: [changes], the rows [deleted], and how many rows the database [holds] with them. In as many chunks as [parts]. */
    fun increment(changes: List<Change>, holds: Int, deleted: List<Long> = emptyList(), subjects: Map<String, String> = emptyMap(), parts: Int = 1): ByteArray {
        val chunks = changes.chunked(maxOf(1, (changes.size + parts - 1) / parts)).map { some ->
            ProtoOut().apply {
                for ((chat, of) in some.groupBy { it.chat }) message(2) {
                    text(1, chat)
                    for (m in of) message(2) {
                        message(1) {
                            message(1) {
                                text(1, chat)
                                number(2, if (m.mine) 1 else 0)
                                text(3, m.key)
                                m.sender?.let { text(4, it) }
                            }
                            m.content?.let { message(2, it) }
                            number(3, m.at / 1000)
                            m.stub?.let { number(24, it) }
                        }
                        number(2, m.id)
                    }
                    subjects[chat]?.let { text(13, it) }
                }
            }.done()
        }
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { z ->
            fun entry(name: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            entry("header.json", """{"added_messages":{"messages_count_on_backup":$holds}}""".toByteArray())
            entry("messages.bin", ProtoOut.stream(chunks))
            if (deleted.isNotEmpty()) entry("deletedMessages_1.json", """{"deleted_ids":[${deleted.joinToString(",")}]}""".toByteArray())
        }
        return seal(zip.toByteArray())
    }

    /** [plain] as WhatsApp's file of it: deflated, sealed under [key], the IV and the [features] byte before it and an MD5 after ([summed]). */
    fun seal(plain: ByteArray, key: String = KEY, summed: Boolean = true, features: Boolean = true): ByteArray {
        val deflated = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out, Deflater()).use { it.write(plain) } }.toByteArray()
        val root = ByteArray(32) { key.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        fun hmac(k: ByteArray, of: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(of)
        val sealing = hmac(hmac(ByteArray(32), root), "backup encryption".toByteArray() + 1)
        val iv = ByteArray(16) { (it * 7).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(sealing, "AES"), GCMParameterSpec(128, iv)) }
        val prefix = ProtoOut().apply { message(3) { bytes(1, iv) } }.done()
        val file = byteArrayOf(prefix.size.toByte()) + (if (features) byteArrayOf(1) else byteArrayOf()) + prefix + cipher.doFinal(deflated)
        return if (summed) file + MessageDigest.getInstance("MD5").digest(file) else file
    }
}

/** A backup's database read in a test, as Android's SQLite reads the phone's. */
object JdbcSql : SqlFile {
    override fun open(file: File, use: (query: (String, (SqlRow) -> Unit) -> Unit) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            use { sql, row ->
                c.createStatement().use { s ->
                    s.executeQuery(sql).use { r ->
                        val at = object : SqlRow {
                            override fun text(column: Int): String? = r.getString(column + 1)

                            override fun number(column: Int): Long = r.getLong(column + 1)
                        }
                        while (r.next()) row(at)
                    }
                }
            }
        }
    }
}
