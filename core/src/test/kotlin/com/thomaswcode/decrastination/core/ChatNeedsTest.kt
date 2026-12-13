package com.thomaswcode.decrastination.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which chats are read for something that needs you, what closes an item of one (D-183), and a day's spend that looks wrong (D-188). */
class ChatNeedsTest {
    private val hour = 3_600_000L
    private val now = 1_000 * 24 * hour

    private fun chat(theirs: Long = now - 4 * hour, mine: Long = 0, notified: Long = theirs, shown: Long = 0) = ChatNow("whatsapp:1", "The group", theirs, mine, notified, shown)

    private fun need(theirs: Long = now - 4 * hour, task: Boolean = false, closed: Need.Closed? = null, version: String = theirs.toString()) =
        Need("whatsapp:1", Place.WhatsApp, "The group", "", "Bring the speaker", receivedAt = theirs, version = version, madeAt = theirs, task = task, closed = closed)

    @Test
    fun `a chat is read once it's been left a few hours with theirs the newest, not too old, and not judged as it stands`() {
        assertTrue(ChatNeeds.candidate(chat(), null, null, now))
        assertFalse(ChatNeeds.candidate(chat(theirs = now - 2 * hour), null, null, now), "not left yet")
        assertFalse(ChatNeeds.candidate(chat(theirs = now - 73 * hour), null, null, now), "long past")
        assertFalse(ChatNeeds.candidate(chat(theirs = 0, mine = now - 4 * hour), null, null, now), "nothing of theirs")
        assertFalse(ChatNeeds.candidate(chat(mine = now - 3 * hour - 1), null, null, now), "you wrote last")
        assertFalse(ChatNeeds.candidate(chat(), (now - 4 * hour).toString(), null, now), "judged as it is")
        assertTrue(ChatNeeds.candidate(chat(), (now - 5 * hour).toString(), null, now), "a message since")
    }

    @Test
    fun `a backup's row in place of one heard live isn't a new message`() {
        val judged = now - 4 * hour
        assertFalse(ChatNeeds.candidate(chat(theirs = judged + HeardRules.MARGIN_MS), judged.toString(), null, now))
        assertTrue(ChatNeeds.candidate(chat(theirs = judged + HeardRules.MARGIN_MS + 1), judged.toString(), null, now))
        assertTrue(ChatNeeds.same((judged + hour).toString(), judged), "a newest message gone since is no new one")
        assertFalse(ChatNeeds.same(null, judged))
    }

    @Test
    fun `a chat WhatsApp tells you nothing of is never read, one read with it open only where it's told you of it lately`() {
        val at = now - 4 * hour
        assertFalse(ChatNeeds.candidate(chat(notified = 0), null, null, now), "muted: the backup alone has it")
        assertFalse(ChatNeeds.candidate(chat(notified = at - 24 * hour), null, null, now), "muted since")
        assertTrue(ChatNeeds.candidate(chat(notified = at - 24 * hour, shown = at), null, null, now), "read as it came, so no notification")
        assertFalse(ChatNeeds.candidate(chat(notified = at - 15 * 24 * hour, shown = at), null, null, now), "nothing notified for a fortnight")
    }

    @Test
    fun `one listed for more than a reply is read again whoever wrote last, muted or not`() {
        val listed = need(task = true, version = (now - 9 * hour).toString())
        assertTrue(ChatNeeds.candidate(chat(mine = now - 4 * hour + 1, notified = 0), listed.version, listed, now))
        assertFalse(ChatNeeds.candidate(chat(mine = now - 4 * hour + 1), listed.version, listed.copy(closed = Need.Closed.Dismissed), now))
        assertFalse(ChatNeeds.candidate(chat(mine = now - 4 * hour + 1), listed.version, listed.copy(task = false), now))
    }

    @Test
    fun `your reply closes an item that only wanted one, a silence of weeks any, and another place's is left`() {
        fun closed(need: Need, vararg chats: ChatNow) = ChatNeeds.settled(listOf(need), chats.toList(), now).single().closed
        val replied = chat(mine = now - hour)
        assertEquals(Need.Closed.Replied, closed(need(), replied))
        assertNull(closed(need(task = true), replied))
        assertNull(closed(need(), chat()))
        assertEquals(Need.Closed.Aged, closed(need(), chat(theirs = now - ChatNeeds.AGED_MS - 1)))
        assertEquals(Need.Closed.Aged, closed(need()), "a chat that's gone")
        assertNull(closed(need().copy(place = Place.Gmail)))
        assertEquals(Need.Closed.Dismissed, closed(need(closed = Need.Closed.Dismissed), replied))
        assertEquals(now, ChatNeeds.settled(listOf(need()), listOf(replied), now).single().closedAt)
    }

    @Test
    fun `an item's opened where it's new, or open again for a newer message, never by your hand or while it stays open`() {
        val was = need()
        assertEquals(listOf(was), NeedRules.opened(emptyList(), listOf(was)))
        assertEquals(emptyList(), NeedRules.opened(listOf(was), listOf(was.copy(version = "2"))))
        val dismissed = was.copy(closed = Need.Closed.Dismissed)
        assertEquals(emptyList(), NeedRules.opened(listOf(dismissed), listOf(was)), "brought back by hand")
        assertEquals(1, NeedRules.opened(listOf(dismissed), listOf(was.copy(version = "2"))).size)
        assertEquals(emptyList(), NeedRules.opened(emptyList(), listOf(dismissed)))
    }

