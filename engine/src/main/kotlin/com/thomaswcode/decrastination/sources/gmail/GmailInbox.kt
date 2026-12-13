package com.thomaswcode.decrastination.sources.gmail

import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretStore
import com.thomaswcode.decrastination.felix.FoundMail
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sources.SourceUnavailable
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A mailbox read for what's waiting on you (docs/spec/needs.md, D-178): every conversation with a message in the last weeks,
 * whether one listed already holds a draft, and the text of those that may be waiting. A port, so what's made of a read is tested without a server.
 */
interface MailReader {
    /**
     * What a read is asked: how far back it reaches, which conversations are worth their text, how many of those at most, and
     * those [listed] as waiting on you already, by their keys.
     */
    class Ask(val since: Long, val zone: ZoneId, val wanted: (MailThread) -> Boolean, val max: Int = MAX_TEXTS, val listed: Set<String> = emptySet())

    /**
     * Every conversation with a message since [Ask.since], or throws: a failure must never look like fewer conversations, as one
     * not listed is taken as gone from the mail. Those [Ask.wanted], the newest first up to [Ask.max], come with who they're from
     * and whether that's a machine ([MailThread.automated]), and, where it isn't or the conversation's [Ask.listed], their text; the
     * rest as their flags alone.
     */
    suspend fun read(ask: Ask): List<MailThread>

    /**
     * Conversation [threadId] whole, as a reply to it is written from: its newest messages, oldest first; null where it's gone.
     * Throws [DraftThere] where it holds a draft already, as no reply is written for one that does.
     */
    suspend fun conversation(threadId: String, zone: ZoneId): String?

    /** The conversations Gmail's own search finds for [words], the newest first, a few at most (D-182): by their headers alone. */
    suspend fun search(words: String): List<FoundMail>

    /** Conversation [threadId] to read, its subject and its newest messages oldest first, whether or not it holds a draft; null where it's gone. */
    suspend fun whole(threadId: String, zone: ZoneId): Pair<String, String>?

    /**
     * The files attached to conversation [threadId]'s messages (D-191), each once, those past [MAX_ATTACHMENT] or what's left of
     * [MAX_ATTACHMENTS] named in [MailFiles.left]; null where the conversation's gone. Read only, as every read here is.
     */
    suspend fun attachments(threadId: String): MailFiles? = null

    companion object {
        /** Conversations a search lists at most. */
        const val MAX_FOUND = 10

        /** Conversations whose text one read fetches at most: the rest wait for the next, a quarter of an hour on. */
        const val MAX_TEXTS = 12

        /** The largest file of a conversation's taken, and all of them together: Gmail's own limit is 25 MB a message. */
        const val MAX_ATTACHMENT = 30L * 1024 * 1024
        const val MAX_ATTACHMENTS = 100L * 1024 * 1024
    }
}

/** A conversation's attachments (D-191): the [files] read, and the names of those [left], too big or too many. */
class MailFiles(val files: List<MailFile>, val left: List<String>)

/** One file attached to an email: its [name], its [type], and its [bytes] as the file itself. */
class MailFile(val name: String, val type: String, val bytes: ByteArray)

/** One connection to Gmail over IMAP with the app password, as a sync's read makes its own: logged in, [block] run, logged out. */
internal suspend fun <T> gmailSession(secrets: SecretStore, log: (String) -> Unit, block: suspend (ImapClient) -> T): T = withContext(Dispatchers.IO) {
    val address = secrets[Secret.GmailAddress]
    val password = secrets[Secret.GmailAppPassword]
    if (address.isNullOrBlank() || password.isNullOrBlank()) throw SourceUnavailable("No Gmail address and app password saved")
    val socket = GmailConnection.open()
    // A read given up on mustn't hold the connection: closing the socket ends whichever blocking read is under way.
    val closer = launch {
        try {
            awaitCancellation()
        } finally {
            runCatching { socket.close() }
        }
    }
    try {
        socket.use {
            val imap = ImapClient(socket.inputStream, socket.outputStream, log)
            imap.greeting()
            imap.login(address, password)
            try {
                block(imap)
            } finally {
                imap.logout()
            }
        }
    } finally {
        closer.cancel()
    }
}

/**
 * All of Gmail, read for what's waiting on you (D-178): All Mail's messages of the last weeks by their flags and labels alone,
 * which is every conversation's state (whose turn, in the inbox or not, starred); then, only for a conversation that may be
 * waiting on you, its newest message's headers, and, unless a machine sent it, its newest messages' text. Read with `EXAMINE`
 * and `BODY.PEEK`, as a sync's read is: nothing's marked read or changed.
 */
