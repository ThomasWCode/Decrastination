package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Blocklist
import com.thomaswcode.decrastination.core.Chunk
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Uptime
import com.thomaswcode.decrastination.core.Why
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlin.test.assertNull

class BlocklistTest {

    @Test
    fun `address bars are read as addresses, searches aren't`() {
        assertEquals(Blocklist.Address("m.youtube.com", "/watch"), Blocklist.address("m.youtube.com/watch?v=abc"))
        assertEquals(Blocklist.Address("www.twitch.tv", "/"), Blocklist.address("https://www.twitch.tv"))
        assertEquals(Blocklist.Address("bbc.co.uk", "/iplayer/episode/x"), Blocklist.address("bbc.co.uk/iplayer/episode/x"))
        assertNull(Blocklist.address("how to revise physics"))
        assertNull(Blocklist.address("youtube"))
        assertNull(Blocklist.address(""))
    }

    @Test
    fun `a site matches its subdomains and sub-paths, not look-alikes`() {
        val sites = Blocklist.SITES
        assertEquals("youtube.com", Blocklist.blockedSite(Blocklist.address("m.youtube.com/watch")!!, sites))
        assertEquals("bbc.co.uk/iplayer", Blocklist.blockedSite(Blocklist.address("www.bbc.co.uk/iplayer/live")!!, sites))
        assertNull(Blocklist.blockedSite(Blocklist.address("www.bbc.co.uk/bitesize")!!, sites))
        // A path entry is that path and what's under it, not a longer name sharing its start.
        assertEquals("bbc.co.uk/iplayer", Blocklist.blockedSite(Blocklist.address("bbc.co.uk/iplayer")!!, sites))
        assertNull(Blocklist.blockedSite(Blocklist.address("bbc.co.uk/iplayer-news/today")!!, sites))
        assertNull(Blocklist.blockedSite(Blocklist.address("bbc.co.uk/iplayer2")!!, sites))
        assertNull(Blocklist.blockedSite(Blocklist.address("notyoutube.com")!!, sites))
        assertNull(Blocklist.blockedSite(Blocklist.address("docs.google.com/document")!!, sites))
    }

    @Test
    fun `messaging, school and study apps are never on the list`() {
        val never = listOf("com.whatsapp", "com.microsoft.teams", "com.Slack", "com.ichi2.anki", "com.google.android.gm", "com.teamsassignments.widget")
        never.forEach { assertEquals(false, it in Blocklist.APPS, it) }
    }
}

class BlockPolicyTest {
    private val settings = Settings()

    private fun decide(
        at: String,
        pressure: Boolean = true,
        creditMs: Long = 0,
        overrideUntil: String? = null,
        forceUntil: String? = null,
        // Monday to Friday, unless said otherwise (a day off school).
        schoolDay: Boolean = LocalDate.parse(at.take(10)).dayOfWeek.value <= 5,
        gapUntil: String? = null,
    ) = BlockPolicy.decide(
        BlockPolicy.Input(
            now = Fixtures.at(at),
            zone = LONDON,
            settings = settings,
            pressure = pressure,
            creditLeftMs = creditMs,
            overrideUntil = overrideUntil?.let(Fixtures::at),
            forceActiveUntil = forceUntil?.let(Fixtures::at),
            schoolDay = schoolDay,
            gapUntil = gapUntil?.let(Fixtures::at),
        ),
    )

