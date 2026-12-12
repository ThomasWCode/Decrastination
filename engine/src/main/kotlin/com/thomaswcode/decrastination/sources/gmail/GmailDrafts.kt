package com.thomaswcode.decrastination.sources.gmail

import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretStore
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sources.SourceUnavailable
import java.io.IOException

/** A draft put where its mail is (D-179), never sent: a port, so what asks for one is tested without a server. */
interface MailDrafts {
    /** [body], a reply to conversation [threadId], saved as a draft in it; throws where it couldn't be, [DraftThere] where it holds one already. */
    suspend fun reply(threadId: String, body: String)

    /** A fresh email [to] an address, saved as a draft; throws where it couldn't be. */
    suspend fun fresh(to: String, subject: String, body: String)
}

/**
 * A conversation that holds a draft already: no reply is written for it or put into it (D-179). Gmail's page shows one draft in a
 * conversation, the newest, so another would hide the one that's there.
 */
class DraftThere : IOException("That conversation holds a draft already")

/**
 * Drafts in Gmail over IMAP with the app password (D-179): the message appended to the mailbox Gmail keeps drafts in (`\Drafts`,
 * whatever it's called in the account's language), flagged a draft. A reply names the message it answers (`In-Reply-To`,
 * `References`), which is what puts it in its conversation, to open there and edit. Nothing is sent: IMAP can't. Each command
 * is logged by its name and a draft's length, never an address or a word of it.
 */
class GmailDrafts(private val secrets: SecretStore, private val now: () -> Long = System::currentTimeMillis) : MailDrafts {
    override suspend fun reply(threadId: String, body: String) = gmailSession(secrets, { Log.i(Log.TAG, "IMAP $it") }) { imap -> reply(imap, own(), threadId, body) }

    /** The reply's draft over a connection signed in already, from [mine], your address: apart, for the tests' scripted server. */
    internal fun reply(imap: ImapClient, mine: String, threadId: String, body: String) {
        val boxes = imap.list()
        imap.examine(StarredConversations.allMail(boxes))
        if (imap.uidSearch(GmailThreads.draftsOf(listOf(threadId))).isNotEmpty()) throw DraftThere()
        val uids = imap.uidSearch(GmailThreads.messagesOf(listOf(threadId)))
        if (uids.isEmpty()) throw IOException("That conversation has gone from Gmail")
        val messages = imap.uidFetch(uids, "${StarredConversations.ENVELOPE} BODY.PEEK[HEADER.FIELDS (REFERENCES)]")
        // What's answered: their newest message, or the newest of all where every one is yours.
        val answered = messages.mapNotNull { attributes -> GmailThreads.message(attributes)?.let { it to attributes } }
            .sortedWith(compareBy({ it.first.sent }, { -it.first.receivedAt })).firstOrNull() ?: throw IOException("That conversation couldn't be read")
        val envelope = answered.second["ENVELOPE"]?.list.orEmpty()
        val from = addresses(envelope.getOrNull(REPLY_TO)).ifEmpty { addresses(envelope.getOrNull(FROM)) }
        // To whoever wrote, and whoever else it went to, as Reply all would: yours to cut down before it's sent.
        val others = (addresses(envelope.getOrNull(TO)) + addresses(envelope.getOrNull(CC))).filterNot { it.address.equals(mine, ignoreCase = true) || from.any { f -> f.address.equals(it.address, ignoreCase = true) } }
        val references = (answered.second.entries.firstOrNull { it.key.startsWith("BODY[") }?.value as? ImapValue.Str)?.text.orEmpty()
            .substringAfter(':', "").replace(Regex("""\s+"""), " ").trim()
        val draft = DraftMessage.Draft(
            from = mine, to = from, cc = others.distinctBy { it.address.lowercase() }, subject = DraftMessage.replySubject(answered.first.subject), body = body,
            inReplyTo = envelope.getOrNull(MESSAGE_ID)?.string, references = references.takeIf { it.isNotEmpty() },
        )
        append(imap, boxes, draft)
    }

    override suspend fun fresh(to: String, subject: String, body: String) = gmailSession(secrets, { Log.i(Log.TAG, "IMAP $it") }) { imap ->
        val address = DraftMessage.Address(null, to.trim()).takeIf { it.valid } ?: throw IOException("That isn't an address a draft can be to")
        append(imap, imap.list(), DraftMessage.Draft(from = own(), to = listOf(address), subject = subject, body = body))
    }

    private fun own(): String = secrets[Secret.GmailAddress]?.takeIf { it.isNotBlank() } ?: throw SourceUnavailable("No Gmail address and app password saved")

    private fun append(imap: ImapClient, boxes: List<Mailbox>, draft: DraftMessage.Draft) {
        val drafts = boxes.firstOrNull { "\\drafts" in it.attributes }?.name ?: throw SourceUnavailable("Gmail has no Drafts folder")
        ImapWriter(imap).append(drafts, DraftMessage.build(draft, now(), Ids.next()))
    }

    /** An envelope's list of addresses (RFC 3501 §7.4.2: name, route, mailbox, host), those with both halves. */
    private fun addresses(value: ImapValue?): List<DraftMessage.Address> = value?.list.orEmpty().mapNotNull { one ->
        val parts = one.list
        val mailbox = parts.getOrNull(2)?.string ?: return@mapNotNull null
        val host = parts.getOrNull(3)?.string ?: return@mapNotNull null
        DraftMessage.Address(parts.getOrNull(0)?.string?.let(Mime::decodeHeader)?.trim()?.takeIf { it.isNotEmpty() }, "$mailbox@$host")
    }

    private companion object {
        /** Where an envelope keeps each (RFC 3501 §7.4.2). */
        const val FROM = 2
        const val REPLY_TO = 4
        const val TO = 5
        const val CC = 6
        const val MESSAGE_ID = 9
    }
}
