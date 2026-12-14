package com.thomaswcode.decrastination.needs

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Judged
import com.thomaswcode.decrastination.core.MailDate
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.MailDatesMigration
import com.thomaswcode.decrastination.data.Migration
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.data.SpeaksMigration
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What's waiting on you through [Needs] (docs/spec/needs.md, D-178, D-179), on a temporary store: reads, readings, your word and drafts. */
class NeedsTest {
    private val dir: File = Files.createTempDirectory("needs").toFile()
    private val clock = FixedClock(Fixtures.at("2026-12-11T17:00"))
    private val store = JsonStore(File(dir, "needs.json"), NeedsState.serializer(), ::NeedsState, migrations = listOf(SpeaksMigration.NEEDS, MailDatesMigration.NEEDS))
    private val drafts = mutableListOf<String>()
    private var schoolReads = 0
    private val needs = Needs(
        store, clock,
        object : Needs.Ports {
            override fun draft(need: Need) { drafts += need.key }
            override fun readSchool() { schoolReads++ }
        },
    )

    @AfterTest
    fun tidy() {
        dir.deleteRecursively()
    }

    private fun thread(id: String = "1", version: String = "m1", mine: Boolean = false, inbox: Boolean = true, automated: Boolean? = false, text: String? = "Can you make it?", place: Place = Place.Gmail) =
        MailThread(NeedRules.key(place, id), place, version, "A club organiser", "organiser@example.org", "Saturday's session", clock.time - 3_600_000, mine, inbox, starred = false, automated = automated, text = text)

    private fun waiting(id: String = "1", version: String = "m1", place: Place = Place.Gmail) = Judged(NeedRules.key(place, id), version, true, "Confirm you can come", "2026-12-18", "Can you make it?")

    /** An open item for each of [ids], as a read and its reading make them. */
    private fun made(vararg ids: String = arrayOf("1")) = runBlocking {
        val threads = ids.map { thread(it) }
        needs.observed(Place.Gmail, threads, emptySet())
        needs.judged(threads, ids.map { waiting(it) })
    }