    @Test
    fun `quiet hours and school hours are never blocked`() {
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.Quiet), decide("2026-10-09T23:00"))
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.Quiet), decide("2026-10-10T06:59"))
        // Friday 9 Oct is a school day: free until 16:45.
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.BeforeBlock), decide("2026-10-09T12:00"))
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.BeforeBlock), decide("2026-10-09T16:44"))
    }

    @Test
    fun `between today's slots after one kept, earned time is spent till the next starts`() {
        // Monday 17:32, a slot kept at 17:30 and the next at 17:35: five minutes of it, with credit.
        assertEquals(BlockPolicy.Verdict.Spend, decide("2026-10-12T17:32", creditMs = 600_000L, gapUntil = "2026-10-12T17:35"))
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-12T17:35", creditMs = 600_000L, gapUntil = "2026-10-12T17:35"))
        // No credit: blocked in the gap all the same.
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-12T17:32", gapUntil = "2026-10-12T17:35"))
    }

    @Test
    fun `from 16 45 on a school day, and from 10 00 on a weekend or a day off, today's work undone blocks`() {
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-09T16:45"))
        // Saturday 10 Oct: free till 10:00 (BL-02), then blocked till the quiet hours.
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.BeforeBlock), decide("2026-10-10T09:00"))
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-10T10:30"))
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-10T22:29"))
        // Wednesday 28 Oct, a day off school: as a weekend; a school day that Wednesday is still free at 10:30.
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.BeforeBlock), decide("2026-10-28T09:00", schoolDay = false))
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-28T10:30", schoolDay = false))
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.BeforeBlock), decide("2026-10-28T10:30"))
    }

    @Test
    fun `while work is due soon, free time can't be spent`() {
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-10T12:00", creditMs = 600_000))
    }

    @Test
    fun `with nothing due soon, earned time is spent, and without it the app is blocked`() {
        assertEquals(BlockPolicy.Verdict.Spend, decide("2026-10-10T12:00", pressure = false, creditMs = 600_000))
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.NoFreeTime), decide("2026-10-10T12:00", pressure = false))
    }

    @Test
    fun `a parent's unblock lets everything through until it ends`() {
        assertEquals(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.Override), decide("2026-10-10T12:00", overrideUntil = "2026-10-10T13:00"))
        assertIs<BlockPolicy.Verdict.Block>(decide("2026-10-10T13:00", overrideUntil = "2026-10-10T13:00"))
    }

    @Test
    fun `the chat is told whether blocking applies and why, the free time, and what finishing earns (G5)`() {
        fun piece(minutes: Int) = Chunk("teams:t", Source.Teams, Kind.Homework, "Sheet", null, minutes, null, 0, soft = false, overdue = false, dueToday = false, behind = false, part = 1, parts = 1, taskMinutes = minutes, why = Why.Spread)
        val two = listOf(piece(30), piece(30))
        assertEquals(
            "Blocking: on until today's work's done (2 pieces, 1 h); free time 12 min. Finish today's 2 slots (1 h) → 20 min free",
            Focus.blockingLine(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), two, 12, 16 * 60 + 45, "Finish today's 2 slots (1 h) → 20 min free"),
        )
        assertEquals("Blocking: on: no free time left today; free time 0 min", Focus.blockingLine(BlockPolicy.Verdict.Block(BlockPolicy.Reason.NoFreeTime), emptyList(), 0, 16 * 60 + 45, null))
        assertEquals("Blocking: off until 16:45; free time 5 min", Focus.blockingLine(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.BeforeBlock), two, 5, 16 * 60 + 45, null))
        assertEquals("Blocking: off: quiet hours; free time 0 min", Focus.blockingLine(BlockPolicy.Verdict.Allow(BlockPolicy.Reason.Quiet), emptyList(), 0, 16 * 60 + 45, null))
        assertEquals("Blocking: off while their free time is spent; free time 25 min", Focus.blockingLine(BlockPolicy.Verdict.Spend, emptyList(), 25, 16 * 60 + 45, null))
        // A slot missed today with no time left today (BL-11): on till the day's hours end, with work left or none.
        assertEquals("Blocking: on till 18:30: a slot missed today has no time left today; free time 0 min", Focus.blockingLine(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), emptyList(), 0, 16 * 60 + 45, null, 18 * 60 + 30))
        assertEquals(
            "Blocking: on till 18:30: a slot missed today has no time left today; today's work left: 2 pieces, 1 h; free time 12 min",
            Focus.blockingLine(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), two, 12, 16 * 60 + 45, null, 18 * 60 + 30),
        )
    }

    @Test
    fun `testing from a PC can make it act as within blocking hours`() {
        assertEquals(BlockPolicy.Verdict.Block(BlockPolicy.Reason.TodayUndone), decide("2026-10-09T23:00", forceUntil = "2026-10-09T23:10"))
    }
}

