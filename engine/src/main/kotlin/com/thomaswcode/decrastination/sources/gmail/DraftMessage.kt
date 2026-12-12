package com.thomaswcode.decrastination.sources.gmail

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

/**
 * An email as a draft's bytes (D-179, RFC 5322): a reply in its conversation, by the message it answers, or a fresh one. Plain
 * text, as you'll edit it before it's sent; nothing here sends it. Pure, for the tests.
 */
object DraftMessage {
    /** Who an email is to or from: an address, and the name shown with it, if any. */
    data class Address(val name: String?, val address: String) {
        val valid: Boolean get() = ADDRESS.matches(address)
    }

    /**
     * A draft: [from] your own address; [inReplyTo] the `Message-ID` of the message it answers and [references] that message's
     * own, where it's a reply, which is what puts it in the conversation.
     */
    data class Draft(
        val from: String,
        val to: List<Address>,
        val cc: List<Address> = emptyList(),
        val subject: String,
        val body: String,
        val inReplyTo: String? = null,
        val references: String? = null,
    )

    private val ADDRESS = Regex("""[^\s<>"(),;:\\@]+@[A-Za-z0-9.-]+\.[A-Za-z0-9-]+""")
    private val DATE = DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH)

    /** What a draft's own `Message-ID` ends in: a name that's nobody's (RFC 2606), as Gmail gives it its own when it's sent. */
    const val ID_HOST = "decrastination.invalid"

    /** The longest a line of the body's base64 runs (RFC 2045). */
    private const val LINE = 76

    /** A reply's subject: the conversation's, with one "Re: " before it. */
    fun replySubject(subject: String): String = if (subject.trimStart().startsWith("re:", ignoreCase = true)) subject.trim() else "Re: ${subject.trim()}"

    /** [draft] as the bytes a mailbox keeps, made at [now] under the id [id] (no angle brackets, and nothing of yours in it). */
    fun build(draft: Draft, now: Long, id: String): ByteArray {
        val to = draft.to.filter { it.valid }
        val cc = draft.cc.filter { it.valid }
        val headers = buildList {
            add("From: ${plain(draft.from)}")
            if (to.isNotEmpty()) add("To: ${to.joinToString(", ", transform = ::address)}")
            if (cc.isNotEmpty()) add("Cc: ${cc.joinToString(", ", transform = ::address)}")
            add("Subject: ${words(draft.subject)}")
            add("Date: ${DATE.format(Instant.ofEpochMilli(now).atOffset(ZoneOffset.UTC))}")
            add("Message-ID: <${plain(id)}@$ID_HOST>")
            draft.inReplyTo?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { add("In-Reply-To: $it") }
            listOfNotNull(draft.references?.let(::plain), draft.inReplyTo?.let(::plain)).joinToString(" ").trim().takeIf { it.isNotEmpty() }?.let { add("References: $it") }
            add("MIME-Version: 1.0")
            add("Content-Type: text/plain; charset=UTF-8")
            add("Content-Transfer-Encoding: base64")
        }
        // Its lines' ends as mail has them, whatever they were written with.
        val body = draft.body.replace("\r\n", "\n").replace('\r', '\n').trimEnd().replace("\n", "\r\n") + "\r\n"
        val encoded = Base64.getEncoder().encodeToString(body.encodeToByteArray()).chunked(LINE).joinToString("\r\n")
        return (headers.joinToString("\r\n") + "\r\n\r\n" + encoded + "\r\n").encodeToByteArray()
    }

    /** [text] on one line, with nothing a header's value can't hold: a line break in one would begin another header. */
    private fun plain(text: String): String = text.replace(Regex("""[\r\n\u0000]+"""), " ").trim()

    /** [text] as a header's words: as it is where it's ASCII, else an encoded word a part (RFC 2047), each within a line's room. */
    private fun words(text: String): String {
        val line = plain(text)
        if (line.all { it.code in 32..126 }) return line
        // Cut by whole characters, so none's bytes are split between two words.
        return line.codePoints().toArray().toList().chunked(ENCODED_CHARS).joinToString("\r\n ") { part ->
            "=?UTF-8?B?${Base64.getEncoder().encodeToString(String(part.toIntArray(), 0, part.size).encodeToByteArray())}?="
        }
    }

    private fun address(address: Address): String {
        val name = address.name?.let(::plain)?.takeIf { it.isNotEmpty() && it != address.address } ?: return address.address
        val shown = if (name.all { it.code in 32..126 }) "\"" + name.replace("\\", "").replace("\"", "") + "\"" else words(name)
        return "$shown <${address.address}>"
    }

    /** The characters an encoded word takes: at most four bytes each, so its base64 stays within a header's line. */
    private const val ENCODED_CHARS = 10
}