    @Test
    fun `the dates a reading finds are kept a conversation each, the soonest first, till their day's gone by (D-198)`() = runBlocking {
        val threads = listOf(thread("1"), thread("2"), thread("3"))
        needs.observed(Place.Gmail, threads, emptySet())
        needs.judged(
            threads,
            listOf(
                Judged("gmail:1", "m1", false, dated = "Applications close at 6pm", on = "2026-12-18"),
                waiting("2").copy(dated = "The session is at 10:00", on = "2026-12-13"),
                Judged("gmail:3", "m1", false, dated = "It was last week", on = "2026-12-04"),
            ),
        )
        // One nobody's waiting on you for makes no item, but its date is kept; a day gone by isn't.
        assertEquals(listOf("gmail:2"), store.value.needs.map { it.key })
        assertEquals(listOf("gmail:2" to "2026-12-13", "gmail:1" to "2026-12-18"), store.value.dates.map { it.key to it.on })
        assertEquals(MailDate("gmail:1", "A club organiser", "Saturday's session", "Applications close at 6pm", "2026-12-18", clock.time, "organiser@example.org"), store.value.dates.last())
        // Read again with a new message: its newest reading's date stands, or none; another's is left as it was.
        clock.time += 24 * 3_600_000L
        val again = listOf(thread("1", "m2"), thread("2", "m2"))
        needs.observed(Place.Gmail, again + thread("3"), emptySet())
        needs.judged(again, listOf(Judged("gmail:1", "m2", false, dated = "Applications now close at noon", on = "2026-12-17"), Judged("gmail:2", "m2", false)))
        assertEquals(listOf(Triple("gmail:1", "2026-12-17", "Applications now close at noon")), store.value.dates.map { Triple(it.key, it.on, it.what) })
        // A reading of messages since replaced is nothing's.
        needs.judged(again, listOf(Judged("gmail:2", "m1", false, dated = "Old", on = "2026-12-30")))
        assertEquals(1, store.value.dates.size)
        // Starred, a task of its own, answered by you or out of the inbox: it's no news, and its date goes at the next read.
        needs.judged(listOf(thread("5"), thread("6"), thread("7"), thread("8")), listOf("5", "6", "7", "8").map { Judged("gmail:$it", "m1", false, dated = "It closes", on = "2026-12-2$it") })
        assertEquals(listOf("gmail:1", "gmail:5", "gmail:6", "gmail:7", "gmail:8"), store.value.dates.map { it.key })
        needs.observed(Place.Gmail, listOf(thread("1", "m2"), thread("5").copy(starred = true), thread("6", mine = true), thread("8", inbox = false)), taskKeys = setOf("gmail:7"))
        assertEquals(listOf("gmail:1"), store.value.dates.map { it.key })
        // One the read no longer reaches stays till its day, and a read that changes nothing gives the same list back.
        val standing = store.value.dates
        assertTrue(NeedRules.datesStanding(standing, listOf(thread("9")), emptySet()) === standing)
        assertTrue(NeedRules.datesStanding(standing, listOf(thread("1", "m2", inbox = false)), emptySet()).isEmpty())
        // Pure: the day itself is kept, the day after it's gone; thirty at most.
        val one = MailDate("gmail:9", "A", "B", "C", "2026-12-12", 0)
        assertEquals(listOf(one), NeedRules.dated(listOf(one), emptyList(), emptyList(), LocalDate.parse("2026-12-12"), 0))
        assertTrue(NeedRules.dated(listOf(one), emptyList(), emptyList(), LocalDate.parse("2026-12-13"), 0).isEmpty())
        val many = (1..40).map { MailDate("gmail:$it", "A", "B", "C", "2027-01-%02d".format(it % 28 + 1), it.toLong()) }
        assertEquals(NeedRules.MAX_DATES, NeedRules.dated(many, emptyList(), emptyList(), LocalDate.parse("2026-12-13"), 0).size)
        // A file from before reads with none, at the version now.
        assertEquals(3, Migration.versionOf(MailDatesMigration.NEEDS.apply(JsonObject(mapOf("version" to JsonPrimitive(2))))))
    }

    @Test
    fun `a read gives back what's to be read, judges a machine's mail itself, and a reading's answer makes the item`() = runBlocking {
        val person = thread("1")
        val machine = thread("2", automated = true)
        val unread = thread("3", text = null)
        val mine = thread("4", mine = true)
        assertEquals(listOf(person), needs.observed(Place.Gmail, listOf(person, machine, unread, mine), emptySet()))
        // The machine's is judged, so not looked at again; the one with no text fetched waits for a read that fetches it.
        assertEquals(mapOf("gmail:2" to "m1"), store.value.judged)
        assertEquals(clock.time, store.value.gmail.readAt)
        needs.judged(listOf(person), listOf(waiting()))
        assertEquals("Confirm you can come", store.value.needs.single().what)
        assertEquals(mapOf("gmail:2" to "m1", "gmail:1" to "m1"), store.value.judged)
        // Read again as it is: nothing to judge.
        assertEquals(listOf(unread.copy(text = "now fetched")), needs.observed(Place.Gmail, listOf(person, machine, unread.copy(text = "now fetched"), mine), emptySet()))
        // An answer for messages it wasn't asked of is dropped.
        needs.judged(listOf(thread("5")), listOf(waiting("5", "m9")))
        assertEquals(1, store.value.needs.size)
        assertFalse("gmail:5" in store.value.judged)
    }

