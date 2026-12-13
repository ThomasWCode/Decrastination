package com.thomaswcode.decrastination.sources.gmail

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.data.SecretStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * All of Gmail read for what's waiting on you, and a reply's draft put into it (docs/spec/needs.md, D-178, D-179), over a
 * scripted server: what's asked of it, and what's made of its answers.
 */
class GmailInboxTest {
    private class Script(answers: String) {
        val sent = ByteArrayOutputStream()
        val client = ImapClient(ByteArrayInputStream(answers.replace("\n", "\r\n").toByteArray()), sent)
        val commands: List<String> get() = sent.toString().trimEnd().split("\r\n")
    }

    /** No secret is read over a scripted server: the store is only what the readers are made with. */
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val dir: File = Files.createTempDirectory("gmail-inbox").toFile()
    private val secrets = SecretStore(File(dir, "secrets.bin"), Plain)
    private val now = Fixtures.at("2026-12-11T17:00")
    private val inbox = GmailInbox(secrets)
    private val drafts = GmailDrafts(secrets) { now }

    @AfterTest
    fun tidy() {
        dir.deleteRecursively()
    }

    private val boxes = """
        * LIST (\HasNoChildren) "/" "INBOX"
        * LIST (\All \HasNoChildren) "/" "[Gmail]/All Mail"
        * LIST (\Drafts \HasNoChildren) "/" "[Gmail]/Drafts"
        d1 OK Success
        * 6 EXISTS
        * OK [UIDVALIDITY 11] UIDs valid.
        d2 OK [READ-ONLY] [Gmail]/All Mail selected. (Success)
    """.trimIndent()

    private val listing = boxes + "\n" + """
        * SEARCH 1 2 3 4 5 6
        d3 OK SEARCH completed (Success)
        * 1 FETCH (UID 1 INTERNALDATE "09-Dec-2026 10:00:00 +0000" X-GM-MSGID 101 X-GM-THRID 100 X-GM-LABELS ("\\Inbox") FLAGS (\Seen))
        * 2 FETCH (UID 2 INTERNALDATE "10-Dec-2026 10:00:00 +0000" X-GM-MSGID 102 X-GM-THRID 100 X-GM-LABELS ("\\Sent") FLAGS (\Seen))
        * 3 FETCH (UID 3 INTERNALDATE "08-Dec-2026 09:00:00 +0000" X-GM-MSGID 201 X-GM-THRID 200 X-GM-LABELS ("\\Inbox" "\\Starred") FLAGS (\Flagged))
        * 4 FETCH (UID 4 INTERNALDATE "07-Dec-2026 09:00:00 +0000" X-GM-MSGID 301 X-GM-THRID 300 X-GM-LABELS () FLAGS ())
        * 5 FETCH (UID 5 INTERNALDATE "11-Dec-2026 09:00:00 +0000" X-GM-MSGID 302 X-GM-THRID 300 X-GM-LABELS ("\\Draft") FLAGS (\Seen))
        * 6 FETCH (UID 6 INTERNALDATE "11-Dec-2026 08:00:00 +0000" X-GM-MSGID 401 X-GM-THRID 400 X-GM-LABELS ("\\Inbox" "\\Important") FLAGS ())
        d4 OK Success
    """.trimIndent()

    private fun thread(id: String, version: String, at: String, mine: Boolean = false, inbox: Boolean = true, starred: Boolean = false) =
        MailThread("gmail:$id", Place.Gmail, version, "", null, "", Fixtures.at(at), mine, inbox, starred)

    @Test
    fun `every conversation is placed by its flags alone, a draft no message of it, and nothing more is fetched unasked`() {
        val script = Script(listing + "\n")
        val threads = inbox.read(script.client, MailReader.Ask(now - 21 * 24 * 3_600_000L, Fixtures.LONDON, wanted = { false }))
        assertEquals(
            listOf(
                thread("100", "102", "2026-12-10T10:00", mine = true),
                thread("200", "201", "2026-12-08T09:00", starred = true),
                thread("300", "301", "2026-12-07T09:00", inbox = false),
                thread("400", "401", "2026-12-11T08:00"),
            ),
            threads,
        )
        assertEquals(
            listOf("d1 LIST \"\" \"*\"", "d2 EXAMINE \"[Gmail]/All Mail\"", "d3 UID SEARCH SINCE 20-Nov-2026", "d4 UID FETCH 1,2,3,4,5,6 (UID INTERNALDATE X-GM-MSGID X-GM-THRID X-GM-LABELS FLAGS)"),
            script.commands,
        )
        // Nothing opens a mailbox for writing, or marks anything read.
        assertFalse(script.commands.any { "SELECT" in it || "STORE" in it || ("BODY[" in it && "PEEK" !in it) })
    }

