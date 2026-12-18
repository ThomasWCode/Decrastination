package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What's the same message, the same day and the same backup (docs/spec/messages.md, D-180, D-181). */
class MessagesRulesTest {
    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val now = Fixtures.at("2026-12-09T16:30")

    private fun message(id: String, at: Long = now, text: String = "Hello", chat: String = "1@g.us") = WhatsAppMessage(chat, id, false, "2@s.whatsapp.net", at, text = text)

    private fun heard(text: String = "Hello", at: Long = now, chat: String = "1@g.us", mine: Boolean = false, sender: String = "", heardAt: Long = now, by: HeardBy = HeardBy.Notification, kind: WhatsAppKind = WhatsAppKind.Text) =
        HeardMessage(HeardRules.id(chat, mine, sender, at, kind, text), chat, "The group", true, mine, sender, at, heardAt, kind, text, by)

    @Test
    fun `a day's digest is of what it holds, whatever order it comes in`() {
        val day = listOf(message("a"), message("b", text = "Other"))
        assertEquals(WhatsAppDays.hash(day), WhatsAppDays.hash(day.reversed()))
        for (changed in listOf(
            day.drop(1), day + message("c"), listOf(day[0].copy(text = "Hello."), day[1]), listOf(day[0].copy(at = now + 1000), day[1]), listOf(day[0].copy(mine = true), day[1]),
            listOf(day[0].copy(kind = WhatsAppKind.Deleted), day[1]), listOf(day[0].copy(sender = ""), day[1]), listOf(day[0].copy(chat = "3@g.us"), day[1]),
        )) assertNotEquals(WhatsAppDays.hash(day), WhatsAppDays.hash(changed))
        val marks = listOf(DayMark(1, 2, "x"), DayMark(2, 1, "y"))
        assertEquals(WhatsAppDays.whole(marks), WhatsAppDays.whole(marks.reversed()))
        assertNotEquals(WhatsAppDays.whole(marks), WhatsAppDays.whole(marks.take(1)))
        assertEquals(0, WhatsAppDays.of(86_399_999))
        assertEquals(1, WhatsAppDays.of(86_400_000))
        assertEquals(-1, WhatsAppDays.of(-1))
    }

    @Test
    fun `the days that differ are sent, one gone as a day with nothing in it`() {
        val held = listOf(DayMark(1, 5, "a"), DayMark(2, 5, "b"), DayMark(3, 1, "c"))
        // The second edited, the third deleted in WhatsApp, the fourth new.
        assertEquals(WhatsAppDays.Plan(listOf(2, 3, 4), shrunk = false), WhatsAppDays.plan(listOf(DayMark(1, 5, "a"), DayMark(2, 4, "b2"), DayMark(4, 2, "d")), held))
        assertEquals(WhatsAppDays.Plan(emptyList(), shrunk = false), WhatsAppDays.plan(held, held))
        assertEquals(WhatsAppDays.Plan(listOf(1, 2, 3), shrunk = false), WhatsAppDays.plan(held, emptyList()))
    }

    @Test
    fun `a backup of far fewer messages takes nothing away`() {
        val held = listOf(DayMark(1, 50, "a"), DayMark(2, 50, "b"), DayMark(3, 4, "c"))
        // WhatsApp set up afresh: today's messages, part of yesterday's, and nothing from before.
        val fresh = listOf(DayMark(2, 10, "b2"), DayMark(3, 6, "c2"), DayMark(4, 3, "d"))
        assertEquals(WhatsAppDays.Plan(listOf(2, 3, 4), shrunk = true), WhatsAppDays.plan(fresh, held))
        assertTrue(WhatsAppDays.plan(listOf(DayMark(1, 51, "a2")), held).shrunk)
        // Half or more: your own deleting, taken as it is.
        assertFalse(WhatsAppDays.plan(listOf(DayMark(1, 52, "a2")), held).shrunk)
        assertFalse(WhatsAppDays.plan(listOf(DayMark(1, 53, "a2")), held).shrunk)
        assertEquals(listOf(1L, 2, 3), WhatsAppDays.plan(listOf(DayMark(1, 52, "a2")), held).send)
    }