    @Test
    fun `a machine's message in a conversation that's listed is a reading's to judge, never judged by who sent it`() = runBlocking {
        made()
        val after = listOf(thread(version = "m2", automated = true, text = "Them: can you make it?\n\nA machine: this booking is closed."))
        assertEquals(after, needs.observed(Place.Gmail, after, emptySet()))
        assertEquals("m1", store.value.judged["gmail:1"])
        assertTrue(store.value.needs.single().open)
        // With no text fetched it waits for a read that fetches it, still listed.
        assertTrue(needs.observed(Place.Gmail, listOf(after.single().copy(text = null)), emptySet()).isEmpty())
        assertEquals("m1", store.value.judged["gmail:1"])
        // The reading says the machine's word settled it.
        needs.judged(after, listOf(Judged("gmail:1", "m2", waiting = false)))
        assertEquals(Need.Closed.Settled, store.value.needs.single().closed)
        // Closed, a machine's next message is judged here as any other's.
        val later = listOf(thread(version = "m3", automated = true, text = null))
        assertTrue(needs.observed(Place.Gmail, later, emptySet()).isEmpty())
        assertEquals("m3", store.value.judged["gmail:1"])
    }

    @Test
    fun `a reading given up leaves what's listed, and its conversation isn't asked of again as it is`() = runBlocking {
        made()
        val again = listOf(thread(version = "m2"))
        assertEquals(again, needs.observed(Place.Gmail, again, emptySet()))
        needs.unjudged(again)
        assertTrue(store.value.needs.single().open)
        assertTrue(needs.observed(Place.Gmail, again, emptySet()).isEmpty())
    }

    @Test
    fun `a read that changes nothing writes nothing, but its time once an hour`() = runBlocking {
        val threads = listOf(thread(automated = true))
        needs.observed(Place.Gmail, threads, emptySet())
        val first = store.value
        clock.time += 15 * 60_000
        needs.observed(Place.Gmail, threads, emptySet())
        assertEquals(first, store.value)
        clock.time += 50 * 60_000
        needs.observed(Place.Gmail, threads, emptySet())
        assertEquals(clock.time, store.value.gmail.readAt)
        // A failed read's note is said, and goes with the next that works.
        needs.readFailed(Place.Gmail, "Gmail's inbox isn't read: it refused the sign-in")
        assertEquals("Gmail's inbox isn't read: it refused the sign-in", store.value.gmail.note)
        needs.observed(Place.Gmail, threads, emptySet())
        assertNull(store.value.gmail.note)
    }

    @Test
    fun `your reply, an archive or a task closes it, and a conversation no longer read is forgotten as judged`() = runBlocking {
        made("1", "2", "3")
        val read = listOf(thread("1", version = "m2", mine = true), thread("2", inbox = false), thread("3"))
        needs.observed(Place.Gmail, read, setOf("gmail:3"))
        assertEquals(mapOf("gmail:1" to Need.Closed.Replied, "gmail:2" to Need.Closed.Archived, "gmail:3" to Need.Closed.Task), store.value.needs.associate { it.key to it.closed })
        // Out of the read's reach, its judgement goes: if it comes back, it's read afresh.
        needs.observed(Place.Gmail, listOf(thread("3")), setOf("gmail:3"))
        assertEquals(setOf("gmail:3"), store.value.judged.keys)
        // The school's judgements aren't Gmail's read's to forget.
        needs.schoolRead(listOf(thread("9", place = Place.School)), listOf(waiting("9", place = Place.School)))
        needs.observed(Place.Gmail, emptyList(), emptySet())
        assertEquals(setOf("school:9"), store.value.judged.keys)
    }

    @Test
    fun `put away by hand it stays put away till a new message, and can be brought back`() = runBlocking {
        made()
        assertTrue(needs.dismiss("gmail:1"))
        assertFalse(needs.dismiss("gmail:1"))
        assertEquals(Need.Closed.Dismissed, store.value.needs.single().closed)
        // The same messages read again: not a candidate, so it stays put away.
        assertTrue(needs.observed(Place.Gmail, listOf(thread()), emptySet()).isEmpty())
        assertTrue(needs.reopen("gmail:1"))
        assertTrue(store.value.needs.single().open)
        assertFalse(needs.reopen("gmail:1"))
        // Closed by your reply, it isn't one to bring back.
        needs.observed(Place.Gmail, listOf(thread(version = "m2", mine = true)), emptySet())
        assertFalse(needs.reopen("gmail:1"))
        // They write again: read again, and open again.
        val again = listOf(thread(version = "m3"))
        assertEquals(again, needs.observed(Place.Gmail, again, emptySet()))
        needs.judged(again, listOf(waiting(version = "m3")))
        assertTrue(store.value.needs.single().open)
    }

