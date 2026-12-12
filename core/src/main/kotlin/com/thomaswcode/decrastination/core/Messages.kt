package com.thomaswcode.decrastination.core

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** What a WhatsApp message is. [Deleted] is one its sender took back for everyone; [Other] one the app has no name for. */
@Serializable
enum class WhatsAppKind { Text, Photo, Video, Voice, Document, Sticker, Place, Contact, Poll, Call, Deleted, Other }

/**
 * A WhatsApp message as its backup has it (docs/spec/messages.md, D-180): its [chat] and WhatsApp's own [id] for it, whether it's
 * yours, who wrote it in a group ([sender], a number or WhatsApp's own id for them; empty for yours and in a chat of two), when it
 * was sent, to the second, and its words, a photo's caption among them.
 */
@Serializable
data class WhatsAppMessage(
    val chat: String,
    val id: String,
    val mine: Boolean,
    val sender: String = "",
    val at: Long,
    val kind: WhatsAppKind = WhatsAppKind.Text,
    val text: String = "",
)

/** A chat's name, and whether it's a group: kept apart from its messages, so a contact renamed changes none of them. */
@Serializable
data class WhatsAppChat(val chat: String, val name: String, val group: Boolean = false)

/** How many messages a day holds, and their digest: the same on the phone and the server where they hold the same. */
@Serializable
data class DayMark(val day: Long, val count: Int, val hash: String)

/** The messages of a backup by day, and what of them the server lacks (D-181). Days are UTC's, so a move between zones moves none. */
object WhatsAppDays {
    private const val DAY_MS = 86_400_000L

    /** Raised with any change to what a message holds or how it's read, so every day is sent again. */
    private const val SHAPE = "1"

    /** A backup holding less than this share of what the server does isn't taken for the messages having gone ([plan]). */
    private const val SHRUNK = 2

    fun of(at: Long): Long = Math.floorDiv(at, DAY_MS)

    /** [messages], one day's, as a digest, in an order of its own, whichever they came in. */
    fun hash(messages: List<WhatsAppMessage>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(SHAPE.toByteArray())
        for (m in messages.sortedWith(compareBy({ it.chat }, { it.id }, { it.mine }))) {
            digest.update("\u001e${m.chat}\u001f${m.id}\u001f${m.mine}\u001f${m.sender}\u001f${m.at}\u001f${m.kind.name}\u001f${m.text}".toByteArray())
        }
        return digest.digest().take(HASH_BYTES).joinToString("") { "%02x".format(it) }
    }

    fun mark(day: Long, messages: List<WhatsAppMessage>) = DayMark(day, messages.size, hash(messages))

    /** Everything held, as one digest: what says at a glance whether the two hold the same. */
    fun whole(days: List<DayMark>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        days.sortedBy { it.day }.forEach { digest.update("${it.day}:${it.count}:${it.hash}\n".toByteArray()) }
        return digest.digest().take(HASH_BYTES).joinToString("") { "%02x".format(it) }
    }

    /** The days to send, each whole, an empty one for a day gone; and whether what the server has that the backup lacks is kept ([shrunk]). */
    data class Plan(val send: List<Long>, val shrunk: Boolean)

    /**
     * What of the backup's days ([own]) the server ([held]) is to be sent: each that differs, and, as a day with nothing in it, each
     * the backup no longer has, as what's deleted in WhatsApp goes here too (Q201). But a backup holding less than half of what the
     * server does is more likely WhatsApp set up afresh than that much deleted: then nothing is taken away, and a day is sent only
     * where the backup has at least as much of it.
     */
    fun plan(own: List<DayMark>, held: List<DayMark>): Plan {
        val there = held.associateBy { it.day }
        val here = own.associateBy { it.day }
        val shrunk = own.sumOf { it.count }.toLong() * SHRUNK < held.sumOf { it.count }
        val changed = own.filter { mark -> there[mark.day].let { it == null || (it.hash != mark.hash && (!shrunk || mark.count >= it.count)) } }.map { it.day }
        val gone = if (shrunk) emptyList() else held.filter { it.day !in here }.map { it.day }
        return Plan((changed + gone).sorted(), shrunk)
    }

