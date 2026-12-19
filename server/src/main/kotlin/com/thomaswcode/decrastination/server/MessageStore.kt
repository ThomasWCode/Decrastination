package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatNeeds
import com.thomaswcode.decrastination.core.ChatNow
import com.thomaswcode.decrastination.core.DayMark
import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.WhatsAppDays
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.core.WhatsAppMessage
import com.thomaswcode.decrastination.felix.FoundMessage
import com.thomaswcode.decrastination.messages.MessageBatch
import com.thomaswcode.decrastination.messages.MessageDay
import com.thomaswcode.decrastination.messages.MessageNames
import com.thomaswcode.decrastination.messages.MessagesHeld
import com.thomaswcode.decrastination.ports.Log
import java.io.File
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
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
                // A file from before the table was: what it had heard by then counts too.
                s.execute(
                    """INSERT INTO live(chat, notified, shown) SELECT chat, MAX(CASE WHEN reader = '${HeardBy.Notification.name}' THEN at ELSE 0 END), MAX(CASE WHEN reader = '${HeardBy.Screen.name}' THEN at ELSE 0 END)
                        FROM heard WHERE mine = 0 AND NOT EXISTS (SELECT 1 FROM live) GROUP BY chat""",
                )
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
    fun take(batch: MessageBatch, merge: Boolean = false): MessagesHeld {
        transaction {
            // A backup from a fresh installation may overlap a day with a different set of messages. Merge every piece,
            // including the first, by the message key. It cannot prove earlier messages or names disappeared.
            batch.days.forEach { take(if (merge) it.copy(more = true) else it) }
            batch.names?.let { names ->
                take(names, merge)
                for (one in heard()) HeardRules.placed(one, names.chats).let { placed ->
                    if (placed.id != one.id) {
                        drop(listOf(one))
                        keep(listOf(placed))
                    }
                }
            }
            batch.through?.takeUnless { merge }?.let { through ->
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

    private fun take(names: MessageNames, merge: Boolean) {
        if (!merge) connection.createStatement().use { s -> listOf("chats", "people").forEach { s.executeUpdate("DELETE FROM $it") } }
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
        // Whether WhatsApp tells you of a chat (D-183): kept beside the messages, as what's heard goes once a backup stands for it.
        connection.prepareStatement("INSERT INTO live(chat, notified, shown) VALUES(?, ?, ?) ON CONFLICT(chat) DO UPDATE SET notified = MAX(notified, excluded.notified), shown = MAX(shown, excluded.shown)").use { q ->
            for (m in messages.filter { !it.mine }) {
                q.setString(1, m.chat)
                q.setLong(2, if (m.by == HeardBy.Notification) m.at else 0)
                q.setLong(3, if (m.by == HeardBy.Screen) m.at else 0)
                q.addBatch()
            }
            q.executeBatch()
        }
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

    /** A chat as it stands: WhatsApp's own id of it, and what "Needs you" goes by ([ChatNow]), its key made of the id's hash, as the id can be a number. */
    class ChatHeld(val chat: String, val now: ChatNow)

    /** Every chat with something said in it since [since], the newest first. */
    @Synchronized
    fun chats(since: Long): List<ChatHeld> = connection.prepareStatement(
        """SELECT s.chat, COALESCE(c.name, p.name, MAX(s.name), ''), MAX(CASE WHEN s.mine = 0 THEN s.at ELSE 0 END), MAX(CASE WHEN s.mine = 1 THEN s.at ELSE 0 END), COALESCE(l.notified, 0), COALESCE(l.shown, 0)
            FROM (SELECT chat, mine, at, '' AS name FROM messages WHERE at >= ? UNION ALL SELECT chat, mine, at, name FROM heard WHERE at >= ?) s
            LEFT JOIN chats c ON c.chat = s.chat LEFT JOIN people p ON p.id = s.chat LEFT JOIN live l ON l.chat = s.chat
            GROUP BY s.chat ORDER BY MAX(s.at) DESC""",
    ).use { q ->
        q.setLong(1, since)
        q.setLong(2, since)
        q.executeQuery().use { r ->
            buildList { while (r.next()) add(ChatHeld(r.getString(1), ChatNow(ChatNeeds.key(hash(r.getString(1))), label(r.getString(2)), r.getLong(3), r.getLong(4), r.getLong(5), r.getLong(6)))) }
        }
    }

    /** The newest [max] messages of [chat] before [before], oldest first: those heard live among them, till a backup stands for them. */
    @Synchronized
    fun last(chat: String, max: Int, before: Long = Long.MAX_VALUE, from: Long = 0): List<FoundMessage> =
        found("s.chat = ? AND s.at < ? AND s.at >= ?", max) { q ->
            q.setString(1, chat)
            q.setLong(2, before)
            q.setLong(3, from)
        }.reversed()

    /** The newest [max] messages with every one of [words] in what they say, the newest first. */
    @Synchronized
    fun search(words: List<String>, max: Int): List<FoundMessage> {
        if (words.isEmpty()) return emptyList()
        return found(words.joinToString(" AND ") { "s.text LIKE ? ESCAPE '!'" }, max) { q -> words.forEachIndexed { i, w -> q.setString(i + 1, "%" + w.replace(Regex("[!%_]")) { "!${it.value}" } + "%") } }
    }

    /** The messages [where] finds, backed up and heard live, the newest [max], each with its chat's name and its writer's. */
    private fun found(where: String, max: Int, set: (PreparedStatement) -> Unit): List<FoundMessage> = connection.prepareStatement(
        """SELECT COALESCE(c.name, o.name, s.name, ''), COALESCE(c.grouped, s.grouped, 0), COALESCE(p.name, s.said, ''), s.mine, s.at, s.kind, s.text, s.live
            FROM (SELECT chat, sender, mine, at, kind, text, NULL AS name, NULL AS grouped, NULL AS said, 0 AS live FROM messages
                UNION ALL SELECT chat, sender, mine, at, kind, text, name, grouped, sender AS said, 1 AS live FROM heard) s
            LEFT JOIN chats c ON c.chat = s.chat LEFT JOIN people o ON o.id = s.chat LEFT JOIN people p ON p.id = CASE WHEN s.sender = '' THEN s.chat ELSE s.sender END
            WHERE $where ORDER BY s.at DESC LIMIT $max""",
    ).use { q ->
        set(q)
        q.executeQuery().use { r ->
            buildList { while (r.next()) add(FoundMessage(label(r.getString(1)), r.getInt(2) == 1, label(r.getString(3)), r.getInt(4) == 1, r.getLong(5), WhatsAppKind.valueOf(r.getString(6)), r.getString(7), r.getInt(8) == 1)) }
        }
    }

    /**
     * The chats called [name], by WhatsApp's own ids and their names, the one spoken in last first: the one called just that, else those with every word of it in
     * their names.
     */
    @Synchronized
    fun named(name: String): List<Pair<String, String>> {
        fun words(s: String) = s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        val all = chats(since = 0).map { it.chat to it.now.name }.filter { it.second.isNotBlank() }
        val sought = label(name)
        val whole = all.filter { it.second.trim().equals(sought.trim(), ignoreCase = true) }
        val asked = words(sought)
        return whole.ifEmpty { if (asked.isEmpty()) emptyList() else all.filter { (_, n) -> words(n).containsAll(asked) } }
    }

    /** Only display labels cross into Needs and Felix. Leave the local ids and names alone for matching incoming messages. */
    internal fun label(name: String): String {
        val digits = name.filter { it.isDigit() }
        if (digits.isEmpty() || (name.any { it.isLetter() } && !name.contains('@') && !name.contains('+'))) return name
        // A notification may add formatting and use different digits from the backup for the very same number.
        val number = digits.map { it.digitToInt() }.joinToString("")
        return "Unknown contact " + hash("contact:$number").take(8)
    }

    private fun hash(chat: String): String = MessageDigest.getInstance("SHA-256").digest(chat.encodeToByteArray()).take(8).joinToString("") { "%02x".format(it) }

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
        val TABLES = listOf("messages", "days", "chats", "people", "heard", "live")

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
            // When a message of theirs was last notified of, and last read with the chat open (D-183).
            "CREATE TABLE IF NOT EXISTS live(chat TEXT PRIMARY KEY, notified INTEGER NOT NULL, shown INTEGER NOT NULL)",
        )
    }
}