    @Test
    fun `a saved draft the mail no longer holds comes off its item, by a read begun after it was saved`() = runBlocking {
        made()
        assertTrue(needs.askDraft("gmail:1"))
        needs.drafted("gmail:1", "Yes, I can come.")
        // A read begun before it was saved can't tell it's gone; one that finds it there leaves it.
        needs.observed(Place.Gmail, listOf(thread(text = null).copy(draft = false, ownDraft = false)), emptySet(), since = clock.time)
        assertEquals(NeedDraft.State.Saved, store.value.needs.single().draft?.state)
        needs.observed(Place.Gmail, listOf(thread(text = null).copy(draft = true, ownDraft = true)), emptySet(), since = clock.time + 1)
        assertEquals(NeedDraft.State.Saved, store.value.needs.single().draft?.state)
        // A read that doesn't say when it began takes nothing off.
        needs.observed(Place.Gmail, listOf(thread(text = null).copy(draft = false, ownDraft = false)), emptySet())
        assertEquals(NeedDraft.State.Saved, store.value.needs.single().draft?.state)
        // Begun after, and none in the conversation: off, and it can be asked for again.
        needs.observed(Place.Gmail, listOf(thread(text = null).copy(draft = false, ownDraft = false)), emptySet(), since = clock.time + 1)
        assertEquals(null, store.value.needs.single().draft)
        assertTrue(store.value.needs.single().open)
        assertTrue(needs.askDraft("gmail:1"))
    }

    @Test
    fun `a draft is asked for once, saved with its words, or failed and asked again`() = runBlocking {
        made()
        assertTrue(needs.askDraft("gmail:1"))
        assertFalse(needs.askDraft("gmail:1"))
        assertEquals(listOf("gmail:1"), drafts)
        assertEquals(NeedDraft.State.Asked, store.value.needs.single().draft?.state)
        needs.draftFailed("gmail:1", "Gmail didn't take it")
        assertEquals("Gmail didn't take it", store.value.needs.single().draft?.why)
        assertTrue(needs.askDraft("gmail:1"))
        needs.drafted("gmail:1", "Yes, I can come.")
        assertEquals(NeedDraft(NeedDraft.State.Saved, clock.time, "Yes, I can come."), store.value.needs.single().draft)
        // Saved, another isn't written over it; an answer for one not asked for changes nothing.
        assertFalse(needs.askDraft("gmail:1"))
        needs.draftFailed("gmail:1", "late")
        assertEquals(NeedDraft.State.Saved, store.value.needs.single().draft?.state)
        // None for one that's closed, or that isn't there; and words for a draft never asked for aren't kept.
        made("2")
        needs.drafted("gmail:2", "Words nobody asked for.")
        assertNull(store.value.needs.single { it.key == "gmail:2" }.draft)
        needs.dismiss("gmail:2")
        assertFalse(needs.askDraft("gmail:2"))
        assertNull(store.value.needs.single { it.key == "gmail:2" }.draft)
        assertFalse(needs.askDraft("gmail:none"))
        assertEquals(2, drafts.size)
        // Put away while one's being written, it's no longer asked for: brought back, it can be asked for afresh. One saved stays.
        needs.reopen("gmail:2")
        assertTrue(needs.askDraft("gmail:2"))
        needs.dismiss("gmail:2")
        assertNull(store.value.needs.single { it.key == "gmail:2" }.draft)
        needs.reopen("gmail:2")
        assertTrue(needs.askDraft("gmail:2"))
        needs.drafted("gmail:2", "Yes.")
        assertTrue(needs.dismiss("gmail:2"))
        assertEquals(NeedDraft.State.Saved, store.value.needs.single { it.key == "gmail:2" }.draft?.state)
    }

