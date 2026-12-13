package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Enrichment
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.FelixAnswer
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Mine
import com.thomaswcode.decrastination.core.SetBy
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.needs.PcPrompts
import com.thomaswcode.decrastination.sources.teams.TeamsRows
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Felix's prompt and the reading of his answer (AI-22). */
class FelixTest {
    private val monday = LocalDate.parse("2026-10-12")
    private val now = Fixtures.at("2026-10-12T17:10")
    private val settings = Settings()

    private fun task(id: String, minutes: Int, kind: Kind = Kind.Homework) = TaskItem(
        id = "teams:$id", source = Source.Teams, sourceId = id, title = id, dueAt = Fixtures.at("2026-10-12T23:59"), kind = kind,
        sourceEffortMin = minutes, firstSeenAt = now, lastSeenAt = now,
    )

    @Test
    fun `his instructions name him and say who he is`() {
        val text = FelixPrompts.system(settings.copy(felixName = "Max", felixLine = "a coach who doesn't let things slide"))
        assertTrue(text.startsWith("You're Max, the assistant of the person this planner app belongs to. The app describes you to them as “a coach who doesn't let things slide”."), text)
        // Their assistant and no parent's part, and no year of theirs said anywhere (D-195).
        assertTrue("not their parent, their teacher or their coach" in text && "Year" !in text, text)
        assertTrue("give three empty texts" in text)
        // His voice in his own register, then the pairs, then the app's rules; nothing of a mood.
        assertTrue(text.indexOf("How you write\n- Normal sentences") in 0 until text.indexOf("The difference (made up"), text)
        assertTrue("how you feel" !in text && "fed up" !in text && "feeling" !in text, text)
    }

    @Test
    fun `neither prompt, nor a line the app says in his name, holds the old voice's words (D-195)`() {
        // Held here and never named in a prompt, where naming a word would bring it to mind.
        val old = Regex("""\b(tbh|ngl|gonna|mate|bro|bud|dude|yo|hey|cheek|cheeky|stern|boyfriend|wind-up|nightmare)\b""", RegexOption.IGNORE_CASE)
        for (text in listOf(FelixPrompts.system(settings), ChatPrompts.system(), ChatPrompts.system(reach = false), PcPrompts.SYSTEM)) assertEquals(null, old.find(text)?.value)
        // The app's lines in his name are sentences as his are: a capital to start each.
        val said = FelixWords.CHECK_IN + FelixWords.REMINDER_REPLIES + FelixWords.HOW_IT_WENT_REPLIES + listOf(
            FelixWords.CHECK_IN_AGAIN, FelixWords.CHECK_IN_THANKS, FelixWords.howItWent("Essay"), FelixWords.reminder("Bus pass"), FelixWords.PC_CUT, FelixWords.PC_DONE,
            FelixWords.pcFailed("it stopped"), FelixWords.pcDropped("Tidy the folder"), FelixWords.notDrafted(null, "it couldn't be read"), FelixWords.schoolNotSearched("form", "the PC is off"), FelixWords.schoolNotAnswered("form", "nothing came back"),
        )
        for (line in said) assertTrue(line.first().isUpperCase() && old.find(line) == null, line)
    }

    @Test
    fun `today's story comes first, then his diary (D-120)`() {
        val lines = FelixPrompts.describe(FelixPrompts.Reason.Question, null, emptyList(), "Which?", now, LONDON, diary = listOf("sun 11 oct: finished: Essay")).lines()
        assertEquals("- nothing yet", lines[1])
        assertEquals(listOf("Your diary:", "- sun 11 oct: finished: Essay"), lines.dropWhile { it != "Your diary:" }.take(2))
    }

    @Test
    fun `for each reason, what it's about and nothing that isn't there`() {
        for (reason in FelixPrompts.Reason.entries) {
            val text = FelixPrompts.describe(reason, task("Statics", 30), emptyList(), "Is the test on the 12th or the 19th?".takeIf { reason == FelixPrompts.Reason.Question }, now, LONDON)
            assertTrue(text.startsWith("Today so far (") && "\nDetails:\nReason: $reason\n" in text, text)
            assertTrue("Task: Statics" in text && "Your texts before today" !in text && "Free time" !in text, text)
            assertEquals(reason == FelixPrompts.Reason.Question, "Question: Is the test on the 12th or the 19th?" in text)
            assertEquals(reason == FelixPrompts.Reason.Morning, "Due soon: " in text)
        }
    }