class CreditTest {
    private val today = LocalDate.of(2026, 10, 10)

    @Test
    fun `free time is earned, spent, and gone at midnight`() {
        val credit = Credit().earn(today, 15.0).spend(today, 5 * 60_000L)
        assertEquals(10 * 60_000L, credit.leftMs)
        assertEquals(0L, credit.on(today.plusDays(1)).leftMs)
        assertEquals(0L, credit.spend(today, 60 * 60_000L).leftMs)
    }

    @Test
    fun `a late write for a day the ledger has moved past changes nothing`() {
        val tomorrow = today.plusDays(1)
        val credit = Credit().earn(tomorrow, 10.0)
        // A spend (or an earning) begun before midnight, saved after: the new day's credit stands.
        assertEquals(credit, credit.spend(today, 60_000L))
        assertEquals(credit, credit.earn(today, 5.0))
        assertEquals(9 * 60_000L, credit.spend(tomorrow, 60_000L).leftMs)
    }

    @Test
    fun `a minute of free time for three of work, a completion's capped at half an hour`() {
        assertEquals(15.0, Credit.forSlot(45, 3))
        assertEquals(10.0, Credit.forCompletion(30, 3))
        assertEquals(30.0, Credit.forCompletion(300, 3))
        assertEquals(0.0, Credit.forCompletion(0, 3))
    }
}

class TeamsAutoSyncTest {
    private val settings = Settings()

    /** Due at [at]. */
    private fun due(at: String, state: TeamsAutoSync.State = TeamsAutoSync.State(), syncedAt: String? = "2026-10-09T07:00", unlocked: Boolean = false) =
        TeamsAutoSync.due(Fixtures.at(at), LONDON, settings, state, syncedAt?.let(Fixtures::at), unlocked)

    /** Whether an offer made at [offered] still stands at [at]. */
    private fun stillWanted(at: String, offered: String = at, syncedAt: String? = null, noticedAt: String? = null, settings: Settings = this.settings) =
        TeamsAutoSync.stillWanted(Fixtures.at(at), LONDON, settings, Fixtures.at(offered), syncedAt?.let(Fixtures::at), noticedAt?.let(Fixtures::at))

    @Test
    fun `an offer's banner running into quiet hours, or syncs switched off meanwhile, starts nothing`() {
        assertTrue(stillWanted("2026-10-09T22:29"))
        assertTrue(!stillWanted("2026-10-09T22:30"))
        assertTrue(!stillWanted("2026-10-09T18:00", settings = settings.copy(teamsAutoSync = false)))
        // A morning one, before blocking's hours, still goes.
        assertTrue(stillWanted("2026-10-09T07:30"))
    }

    @Test
    fun `Teams read while an offer's banner counts down, it starts nothing`() {
        assertTrue(!stillWanted("2026-10-09T18:00:10", offered = "2026-10-09T18:00:00", syncedAt = "2026-10-09T18:00:05"))
        // Read before the offer (a notice's comes soon after a sync), or never: it goes.
        assertTrue(stillWanted("2026-10-09T18:00:10", offered = "2026-10-09T18:00:00", syncedAt = "2026-10-09T17:59:50"))
        assertTrue(stillWanted("2026-10-09T18:00:10", offered = "2026-10-09T18:00:00", syncedAt = null))
        // A notice newer than that read: it goes; one the read covered: not.
        assertTrue(stillWanted("2026-10-09T18:00:10", offered = "2026-10-09T18:00:00", syncedAt = "2026-10-09T18:00:05", noticedAt = "2026-10-09T18:00:08"))
        assertTrue(!stillWanted("2026-10-09T18:00:10", offered = "2026-10-09T18:00:00", syncedAt = "2026-10-09T18:00:05", noticedAt = "2026-10-09T17:59:55"))
    }