    @Test
    fun `a date in the school's mail is kept from the read that found it, and goes with its conversation from the inbox (D-198)`() = runBlocking {
        // Each versioned as the PC's read versions one: its last message's time, and whether it's yours.
        val recent = "2026-12-10 15:10|false"
        val notice = thread("n", recent, place = Place.School)
        val form = thread("f", recent, place = Place.School)
        // A Gmail one beside them, which a read of the school's mail leaves alone.
        needs.judged(listOf(thread("1")), listOf(Judged("gmail:1", "m1", false, dated = "Applications close at 6pm", on = "2026-12-18")))
        needs.schoolRead(listOf(notice, form), listOf(Judged(notice.key, recent, false, dated = "Tickets close at noon", on = "2026-12-16"), Judged(form.key, recent, false)))
        assertEquals(listOf(notice.key to "2026-12-16", "gmail:1" to "2026-12-18"), store.value.dates.map { it.key to it.on })
        // Read again as it was, it isn't opened again and is answered with no date: the date found before stands.
        val found = store.value.dates
        needs.schoolRead(listOf(notice, form), listOf(Judged(notice.key, recent, false), Judged(form.key, recent, false)))
        assertEquals(found, store.value.dates)
        // Opened again and answered with the same day, it's the one kept; one judged before with none, opened this time, gives its own.
        needs.schoolRead(listOf(notice, form), listOf(Judged(notice.key, recent, false, dated = "Tickets close", on = "2026-12-16"), Judged(form.key, recent, false, dated = "The form's due", on = "2026-12-15")))
        assertEquals(listOf(form.key to "The form's due", notice.key to "Tickets close at noon", "gmail:1" to "Applications close at 6pm"), store.value.dates.map { it.key to it.what })
        // Moved out of the inbox while the read would still list it, it's no news; Gmail's stays.
        needs.schoolRead(listOf(form), listOf(Judged(form.key, recent, false)))
        assertEquals(listOf(form.key, "gmail:1"), store.value.dates.map { it.key })
    }

    @Test
    fun `the next read of the school's mail is told what's waiting and what has a date kept, each once (D-198)`() = runBlocking {
        val recent = "2026-12-10 15:10|false"
        val concert = thread("c", recent, place = Place.School).copy(who = "The office", subject = "The spring concert")
        val form = thread("f", recent, place = Place.School).copy(who = "A teacher", subject = "The trip's form")
        val plain = thread("p", recent, place = Place.School).copy(who = "A tutor", subject = "Well done")
        // A Gmail date beside them, which isn't the school read's to know.
        needs.judged(listOf(thread("1")), listOf(Judged("gmail:1", "m1", false, dated = "Applications close at 6pm", on = "2026-12-18")))
        needs.schoolRead(
            listOf(concert, form, plain),
            listOf(
                Judged(concert.key, recent, false, dated = "Tickets close at noon", on = "2026-12-16"),
                Judged(form.key, recent, true, "Send back the form", "2026-12-14", "Please return it.", dated = "The trip leaves at 8:00", on = "2026-12-20"),
                Judged(plain.key, recent, false),
            ),
        )
        // The waiting one once, as waiting, though it has a date too; the notice with a date as judged; the one with neither not at all.
        assertEquals(
            listOf(
                NeedsPrompts.SchoolKnown("A teacher", "The trip's form", "2026-12-10 15:10", waiting = true, "Send back the form"),
                NeedsPrompts.SchoolKnown("The office", "The spring concert", "2026-12-10 15:10", waiting = false, ""),
            ),
            NeedsPrompts.schoolKnown(store.value.needs, store.value.dates, store.value.judged),
        )
    }