    @Test
    fun `the morning is told what's due by tomorrow's end and what's overdue, the soonest first`() {
        val late = task("Late sheet", 20).copy(dueAt = Fixtures.at("2026-10-10T09:00"))
        val far = task("Far off", 20).copy(dueAt = Fixtures.at("2026-10-20T09:00"))
        val done = task("Handed in", 20).copy(status = Status.Done, doneAt = now)
        assertEquals(
            listOf("Late sheet, overdue since Sat 10 Oct, 09:00", "Statics, due Mon 12 Oct, 23:59"),
            FelixPrompts.dueSoon(listOf(task("Statics", 30), late, far, done), now, LONDON),
        )
        val text = FelixPrompts.describe(FelixPrompts.Reason.Morning, null, emptyList(), null, now, LONDON, tasks = listOf(far))
        assertTrue("Due soon: nothing due today or tomorrow, nothing overdue" in text, text)
    }

    @Test
    fun `his message is told its task's own text, cut short, with what comes with it`() {
        // D-93: as much of the instructions as a piece's first steps are read from.
        val sheet = task("Statics", 30).copy(detail = "Answer questions 1 to 6.\n" + "x".repeat(2_000) + "\nHand it in on Friday.", extra = mapOf(TeamsRows.EXTRA_LINKS to "https://example.org/sheet"))
        val text = FelixPrompts.describe(FelixPrompts.Reason.Question, sheet, emptyList(), "Which questions?", now, LONDON)
        assertTrue("Its task's own text (Teams; links: https://example.org/sheet):\n  Answer questions 1 to 6." in text, text)
        // Its start and its end, the middle left out.
        assertTrue("  [… ${sheet.detail.length - FelixPrompts.TEXT} characters left out …]" in text, text)
        assertTrue("\n  Hand it in on Friday." in text, text)
        // Where its reading summarised all of it, that in place of the start and end.
        val summarised = sheet.copy(enrichment = Enrichment(inputHash = Enrichments.inputHash(sheet), by = "test", at = now, summary = "Questions 1 to 6, handed in on Friday."))
        val told = FelixPrompts.describe(FelixPrompts.Reason.Question, summarised, emptyList(), "Which questions?", now, LONDON)
        assertTrue("  Its reading's summary of all ${sheet.detail.length} characters: Questions 1 to 6, handed in on Friday." in told, told)
        // With none of its own, nothing's said of it.
        assertTrue("own text" !in FelixPrompts.describe(FelixPrompts.Reason.Question, task("Statics", 30), emptyList(), "Which?", now, LONDON))
        // A link (or a worksheet attached) with no text is the work too: said, with what comes with it.
        val linked = task("Statics", 30).copy(extra = mapOf(TeamsRows.EXTRA_LINKS to "https://example.org/sheet"))
        val bare = FelixPrompts.describe(FelixPrompts.Reason.Question, linked, emptyList(), "Which?", now, LONDON)
        assertTrue("Its task's own text (Teams; links: https://example.org/sheet):\n  (no text of its own)" in bare, bare)
    }

    @Test
    fun `his first message after three quiet hours opens with a greeting, and only that one (D-57)`() {
        fun his(text: String, ago: Long) = ChatMessage("f$ago", Speaker.Felix, text, now - ago, kind = MessageKind.Question)
        fun greets(vararg said: ChatMessage) = "Your first text in a while: open with a quick greeting" in
            FelixPrompts.describe(FelixPrompts.Reason.Question, null, said.toList(), "Which?", now, LONDON)
        // Nothing said at all, or nothing for three hours: a greeting.
        assertTrue(greets())
        assertTrue(greets(his("statics at 17:00", FelixPrompts.GREET_AFTER_MIN * 60_000L)))
        // His message an hour ago, or yours ten minutes ago after his of four hours ago: none.
        assertTrue(!greets(his("statics at 17:00", 3_600_000L)))
        assertTrue(!greets(his("statics at 17:00", 4 * 3_600_000L), ChatMessage("y1", Speaker.You, "what's next?", now - 600_000L)))
        // His silence, an empty message, isn't something said.
        assertTrue(greets(his("", 600_000L)))
        assertTrue("Where you're told it's your first text in a while, open with a quick greeting" in FelixPrompts.system(settings))
    }