    private const val HASH_BYTES = 8
}

/** Which of the two live readers heard a message: WhatsApp's notification, or its screen. */
@Serializable
enum class HeardBy { Notification, Screen }

/**
 * A message heard as it came (D-180), before any backup holds it: provisional, as a live reader knows no id of WhatsApp's and can
 * have it a little wrong. Its [chat] is the backup's where the last one knew it, else `name:` and the chat's name ([chatName]).
 * [sender] is a group's, by name. [heardAt] is when the phone heard it; [sent] whether the server has it.
 */
@Serializable
data class HeardMessage(
    val id: String,
    val chat: String,
    val chatName: String,
    val group: Boolean = false,
    val mine: Boolean = false,
    val sender: String = "",
    val at: Long,
    val heardAt: Long,
    val kind: WhatsAppKind = WhatsAppKind.Text,
    val text: String = "",
    val by: HeardBy,
    val sent: Boolean = false,
)

/** A chat as the phone knows it from the last backup read: its name, and the tags its notifications carry ([HeardRules.tag]). [left] is one that's no chat of messages (a channel, the status list). */
@Serializable
data class KnownChat(val chat: String, val name: String, val group: Boolean = false, val tags: List<String> = emptyList(), val left: Boolean = false)

/** What the live readers hear, kept in step with each other and let go as a backup takes its place (D-180). Pure. */
object HeardRules {
    /** Two readers give one message times this far apart at most; and how near a backup's newest message one is left for the next night's. */
    const val MARGIN_MS = 3 * 60_000L

    /** The most kept, and for how long, where no backup comes to take their place. */
    const val MAX_KEPT = 5_000
    const val KEPT_MS = 14 * 86_400_000L

    /** What a chat's key is where no backup has named it yet. */
    const val BY_NAME = "name:"

    /** The tag WhatsApp gives the notifications of the chat [jid]: its SHA-256, in base64. */
    fun tag(jid: String): String = java.util.Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(jid.toByteArray()))

    /** An id for a message heard: from what it is, so the same one heard again is the same. */
    fun id(chat: String, mine: Boolean, sender: String, at: Long, kind: WhatsAppKind, text: String): String =
        MessageDigest.getInstance("SHA-256").digest("$chat\u001f$mine\u001f$sender\u001f$at\u001f$kind\u001f$text".toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    /** Whether [a] and [b] are one message: the same chat, side and words within [MARGIN_MS], a sender not shown taken for any. */
    fun same(a: HeardMessage, b: HeardMessage): Boolean =
        a.chat == b.chat && a.mine == b.mine && a.kind == b.kind && a.text == b.text && abs(a.at - b.at) <= MARGIN_MS &&
            (a.sender == b.sender || a.sender.isEmpty() || b.sender.isEmpty())

    /** [kept] with those of [heard] that are new: the first heard of one message stands. */
    fun added(kept: List<HeardMessage>, heard: List<HeardMessage>, now: Long): List<HeardMessage> {
        val all = kept.toMutableList()
        for (one in heard) if (all.none { same(it, one) }) all += one
        if (all.size == kept.size) return kept
        return kept(all, now)
    }

    /** [heard], those kept still at [now]: a fortnight's, and the newest of them. */
    fun kept(heard: List<HeardMessage>, now: Long): List<HeardMessage> = heard.filter { it.at >= now - KEPT_MS }.sortedBy { it.at }.takeLast(MAX_KEPT)

    /**
     * Whether a backup stands for a message heard, [at] and [heardAt]: it's older than the backup's [newest] by the margin, and was heard before the
     * backup was written ([backupAt]), as one that reached the phone late, sent before that, isn't in it.
     */
    fun covered(at: Long, heardAt: Long, newest: Long, backupAt: Long): Boolean = at <= newest - MARGIN_MS && heardAt < backupAt

    /**
     * [heard] under its chat, where it was heard by the chat's name alone and [chats], a backup's, has one of that name: with the id it'd
     * have been given, so it's the same message heard again. The phone and the server each do it as they take the backup, and agree.
     */
    fun placed(heard: HeardMessage, chats: List<WhatsAppChat>): HeardMessage {
        if (!heard.chat.startsWith(BY_NAME)) return heard
        val chat = chats.filter { it.name == heard.chatName }.singleOrNull() ?: return heard
        val sender = if (chat.group) heard.sender else ""
        return heard.copy(id = id(chat.chat, heard.mine, sender, heard.at, heard.kind, heard.text), chat = chat.chat, group = chat.group, sender = sender)
    }

    /** A name as both readers can say it: WhatsApp puts `~` before one that's the sender's own choice, not your contact's. */
    fun name(shown: String): String = shown.replace(' ', ' ').replace(' ', ' ').trim().removePrefix("~").trim()

    /**
     * Whether a notification's message is yours, sent from the notification itself: its sender's [key] beside the notification's own
     * [userKey], or, where either has none, their names.
     */
    fun yours(key: String?, name: String?, userKey: String?, userName: String?): Boolean =
        if (key != null && userKey != null) key == userKey else !name.isNullOrBlank() && name == userName

    /** [known]'s chat a notification is of: by its [tag], else by its [name] where only one has it. */
    fun chatOf(known: List<KnownChat>, tag: String?, name: String): KnownChat? =
        known.firstOrNull { tag != null && tag in it.tags } ?: known.filter { !it.left && it.name == name }.singleOrNull()
}

