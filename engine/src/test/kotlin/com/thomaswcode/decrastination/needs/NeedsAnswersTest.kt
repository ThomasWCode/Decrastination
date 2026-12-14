package com.thomaswcode.decrastination.needs

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Judged
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The mail's jobs' answers read, and what each is asked with (docs/spec/needs.md): the same text whoever ran the job. */
class NeedsAnswersTest {
    private val now = Fixtures.at("2026-12-11T17:00")
    private val zone = Fixtures.LONDON

    private fun thread(id: String, version: String = "m1") = MailThread("gmail:$id", Place.Gmail, version, "A club organiser", "organiser@example.org", "Saturday's session", now - 3_600_000, false, true, false, text = "Can you make it on Saturday?")

    @Test
    fun `a reading's answer is laid on what it was asked of, by number`() {
        val asked = listOf(thread("1"), thread("2", "m7"), thread("3"))
        val text = """{"conversations":[{"n":2,"waiting":true,"what":" Confirm Saturday ","know":" You have a match Sat 19 Dec, 10:00 to 12:00 ","by":"2026-12-18","quote":"Can you make it?"},{"n":1,"waiting":false,"what":"ignored","know":"nor this","by":"","quote":"x"},
            {"n":2,"waiting":false,"what":"","by":"","quote":""},{"n":9,"waiting":true,"what":"x","by":"","quote":""},{"n":3,"waiting":true,"what":"","by":"soon","quote":""}]}"""
        assertEquals(
            listOf(Judged("gmail:2", "m7", true, "Confirm Saturday", "2026-12-18", "Can you make it?", know = "You have a match Sat 19 Dec, 10:00 to 12:00"), Judged("gmail:1", "m1", false), Judged("gmail:3", "m1", false)),
            NeedsAnswers.triage(text, asked),
        )
        assertNull(NeedsAnswers.triage("not json", asked))
        assertEquals(emptyList(), NeedsAnswers.triage("{}", asked))
    }

    @Test
    fun `a reading is asked with each conversation under its number, today, and the calendar and tasks what's worth knowing is drawn from`() {
        val prompt = NeedsPrompts.triage(listOf(thread("1"), thread("2")), listOf("A match, Sat 19 Dec 10:00 to 12:00"), listOf("Essay, due Mon 14 Dec 09:00"), now, zone)
        assertTrue(prompt.startsWith("Today is Fri 11 Dec 2026.\n\nThe student's calendar, the next fortnight:\n- A match, Sat 19 Dec 10:00 to 12:00\n\nThe student's open tasks:\n- Essay, due Mon 14 Dec 09:00\n"), prompt)
        val bare = NeedsPrompts.triage(listOf(thread("1")), emptyList(), emptyList(), now, zone)
        assertTrue("(nothing in it)" in bare && "(none)" in bare)
        assertTrue("`know`, something worth knowing as they answer" in NeedsPrompts.TRIAGE)
        assertTrue("## 1\nFrom: A club organiser <organiser@example.org>\nSubject: Saturday's session\nLast message: Fri 11 Dec 2026 16:00\n\nCan you make it on Saturday?" in prompt)
        assertTrue("## 2\n" in prompt)
    }

    @Test
    fun `a reading's date is taken whether anyone's waiting or not, with its day, and neither without the other (D-198)`() {
        val asked = listOf(thread("1"), thread("2"), thread("3"), thread("4"))
        val text = """{"conversations":[{"n":1,"waiting":false,"what":"","know":"","by":"","quote":"","dated":" Entries for the essay prize close at noon ","on":"2026-12-18"},
            {"n":2,"waiting":true,"what":"Confirm Saturday","know":"","by":"","quote":"Can you make it?","dated":"The session is at 10:00","on":" 2026-12-19 "},
            {"n":3,"waiting":false,"what":"","know":"","by":"","quote":"","dated":"Some day soon","on":"next week"},{"n":4,"waiting":false,"what":"","know":"","by":"","quote":"","dated":" ","on":"2026-12-20"}]}"""
        assertEquals(
            listOf(
                Judged("gmail:1", "m1", false, dated = "Entries for the essay prize close at noon", on = "2026-12-18"),
                Judged("gmail:2", "m1", true, "Confirm Saturday", "", "Can you make it?", dated = "The session is at 10:00", on = "2026-12-19"),
                Judged("gmail:3", "m1", false), Judged("gmail:4", "m1", false),
            ),
            NeedsAnswers.triage(text, asked),
        )
        assertTrue("`dated`: what it is, 20 words at most" in NeedsPrompts.TRIAGE && "Read to the end for it" in NeedsPrompts.TRIAGE)
    }