class GmailInbox(private val secrets: SecretStore) : MailReader {
    /** A message by what its flags and labels say: enough to place its conversation. */
    private data class Light(val uid: Long, val messageId: String, val threadId: String, val receivedAt: Long, val sent: Boolean, val inbox: Boolean, val starred: Boolean, val draft: Boolean)

    override suspend fun read(ask: MailReader.Ask): List<MailThread> = gmailSession(secrets, { Log.d(Log.TAG, "IMAP $it") }) { imap -> read(imap, ask) }

    /** The read over a connection signed in already: apart, for the tests' scripted server. */
    internal fun read(imap: ImapClient, ask: MailReader.Ask): List<MailThread> {
        val started = System.nanoTime()
        val box = imap.examine(StarredConversations.allMail(imap.list()))
        if (box.exists == 0) return emptyList()
        val uids = imap.uidSearch("SINCE ${SINCE.format(Instant.ofEpochMilli(ask.since).atZone(ask.zone))}")
        val messages = uids.chunked(FETCH_BATCH).flatMap { imap.uidFetch(it, LIGHT) }.mapNotNull(::light)
        if (messages.size < uids.size) throw IOException("Gmail listed ${uids.size} messages but described ${messages.size}")
        val byThread = messages.filterNot { it.draft }.groupBy { it.threadId }
        val held = drafts(imap, ask.listed)
        val threads = byThread.map { (threadId, all) ->
            val newest = all.maxWith(NEWEST)
            val key = NeedRules.key(Place.Gmail, threadId)
            MailThread(
                key = key, place = Place.Gmail, version = newest.messageId, who = "", address = null, subject = "",
                receivedAt = newest.receivedAt, newestMine = newest.sent, inInbox = all.any { it.inbox }, starred = all.any { it.starred },
                // Its drafts were asked after only where it's listed: of any other they aren't known.
                draft = if (key in ask.listed) threadId in held.any else null, ownDraft = if (key in ask.listed) threadId in held.own else null,
            )
        }
        val wanted = threads.filter(ask.wanted).sortedByDescending { it.receivedAt }.take(ask.max).associateBy { it.key }
        return threads.map { thread ->
            if (thread.key !in wanted || System.nanoTime() - started > TEXTS_FOR_NS) return@map thread
            val all = byThread.getValue(thread.key.substringAfter(':')).sortedWith(NEWEST)
            described(imap, thread, all.map { it.uid }, ask) ?: thread
        }
    }

    /** The conversations that hold a draft ([any]), and those that hold one made here ([own]), by their thread ids. */
    private class Drafts(val any: Set<String>, val own: Set<String>)

    /**
     * The drafts in the conversations [listed] already, by their keys: searched for as a refusal to draft is
     * ([GmailThreads.draftsOf]), with no limit of date, so one older than the read reaches is found as that finds it. One
     * made here is told by its `Message-ID` ([DraftMessage.ID_HOST]): what an item says is saved is that draft, not any
     * other in the conversation. A read with nothing listed asks nothing.
     */
    private fun drafts(imap: ImapClient, listed: Set<String>): Drafts {
        val ids = listed.map { it.substringAfter(':') }.filter { id -> id.isNotEmpty() && id.all(Char::isDigit) }
        val uids = ids.chunked(THREADS_PER_SEARCH).flatMap { imap.uidSearch(GmailThreads.draftsOf(it)) }
        val any = HashSet<String>()
        val own = HashSet<String>()
        if (uids.isEmpty()) return Drafts(any, own)
        imap.uidFetch(uids, "UID X-GM-THRID BODY.PEEK[HEADER.FIELDS (MESSAGE-ID)]").forEach { attributes ->
            val thread = attributes["X-GM-THRID"]?.string ?: return@forEach
            val id = (attributes.entries.firstOrNull { it.key.startsWith("BODY[") }?.value as? ImapValue.Str)?.text.orEmpty()
            any += thread
            if ("@${DraftMessage.ID_HOST}>" in id) own += thread
        }
        return Drafts(any, own)
    }

    /**
     * [thread] with who its newest message is from and whether a machine sent it, and, where none did, its text from its newest
     * messages ([uids], oldest first); null where its newest message has gone since it was listed, so it's read again next time.
     * A machine's message in a conversation listed already ([MailReader.Ask.listed]) is read too: what a person asked in it may
     * still stand, or the machine's word may have settled it, and only a reading can tell.
     */
    private fun described(imap: ImapClient, thread: MailThread, uids: List<Long>, ask: MailReader.Ask): MailThread? {
        val head = imap.uidFetch(listOf(uids.last()), "${StarredConversations.ENVELOPE} BODY.PEEK[HEADER.FIELDS ($BULK_HEADERS)]").firstOrNull() ?: return null
        val newest = GmailThreads.message(head) ?: return null
        val headers = (head.entries.firstOrNull { it.key.startsWith("BODY[") }?.value as? ImapValue.Str)?.text.orEmpty()
        val known = thread.copy(who = newest.fromName ?: newest.fromAddress ?: "Someone", address = newest.fromAddress, subject = newest.subject.ifBlank { "(no subject)" })
        val automated = EmailRules.automated(newest.fromAddress, bulk(headers))
        if (automated && thread.key !in ask.listed) return known.copy(automated = true)
        return known.copy(automated = automated, text = text(imap, uids, ask.zone))
    }