    @Test
    fun `the drafts of the conversations listed already are searched for, of any age, and each asked whose it is by its own id`() {
        fun read(id: String): Pair<MailThread, List<String>> {
            // The draft found isn't among the messages the read lists (uid 9, older than it reaches): the search has no date.
            val script = Script(
                listing + "\n* SEARCH 9\nd5 OK SEARCH completed (Success)\n* 9 FETCH (UID 9 X-GM-THRID 300 BODY[HEADER.FIELDS (MESSAGE-ID)] \"Message-ID: <$id>\")\nd6 OK Success\n",
            )
            val threads = inbox.read(script.client, MailReader.Ask(now - 21 * 24 * 3_600_000L, Fixtures.LONDON, wanted = { false }, listed = setOf("gmail:300", "gmail:400")))
            // One listed with no draft holds none; of one not listed, its drafts aren't known.
            assertEquals(false to false, threads.single { it.key == "gmail:400" }.let { it.draft to it.ownDraft })
            assertEquals(null to null, threads.single { it.key == "gmail:100" }.let { it.draft to it.ownDraft })
            return threads.single { it.key == "gmail:300" } to script.commands
        }
        // The one made here, and one made anywhere else: either way the conversation holds a draft.
        val (ours, commands) = read("abc@${DraftMessage.ID_HOST}")
        assertEquals(true to true, ours.draft to ours.ownDraft)
        assertEquals(
            listOf("d5 UID SEARCH X-GM-LABELS \"\\\\Draft\" OR X-GM-THRID 300 X-GM-THRID 400", "d6 UID FETCH 9 (UID X-GM-THRID BODY.PEEK[HEADER.FIELDS (MESSAGE-ID)])"),
            commands.drop(4),
        )
        val (theirs, _) = read("abc@example.com")
        assertEquals(true to false, theirs.draft to theirs.ownDraft)
        // None found: nothing more is asked, and the listed ones hold none.
        val none = Script(listing + "\n* SEARCH\nd5 OK SEARCH completed (Success)\n")
        val without = inbox.read(none.client, MailReader.Ask(now - 21 * 24 * 3_600_000L, Fixtures.LONDON, wanted = { false }, listed = setOf("gmail:300")))
        assertEquals(false to false, without.single { it.key == "gmail:300" }.let { it.draft to it.ownDraft })
        assertEquals(5, none.commands.size)
    }

    @Test
    fun `one that may be waiting is described, and a list's mail is a machine's with no text fetched`() {
        val script = Script(
            listing + "\n" + """
            * 6 FETCH (UID 6 INTERNALDATE "11-Dec-2026 08:00:00 +0000" X-GM-MSGID 401 X-GM-THRID 400 X-GM-LABELS ("\\Inbox") ENVELOPE ("Fri, 11 Dec 2026 08:00:00 +0000" "This week's offers" (("A shop" NIL "news" "example.com")) NIL NIL (("Me" NIL "me" "example.com")) NIL NIL NIL "<m6@example.com>") BODY[HEADER.FIELDS (LIST-UNSUBSCRIBE LIST-ID PRECEDENCE AUTO-SUBMITTED)] "List-Unsubscribe: <https://example.com/u>")
            d5 OK Success
            """.trimIndent() + "\n",
        )
        val threads = inbox.read(script.client, MailReader.Ask(0, Fixtures.LONDON, wanted = { it.key == "gmail:400" }))
        val described = threads.single { it.key == "gmail:400" }
        assertEquals("A shop", described.who)
        assertEquals("news@example.com", described.address)
        assertEquals("This week's offers", described.subject)
        assertEquals(true, described.automated)
        assertEquals(null, described.text)
        assertEquals("d5 UID FETCH 6 (UID INTERNALDATE X-GM-MSGID X-GM-THRID X-GM-LABELS ENVELOPE BODY.PEEK[HEADER.FIELDS (LIST-UNSUBSCRIBE LIST-ID PRECEDENCE AUTO-SUBMITTED)])", script.commands.last())
        // The rest stay as their flags alone.
        assertEquals("", threads.first { it.key == "gmail:100" }.who)
    }