    @Test
    fun `he's told what's done of his task and of his messages', so a step ticked isn't asked for again (D-57)`() {
        val essay = task("Essay", 60).copy(subSteps = listOf(SubStep("Pick a question", 15, done = true), SubStep("Research", 25), SubStep("Write", 20)))
        val handedIn = task("Lab write-up", 30).copy(status = Status.Done, doneAt = now - 3_600_000L)
        val dropped = task("Old form", 10).copy(mine = Mine(notATask = SetBy(true, By.You)))
        // An Anki quota gone by undone isn't finished; a task you said is the same work as another is off the list.
        val gone = task("Cards", 20).copy(status = Status.Missed)
        val same = task("Copy", 30).copy(mine = Mine(sameAs = SetBy(essay.id, By.You)))
        val notToday = task("Vectors", 30).copy(subSteps = listOf(SubStep("Questions 1 to 6", 15, done = true), SubStep("Questions 7 to 12", 15)))
        // His messages about the lab write-up and the old form; the vectors neither his task nor in his messages.
        val recent = listOf(
            ChatMessage("f1", Speaker.Felix, "lab write-up's due tomorrow", now - 7_200_000L, about = About(taskId = handedIn.id), kind = MessageKind.Question),
            ChatMessage("f2", Speaker.Felix, "old form still not in", now - 5_400_000L, about = About(taskId = dropped.id), kind = MessageKind.Question),
            ChatMessage("f3", Speaker.Felix, "cards still to do", now - 3_600_000L, about = About(taskId = gone.id), kind = MessageKind.Question),
            ChatMessage("f4", Speaker.Felix, "the copy's still open", now - 1_800_000L, about = About(taskId = same.id), kind = MessageKind.Question),
        )
        val tasks = listOf(essay, task("Statics", 30), handedIn, dropped, gone, same, notToday)
        val text = FelixPrompts.describe(FelixPrompts.Reason.Question, essay, recent, "Which?", now, LONDON, tasks = tasks)
        val line = text.lines().single { it.startsWith("Done so far") }
        assertEquals(
            "Done so far, of the tasks your texts are about: “Essay”: 1 of 3 steps ticked, “Pick a question”; " +
                "“Lab write-up”: finished Mon 16:10; “Old form”: not a task, as they said, so off the list; “Cards”: no longer due, not done; " +
                "“Copy”: the same work as “Essay”, as they said, so off the list",
            line,
        )
        // Before his messages, which it answers; with nothing done, no line.
        assertTrue(text.indexOf(line) < text.indexOf("Your texts before today, oldest first:"), text)
        assertTrue("Done so far" !in FelixPrompts.describe(FelixPrompts.Reason.Question, null, recent, "Which?", now, LONDON, tasks = listOf(task("Statics", 30))))
        // Of many ticked, the last three named.
        val long = essay.copy(subSteps = (1..5).map { SubStep("Part $it", 10, done = it <= 4) })
        assertTrue("“Essay”: 4 of 5 steps ticked, “Part 2”, “Part 3”, “Part 4”" in FelixPrompts.describe(FelixPrompts.Reason.Question, long, emptyList(), "Which?", now, LONDON, tasks = listOf(long)))
        assertTrue("What you're told is done is done: don't ask for it, even where your earlier texts did." in FelixPrompts.system(settings))
    }