    @Test
    fun `the first unlock after 16 45 syncs`() {
        assertEquals(TeamsAutoSync.Trigger.FirstUnlock, due("2026-10-09T16:50", syncedAt = "2026-10-09T12:00", unlocked = true))
        // Not unlocked just now, or the day's had its first-unlock sync: only the three-hourly one, that long since 12:00.
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-09T16:50", syncedAt = "2026-10-09T12:00", unlocked = false))
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-09T16:50", TeamsAutoSync.State(firstUnlockDay = "2026-10-09"), syncedAt = "2026-10-09T12:00", unlocked = true))
    }

    @Test
    fun `Teams synced just now needs no sync on unlock`() {
        assertNull(due("2026-10-09T16:50", syncedAt = "2026-10-09T16:40", unlocked = true))
    }

    @Test
    fun `any sync in the last three hours puts off the first-unlock and morning syncs too`() {
        // A sync of yours at 16:00 (before the first-unlock time): none at a 16:50 unlock, nor till 19:00.
        assertNull(due("2026-10-09T16:50", syncedAt = "2026-10-09T16:00", unlocked = true))
        assertNull(due("2026-10-09T18:59", syncedAt = "2026-10-09T16:00", unlocked = true))
        assertEquals(TeamsAutoSync.Trigger.FirstUnlock, due("2026-10-09T19:00", syncedAt = "2026-10-09T16:00", unlocked = true))
        // The morning's, the same.
        val morning = TeamsAutoSync.State(morningUntil = Fixtures.at("2026-10-10T09:00"))
        assertNull(due("2026-10-10T08:00", morning, syncedAt = "2026-10-10T07:30", unlocked = true))
        assertEquals(TeamsAutoSync.Trigger.Morning, due("2026-10-10T08:00", morning, syncedAt = "2026-10-10T04:59", unlocked = true))
        // Counted from the setting, not three hours always.
        val hourly = settings.copy(teamsSyncEveryMin = 60)
        assertEquals(TeamsAutoSync.Trigger.FirstUnlock, TeamsAutoSync.due(Fixtures.at("2026-10-09T17:00"), LONDON, hourly, TeamsAutoSync.State(), Fixtures.at("2026-10-09T16:00"), unlocked = true))
    }

    private fun noticed(at: String, noticedAt: String?, state: TeamsAutoSync.State = TeamsAutoSync.State(), syncedAt: String? = "2026-10-10T12:00") =
        TeamsAutoSync.due(Fixtures.at(at), LONDON, settings, state, syncedAt?.let(Fixtures::at), unlocked = false, noticedAt = noticedAt?.let(Fixtures::at))

    @Test
    fun `Teams' notice of assignments since its last read is offered at once, a sync just before it notwithstanding`() {
        assertEquals(TeamsAutoSync.Trigger.Noticed, noticed("2026-10-10T12:15", noticedAt = "2026-10-10T12:10"))
        assertEquals(TeamsAutoSync.Trigger.Noticed, noticed("2026-10-10T12:15", noticedAt = "2026-10-10T12:10", syncedAt = null))
        // One read since the notice: nothing.
        assertNull(noticed("2026-10-10T12:15", noticedAt = "2026-10-10T11:50"))
        assertNull(noticed("2026-10-10T12:15", noticedAt = null))
    }

    @Test
    fun `a notice is offered once, so a sync that fails isn't offered again and again`() {
        val offered = TeamsAutoSync.offered(TeamsAutoSync.State(), Fixtures.at("2026-10-10T12:11"), LONDON, settings)
        assertNull(noticed("2026-10-10T12:30", noticedAt = "2026-10-10T12:10", state = offered))
        // A later notice is offered again.
        assertEquals(TeamsAutoSync.Trigger.Noticed, noticed("2026-10-10T12:30", noticedAt = "2026-10-10T12:20", state = offered))
    }