    @Test
    fun `a machine's message in a conversation that's listed already is read, as only a reading can say what it changed`() {
        val script = Script(
            listing + "\n" + """
            * SEARCH
            d5 OK SEARCH completed (Success)
            * 6 FETCH (UID 6 INTERNALDATE "11-Dec-2026 08:00:00 +0000" X-GM-MSGID 401 X-GM-THRID 400 X-GM-LABELS ("\\Inbox") ENVELOPE ("Fri, 11 Dec 2026 08:00:00 +0000" "Your booking" (("A booking desk" NIL "no-reply" "example.com")) NIL NIL (("Me" NIL "me" "example.com")) NIL NIL NIL "<m6@example.com>") BODY[HEADER.FIELDS (LIST-UNSUBSCRIBE LIST-ID PRECEDENCE AUTO-SUBMITTED)] "Auto-Submitted: auto-generated")
            d6 OK Success
            * 6 FETCH (UID 6 INTERNALDATE "11-Dec-2026 08:00:00 +0000" X-GM-MSGID 401 X-GM-THRID 400 X-GM-LABELS ("\\Inbox") ENVELOPE ("Fri, 11 Dec 2026 08:00:00 +0000" "Your booking" (("A booking desk" NIL "no-reply" "example.com")) NIL NIL (("Me" NIL "me" "example.com")) NIL NIL NIL "<m6@example.com>"))
            d7 OK Success
            * 6 FETCH (UID 6 BODYSTRUCTURE ("TEXT" "PLAIN" ("CHARSET" "UTF-8") NIL NIL "7BIT" 23 1))
            d8 OK Success
            * 6 FETCH (UID 6 BODY[1]<0> "This booking is closed.")
            d9 OK Success
            """.trimIndent() + "\n",
        )
        val described = inbox.read(script.client, MailReader.Ask(0, Fixtures.LONDON, wanted = { it.key == "gmail:400" }, listed = setOf("gmail:400"))).single { it.key == "gmail:400" }
        assertEquals(true, described.automated)
        assertTrue("This booking is closed." in assertNotNull(described.text))
        assertEquals("d9 UID FETCH 6 (UID BODY.PEEK[1]<0.200000>)", script.commands.last())
    }

    @Test
    fun `a listing that describes fewer messages than it found is a failure, never fewer conversations`() {
        val script = Script(boxes + "\n* SEARCH 1 2\nd3 OK SEARCH completed (Success)\n* 1 FETCH (UID 1 INTERNALDATE \"09-Dec-2026 10:00:00 +0000\" X-GM-MSGID 101 X-GM-THRID 100 X-GM-LABELS () FLAGS ())\nd4 OK Success\n")
        assertFailsWith<IOException> { inbox.read(script.client, MailReader.Ask(0, Fixtures.LONDON, wanted = { false })) }
    }

    @Test
    fun `headers say a list's or a machine's mail`() {
        assertTrue(GmailInbox.bulk("List-Id: <news.example.org>\r\n"))
        assertTrue(GmailInbox.bulk("Subject: x\r\nPrecedence: bulk\r\n"))
        assertTrue(GmailInbox.bulk("Auto-Submitted: auto-generated\r\n"))
        assertFalse(GmailInbox.bulk("Auto-Submitted: no\r\n"))
        assertFalse(GmailInbox.bulk("\r\n"))
        assertTrue(EmailRules.automated("no-reply@example.org", bulk = false))
        assertTrue(EmailRules.automated("person@example.org", bulk = true))
        assertFalse(EmailRules.automated("person@example.org", bulk = false))
    }