    @Test
    fun `his answer is kept within bounds`() {
        val long = "word ".repeat(80).trim()
        val answer = FelixAnswers.parse("""{"texts":["$long"],"send":1,"replies":["Starting now"," ","Give me 15 minutes, I'm finishing dinner first","Starting now","Not tonight","Later"],"nextCheckMin":2,"memories":[]}""")!!
        assertTrue(answer.message.length <= FelixAnswers.MAX_MESSAGE && answer.message.endsWith("word…"), answer.message)
        // How long it was as he wrote it, before it was cut: what the scenarios' report checks it by.
        assertEquals(long.length, FelixAnswers.messageLength("""{"texts":["  $long "],"send":1,"replies":[]}"""))
        assertEquals(0, FelixAnswers.messageLength("not JSON"))
        assertEquals(listOf("Starting now", "Give me 15 minutes, I'm finishing…", "Not tonight"), answer.replies)
        assertEquals(FelixAnswers.MIN_CHECK_MIN, answer.nextCheckMin)
        // No next check given: the default is the caller's (20 minutes, Q-31); three empty texts, his silence.
        assertEquals(FelixAnswer(), FelixAnswers.parse("""{"texts":["","",""],"send":1,"replies":[],"nextCheckMin":null,"memories":[]}"""))
        assertNull(FelixAnswers.parse("not JSON"))
        // A note on how he felt, from an answer of before, is read past.
        assertEquals(FelixAnswer("physics went by too"), FelixAnswers.parse("""{"feeling":"irritated","texts":["physics went by too"],"send":1,"replies":[],"nextCheckMin":null,"memories":[]}"""))
    }

    @Test
    fun `of his three texts the one he chose is sent, the others kept, and a look is two texts at most (D-120)`() {
        val three = """{"feeling":"flat","texts":["maths went too\nphysics is on at 19:40"," two gone tonight ","you said 7 for the maths"],"send":2,"replies":[],"nextCheckMin":10,"memories":[]}"""
        val chosen = FelixAnswers.parse(three)!!
        assertEquals("two gone tonight", chosen.message)
        assertEquals(listOf("maths went too\nphysics is on at 19:40", "you said 7 for the maths"), chosen.unsent)
        // Chosen a blank one beside others with words: a slip, so the first with words, not a silence.
        val slip = FelixAnswers.parse("""{"texts":["","physics went by","what happened"],"send":1,"replies":[]}""")!!
        assertEquals("physics went by" to listOf("what happened"), slip.message to slip.unsent)
        assertEquals("physics went by".length, FelixAnswers.messageLength("""{"texts":["","physics went by"],"send":1}"""))
        // Chosen past the three: the first. Lines past the second joined onto it; empty lines gone.
        val past = FelixAnswers.parse("""{"texts":["one\n\n two \nthree","b"],"send":7,"replies":[]}""")!!
        assertEquals("one\ntwo, three" to listOf("b"), past.message to past.unsent)
        // A text past its room ends at its first line's end where that leaves half the room used: the second text left out.
        val first = "word ".repeat(30).trim()
        assertEquals(first, FelixAnswers.message(first + "\n" + "more ".repeat(40).trim(), FelixAnswers.MAX_MESSAGE))
        // His messages from his prompt shown as texts, a line each, the morning's greeting and briefing too; his chat's answers and yours whole.
        fun said(kind: MessageKind, from: Speaker = Speaker.Felix, byApp: Boolean = false) = ChatMessage("m", from, "a\nb", now, kind = kind, byApp = byApp)
        assertEquals(listOf("a", "b"), FelixAnswers.texts(said(MessageKind.Question)))
        assertEquals(listOf("a", "b"), FelixAnswers.texts(said(MessageKind.Morning)))
        assertEquals(listOf("a", "b"), FelixAnswers.texts(said(MessageKind.Week)))
        // His note on the week in the app's words keeps its lines in one (D-176).
        assertEquals(listOf("a\nb"), FelixAnswers.texts(said(MessageKind.Week, byApp = true)))
        assertEquals(listOf("a\nb"), FelixAnswers.texts(said(MessageKind.Chat)))
        assertEquals(listOf("a\nb"), FelixAnswers.texts(said(MessageKind.Reminder, byApp = true)))
        assertEquals(listOf("a\nb"), FelixAnswers.texts(said(MessageKind.Chat, from = Speaker.You)))
    }

