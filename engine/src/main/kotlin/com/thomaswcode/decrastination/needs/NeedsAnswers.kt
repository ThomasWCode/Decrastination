package com.thomaswcode.decrastination.needs

import com.thomaswcode.decrastination.core.Judged
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the mail's jobs answer, read ([NeedsPrompts]): the same text whoever ran the job, the PC's worker or the server. Pure. */
object NeedsAnswers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    private data class TriageLine(val n: Int = 0, val waiting: Boolean = false, val what: String = "", val know: String = "", val by: String = "", val quote: String = "", val dated: String = "", val on: String = "")

    @Serializable
    private data class Triage(val conversations: List<TriageLine> = emptyList())

    /**
     * A reading's answer for the conversations it was [asked] of, by their numbers: null where it can't be read at all. One
     * it gave no answer for isn't judged, and is read again; one said to be waiting with nothing wanted isn't waiting.
     */
    fun triage(text: String, asked: List<MailThread>): List<Judged>? {
        val answer = runCatching { json.decodeFromString(Triage.serializer(), text) }.getOrNull() ?: return null
        return answer.conversations.distinctBy { it.n }.mapNotNull { line ->
            val thread = asked.getOrNull(line.n - 1) ?: return@mapNotNull null
            val waiting = line.waiting && line.what.isNotBlank()
            Judged(thread.key, thread.version, waiting, if (waiting) line.what.trim() else "", line.by.trim().takeIf(NeedRules::isDay).orEmpty(), if (waiting) line.quote.trim() else "", know = if (waiting) line.know.trim() else "", dated = line.dated.trim().takeIf { line.on.trim().let(NeedRules::isDay) }.orEmpty(), on = line.on.trim().takeIf { line.dated.isNotBlank() && NeedRules.isDay(it) }.orEmpty())
        }
    }

    @Serializable
    private data class ChatLine(val n: Int = 0, val item: Boolean = false, val task: Boolean = false, val what: String = "", val know: String = "", val by: String = "", val quote: String = "")

    @Serializable
    private data class Chats(val chats: List<ChatLine> = emptyList())

    /**
     * A reading's answer for the chats it was [asked] of (D-183), as [triage]'s: an item only where it's a task of yours or there's
     * something worth knowing, whatever it says of itself, as a chat that only wants a reply is WhatsApp's to show.
     */
    fun chats(text: String, asked: List<MailThread>): List<Judged>? {
        val answer = runCatching { json.decodeFromString(Chats.serializer(), text) }.getOrNull() ?: return null
        return answer.chats.distinctBy { it.n }.mapNotNull { line ->
            val thread = asked.getOrNull(line.n - 1) ?: return@mapNotNull null
            val waiting = line.item && line.what.isNotBlank() && (line.task || line.know.isNotBlank())
            if (!waiting) Judged(thread.key, thread.version, false)
            else Judged(thread.key, thread.version, true, line.what.trim(), line.by.trim().takeIf(NeedRules::isDay).orEmpty(), line.quote.trim(), line.task, line.know.trim())
        }
    }

    @Serializable
    private data class Fresh(val subject: String = "", val body: String = "")

    /** A fresh email's draft: its subject and its words, or null where there are no words. */
    fun fresh(text: String): Pair<String, String>? =
        runCatching { json.decodeFromString(Fresh.serializer(), text) }.getOrNull()?.takeIf { it.body.isNotBlank() }?.let { it.subject.replace('\n', ' ').trim() to it.body.trim() }

    @Serializable
    private data class FoundLine(val from: String = "", val subject: String = "", val received: String = "", val text: String = "")

    @Serializable
    private data class SchoolFound(val signedIn: Boolean = true, val read: Boolean = false, val why: String = "", val found: List<FoundLine> = emptyList())

    /** What a search of the school's mail came to (D-182): [text] in words for Felix, empty where nothing was found; or [failed], why it wasn't made. */
    data class SchoolSearch(val text: String, val failed: String? = null)

    fun schoolSearch(text: String): SchoolSearch? {
        val answer = runCatching { json.decodeFromString(SchoolFound.serializer(), text) }.getOrNull() ?: return null
        if (!answer.signedIn) return SchoolSearch("", "Outlook is signed out in Chrome on the PC")
        if (!answer.read) return SchoolSearch("", answer.why.trim().take(NeedRules.MAX_WHAT).ifEmpty { "the PC didn't say why" }.replaceFirstChar(Char::lowercase).trimEnd('.'))
        return SchoolSearch(answer.found.filter { it.text.isNotBlank() }.joinToString("\n\n") { "From ${it.from.trim()}, “${it.subject.trim()}”, ${it.received.trim()}:\n${it.text.trim()}" })
    }

    @Serializable
    private data class Draft(val body: String = "")

    /** A draft's words, or null where there are none. */
    fun draft(text: String): String? = runCatching { json.decodeFromString(Draft.serializer(), text) }.getOrNull()?.body?.trim()?.takeIf { it.isNotEmpty() }

    @Serializable
    private data class SchoolLine(
        val from: String = "", val subject: String = "", val received: String = "", val mine: Boolean = false, val waiting: Boolean = false, val what: String = "", val by: String = "", val quote: String = "",
        val dated: String = "", val on: String = "",
    )

    @Serializable
    private data class School(val signedIn: Boolean = true, val read: Boolean = false, val why: String = "", val conversations: List<SchoolLine> = emptyList())

    /** A read of the school's mail: its inbox's conversations, each judged; or why it wasn't read, in words for you. */
    data class SchoolRead(val threads: List<MailThread>, val judged: List<Judged>, val failed: String? = null)

    private val RECEIVED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.UK)

    /** The start of a subject a reply or a forward adds, which a conversation's key leaves out. */
    private val PREFIX = Regex("""^\s*((re|fw|fwd)\s*:\s*)+""", RegexOption.IGNORE_CASE)

    /**
     * The PC's read of the school's mail, as the store takes it: null where it can't be read at all. A conversation is keyed by who
     * it's from and what it's about, as Outlook's page shows no id of its own, and versioned by its last message's time.
     */
    fun school(text: String, now: Long, zone: ZoneId): SchoolRead? {
        val answer = runCatching { json.decodeFromString(School.serializer(), text) }.getOrNull() ?: return null
        if (!answer.signedIn) return SchoolRead(emptyList(), emptyList(), "Outlook is signed out in Chrome on the PC: sign in there")
        if (!answer.read) return SchoolRead(emptyList(), emptyList(), "The school's mail couldn't be read: ${answer.why.trim().take(NeedRules.MAX_WHAT).ifEmpty { "the PC didn't say why" }}")
        val lines = answer.conversations.filter { it.from.isNotBlank() || it.subject.isNotBlank() }.distinctBy { schoolKey(it.from, it.subject) }
        val threads = lines.map { line ->
            val received = runCatching { LocalDateTime.parse(line.received.trim(), RECEIVED).atZone(zone).toInstant().toEpochMilli() }.getOrDefault(now)
            MailThread(
                key = schoolKey(line.from, line.subject), place = Place.School, version = "${line.received.trim()}|${line.mine}", who = line.from.trim(), address = null,
                subject = line.subject.replace(PREFIX, "").trim().ifEmpty { "(no subject)" }, receivedAt = received, newestMine = line.mine, inInbox = true, starred = false,
            )
        }
        val judged = lines.zip(threads).map { (line, thread) ->
            val waiting = line.waiting && !line.mine && line.what.isNotBlank()
            // A date in it (D-198), with its day, unless the student's own message is its last.
            val dated = !line.mine && line.dated.isNotBlank() && NeedRules.isDay(line.on.trim())
            Judged(
                thread.key, thread.version, waiting, if (waiting) line.what.trim() else "", line.by.trim().takeIf(NeedRules::isDay).orEmpty(), if (waiting) line.quote.trim() else "",
                dated = if (dated) line.dated.trim() else "", on = if (dated) line.on.trim() else "",
            )
        }
        return SchoolRead(threads, judged)
    }

    /** A school conversation's key: who it's from and its subject without what a reply adds, hashed, as it names no one. */
    fun schoolKey(from: String, subject: String): String {
        val about = "${from.trim().lowercase()}|${subject.replace(PREFIX, "").trim().lowercase()}"
        val hash = MessageDigest.getInstance("SHA-256").digest(about.encodeToByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return NeedRules.key(Place.School, hash)
    }

    @Serializable
    private data class SchoolDrafted(val saved: Boolean = false, val body: String = "", val why: String = "")

    /** What came of a draft written into the school's mail: its words where the page saved it, else why not. */
    data class Drafted(val text: String?, val why: String)

    fun schoolDraft(text: String): Drafted? {
        val answer = runCatching { json.decodeFromString(SchoolDrafted.serializer(), text) }.getOrNull() ?: return null
        return if (answer.saved && answer.body.isNotBlank()) Drafted(answer.body.trim(), "") else Drafted(null, answer.why.trim().ifEmpty { "Outlook didn't save it" })
    }
}