    override suspend fun conversation(threadId: String, zone: ZoneId): String? = gmailSession(secrets, { Log.d(Log.TAG, "IMAP $it") }) { imap -> conversation(imap, threadId, zone) }

    /** The conversation over a connection signed in already: apart, for the tests' scripted server. */
    internal fun conversation(imap: ImapClient, threadId: String, zone: ZoneId): String? {
        imap.examine(StarredConversations.allMail(imap.list()))
        if (imap.uidSearch(GmailThreads.draftsOf(listOf(threadId))).isNotEmpty()) throw DraftThere()
        val uids = imap.uidSearch(GmailThreads.messagesOf(listOf(threadId))).sorted()
        return if (uids.isEmpty()) null else text(imap, uids, zone, MAX_MESSAGES_DRAFT)
    }

    override suspend fun search(words: String): List<FoundMail> = gmailSession(secrets, { Log.d(Log.TAG, "IMAP $it") }) { imap -> search(imap, words) }

    /** The search over a connection signed in already: apart, for the tests' scripted server. The words go as a literal, so they're never logged, and can hold anything. */
    internal fun search(imap: ImapClient, words: String): List<FoundMail> {
        imap.examine(StarredConversations.allMail(imap.list()))
        // A message's number rises as it comes to All Mail, so the last of them are the newest.
        val uids = imap.uidSearchRaw(words.replace(Regex("""\s+"""), " ").trim()).sorted().takeLast(MAX_LOOKED)
        if (uids.isEmpty()) return emptyList()
        return imap.uidFetch(uids, StarredConversations.ENVELOPE).mapNotNull(GmailThreads::message)
            .sortedByDescending { it.receivedAt }.distinctBy { it.threadId }.take(MailReader.MAX_FOUND)
            .map { m ->
                val from = listOfNotNull(m.fromName, m.fromAddress?.let { "<$it>" }).joinToString(" ").ifEmpty { "Someone" }
                FoundMail(m.threadId, from, m.subject.ifBlank { "(no subject)" }, m.receivedAt, m.sent)
            }
    }

    override suspend fun whole(threadId: String, zone: ZoneId): Pair<String, String>? = gmailSession(secrets, { Log.d(Log.TAG, "IMAP $it") }) { imap -> whole(imap, threadId, zone) }

    override suspend fun attachments(threadId: String): MailFiles? = gmailSession(secrets, { Log.d(Log.TAG, "IMAP $it") }) { imap -> attachments(imap, threadId) }

