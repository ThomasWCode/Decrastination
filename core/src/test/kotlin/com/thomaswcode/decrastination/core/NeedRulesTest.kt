package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What's waiting on you (docs/spec/needs.md, D-178): which conversations are read, what makes an item, and what closes one. */
class NeedRulesTest {
    private val now = Fixtures.at("2026-12-11T17:00")
    private val day = 24 * 3_600_000L

    private fun thread(id: String = "1", version: String = "m1", mine: Boolean = false, inbox: Boolean = true, starred: Boolean = false, place: Place = Place.Gmail, at: Long = now - day) =
        MailThread(NeedRules.key(place, id), place, version, "A club organiser", "organiser@example.org", "Saturday's session", at, mine, inbox, starred)

    private fun need(id: String = "1", version: String = "m1", place: Place = Place.Gmail, at: Long = now - day, by: String = "") =
        Need(NeedRules.key(place, id), place, "A club organiser", "Saturday's session", "Confirm you can come", by = by, receivedAt = at, version = version, madeAt = at)

    @Test
    fun `a conversation is worth reading only where someone else wrote last, in the inbox, not a task, and not judged as it is`() {
        assertTrue(NeedRules.candidate(thread(), emptyMap(), emptySet()))
        assertFalse(NeedRules.candidate(thread(mine = true), emptyMap(), emptySet()))
        assertFalse(NeedRules.candidate(thread(inbox = false), emptyMap(), emptySet()))
        // A starred email is a task (the Gmail source's), as is one a task is open for: never a second copy.
        assertFalse(NeedRules.candidate(thread(starred = true), emptyMap(), emptySet()))
        assertFalse(NeedRules.candidate(thread(), emptyMap(), setOf("gmail:1")))
        // Judged as it now is, it isn't read again; a new message makes it worth reading again.
        assertFalse(NeedRules.candidate(thread(), mapOf("gmail:1" to "m1"), emptySet()))
        assertTrue(NeedRules.candidate(thread(version = "m2"), mapOf("gmail:1" to "m1"), emptySet()))
    }

    @Test
    fun `an item is made of one that's waiting, and nothing of one that isn't`() {
        val made = NeedRules.judged(emptyList(), listOf(thread(), thread("2")), listOf(Judged("gmail:1", "m1", true, " Confirm you can come ", "2026-12-18", "Can you make it?"), Judged("gmail:2", "m1", false)), now)
        val one = made.single()
        assertEquals("gmail:1", one.key)
        assertEquals("Confirm you can come", one.what)
        assertEquals("2026-12-18", one.by)
        assertEquals("Can you make it?", one.quote)
        assertEquals(now, one.madeAt)
        assertTrue(one.open)
        // A day that isn't one is left out, and one said to be waiting for nothing isn't waiting.
        assertEquals("", NeedRules.judged(emptyList(), listOf(thread()), listOf(Judged("gmail:1", "m1", true, "Reply", "next Friday")), now).single().by)
        assertTrue(NeedRules.judged(emptyList(), listOf(thread()), listOf(Judged("gmail:1", "m1", true, " ")), now).isEmpty())
        // An answer for messages the conversation no longer holds is of nothing.
        assertTrue(NeedRules.judged(emptyList(), listOf(thread(version = "m2")), listOf(Judged("gmail:1", "m1", true, "Reply")), now).isEmpty())
    }

    @Test
    fun `a new message makes the item again, its draft kept only for the same messages, and one that wants nothing settles it`() {
        val drafted = need().copy(draft = NeedDraft(NeedDraft.State.Saved, now - 1000, "Yes"))
        // The same messages judged again (a put-away one brought round): the draft stays, and when it was made.
        val same = NeedRules.judged(listOf(drafted), listOf(thread()), listOf(Judged("gmail:1", "m1", true, "Confirm")), now).single()
        assertEquals(drafted.draft, same.draft)
        assertEquals(drafted.madeAt, same.madeAt)
        // A new message: one item still, of the new messages, with no draft of the old.
        val again = NeedRules.judged(listOf(drafted.copy(closed = Need.Closed.Dismissed, closedAt = now - 5)), listOf(thread(version = "m2")), listOf(Judged("gmail:1", "m2", true, "Send the form")), now).single()
        assertEquals("Send the form", again.what)
        assertNull(again.draft)
        assertTrue(again.open)
        // Their later message asks nothing: the open one's closed, settled.
        val settled = NeedRules.judged(listOf(need()), listOf(thread(version = "m2")), listOf(Judged("gmail:1", "m2", false)), now).single()
        assertEquals(Need.Closed.Settled, settled.closed)
        assertEquals(now, settled.closedAt)
    }