    @Test
    fun `a draft's words, or none`() {
        assertEquals("Hi,\n\nYes.", NeedsAnswers.draft("""{"body":"  Hi,\n\nYes.  "}"""))
        assertNull(NeedsAnswers.draft("""{"body":" "}"""))
        assertNull(NeedsAnswers.draft("nothing"))
        val need = Need("gmail:1", Place.Gmail, "A club organiser", "Saturday's session", "Confirm you can come", receivedAt = now, version = "m1", madeAt = now)
        val prompt = NeedsPrompts.draft(need, "From them: can you come?", now, zone)
        assertTrue("The account: their personal Gmail." in prompt)
        assertTrue("What they're waiting on the student for: Confirm you can come" in prompt)
        assertTrue(prompt.endsWith("From them: can you come?"))
        assertTrue("their school Outlook" in NeedsPrompts.fresh(Place.School, "a teacher", "ask for an extension", now, zone))
        assertEquals("How they write: no notes given.", NeedsPrompts.voice(" "))
        assertEquals("How they write:\nShort.", NeedsPrompts.voice(" Short. "))
    }

    @Test
    fun `the school's mail as the PC read it, keyed by who and what about`() {
        val text = """{"signedIn":true,"read":true,"why":"","conversations":[
            {"from":"A teacher","subject":"RE: The trip's form","received":"2026-12-10 15:10","mine":false,"waiting":true,"what":"Send back the form","by":"2026-12-14","quote":"Please return it."},
            {"from":"A teacher","subject":"The trip's form","received":"2026-12-09 09:00","mine":false,"waiting":true,"what":"a second row of the same","by":"","quote":""},
            {"from":"The office","subject":"A notice","received":"not a date","mine":false,"waiting":false,"what":"","by":"","quote":""},
            {"from":"A teacher","subject":"Your question","received":"2026-12-11 08:30","mine":true,"waiting":true,"what":"Reply","by":"","quote":""}]}"""
        val read = NeedsAnswers.school(text, now, zone)!!
        assertNull(read.failed)
        assertEquals(3, read.threads.size)
        val first = read.threads[0]
        assertEquals(NeedsAnswers.schoolKey("a teacher ", "The trip's form"), first.key)
        assertTrue(first.key.startsWith("school:"))
        assertEquals("The trip's form", first.subject)
        assertEquals("2026-12-10 15:10|false", first.version)
        assertEquals(Fixtures.at("2026-12-10T15:10"), first.receivedAt)
        assertEquals(Judged(first.key, first.version, true, "Send back the form", "2026-12-14", "Please return it."), read.judged[0])
        // A time that can't be read is now; your own last message is nobody waiting on you.
        assertEquals(now, read.threads[1].receivedAt)
        assertTrue(read.threads[2].newestMine)
        assertEquals(false, read.judged[2].waiting)
        // A key names no one, and differs by who and by what about.
        assertNotEquals(NeedsAnswers.schoolKey("A teacher", "The trip's form"), NeedsAnswers.schoolKey("Another teacher", "The trip's form"))
        assertTrue("teacher" !in first.key)
    }