    @Test
    fun `a reply's draft answers their newest message, to them and whoever else it went to, appended to Drafts and never sent`() {
        val script = Script(
            """
            * LIST (\All \HasNoChildren) "/" "[Gmail]/All Mail"
            * LIST (\Drafts \HasNoChildren) "/" "[Gmail]/Entwurf"
            d1 OK Success
            * 2 EXISTS
            d2 OK [READ-ONLY] [Gmail]/All Mail selected. (Success)
            * SEARCH
            d3 OK SEARCH completed (Success)
            * SEARCH 11 12
            d4 OK SEARCH completed (Success)
            * 1 FETCH (UID 11 INTERNALDATE "10-Dec-2026 10:00:00 +0000" X-GM-MSGID 501 X-GM-THRID 500 X-GM-LABELS ("\\Inbox") ENVELOPE ("Thu, 10 Dec 2026 10:00:00 +0000" "Saturday's session" (("A club organiser" NIL "organiser" "example.org")) NIL NIL (("Me" NIL "me" "example.com") ("A friend" NIL "friend" "example.net")) NIL NIL NIL "<m1@example.org>") BODY[HEADER.FIELDS (REFERENCES)] "References: <root@example.org>")
            * 2 FETCH (UID 12 INTERNALDATE "11-Dec-2026 10:00:00 +0000" X-GM-MSGID 502 X-GM-THRID 500 X-GM-LABELS ("\\Sent") ENVELOPE ("Fri, 11 Dec 2026 10:00:00 +0000" "Re: Saturday's session" (("Me" NIL "me" "example.com")) NIL NIL (("A club organiser" NIL "organiser" "example.org")) NIL NIL "<m1@example.org>" "<m2@example.com>") BODY[HEADER.FIELDS (REFERENCES)] "")
            d5 OK Success
            + go ahead
            d6 OK [APPENDUID 9 77] (Success)
            """.trimIndent() + "\n",
        )
        drafts.reply(script.client, "me@example.com", "500", "Hi,\n\nYes, I can come.")
        val sent = script.sent.toString()
        assertEquals(listOf("d1 LIST \"\" \"*\"", "d2 EXAMINE \"[Gmail]/All Mail\"", "d3 UID SEARCH X-GM-LABELS \"\\\\Draft\" X-GM-THRID 500", "d4 UID SEARCH NOT DRAFT NOT X-GM-LABELS \"\\\\Draft\" X-GM-THRID 500"), script.commands.take(4))
        // The mailbox Gmail keeps drafts in, whatever it's called, and a draft's flags.
        val append = "d6 APPEND \"[Gmail]/Entwurf\" (\\Draft \\Seen) {"
        assertTrue(append in sent)
        val length = sent.substringAfter(append).substringBefore("}").toInt()
        val message = sent.substringAfter(append).substringAfter("}\r\n")
        // The literal is as long as it says, then the line's end.
        assertEquals(length + 2, message.encodeToByteArray().size)
        assertTrue("From: me@example.com\r\nTo: \"A club organiser\" <organiser@example.org>\r\nCc: \"A friend\" <friend@example.net>\r\nSubject: Re: Saturday's session\r\n" in message)
        assertTrue("In-Reply-To: <m1@example.org>\r\nReferences: <root@example.org> <m1@example.org>\r\n" in message)
        assertEquals("Hi,\r\n\r\nYes, I can come.\r\n", Base64.getMimeDecoder().decode(message.substringAfter("\r\n\r\n")).decodeToString())
        // Nothing sends: IMAP can't, and no other command went.
        assertEquals(6, sent.split("\r\n").count { line -> line.startsWith("d") && line.drop(1).substringBefore(' ').all(Char::isDigit) })
    }

    @Test
    fun `a conversation that holds a draft already gets no other, and nothing is appended`() {
        val script = Script(
            """
            * LIST (\All \HasNoChildren) "/" "[Gmail]/All Mail"
            * LIST (\Drafts \HasNoChildren) "/" "[Gmail]/Drafts"
            d1 OK Success
            * 2 EXISTS
            d2 OK [READ-ONLY] [Gmail]/All Mail selected. (Success)
            * SEARCH 13
            d3 OK SEARCH completed (Success)
            """.trimIndent() + "\n",
        )
        assertFailsWith<DraftThere> { drafts.reply(script.client, "me@example.com", "500", "Yes.") }
        // Asked whether one's there, by Gmail's label, and nothing after it.
        assertEquals(listOf("d1 LIST \"\" \"*\"", "d2 EXAMINE \"[Gmail]/All Mail\"", "d3 UID SEARCH X-GM-LABELS \"\\\\Draft\" X-GM-THRID 500"), script.commands)
    }