    @Test
    fun `a notice waits for the hours automatic syncs keep, for a delay, and for a skipped day`() {
        // At night: then not, but at seven. A school day's hours are any other day's (D-105): at once.
        assertNull(noticed("2026-10-09T23:00", noticedAt = "2026-10-09T22:50", syncedAt = "2026-10-09T12:00"))
        assertEquals(TeamsAutoSync.Trigger.Noticed, noticed("2026-10-10T07:00", noticedAt = "2026-10-09T22:50", syncedAt = "2026-10-09T12:00"))
        assertEquals(TeamsAutoSync.Trigger.Noticed, noticed("2026-10-09T12:15", noticedAt = "2026-10-09T12:10", syncedAt = "2026-10-09T07:00"))
        // Delay 5 tapped: then, as a delayed one.
        val delayed = TeamsAutoSync.delayed(TeamsAutoSync.State(), Fixtures.at("2026-10-10T12:11"), offeredAt = Fixtures.at("2026-10-10T12:11"))
        assertNull(noticed("2026-10-10T12:14", noticedAt = "2026-10-10T12:10", state = delayed))
        assertEquals(TeamsAutoSync.Trigger.Delayed, noticed("2026-10-10T12:16", noticedAt = "2026-10-10T12:10", state = delayed))
        // Skip today: not today.
        val skipped = TeamsAutoSync.skipped(TeamsAutoSync.State(), Fixtures.at("2026-10-10T09:00"), LONDON, settings)
        assertNull(noticed("2026-10-10T12:15", noticedAt = "2026-10-10T12:10", state = skipped))
    }

    @Test
    fun `every three hours, within the allowed hours`() {
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-10T10:00", syncedAt = "2026-10-10T07:00"))
        assertNull(due("2026-10-10T09:59", syncedAt = "2026-10-10T07:00"))
        assertNull(due("2026-10-10T10:00", TeamsAutoSync.State(lastOfferedAt = Fixtures.at("2026-10-10T09:00")), syncedAt = "2026-10-10T07:00"))
    }

    @Test
    fun `never at night`() {
        assertNull(due("2026-10-09T23:30", syncedAt = "2026-10-09T12:00", unlocked = true))
        assertNull(due("2026-10-10T06:30", syncedAt = "2026-10-09T12:00", unlocked = true))
    }

    @Test
    fun `a school day's hours are any other day's`() {
        // A Friday at school: every three hours from the morning, not waiting for the school day's blocking time (D-105).
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-09T12:00", syncedAt = "2026-10-09T07:00"))
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-09T12:00", syncedAt = "2026-10-09T07:00", unlocked = true))
        // Still never in quiet hours, nor before a first unlock's time as its first-unlock sync.
        assertNull(due("2026-10-09T06:30", syncedAt = "2026-10-08T12:00", unlocked = true))
        assertEquals(TeamsAutoSync.Trigger.FirstUnlock, due("2026-10-09T16:50", syncedAt = "2026-10-09T13:00", unlocked = true))
        assertTrue(TeamsAutoSync.allowed(Fixtures.at("2026-10-09T12:00"), LONDON, settings))
        assertTrue(!TeamsAutoSync.allowed(Fixtures.at("2026-10-09T23:30"), LONDON, settings))
    }

    @Test
    fun `delay 5 min asks again then, and only then`() {
        val delayed = TeamsAutoSync.delayed(TeamsAutoSync.State(), Fixtures.at("2026-10-09T17:00"), offeredAt = Fixtures.at("2026-10-09T17:00"))
        assertNull(due("2026-10-09T17:04", delayed, syncedAt = "2026-10-09T12:00"))
        assertEquals(TeamsAutoSync.Trigger.Delayed, due("2026-10-09T17:05", delayed, syncedAt = "2026-10-09T12:00"))
    }