    @Test
    fun `one he's to leave alone is named by its address, its whole name, or words all in it`() {
        val need = need().copy(who = "Miss J Hart", address = "hart@example.org")
        assertTrue(NeedRules.left(need, listOf("Hart@Example.org")))
        assertTrue(NeedRules.left(need, listOf("someone", "miss hart")))
        assertTrue(NeedRules.left(need.copy(who = "Netball 🏐"), listOf("netball 🏐")))
        assertFalse(NeedRules.left(need, listOf("Har", "Mr Hart", "example.org", "", "🏐")))
        assertFalse(NeedRules.left(need, emptyList()))
    }

    @Test
    fun `a reading's item keeps what's worth knowing and the sender's address`() {
        val thread = MailThread("whatsapp:1", Place.WhatsApp, "5", "The group", "a@example.org", "", 5, newestMine = false, inInbox = true, starred = false)
        val made = NeedRules.judged(emptyList(), listOf(thread), listOf(Judged("whatsapp:1", "5", true, "Bring the speaker", task = true, know = " You're busy then ")), now).single()
        assertEquals(Triple(true, "You're busy then", "a@example.org"), Triple(made.task, made.know, made.address))
    }

    @Test
    fun `a session offered is on its step while that's still to do, by its id, else its title`() {
        val task = TaskItem("own:1", Source.Own, "1", "Essay", kind = Kind.Homework, firstSeenAt = 0, lastSeenAt = 0, subSteps = listOf(SubStep("Plan", 20, done = true, id = "a"), SubStep("Write", 40, id = "b"), SubStep("Read", 10), SubStep("Read", 10)))
        assertEquals(1, SessionOffer("b", "Plan").stepIn(task))
        assertEquals(1, SessionOffer("", "Write").stepIn(task))
        assertNull(SessionOffer("a", "Plan").stepIn(task), "done since")
        assertNull(SessionOffer("", "Read").stepIn(task), "two of that name")
        assertNull(SessionOffer().stepIn(task))
        assertNull(SessionOffer("gone", "Gone").stepIn(task))
    }

    @Test
    fun `what's come waits once for each thing, a deadline moved twice from where it was first, and is told once a day`() {
        val moved = FelixEvent(FelixEvent.Kind.Moved, "teams:a", at = 1, was = 100)
        val state = FelixState().withEvent(moved).withEvent(FelixEvent(FelixEvent.Kind.Needs, "gmail:1", 2)).withEvent(moved.copy(at = 3, was = 200))
        assertEquals(listOf<Pair<String, Long?>>("Needs:gmail:1" to null, "Moved:teams:a" to 100L), state.events.map { it.key to it.was })
        val told = state.toldOf(listOf("Moved:teams:a"), at = now)
        assertEquals(listOf("Needs:gmail:1"), told.events.map { it.key })
        assertEquals(mapOf("Moved:teams:a" to now), told.told)
        assertEquals(mapOf("Needs:gmail:1" to now + TOLD_MS), told.toldOf(listOf("Needs:gmail:1"), now + TOLD_MS).told, "a day on, the first is forgotten")
    }

    @Test
    fun `a day's spend looks wrong past three times a usual day's and three dollars, or for a burst of calls`() {
        val week = (1..7).map { DaySpend("2026-12-0$it", 1.0 + it / 100.0, 20) }
        fun with(usd: Double) = week + DaySpend("2026-12-08", usd, 30)
        assertNull(SpendWatch.unusual(with(3.0), "2026-12-08", 5))
        assertTrue("\$3.13 today over 30 calls, where a day usually comes to \$1.04" in SpendWatch.unusual(with(3.13), "2026-12-08", 5)!!)
        assertNull(SpendWatch.unusual(listOf(DaySpend("2026-12-07", 0.1, 2), DaySpend("2026-12-08", 2.99, 9)), "2026-12-08", 1), "cheap days don't make an ordinary one a fault")
        assertTrue("usually" !in SpendWatch.unusual(listOf(DaySpend("2026-12-08", 3.0, 9)), "2026-12-08", 1)!!, "no day before it")
        assertNull(SpendWatch.unusual(with(1.0), "2026-12-08", SpendWatch.CALLS_AN_HOUR - 1))
        assertTrue("${SpendWatch.CALLS_AN_HOUR} calls to Claude in the last hour" in SpendWatch.unusual(with(1.0), "2026-12-08", SpendWatch.CALLS_AN_HOUR)!!)
        assertNull(SpendWatch.unusual(week, "2026-12-08", 500), "no call today")
    }

    @Test
    fun `a day's calls add up, the last four weeks kept`() {
        val days = (1..30).fold(emptyList<DaySpend>()) { days, d -> SpendWatch.counted(days, "2026-11-%02d".format(d), 0.5) }
        assertEquals(SpendWatch.DAYS, days.size)
        assertEquals("2026-11-03", days.first().day)
        assertEquals(DaySpend("2026-11-30", 0.75, 2), SpendWatch.counted(days, "2026-11-30", 0.25).last())
    }
}