    @Test
    fun `the school's mail gives a date with its day too, but not where your own message is its last (D-198)`() {
        val text = """{"signedIn":true,"read":true,"why":"","conversations":[
            {"from":"The office","subject":"The spring concert","received":"2026-12-10 15:10","mine":false,"waiting":false,"what":"","by":"","quote":"","dated":" Tickets for the spring concert close at noon ","on":"2026-12-18"},
            {"from":"A teacher","subject":"The trip's form","received":"2026-12-10 16:00","mine":false,"waiting":true,"what":"Send back the form","by":"2026-12-14","quote":"Please return it.","dated":"The trip leaves at 8:00","on":"2026-12-20"},
            {"from":"A teacher","subject":"Your question","received":"2026-12-11 08:30","mine":true,"waiting":false,"what":"","by":"","quote":"","dated":"The club meets at 4pm","on":"2026-12-15"},
            {"from":"The office","subject":"A notice","received":"2026-12-11 09:00","mine":false,"waiting":false,"what":"","by":"","quote":"","dated":"Some day soon","on":"soon"}]}"""
        val read = NeedsAnswers.school(text, now, zone)!!
        assertEquals(
            listOf("Tickets for the spring concert close at noon" to "2026-12-18", "The trip leaves at 8:00" to "2026-12-20", "" to "", "" to ""),
            read.judged.map { it.dated to it.on },
        )
        assertEquals(listOf(false, true, false, false), read.judged.map { it.waiting })
        assertTrue("${NeedsPrompts.SCHOOL_NOTICES} such at most a read" in NeedsPrompts.SCHOOL_READ && "`dated`: what it is, 20 words at most" in NeedsPrompts.SCHOOL_READ)
    }

    @Test
    fun `a job in the browser uses the browser the PC names or none, never the one that happens to be connected (D-199)`() {
        listOf(NeedsPrompts.SCHOOL_READ, NeedsPrompts.SCHOOL_DRAFT, NeedsPrompts.SCHOOL_SEARCH).forEach { words ->
            assertTrue("`select_browser` with the deviceId the task gives. If the task gives none, or that fails, stop there: call no other browser tool" in words)
            assertTrue("Never use another browser, even where it's the only one connected" in words)
            assertTrue("Never call `list_connected_browsers` or `switch_browser`" in words)
            assertTrue("with exactly one connected, use it" !in words)
        }
    }

    @Test
    fun `a read of the school's mail that didn't happen says why, and is no read`() {
        assertEquals("Outlook is signed out in Chrome on the PC: sign in there", NeedsAnswers.school("""{"signedIn":false,"read":false,"why":"","conversations":[]}""", now, zone)?.failed)
        assertEquals("The school's mail couldn't be read: the browser isn't connected", NeedsAnswers.school("""{"signedIn":true,"read":false,"why":" the browser isn't connected ","conversations":[]}""", now, zone)?.failed)
        assertNull(NeedsAnswers.school("sorry", now, zone))
        val known = NeedsPrompts.schoolRead(listOf(NeedsPrompts.SchoolKnown("A teacher", "The trip's form", "2026-12-10 15:10", true, "Send back the form")), now, zone)
        assertTrue("- A teacher | The trip's form | 2026-12-10 15:10 | waiting: Send back the form" in known)
        assertTrue("No conversation is judged yet." in NeedsPrompts.schoolRead(emptyList(), now, zone))
    }

    @Test
    fun `a draft in the school's mail is saved only where the page said so`() {
        assertEquals(NeedsAnswers.Drafted("Dear Sir,\n\nYes.", ""), NeedsAnswers.schoolDraft("""{"saved":true,"body":"Dear Sir,\n\nYes.","why":""}"""))
        assertEquals(NeedsAnswers.Drafted(null, "the conversation wasn't found"), NeedsAnswers.schoolDraft("""{"saved":false,"body":"Dear Sir","why":"the conversation wasn't found"}"""))
        assertEquals(NeedsAnswers.Drafted(null, "Outlook didn't save it"), NeedsAnswers.schoolDraft("""{"saved":true,"body":"","why":""}"""))
        assertNull(NeedsAnswers.schoolDraft("x"))
    }
}