    @Test
    fun `one message heard by both readers is one, and two alike far apart are two`() {
        val notice = heard(sender = "Aunt Example", at = now + 20_000)
        assertTrue(HeardRules.same(notice, heard(sender = "", at = now, by = HeardBy.Screen)))
        assertTrue(HeardRules.same(notice, heard(sender = "Aunt Example", at = now, by = HeardBy.Screen)))
        for (other in listOf(
            notice.copy(sender = "Somebody"), notice.copy(text = "Hello!"), notice.copy(chat = "3@g.us"), notice.copy(mine = true), notice.copy(at = notice.at - HeardRules.MARGIN_MS - 1), notice.copy(kind = WhatsAppKind.Photo),
        )) assertFalse(HeardRules.same(notice, other), "$other")
        val kept = listOf(notice)
        assertTrue(HeardRules.added(kept, listOf(heard(at = now)), now) === kept, "the first heard stands, nothing written")
        assertEquals(listOf("Hello", "Later"), HeardRules.added(kept, listOf(heard("Later", at = now + 30_000), heard("Later", at = now + 31_000)), now).map { it.text })
    }

    @Test
    fun `what's heard is let go after a fortnight, and past five thousand, as something new comes`() {
        val old = heard("Old", at = now - HeardRules.KEPT_MS - 1)
        assertEquals(listOf("Hello"), HeardRules.added(listOf(old), listOf(heard()), now).map { it.text })
        val many = (1..HeardRules.MAX_KEPT).map { heard("$it", at = now - 1_000_000 + it) }
        val after = HeardRules.added(many, listOf(heard("new")), now)
        assertEquals(HeardRules.MAX_KEPT, after.size)
        assertEquals("2" to "new", after.first().text to after.last().text)
    }

    @Test
    fun `a backup stands for what's older than its newest by the margin, and was heard before it was written`() {
        val newest = now
        val written = now + 60_000
        assertTrue(HeardRules.covered(now - HeardRules.MARGIN_MS, now, newest, written))
        assertFalse(HeardRules.covered(now - HeardRules.MARGIN_MS + 1, now, newest, written))
        // Sent before the backup and come after it (a phone off for the night): in the next.
        assertFalse(HeardRules.covered(now - 3_600_000, written, newest, written))
    }

    @Test
    fun `a notification's chat is its tag's, else the one of its name, where only one has it`() {
        val group = KnownChat("1@g.us", "The group", true, listOf(HeardRules.tag("1@g.us")))
        val twin = KnownChat("2@g.us", "Twins", true, listOf(HeardRules.tag("2@g.us")))
        val other = KnownChat("3@g.us", "Twins", true, listOf(HeardRules.tag("3@g.us")))
        val channel = KnownChat("4@newsletter", "News", left = true, tags = listOf(HeardRules.tag("4@newsletter")))
        val known = listOf(group, twin, other, channel)
        assertEquals(other, HeardRules.chatOf(known, HeardRules.tag("3@g.us"), "Twins"))
        assertEquals(group, HeardRules.chatOf(known, "unknown", "The group"))
        assertNull(HeardRules.chatOf(known, null, "Twins"))
        assertEquals(channel, HeardRules.chatOf(known, HeardRules.tag("4@newsletter"), "News"))
        assertNull(HeardRules.chatOf(known, null, "News"), "a chat of a channel's name isn't the channel")
        // WhatsApp's own, as its notifications were found to carry it: SHA-256, in base64.
        assertEquals("47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=", HeardRules.tag(""))
    }