    @Test
    fun `a date in the school's mail stays till its day once its email is past the three weeks the read lists (D-198)`() = runBlocking {
        // Its last message 20 days before: the next read may not reach it, so its absence doesn't say it's gone.
        val old = "2026-11-21 09:00|false"
        val trip = thread("t", old, place = Place.School)
        val other = thread("o", "2026-12-10 15:10|false", place = Place.School)
        needs.schoolRead(listOf(trip, other), listOf(Judged(trip.key, old, false, dated = "The trip leaves at 8:00", on = "2026-12-20"), Judged(other.key, other.version, false)))
        needs.schoolRead(listOf(other), listOf(Judged(other.key, other.version, false)))
        assertEquals(listOf(trip.key), store.value.dates.map { it.key })
        // And at the reads after, when nothing's on record of it any more.
        assertTrue(trip.key !in store.value.judged)
        needs.schoolRead(listOf(other), listOf(Judged(other.key, other.version, false)))
        assertEquals(listOf(trip.key), store.value.dates.map { it.key })
        // The rule by itself: gone only where the read before had it inside its reach.
        val dates = store.value.dates
        assertEquals(dates, NeedRules.schoolDatesStanding(dates, emptyList(), mapOf(trip.key to old), "2026-11-22 17:00"))
        assertEquals(dates, NeedRules.schoolDatesStanding(dates, emptyList(), mapOf(trip.key to "not a date|false"), "2026-11-22 17:00"))
        assertTrue(NeedRules.schoolDatesStanding(dates, emptyList(), mapOf(trip.key to "2026-12-01 09:00|false"), "2026-11-22 17:00").isEmpty())
    }

    @Test
    fun `the school's mail is asked for, read by the PC, and what's put away isn't made again by the same messages`() = runBlocking {
        needs.askSchoolRead()
        val asked = store.value.school.askedAt
        assertEquals(clock.time, asked)
        clock.time += 1000
        needs.askSchoolRead()
        assertEquals(asked, store.value.school.askedAt)
        assertEquals(2, schoolReads)
        val one = thread("a", place = Place.School, version = "2026-12-10 09:00|false")
        val two = thread("b", place = Place.School, version = "2026-12-10 10:00|false")
        needs.schoolRead(listOf(one, two), listOf(waiting("a", one.version, Place.School), Judged(two.key, two.version, false)))
        assertEquals(listOf("school:a"), store.value.needs.map { it.key })
        assertNull(store.value.school.askedAt)
        assertEquals(clock.time, store.value.school.readAt)
        needs.dismiss("school:a")
        // The PC judges it waiting again from the same messages: it stays put away.
        needs.schoolRead(listOf(one, two), listOf(waiting("a", one.version, Place.School), Judged(two.key, two.version, false)))
        assertEquals(Need.Closed.Dismissed, store.value.needs.single().closed)
        // A new message in it: open again. Gone from the inbox: archived.
        val newer = one.copy(version = "2026-12-11 08:00|false")
        needs.schoolRead(listOf(newer), listOf(waiting("a", newer.version, Place.School)))
        assertTrue(store.value.needs.single().open)
        needs.schoolRead(emptyList(), emptyList())
        assertEquals(Need.Closed.Archived, store.value.needs.single().closed)
        // A read that failed keeps what's listed, says why, and is no longer waiting.
        needs.askSchoolRead()
        needs.readFailed(Place.School, "Outlook is signed out in Chrome on the PC: sign in there")
        assertNull(store.value.school.askedAt)
        assertEquals("Outlook is signed out in Chrome on the PC: sign in there", store.value.school.note)
    }

    @Test
    fun `whether the PC's there is written as it changes`() = runBlocking {
        needs.pc(false)
        assertEquals(NeedsState(), store.value)
        needs.pc(true)
        val since = store.value.pc.since
        clock.time += 60_000
        needs.pc(true)
        assertEquals(since, store.value.pc.since)
        needs.pc(false)
        assertEquals(clock.time, store.value.pc.since)
        assertFalse(store.value.pc.there)
    }
}