/** A chat as its screen shows it: its name, its rows top to bottom, and whether the last of them is the chat's last ([atEnd]), not one scrolled up to. */
data class ScreenChat(val name: String, val rows: List<ScreenRow>, val atEnd: Boolean = true)

/** A row of it: the day's name over it where a day starts there ([divider]), its time as shown, and the sender's name where it's shown. */
data class ScreenRow(val divider: String? = null, val mine: Boolean, val sender: String? = null, val time: String, val kind: WhatsAppKind = WhatsAppKind.Text, val text: String = "")

/**
 * What WhatsApp's screen says, dated (D-180). A row shows its time and no day: the day is the divider's above it, or, with that scrolled
 * off, known by another row of the same day, one heard already or one just sent or come. A row whose day can't be known is left: the
 * next backup has it.
 */
object ScreenRules {
    /** How lately a row's time is for it to be today's with no divider in sight: it was just sent, or just came. */
    private const val JUST_NOW_MS = 5 * 60_000L

    /** A clock a minute ahead of the row's. */
    private const val AHEAD_MS = 2 * 60_000L

    /** How far back a row is taken from: older ones are in a backup, or will be. */
    const val BACK_MS = 2 * 86_400_000L

    /**
     * Whose a row is: yours where it has its ticks, theirs where it has none and its bubble is at the left, nearer that edge of the chat
     * than the right ([toLeft], [toRight]). Null where that isn't sure: one of yours has no ticks for the moment it takes to go, so one
     * at the right without them is left till they're there.
     */
    fun mine(ticks: Boolean, toLeft: Int?, toRight: Int?): Boolean? = when {
        ticks -> true
        toLeft != null && toRight != null && toLeft < toRight -> false
        else -> null
    }

    private val TIME = Regex("""(\d{1,2})[:.](\d{2})\s*([ap])?\.?\s*m?\.?""", RegexOption.IGNORE_CASE)

    /** [shown], a row's time, as minutes after midnight; null for what isn't one. */
    fun minute(shown: String): Int? {
        val match = TIME.matchEntire(HeardRules.name(shown)) ?: return null
        val (h, m, half) = match.destructured
        val hour = h.toInt()
        if (m.toInt() > 59) return null
        return when {
            half.isEmpty() -> if (hour > 23) return null else hour
            hour !in 1..12 -> return null
            half.equals("p", ignoreCase = true) -> hour % 12 + 12
            else -> hour % 12
        } * 60 + m.toInt()
    }