    @Test
    fun `what was heard by a chat's name is put under the one chat of that name, as it'd be heard now`() {
        val byName = heard(chat = "name:The group", sender = "Aunt Example")
        assertEquals(heard(chat = "1@g.us", sender = "Aunt Example"), HeardRules.placed(byName, listOf(WhatsAppChat("1@g.us", "The group", true), WhatsAppChat("2@g.us", "Another", true))))
        // A chat of two has no sender beside its name.
        assertEquals("" to false, HeardRules.placed(byName, listOf(WhatsAppChat("3@s.whatsapp.net", "The group"))).let { it.sender to it.group })
        // Two of that name, or none: left as it was heard; and one under its chat already stays there.
        assertEquals(byName, HeardRules.placed(byName, listOf(WhatsAppChat("1@g.us", "The group", true), WhatsAppChat("2@g.us", "The group", true))))
        assertEquals(byName, HeardRules.placed(byName, emptyList()))
        assertEquals(heard(), HeardRules.placed(heard(), listOf(WhatsAppChat("2@g.us", "The group", true))))
    }

    private fun row(text: String, time: String, divider: String? = null, mine: Boolean = false, sender: String? = null, kind: WhatsAppKind = WhatsAppKind.Text) = ScreenRow(divider, mine, sender, time, kind, text)

    private val chat = KnownChat("1@g.us", "The group", true)

    private fun screen(vararg rows: ScreenRow, seen: List<HeardMessage> = emptyList(), known: KnownChat? = chat, at: Long = now, since: Long = 0, atEnd: Boolean = true) =
        ScreenRules.heard(ScreenChat("The group", rows.toList(), atEnd), known, seen, at, zone, since)

    @Test
    fun `a row's day is its divider's, today's or yesterday's, and one from further back is left`() {
        val got = screen(
            row("Over the top", "09:00"), row("Last week's", "10:00", divider = "2 December 2026"), row("Yesterday's", "23:59", divider = "Yesterday"), row("Today's", "00:01", divider = "Today"), row("And now", "16:29", mine = true),
        )
        assertEquals(
            listOf("Yesterday's" to Fixtures.at("2026-12-08T23:59"), "Today's" to Fixtures.at("2026-12-09T00:01"), "And now" to Fixtures.at("2026-12-09T16:29")),
            got.map { it.text to it.at },
        )
        assertEquals(listOf(false, false, true), got.map { it.mine })
        assertTrue(got.all { it.chat == "1@g.us" && it.chatName == "The group" && it.group && it.by == HeardBy.Screen && it.heardAt == now })
    }

    @Test
    fun `with no divider in sight, the day's known by the last row, just sent or come, or by one heard already`() {
        // Scrolled to the end, the last row a minute ago: all of it's today's.
        assertEquals(listOf(Fixtures.at("2026-12-09T09:00"), Fixtures.at("2026-12-09T16:29")), screen(row("Earlier", "09:00"), row("Sent", "16:29", mine = true)).map { it.at })
        // An hour ago, or any day at that time: left to the backup.
        assertTrue(screen(row("Earlier", "09:00"), row("Sent", "15:29", mine = true)).isEmpty())
        // One of them heard by its notification yesterday dates the rest.
        val known = heard("Earlier", at = Fixtures.at("2026-12-08T09:00"), sender = "Aunt Example")
        assertEquals(listOf("Earlier", "After it").map { it }, screen(row("Earlier", "09:00"), row("After it", "09:05"), seen = listOf(known)).map { it.text })
        assertEquals(Fixtures.at("2026-12-08T09:05"), screen(row("Earlier", "09:00"), row("After it", "09:05"), seen = listOf(known)).last().at)
        // Not one of another chat's, nor of other words.
        assertTrue(screen(row("Earlier", "09:00"), row("After it", "09:05"), seen = listOf(known.copy(chat = "9@g.us"))).isEmpty())
        // Just after midnight, the last row from just before it is yesterday's.
        assertEquals(listOf(Fixtures.at("2026-12-08T23:58")), screen(row("Goodnight", "23:58"), at = Fixtures.at("2026-12-09T00:01")).map { it.at })
    }

