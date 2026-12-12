package com.thomaswcode.decrastination.sources.gmail

import com.thomaswcode.decrastination.Fixtures
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A draft's bytes (D-179, docs/spec/needs.md §Drafts): its headers, what puts a reply in its conversation, and nothing a header can't hold. */
class DraftMessageTest {
    private val now = Fixtures.at("2026-12-11T17:00")
    private val them = DraftMessage.Address("A club organiser", "organiser@example.org")

    private fun parts(draft: DraftMessage.Draft): Pair<List<String>, String> {
        val text = DraftMessage.build(draft, now, "abc").decodeToString()
        val (head, body) = text.split("\r\n\r\n", limit = 2)
        return head.split("\r\n") to Base64.getMimeDecoder().decode(body).decodeToString()
    }

    @Test
    fun `a reply names what it answers, and its body is what was written`() {
        val (headers, body) = parts(DraftMessage.Draft("me@example.com", listOf(them), listOf(DraftMessage.Address(null, "friend@example.net")), "Re: Saturday's session", "Hi,\n\nYes, I can come.\n", "<m1@example.org>", "<root@example.org>"))
        assertEquals(
            listOf(
                "From: me@example.com",
                "To: \"A club organiser\" <organiser@example.org>",
                "Cc: friend@example.net",
                "Subject: Re: Saturday's session",
                "Date: Fri, 11 Dec 2026 17:00:00 +0000",
                "Message-ID: <abc@${DraftMessage.ID_HOST}>",
                "In-Reply-To: <m1@example.org>",
                "References: <root@example.org> <m1@example.org>",
                "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=UTF-8",
                "Content-Transfer-Encoding: base64",
            ),
            headers,
        )
        assertEquals("Hi,\r\n\r\nYes, I can come.\r\n", body)
    }

    @Test
    fun `a fresh email has no conversation, and a long body's lines stay within a mail line`() {
        val text = DraftMessage.build(DraftMessage.Draft("me@example.com", listOf(them), subject = "A question", body = "word ".repeat(200)), now, "abc").decodeToString()
        assertFalse("In-Reply-To" in text)
        assertFalse("References" in text)
        assertTrue(text.split("\r\n").all { it.length <= 76 })
    }

    @Test
    fun `a header's value can't begin another header, and words beyond ASCII are encoded whole`() {
        val (headers, _) = parts(
            DraftMessage.Draft(
                "me@example.com", listOf(DraftMessage.Address("Zoë \"Z\"", "zoe@example.org"), DraftMessage.Address("Bad", "not an address"), DraftMessage.Address("x", "a@example.net\r\nBcc: other@example.org")),
                subject = "Hello\r\nBcc: someone@example.org", body = "x", inReplyTo = "<m1@example.org>\r\nBcc: more@example.org",
            ),
        )
        assertTrue(headers.none { it.startsWith("Bcc") })
        assertEquals("Subject: Hello Bcc: someone@example.org", headers.single { it.startsWith("Subject") })
        // The addresses that aren't addresses are left out; a name beyond ASCII is an encoded word.
        assertEquals("To: =?UTF-8?B?${Base64.getEncoder().encodeToString("Zoë \"Z\"".encodeToByteArray())}?= <zoe@example.org>", headers.single { it.startsWith("To") })
        // A long subject with characters of several bytes, and of two UTF-16 units: each word decodes whole.
        val subject = "Schöne Grüße 🎄 ".repeat(6).trim()
        val encoded = DraftMessage.build(DraftMessage.Draft("me@example.com", listOf(them), subject = subject, body = "x"), now, "abc").decodeToString().substringAfter("Subject: ").substringBefore("\r\nDate")
        val words = encoded.split("\r\n ")
        assertTrue(words.size > 1 && words.all { it.length <= 75 })
        assertEquals(subject, words.joinToString("") { Base64.getDecoder().decode(it.removePrefix("=?UTF-8?B?").removeSuffix("?=")).decodeToString() })
    }

    @Test
    fun `a reply's subject has one Re`() {
        assertEquals("Re: Saturday's session", DraftMessage.replySubject(" Saturday's session "))
        assertEquals("RE: Saturday's session", DraftMessage.replySubject("RE: Saturday's session"))
    }
}