    @Test
    fun `a read closes an open one by your reply, its leaving the inbox, a task made of it, or its mail out of reach`() {
        fun closed(thread: MailThread?, tasks: Set<String> = emptySet(), place: Place = Place.Gmail) =
            NeedRules.settled(listOf(need(place = place)), place, listOfNotNull(thread), tasks, now).single().closed
        assertNull(closed(thread()))
        assertEquals(Need.Closed.Replied, closed(thread(mine = true)))
        assertEquals(Need.Closed.Archived, closed(thread(inbox = false)))
        assertEquals(Need.Closed.Task, closed(thread(starred = true)))
        assertEquals(Need.Closed.Task, closed(thread(), setOf("gmail:1")))
        // Gmail's read goes back only so far; the school's reads the inbox alone, so one gone from it was moved out.
        assertEquals(Need.Closed.Aged, closed(null))
        assertEquals(Need.Closed.Archived, closed(null, place = Place.School))
        // Another place's read says nothing of this one's, and a closed one stays as it closed.
        assertNull(NeedRules.settled(listOf(need()), Place.School, emptyList(), emptySet(), now).single().closed)
        val dismissed = need().copy(closed = Need.Closed.Dismissed, closedAt = now - 5)
        assertEquals(listOf(dismissed), NeedRules.settled(listOf(dismissed), Place.Gmail, listOf(thread(mine = true)), emptySet(), now))
    }

    @Test
    fun `what's said of a draft goes once the mail no longer holds one, by a read begun after it was said`() {
        val saved = need().copy(draft = NeedDraft(NeedDraft.State.Saved, now - 60_000, "Yes, I can come."))
        val refused = need("2").copy(draft = NeedDraft(NeedDraft.State.Failed, now - 60_000, why = NeedRules.DRAFT_THERE))
        fun after(needs: List<Need>, threads: List<MailThread>, since: Long = now, place: Place = Place.Gmail) = NeedRules.draftsGone(needs, place, threads, since).map { it.draft }
        val none = thread().copy(draft = false, ownDraft = false)
        // Gone from the mail: the saved one's line and the refusal's go, and each can be asked for again.
        assertEquals(listOf(null, null), after(listOf(saved, refused), listOf(none, thread("2").copy(draft = false, ownDraft = false))))
        // The saved one is the draft made here: gone though another's is there, kept while it's there.
        assertEquals(listOf(null), after(listOf(saved), listOf(thread().copy(draft = true, ownDraft = false))))
        assertEquals(listOf(saved.draft), after(listOf(saved), listOf(thread().copy(draft = true, ownDraft = true))))
        // The refusal is for any draft there: kept while one is.
        assertEquals(listOf(refused.draft), after(listOf(refused), listOf(thread("2").copy(draft = true, ownDraft = false))))
        // Not said by the read, or the conversation not among those read: as it was.
        assertEquals(listOf(saved.draft, refused.draft), after(listOf(saved, refused), listOf(thread(), thread("2"))))
        assertEquals(listOf(saved.draft), after(listOf(saved), listOf(thread("2").copy(draft = false, ownDraft = false))))
        // A read begun before it was said can't have seen it.
        assertEquals(listOf(saved.draft), after(listOf(saved), listOf(none), since = now - 60_000))
        assertEquals(listOf(saved.draft), after(listOf(saved), listOf(none), since = now - 120_000))
        // One being written, one that failed some other way, a closed item's, another place's: none is the mail's to take off.
        val asked = need().copy(draft = NeedDraft(NeedDraft.State.Asked, now - 60_000))
        val failed = need().copy(draft = NeedDraft(NeedDraft.State.Failed, now - 60_000, why = "Gmail didn't take it"))
        val closed = saved.copy(closed = Need.Closed.Dismissed, closedAt = now - 30_000)
        listOf(asked, failed, closed).forEach { assertEquals(listOf(it.draft), after(listOf(it), listOf(none))) }
        assertEquals(listOf(saved.draft), after(listOf(saved), listOf(none), place = Place.School))
        assertEquals(listOf(null), after(listOf(need()), listOf(none)))
    }

    @Test
    fun `closed ones go after a month, and the list is those with a day first, then the newest`() {
        val old = need("1").copy(closed = Need.Closed.Replied, closedAt = now - NeedRules.KEEP_CLOSED_MS - 1)
        val recent = need("2").copy(closed = Need.Closed.Replied, closedAt = now - NeedRules.KEEP_CLOSED_MS + 1)
        assertEquals(listOf(recent), NeedRules.pruned(listOf(old, recent), now))
        val listed = NeedRules.listed(listOf(need("a", at = now - 3 * day), need("b", at = now - day), need("c", by = "2026-12-20"), need("d", by = "2026-12-14"), recent))
        assertEquals(listOf("gmail:d", "gmail:c", "gmail:b", "gmail:a"), listed.map { it.key })
        // More open than are kept: the oldest go.
        val many = (1..NeedRules.MAX_OPEN + 2).map { need("$it", at = now - it * 1000L) }
        assertEquals(NeedRules.MAX_OPEN, NeedRules.pruned(many, now).size)
        assertFalse(NeedRules.pruned(many, now).any { it.key == "gmail:${NeedRules.MAX_OPEN + 2}" })
    }

    @Test
    fun `a day is one the calendar has, written as a reading writes it`() {
        assertTrue(NeedRules.isDay("2026-12-18"))
        assertFalse(NeedRules.isDay("2026-13-40"))
        assertFalse(NeedRules.isDay("18 Dec 2026"))
        assertFalse(NeedRules.isDay("+12026-12-18"), "a year a date can hold but nobody writes")
        assertFalse(NeedRules.isDay(""))
    }
}