    @Test
    fun `a chat scrolled up isn't dated by the time now, as any day has that time`() {
        val rows = arrayOf(row("Earlier", "09:00"), row("Any day's", "16:29"))
        assertEquals(2, screen(*rows).size)
        assertTrue(screen(*rows, atEnd = false).isEmpty())
        // By its divider it's dated wherever it's scrolled to.
        assertEquals(1, screen(row("Yesterday's", "16:29", divider = "Yesterday"), atEnd = false).size)
    }

    @Test
    fun `only the last stretch is dated by the time now`() {
        // Scrolled up, so the first rows' day is off the screen, and the last stretch is an old one.
        assertTrue(screen(row("Old", "16:29"), row("Older day", "10:00", divider = "3 December 2026")).isEmpty())
    }

    @Test
    fun `a sender's name stands over a run of theirs, and ends at yours`() {
        val got = screen(
            row("One", "16:20", divider = "Today", sender = "~ Aunt Example"), row("Two", "16:21"), row("Mine", "16:22", mine = true), row("Three", "16:23"), row("Four", "16:24", sender = "Somebody"),
        )
        assertEquals(listOf("Aunt Example", "Aunt Example", "", "", "Somebody"), got.map { it.sender })
    }

    @Test
    fun `nothing's taken of a channel, of an empty row, or from before the last backup's end`() {
        assertTrue(screen(row("News", "16:29"), known = chat.copy(left = true)).isEmpty())
        assertTrue(screen(row(" ", "16:29")).isEmpty())
        assertEquals(WhatsAppKind.Photo, screen(row("", "16:29", kind = WhatsAppKind.Photo)).single().kind)
        assertEquals(listOf("After"), screen(row("Before", "16:00", divider = "Today"), row("After", "16:29"), since = Fixtures.at("2026-12-09T16:10")).map { it.text })
        // A chat no backup has named is kept by its name.
        assertEquals("name:The group", screen(row("Hello", "16:29"), known = null).single().chat)
    }

    @Test
    fun `a notification's message is yours by your key, or by your name where one's missing`() {
        assertTrue(HeardRules.yours("me", "You", "me", "You"))
        assertFalse(HeardRules.yours("aunt", "You", "me", "You"))
        assertFalse(HeardRules.yours(null, "Aunt Example", "me", "You"))
        assertFalse(HeardRules.yours("aunt", "Aunt Example", null, "You"))
        assertTrue(HeardRules.yours(null, "You", null, "You"))
        assertFalse(HeardRules.yours(null, "Aunt Example", null, "You"))
        assertTrue(HeardRules.yours("me", "You", null, "You"))
        assertTrue(HeardRules.yours(null, "You", "me", "You"))
        assertFalse(HeardRules.yours(null, "", null, ""))
    }

    @Test
    fun `a row is yours by its ticks and theirs by its place, and one of yours still going is neither yet`() {
        assertEquals(true, ScreenRules.mine(ticks = true, toLeft = 320, toRight = 28))
        assertEquals(false, ScreenRules.mine(ticks = false, toLeft = 28, toRight = 371))
        // Just sent: at the right, its ticks not there yet.
        assertNull(ScreenRules.mine(ticks = false, toLeft = 320, toRight = 28))
        assertNull(ScreenRules.mine(ticks = false, toLeft = null, toRight = null))
        assertEquals(true, ScreenRules.mine(ticks = true, toLeft = null, toRight = null))
    }

    @Test
    fun `a row's time is read on either clock`() {
        assertEquals(listOf<Int?>(0, 789, 789, 0, 720, 789), listOf("00:00", "13:09", "1:09 pm", "12:00 am", "12:00 PM", "1:09 p.m.").map(ScreenRules::minute))
        assertEquals(listOf<Int?>(null, null, null, null, null), listOf("", "24:00", "13:60", "13:00 pm", "Yesterday").map(ScreenRules::minute))
    }
}