    @Test
    fun `Teams read since a put-off sync was offered, it isn't offered again`() {
        val delayed = TeamsAutoSync.delayed(TeamsAutoSync.State(), Fixtures.at("2026-10-10T12:01"), offeredAt = Fixtures.at("2026-10-10T12:00"))
        // A sync of yours after Delay 5, or between the offer and the tap: nothing at its time, nor till three hours after the sync.
        assertNull(due("2026-10-10T12:06", delayed, syncedAt = "2026-10-10T12:02"))
        assertNull(due("2026-10-10T12:06", delayed, syncedAt = "2026-10-10T12:00:30"))
        assertNull(due("2026-10-10T15:01", delayed, syncedAt = "2026-10-10T12:02", unlocked = true))
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-10T15:02", delayed, syncedAt = "2026-10-10T12:02"))
        // Read before the offer, however lately: it comes.
        assertEquals(TeamsAutoSync.Trigger.Delayed, due("2026-10-10T12:06", delayed, syncedAt = "2026-10-10T11:59"))
        // One put off by an older build, its offer's time not known: it comes.
        assertEquals(TeamsAutoSync.Trigger.Delayed, due("2026-10-10T12:06", delayed.copy(delayedOfferAt = null), syncedAt = "2026-10-10T12:02"))
        // One the widget didn't start, the same.
        val offeredAt = Fixtures.at("2026-10-10T12:00")
        val retried = TeamsAutoSync.retry(TeamsAutoSync.State(), TeamsAutoSync.offered(TeamsAutoSync.State(), offeredAt, LONDON, settings), offeredAt + 10_000L, offeredAt)
        assertNull(due("2026-10-10T12:20", retried, syncedAt = "2026-10-10T12:02"))
        assertEquals(TeamsAutoSync.Trigger.Delayed, due("2026-10-10T12:20", retried, syncedAt = "2026-10-10T11:59"))
        // Offered next, nothing's put off.
        assertNull(TeamsAutoSync.offered(delayed, Fixtures.at("2026-10-10T15:02"), LONDON, settings).delayedOfferAt)
    }

    @Test
    fun `a notice newer than the read that dropped a put-off sync is still offered, once the delay is up`() {
        val delayed = TeamsAutoSync.delayed(TeamsAutoSync.State(), Fixtures.at("2026-10-10T12:11"), offeredAt = Fixtures.at("2026-10-10T12:11"))
        assertNull(noticed("2026-10-10T12:15", noticedAt = "2026-10-10T12:14", state = delayed, syncedAt = "2026-10-10T12:12"))
        assertEquals(TeamsAutoSync.Trigger.Noticed, noticed("2026-10-10T12:16", noticedAt = "2026-10-10T12:14", state = delayed, syncedAt = "2026-10-10T12:12"))
        assertNull(noticed("2026-10-10T12:16", noticedAt = "2026-10-10T12:10", state = delayed, syncedAt = "2026-10-10T12:12"))
    }

    @Test
    fun `skip today offers none till tomorrow, then as usual`() {
        // Skipped while a delay and the morning's offer stood: both go with the rest of the day's.
        val before = TeamsAutoSync.delayed(TeamsAutoSync.State(morningUntil = Fixtures.at("2026-10-09T17:30")), Fixtures.at("2026-10-09T17:00"), offeredAt = Fixtures.at("2026-10-09T17:00"))
        val skipped = TeamsAutoSync.skipped(before, Fixtures.at("2026-10-09T17:00"), LONDON, settings)
        assertEquals("2026-10-09", skipped.skippedDay)
        assertNull(skipped.delayedUntil)
        assertNull(skipped.morningUntil)
        assertNull(due("2026-10-09T17:05", skipped, syncedAt = "2026-10-09T12:00", unlocked = true))
        assertNull(due("2026-10-09T21:00", skipped, syncedAt = "2026-10-09T12:00", unlocked = true))
        // A delay set after it (a sync the widget didn't start) doesn't bring one back today either.
        assertNull(due("2026-10-09T18:00", skipped.copy(delayedUntil = Fixtures.at("2026-10-09T17:30")), syncedAt = "2026-10-09T12:00"))
        // Tomorrow, a Saturday: the three-hourly and the first unlock come again.
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-10T10:00", skipped, syncedAt = "2026-10-09T12:00"))
        assertEquals(TeamsAutoSync.Trigger.FirstUnlock, due("2026-10-10T16:50", skipped, syncedAt = "2026-10-10T13:00", unlocked = true))
    }