    @Test
    fun `a conversation a reply is written from is its messages, and one that holds a draft isn't read for one`() {
        val script = Script(
            boxes + "\n" + """
            * SEARCH
            d3 OK SEARCH completed (Success)
            * SEARCH 6
            d4 OK SEARCH completed (Success)
            * 6 FETCH (UID 6 INTERNALDATE "11-Dec-2026 08:00:00 +0000" X-GM-MSGID 401 X-GM-THRID 400 X-GM-LABELS ("\\Inbox") ENVELOPE ("Fri, 11 Dec 2026 08:00:00 +0000" "Saturday's session" (("A club organiser" NIL "organiser" "example.org")) NIL NIL (("Me" NIL "me" "example.com")) NIL NIL NIL "<m6@example.org>"))
            d5 OK Success
            * 6 FETCH (UID 6 BODYSTRUCTURE ("TEXT" "PLAIN" ("CHARSET" "UTF-8") NIL NIL "7BIT" 17 1))
            d6 OK Success
            * 6 FETCH (UID 6 BODY[1]<0> "Can you come?")
            d7 OK Success
            """.trimIndent() + "\n",
        )
        assertTrue("Can you come?" in assertNotNull(inbox.conversation(script.client, "400", Fixtures.LONDON)))
        assertEquals(
            listOf("d3 UID SEARCH X-GM-LABELS \"\\\\Draft\" X-GM-THRID 400", "d4 UID SEARCH NOT DRAFT NOT X-GM-LABELS \"\\\\Draft\" X-GM-THRID 400"),
            script.commands.subList(2, 4),
        )
        // One that holds a draft: no reply is written for it, so nothing of it is read.
        val held = Script(boxes + "\n* SEARCH 7\nd3 OK SEARCH completed (Success)\n")
        assertFailsWith<DraftThere> { inbox.conversation(held.client, "400", Fixtures.LONDON) }
        assertEquals(3, held.commands.size)
        // Gone from Gmail: nothing to write from.
        val gone = Script(boxes + "\n* SEARCH\nd3 OK SEARCH completed (Success)\n* SEARCH\nd4 OK SEARCH completed (Success)\n")
        assertEquals(null, inbox.conversation(gone.client, "400", Fixtures.LONDON))
    }

    @Test
    fun `a conversation's attachments are fetched whole, the newest first, and one is the same file only by what's in it`() {
        val mixed = "((\"TEXT\" \"PLAIN\" (\"CHARSET\" \"utf-8\") NIL NIL \"7BIT\" 5 1 NIL NIL NIL)" +
            "(\"TEXT\" \"CSV\" (\"NAME\" \"marks.csv\") NIL NIL \"BASE64\" 4 1 NIL (\"ATTACHMENT\" (\"FILENAME\" \"marks.csv\")) NIL)" +
            "(\"TEXT\" \"CSV\" (\"NAME\" \"marks.csv\") NIL NIL \"BASE64\" 4 1 NIL (\"ATTACHMENT\" (\"FILENAME\" \"marks.csv\")) NIL) \"MIXED\" (\"BOUNDARY\" \"b\") NIL NIL)"
        val quoted = "((\"TEXT\" \"PLAIN\" (\"CHARSET\" \"utf-8\") NIL NIL \"7BIT\" 5 1 NIL NIL NIL)" +
            "(\"TEXT\" \"CSV\" (\"NAME\" \"marks.csv\") NIL NIL \"BASE64\" 4 1 NIL (\"ATTACHMENT\" (\"FILENAME\" \"marks.csv\")) NIL) \"MIXED\" (\"BOUNDARY\" \"b\") NIL NIL)"
        val script = Script(
            boxes + "\n" + """
            * SEARCH 7 8
            d3 OK SEARCH completed (Success)
            * 8 FETCH (UID 8 BODYSTRUCTURE $mixed)
            d4 OK Success
            * 8 FETCH (UID 8 BODY[2] "YSwx")
            d5 OK Success
            * 8 FETCH (UID 8 BODY[3] "YSwy")
            d6 OK Success
            * 7 FETCH (UID 7 BODYSTRUCTURE $quoted)
            d7 OK Success
            * 7 FETCH (UID 7 BODY[2] "YSwx")
            d8 OK Success
            """.trimIndent() + "\n",
        )
        val found = assertNotNull(inbox.attachments(script.client, "400"))
        // Two files of one name and size that differ are both kept; the copy quoted on in the older message isn't kept again.
        assertEquals(listOf("a,1", "a,2"), found.files.map { it.bytes.decodeToString() })
        assertTrue(found.left.isEmpty())
        assertTrue(script.commands.all { "BODY[" !in it || "BODY.PEEK[" in it }, "read-only: never a fetch that marks it read")
    }

    @Test
    fun `a conversation gone is a failure, and the message isn't sent before the server says to go on`() {
        val gone = Script("* LIST (\\All) \"/\" \"[Gmail]/All Mail\"\nd1 OK Success\n* 0 EXISTS\nd2 OK [READ-ONLY] selected\n* SEARCH\nd3 OK Success\n* SEARCH\nd4 OK Success\n")
        assertFailsWith<IOException> { drafts.reply(gone.client, "me@example.com", "500", "x") }
        // The server refusing the message fails the draft, with nothing of it sent.
        val refused = Script("d1 NO [OVERQUOTA] no room\n")
        assertFailsWith<ImapClient.CommandFailed> { ImapWriter(refused.client).append("[Gmail]/Drafts", "the message".encodeToByteArray()) }
        assertFalse("the message" in refused.sent.toString())
    }
}