    @Test
    fun `today's story is told in order, with what was said, and his diary a line a day (D-120)`() {
        fun finished(id: String, title: String, at: String) = CompletionRecord("teams:$id", title, Source.Teams, Kind.Homework, null, 30, 0, null, 0, Fixtures.at(at))
        val today = listOf(finished("a", "Physics sheet", "2026-10-12T16:30"))
        val start = Fixtures.at("2026-10-12T00:00")
        val messages = listOf(
            ChatMessage("old", Speaker.Felix, "yesterday's", start - 3_600_000L, kind = MessageKind.Question),
            ChatMessage("f1", Speaker.Felix, "physics done?\nhow was it", Fixtures.at("2026-10-12T16:36"), About(taskId = "teams:a", taskTitle = "Physics sheet"), kind = MessageKind.Completions),
            ChatMessage("y1", Speaker.You, "about right", Fixtures.at("2026-10-12T16:40"), replyTo = "f1"),
            ChatMessage("y2", Speaker.You, "what's left for maths", Fixtures.at("2026-10-12T16:50")),
            ChatMessage("c2", Speaker.Felix, "the vectors, due friday", Fixtures.at("2026-10-12T16:51")),
            ChatMessage("silent", Speaker.Felix, "", Fixtures.at("2026-10-12T16:55"), kind = MessageKind.Question),
        )
        assertEquals(
            listOf(
                "16:30 Physics sheet: finished",
                "16:36, you texted about Physics sheet: “physics done? / how was it”",
                "16:40, they replied: “about right”",
                "16:50, they said in the chat: “what's left for maths”",
                "16:51, you answered in the chat: “the vectors, due friday”",
            ),
            Story.today(today, messages, start, LONDON),
        )
        // For the chat, its own exchanges are its turns.
        assertEquals(2, Story.today(today, messages, start, LONDON, chat = true).size)
        // The diary: a line a day with work finished, the week before in a line, the week's check-in.
        val finishes = listOf(
            finished("a", "Physics sheet", "2026-10-10T18:00"),
            finished("b", "Essay", "2026-10-11T18:00"),
            finished("c", "Maths", "2026-10-11T19:00"),
            finished("d", "Old", "2026-10-02T18:00"),
        )
        val checkIn = CheckIn("2026-10-05", Fixtures.at("2026-10-11T18:00"), 3, "the essay", "", "", "low")
        assertEquals(
            listOf(
                "sat 10 oct: finished: Physics sheet",
                "sun 11 oct: finished: Essay, Maths",
                "the week before: 1 finished",
                "their check-in, sun 11 oct, in their words: the week felt 3 of 5; put off: “the essay”; energy: “low”",
            ),
            Story.diary(finishes, listOf(checkIn), monday, LONDON),
        )
    }

    @Test
    fun `a message past its room ends at its last whole sentence, the morning's with more room`() {
        val first = "Three things due by tomorrow, starting with handing in the physics sheet at 10:55, then the translation question and the vocab list."
        val second = "The essay plan is overdue since Friday, the statics questions are in on Thursday at nine, and nothing else is due before the weekend comes."
        val message = "$first $second"
        assertTrue(message.length in (FelixAnswers.MAX_MESSAGE + 1)..FelixAnswers.MAX_MORNING, "${message.length}")
        // Over a nag's 240: its first sentence whole, not cut mid-way with an ellipsis.
        assertEquals(first, FelixAnswers.parse("""{"texts":["$message"],"send":1,"replies":[],"nextCheckMin":null,"memories":[]}""")!!.message)
        // The morning's room holds both.
        assertEquals(message, FelixAnswers.parse("""{"texts":["$message"],"send":1,"replies":[],"nextCheckMin":null,"memories":[]}""", FelixAnswers.MAX_MORNING)!!.message)
        // A sentence too short to stand for the rest: cut at a word instead.
        val short = "Go. " + "word ".repeat(80).trim()
        assertTrue(FelixAnswers.parse("""{"texts":["$short"],"send":1,"replies":[],"nextCheckMin":null,"memories":[]}""")!!.message.endsWith("word…"))
    }
}