    @Test
    fun `skip today taken back brings syncs back at their usual times`() {
        val skipped = TeamsAutoSync.skipped(TeamsAutoSync.State(), Fixtures.at("2026-10-09T17:00"), LONDON, settings)
        assertTrue(TeamsAutoSync.skippedToday(skipped, Fixtures.at("2026-10-09T17:01"), LONDON))
        val resumed = TeamsAutoSync.resumed(skipped)
        assertTrue(!TeamsAutoSync.skippedToday(resumed, Fixtures.at("2026-10-09T17:01"), LONDON))
        // The skipped banner still counts as offered: nothing within three hours of it, nor the day's first unlock again.
        assertNull(due("2026-10-09T18:00", resumed, syncedAt = "2026-10-09T12:00", unlocked = true))
        assertEquals(TeamsAutoSync.Trigger.Every3Hours, due("2026-10-09T20:00", resumed, syncedAt = "2026-10-09T12:00"))
        // Skipped, the same moment offers nothing.
        assertNull(due("2026-10-09T20:00", skipped, syncedAt = "2026-10-09T12:00"))
        // A day old, a skip no longer holds.
        assertTrue(!TeamsAutoSync.skippedToday(skipped, Fixtures.at("2026-10-10T09:00"), LONDON))
    }

    @Test
    fun `skip today before the first-unlock time still holds the evening's off`() {
        val skipped = TeamsAutoSync.skipped(TeamsAutoSync.State(), Fixtures.at("2026-10-10T10:00"), LONDON, settings)
        assertNull(skipped.firstUnlockDay)
        assertNull(due("2026-10-10T16:50", skipped, syncedAt = "2026-10-10T07:00", unlocked = true))
    }

    @Test
    fun `an offer after 16 45 counts as the day's first-unlock sync`() {
        val state = TeamsAutoSync.offered(TeamsAutoSync.State(), Fixtures.at("2026-10-10T17:00"), LONDON, settings)
        assertEquals("2026-10-10", state.firstUnlockDay)
        assertEquals(Fixtures.at("2026-10-10T17:00"), state.lastOfferedAt)
        assertEquals(null, TeamsAutoSync.offered(TeamsAutoSync.State(), Fixtures.at("2026-10-10T10:00"), LONDON, settings).firstUnlockDay)
    }

    @Test
    fun `a sync the widget didn't start is offered again shortly, twice, then at its usual time`() {
        fun failedAt(state: TeamsAutoSync.State, at: Long) = TeamsAutoSync.retry(state, TeamsAutoSync.offered(state, at, LONDON, settings), at, offeredAt = at)
        val at = Fixtures.at("2026-10-09T17:00")
        val first = failedAt(TeamsAutoSync.State(), at)
        // Not used up: the day's first-unlock sync, nor the three hours.
        assertNull(first.firstUnlockDay)
        assertNull(first.lastOfferedAt)
        assertNull(due("2026-10-09T17:14", first, syncedAt = "2026-10-09T12:00"))
        assertEquals(TeamsAutoSync.Trigger.Delayed, due("2026-10-09T17:15", first, syncedAt = "2026-10-09T12:00"))
        val second = failedAt(first, at + 15 * 60_000L)
        assertEquals(2, second.retries)
        // A third in a row: the offer stands, and the next comes at its usual time.
        val third = failedAt(second, at + 30 * 60_000L)
        assertNull(third.delayedUntil)
        assertEquals(at + 30 * 60_000L, third.lastOfferedAt)
        assertEquals(0, third.retries)
        // One that starts clears the count.
        assertEquals(0, TeamsAutoSync.offered(second, at, LONDON, settings).retries)
    }
}