    internal fun attachments(imap: ImapClient, threadId: String): MailFiles? {
        imap.examine(StarredConversations.allMail(imap.list()))
        val uids = imap.uidSearch(GmailThreads.messagesOf(listOf(threadId))).sorted()
        if (uids.isEmpty()) return null
        val files = mutableListOf<MailFile>()
        val left = mutableListOf<String>()
        val seen = HashSet<String>()
        var room = MailReader.MAX_ATTACHMENTS
        // The newest first: a file sent again later is that one; an older copy of it, quoted on, is the same file.
        for (uid in uids.reversed()) {
            val structure = imap.uidFetch(listOf(uid), "UID BODYSTRUCTURE").firstOrNull()?.get("BODYSTRUCTURE") ?: continue
            for (part in Mime.attachedParts(structure)) {
                val named = part.attachment
                val size = named.size ?: 0
                if (size > MailReader.MAX_ATTACHMENT || size > room) {
                    left += named.label
                    continue
                }
                val body = imap.uidFetch(listOf(uid), "UID BODY.PEEK[${part.section}]").firstOrNull()?.entries?.firstOrNull { it.key.startsWith("BODY[") }?.value as? ImapValue.Str
                if (body == null) {
                    left += named.label
                    continue
                }
                val bytes = Mime.fileBytes(body.bytes, part.encoding)
                // A copy quoted on in a later message is the same file: kept once, by what's in it.
                if (!seen.add(named.name + "\n" + sha256(bytes))) continue
                room -= bytes.size
                files += MailFile(named.name, named.type, bytes)
            }
        }
        return MailFiles(files, left)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    internal fun whole(imap: ImapClient, threadId: String, zone: ZoneId): Pair<String, String>? {
        imap.examine(StarredConversations.allMail(imap.list()))
        val uids = imap.uidSearch(GmailThreads.messagesOf(listOf(threadId))).sorted()
        if (uids.isEmpty()) return null
        val subject = imap.uidFetch(listOf(uids.first()), StarredConversations.ENVELOPE).firstNotNullOfOrNull(GmailThreads::message)?.subject.orEmpty()
        return text(imap, uids, zone, MAX_MESSAGES_DRAFT)?.let { subject to it }
    }

    /** The text of a conversation's newest [max] messages among [uids] (oldest first), each cut to what a reading needs of it; null where one's gone. */
    private fun text(imap: ImapClient, uids: List<Long>, zone: ZoneId, max: Int = MAX_MESSAGES): String? {
        val reading = uids.takeLast(max)
        val envelopes = imap.uidFetch(reading, StarredConversations.ENVELOPE).mapNotNull(GmailThreads::message).associateBy { it.uid }
        val texts = reading.map { uid ->
            val message = envelopes[uid] ?: return null
            val structure = imap.uidFetch(listOf(uid), "UID BODYSTRUCTURE").firstOrNull()?.get("BODYSTRUCTURE") ?: return null
            // The first message read keeps what it quotes, as nothing above it shows it (DX-06).
            val text = MessageTexts.text(imap, message, structure, quotesCut = uid != reading.first()) ?: return null
            message to if (text.length > MAX_MESSAGE_CHARS) text.take(MAX_MESSAGE_CHARS).trimEnd() + "\n[…]" else text
        }
        return GmailThreads.conversationText(texts, zone, notRead = uids.size - reading.size)
    }

    private fun light(attributes: Map<String, ImapValue>): Light? {
        val uid = attributes["UID"]?.string?.toLongOrNull() ?: return null
        val messageId = attributes["X-GM-MSGID"]?.string ?: return null
        val labels = attributes["X-GM-LABELS"]?.list.orEmpty().mapNotNull { it.string?.lowercase() }
        val flags = attributes["FLAGS"]?.list.orEmpty().mapNotNull { it.string?.lowercase() }
        val received = attributes["INTERNALDATE"]?.string?.trim()?.let { runCatching { ZonedDateTime.parse(it, INTERNAL_DATE).toInstant().toEpochMilli() }.getOrNull() } ?: 0L
        return Light(
            uid, messageId, attributes["X-GM-THRID"]?.string ?: messageId, received,
            sent = "\\sent" in labels, inbox = "\\inbox" in labels, starred = "\\flagged" in flags || "\\starred" in labels, draft = "\\draft" in labels || "\\draft" in flags,
        )
    }

    companion object {
        private val NEWEST = compareBy<Light>({ it.receivedAt }, { it.uid })
        private val SINCE = DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH)
        private val INTERNAL_DATE = DateTimeFormatter.ofPattern("d-MMM-yyyy HH:mm:ss Z", Locale.ENGLISH)
        private const val LIGHT = "UID INTERNALDATE X-GM-MSGID X-GM-THRID X-GM-LABELS FLAGS"
        private const val FETCH_BATCH = 500

        /** Conversations whose drafts are searched for in one command, as a sync's are listed. */
        private const val THREADS_PER_SEARCH = 40

        /** The headers a list's or a machine's mail carries (RFC 2369, RFC 2919, RFC 3834). */
        private const val BULK_HEADERS = "LIST-UNSUBSCRIBE LIST-ID PRECEDENCE AUTO-SUBMITTED"

        /** A conversation's newest messages read for whether it's waiting on you, and each one's text as far as it's read. */
        private const val MAX_MESSAGES = 4
        private const val MAX_MESSAGE_CHARS = 3_000

        /** The messages a search finds that are looked at for their conversations: the newest. */
        private const val MAX_LOOKED = 60

        /** More of it for a reply's draft, which answers the whole of it. */
        private const val MAX_MESSAGES_DRAFT = 8

        /** How long a read spends on texts: what's left waits for the next. */
        private const val TEXTS_FOR_NS = 60_000_000_000L

        private val PRECEDENCE = Regex("""^precedence:\s*(bulk|list|junk)""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        private val AUTO = Regex("""^auto-submitted:\s*(?!no\b)\S""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        private val LIST = Regex("""^list-(unsubscribe|id):\s*\S""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

        /** Whether [headers], a message's own, say it went to a list or was sent by a machine. */
        fun bulk(headers: String): Boolean = LIST.containsMatchIn(headers) || PRECEDENCE.containsMatchIn(headers) || AUTO.containsMatchIn(headers)
    }
}