    /** The start of the day [divider] names, or null for one that's neither today nor yesterday: older than is taken. */
    private fun dayOf(divider: String, now: Long, zone: ZoneId): Long? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (HeardRules.name(divider).lowercase()) {
            "today" -> today
            "yesterday" -> today.minusDays(1)
            else -> null
        }?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
    }

    /** [minute] of the day starting at [day], by the clock on the wall. */
    private fun at(day: Long, minute: Int, zone: ZoneId): Long =
        Instant.ofEpochMilli(day).atZone(zone).toLocalDate().atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()

    private fun dayStart(at: Long, zone: ZoneId): Long = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * The messages [screen] shows, as heard at [now]: the chat [known] from the last backup, else by its name; [seen] what's been heard
     * already, which dates a row of its day; none older than [since].
     */
    fun heard(screen: ScreenChat, known: KnownChat?, seen: List<HeardMessage>, now: Long, zone: ZoneId, since: Long): List<HeardMessage> {
        if (known?.left == true) return emptyList()
        val name = HeardRules.name(screen.name)
        val chat = known?.chat ?: (HeardRules.BY_NAME + name)
        val mates = seen.filter { it.chat == chat }
        val sections = mutableListOf<MutableList<ScreenRow>>()
        for (row in screen.rows) if (row.divider != null || sections.isEmpty()) sections += mutableListOf(row) else sections.last() += row
        val from = maxOf(since, now - BACK_MS)
        val found = mutableListOf<HeardMessage>()
        sections.forEachIndexed { index, rows ->
            val divider = rows.first().divider
            val day = if (divider != null) dayOf(divider, now, zone) else known(rows, mates, zone) ?: if (index == sections.lastIndex && screen.atEnd) justNow(rows.last(), now, zone) else null
            if (day == null) return@forEachIndexed
            var sender = ""
            for (row in rows) {
                // A run of one person's messages shows their name over the first alone.
                sender = if (row.mine) "" else row.sender?.let(HeardRules::name) ?: sender
                val minute = minute(row.time) ?: continue
                val at = at(day, minute, zone)
                if (at < from || at > now + AHEAD_MS) continue
                val text = row.text.trim()
                if (text.isEmpty() && row.kind == WhatsAppKind.Text) continue
                found += HeardMessage(
                    HeardRules.id(chat, row.mine, sender, at, row.kind, text), chat, known?.name ?: name, known?.group == true || sender.isNotEmpty(), row.mine, sender, at, now, row.kind, text, HeardBy.Screen,
                )
            }
        }
        return found
    }

    /** The day of [rows] by one of them heard already: the same side, words and minute. */
    private fun known(rows: List<ScreenRow>, mates: List<HeardMessage>, zone: ZoneId): Long? = rows.firstNotNullOfOrNull { row ->
        val minute = minute(row.time) ?: return@firstNotNullOfOrNull null
        mates.lastOrNull { it.mine == row.mine && it.kind == row.kind && it.text == row.text.trim() && it.text.isNotEmpty() && minuteOf(it.at, zone) == minute }?.let { dayStart(it.at, zone) }
    }

    private fun minuteOf(at: Long, zone: ZoneId): Int = Instant.ofEpochMilli(at).atZone(zone).let { it.hour * 60 + it.minute }

    /** The day of the last row on screen where its time is just now, last midnight's other side included. */
    private fun justNow(row: ScreenRow, now: Long, zone: ZoneId): Long? {
        val minute = minute(row.time) ?: return null
        val today = dayStart(now, zone)
        return listOf(today, dayStart(today - 1, zone)).firstOrNull { day -> at(day, minute, zone).let { it <= now + AHEAD_MS && it >= now - JUST_NOW_MS } }
    }
}
