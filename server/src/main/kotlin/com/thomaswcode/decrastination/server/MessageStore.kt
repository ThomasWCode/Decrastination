package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.DayMark
import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.WhatsAppDays
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.core.WhatsAppMessage
import com.thomaswcode.decrastination.messages.MessageBatch
import com.thomaswcode.decrastination.messages.MessageDay
import com.thomaswcode.decrastination.messages.MessageNames
import com.thomaswcode.decrastination.messages.MessagesHeld
import com.thomaswcode.decrastination.ports.Log
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/**
 * WhatsApp's messages (docs/spec/messages.md §The server's copy, D-181): a database of their own beside the state's, as tens of thousands
 * of messages are no JSON store, and so Litestream and the nightly file, which know nothing of it, carry none. The phone fills it, a
 * day at a time, from WhatsApp's backup, and what it hears live beside that till a backup stands for it. Nothing here is the only
 * copy: one that can't be opened is begun again, and the phone, seeing less held than it sent, sends it all.
 */
class MessageStore(private val file: File) {
    private val connection: Connection by lazy { open() }

    /** What's held of the disk, its log with it. */
    val bytes: Long get() = file.length() + File(file.path + "-wal").length()

    private fun open(): Connection = try {
        connect()
    } catch (failed: SQLException) {
        // Never in the way of the rest: let go, as the phone holds what it held.
        Log.w(Log.TAG, "The messages' database couldn't be opened, and is begun again: ${failed::class.simpleName}")
        listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() }
        connect()
    }

    private fun connect(): Connection {
        val made = DriverManager.getConnection("jdbc:sqlite:${file.path}")
        try {
            made.createStatement().use { s ->
                s.execute("PRAGMA journal_mode=WAL")
                s.execute("PRAGMA synchronous=NORMAL")
                s.execute("PRAGMA busy_timeout=5000")
                SCHEMA.forEach(s::execute)
            }
            return made
        } catch (failed: SQLException) {
            made.close()
            throw failed
        }
    }

    /** What it holds, as the phone asks each time it looks. */
    @Synchronized
    fun held(): MessagesHeld = MessagesHeld(
        one("SELECT COALESCE(SUM(count), 0) FROM days")?.toInt() ?: 0,
        WhatsAppDays.whole(days()),
        one("SELECT MAX(at) FROM messages"),
        one("SELECT COUNT(*) FROM heard")?.toInt() ?: 0,
    )

    /** Each day held, by its digest. */
    @Synchronized
    fun days(): List<DayMark> = connection.createStatement().use { s ->
        s.executeQuery("SELECT day, count, hash FROM days ORDER BY day").use { r -> buildList { while (r.next()) add(DayMark(r.getLong(1), r.getInt(2), r.getString(3))) } }
    }

    /**
     * [batch] taken, all of it or none: each day in place of what was held of it, or beside it where it's the rest of one, then the names, what was heard by a chat's name put
     * under the chat ([HeardRules.placed]), and then what was heard that the backup stands for let go.
     */
    @Synchronized
    fun take(batch: MessageBatch): MessagesHeld {
        transaction {
            batch.days.forEach(::take)
            batch.names?.let { names ->
                take(names)
                for (one in heard()) HeardRules.placed(one, names.chats).let { placed ->
                    if (placed.id != one.id) {
                        drop(listOf(one))
                        keep(listOf(placed))
                    }
                }
            }
            batch.through?.let { through ->
                drop(heard().filter { HeardRules.covered(it.at, it.heardAt, through.newest, through.at) })
            }
        }
        return held()
    }

    private fun take(day: MessageDay) {
        for (table in if (day.more) listOf("days") else listOf("messages", "days")) connection.prepareStatement("DELETE FROM $table WHERE day = ?").use { it.setLong(1, day.day); it.executeUpdate() }
        // A message says its own day: one put under another would never be found there again.
        val messages = day.messages.filter { WhatsAppDays.of(it.at) == day.day }
        if (messages.isEmpty() && !day.more) return
        connection.prepareStatement("INSERT OR REPLACE INTO messages(day, chat, id, mine, sender, at, kind, text) VALUES(?, ?, ?, ?, ?, ?, ?, ?)").use { q ->
            for (m in messages) {
                q.setLong(1, day.day)
                q.setString(2, m.chat)
                q.setString(3, m.id)
                q.setInt(4, if (m.mine) 1 else 0)
                q.setString(5, m.sender)
                q.setLong(6, m.at)
                q.setString(7, m.kind.name)
                q.setString(8, m.text)
                q.addBatch()
            }
            q.executeBatch()
        }
        val mark = WhatsAppDays.mark(day.day, if (day.more) of(day.day) else messages)
        connection.prepareStatement("INSERT INTO days(day, count, hash) VALUES(?, ?, ?)").use { q ->
            q.setLong(1, mark.day)
            q.setInt(2, mark.count)
            q.setString(3, mark.hash)
            q.executeUpdate()
        }
    }

    /** All that's held of [day]. */
    private fun of(day: Long): List<WhatsAppMessage> = connection.prepareStatement("SELECT chat, id, mine, sender, at, kind, text FROM messages WHERE day = ?").use { q ->
        q.setLong(1, day)
        q.executeQuery().use { r ->
            buildList { while (r.next()) add(WhatsAppMessage(r.getString(1), r.getString(2), r.getInt(3) == 1, r.getString(4), r.getLong(5), WhatsAppKind.valueOf(r.getString(6)), r.getString(7))) }
        }
    }

    private fun take(names: MessageNames) {
        connection.createStatement().use { s -> listOf("chats", "people").forEach { s.executeUpdate("DELETE FROM $it") } }
        connection.prepareStatement("INSERT OR REPLACE INTO chats(chat, name, grouped) VALUES(?, ?, ?)").use { q ->
            names.chats.forEach { q.setString(1, it.chat); q.setString(2, it.name); q.setInt(3, if (it.group) 1 else 0); q.addBatch() }
            q.executeBatch()
        }
        connection.prepareStatement("INSERT OR REPLACE INTO people(id, name) VALUES(?, ?)").use { q ->
            names.people.forEach { (id, name) -> q.setString(1, id); q.setString(2, name); q.addBatch() }
            q.executeBatch()
        }
    }

    /**
     * [messages], heard live, kept till a backup stands for them, or for as long as the phone keeps them where none comes ([tidy]): one
     * sent again in its own place.
     */
    @Synchronized
    fun hear(messages: List<HeardMessage>): MessagesHeld {
        transaction { keep(messages) }
        return held()
    }

    /** What's been heard that no backup came for, let go as the phone lets it go ([HeardRules.kept]): daily, whether or not more is heard. */
    @Synchronized
    fun tidy(now: Long) = transaction {
        val all = heard()
        val kept = HeardRules.kept(all, now).mapTo(HashSet()) { it.id }
        drop(all.filter { it.id !in kept })
    }

    private fun keep(messages: List<HeardMessage>) {
        connection.prepareStatement("INSERT OR REPLACE INTO heard(id, chat, name, grouped, mine, sender, at, heard_at, kind, text, reader) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)").use { q ->
            for (m in messages) {
                q.setString(1, m.id)
                q.setString(2, m.chat)
                q.setString(3, m.chatName)
                q.setInt(4, if (m.group) 1 else 0)
                q.setInt(5, if (m.mine) 1 else 0)
                q.setString(6, m.sender)
                q.setLong(7, m.at)
                q.setLong(8, m.heardAt)
                q.setString(9, m.kind.name)
                q.setString(10, m.text)
                q.setString(11, m.by.name)
                q.addBatch()
            }
            q.executeBatch()
        }
    }

    private fun drop(messages: List<HeardMessage>) {
        connection.prepareStatement("DELETE FROM heard WHERE id = ?").use { q ->
            messages.forEach { q.setString(1, it.id); q.addBatch() }
            q.executeBatch()
        }
    }

    /** What's been heard that no backup stands for yet, the earliest first. */
    @Synchronized
    fun heard(): List<HeardMessage> = connection.createStatement().use { s ->
        s.executeQuery("SELECT id, chat, name, grouped, mine, sender, at, heard_at, kind, text, reader FROM heard ORDER BY at, id").use { r ->
            buildList {
                while (r.next()) add(
                    HeardMessage(
                        r.getString(1), r.getString(2), r.getString(3), r.getInt(4) == 1, r.getInt(5) == 1, r.getString(6), r.getLong(7), r.getLong(8),
                        WhatsAppKind.valueOf(r.getString(9)), r.getString(10), HeardBy.valueOf(r.getString(11)), sent = true,
                    ),
                )
            }
        }
    }

    /** Every message let go, and the room they took given back (a reset). */
    @Synchronized
    fun clear() {
        transaction { connection.createStatement().use { s -> TABLES.forEach { s.executeUpdate("DELETE FROM $it") } } }
        connection.createStatement().use { s ->
            s.execute("VACUUM")
            s.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        }
    }

    private fun one(sql: String): Long? = connection.createStatement().use { s -> s.executeQuery(sql).use { r -> if (r.next()) r.getLong(1).takeUnless { r.wasNull() } else null } }

    private fun transaction(block: () -> Unit) {
        connection.autoCommit = false
        try {
            block()
            connection.commit()
        } catch (failed: Throwable) {
            connection.rollback()
            throw failed
        } finally {
            connection.autoCommit = true
        }
    }

    internal fun closeForATest() = connection.close()

    private companion object {
        val TABLES = listOf("messages", "days", "chats", "people", "heard")

        val SCHEMA = listOf(
            """CREATE TABLE IF NOT EXISTS messages(
                day INTEGER NOT NULL, chat TEXT NOT NULL, id TEXT NOT NULL, mine INTEGER NOT NULL, sender TEXT NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL,
                PRIMARY KEY(day, chat, id, mine)) WITHOUT ROWID""",
            "CREATE INDEX IF NOT EXISTS messages_chat ON messages(chat, at)",
            "CREATE INDEX IF NOT EXISTS messages_at ON messages(at)",
            "CREATE TABLE IF NOT EXISTS days(day INTEGER PRIMARY KEY, count INTEGER NOT NULL, hash TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS chats(chat TEXT PRIMARY KEY, name TEXT NOT NULL, grouped INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS people(id TEXT PRIMARY KEY, name TEXT NOT NULL)",
            """CREATE TABLE IF NOT EXISTS heard(
                id TEXT PRIMARY KEY, chat TEXT NOT NULL, name TEXT NOT NULL, grouped INTEGER NOT NULL, mine INTEGER NOT NULL, sender TEXT NOT NULL,
                at INTEGER NOT NULL, heard_at INTEGER NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL, reader TEXT NOT NULL)""",
        )
    }
}
