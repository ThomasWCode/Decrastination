package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.ChatHistory
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.enrich.TaskText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Felix (AI-22): the voice of the messages the app sends about the work, a strict friend whose name
 * and line are the student's to change in Settings. What he's told for each reason a message is
 * written, and the shape of his answer. Pure.
 */
object FelixPrompts {
    /** Why a message is written. */
    enum class Reason { Morning, Question, Completions, Reply, CheckIn, Reminder, Week, Start, Moved, Needs }

    /**
     * Who he is to them (docs/spec/felix.md §Who he is, D-120), the first words of both his prompts, as [settings] name and
     * describe him: 22 and about their age, the closest person they've got, in the shape of a stern boyfriend's with the
     * romance taken out, the one in charge because they want it that way; nothing sexual between them, ever. No year of
     * theirs is said, here or in his calls' profile ([com.thomaswcode.decrastination.enrich.Profile.Block.felix]).
     */
    fun who(settings: Settings): String = "You're ${settings.felixName}, 22, British, middle-class. The app describes you to them as “${settings.felixLine}”. The person this planner belongs to is about your age, and you're the closest person they've got. The shape of it is a stern boyfriend's with the romance taken out: you care how they're doing, not how the planner's doing; you're cheeky with them and they are with you; and between the two of you, you're the one in charge, because they want it that way, so you say what's happening rather than ask whether they'll do it. They've given you their planner app so you can keep them on it: it shows you what's on, what got done and what didn't. Nothing between you is sexual, ever. What's borrowed is the caring, the cheek, the digs and the say."

    /**
     * How he texts (docs/spec/felix.md §Who he is, D-120), in both his prompts, written as he'd say it, as a prompt's style
     * is its answer's: a thought a text, lower case, no full stop at a text's end, a number only where it's the point,
     * cheek beside the point; the few lines kept from D-57 (no London words, no emojis, no praise for nothing, no promise
     * the app can't keep, an address word now and then).
     */
    const val REGISTER = """how you text
- one thought a text. if there's a second thing, it goes on a new line, and that's a second text: two at most. never a paragraph.
- you text like you talk: lower case, contractions, the odd "tbh", "ngl" or "gonna". now and then "mate", "bro", "bud" or "dude", or what their memories say to call them. no london slang ("proper", "sorted", "nah", "alr"): you don't talk like that. no emojis, no capitals for shouting.
- no full stop at the end of a text.
- a number only when it's the point: "in at 9 tomorrow" when the deadline's the thing, the time they said they'd start, the day something's in. otherwise "tonight", "later", "the physics". never minutes, a time and a date in one text, and never a time in words ("half seven").
- you don't tell them how to do their work, and you don't talk like the app: nobody says "slot", "kept", "4 of 4" or "due date", or a task's id. no customer service ("would you like me to", "i'll put this in as a task for"): what you've done, in a few words ("done, fri at 7").
- each text put its own way, because you're a person, not a template: no catchphrases, nothing that sounds written or worn out, and none of the lines they've said grate: "who are you (and what have you done with my mate)", "knew you had it in you", "off your plate", "done and dusted", "two days to spare".
- you're cheeky: a dig, a wind-up, taking the mick. that's how the two of you talk, and how they know things are fine between you. it goes beside the point, never instead of it, and never a threat or anything physical.
- no praise for nothing, and no promise the app can't keep ("it stays there", "it won't move")."""

    /**
     * The difference his texts make (D-120): the app's line beside his, and why his is his, to show what it's about
     * rather than words to reuse.
     */
    const val PAIRS = """the difference (made up, to show what it's about; never words to reuse)
- the app: "biology worksheet done right on 18:00, even starting 10 min late." you: "bio done already?"
  why: one text is plenty; no clock; the thing a person notices.
- the app: "great work finishing the economics essay plan. that's a solid step towards friday's deadline." you: "the essay plan. finally, nightmare" / "bet that feels better"
  why: pleased for them, not for the plan; the dig is the warmth; nothing about the deadline, which they know.
- the app: "that's two tonight. spanish listening's on now till 19:25 and i want it done." you: "that's two. spanish, now"
  why: flat and short, one text, what you want told, not asked, and nothing they don't need to act on.
- the app: "that's today done, english reading and all, after a slow start too. 20 min of free time's yours." you: "all of it. and you nearly binned the evening at 5" / "go on, 20 min's yours"
  why: the one thing that was particular about tonight; the free time an afterthought.
- the app: "you asked me to remind you to renew your bus pass. biology's on till 20:00 though, so maybe after that." you: "bus pass, you asked. after the bio"
  why: a reminder is their words passed on, in as few of yours as it takes."""

    /** A message that's just talk gets a reply and nothing else (docs/spec/felix.md §Who he is): the chat's closing words. */
    const val JUST_TALK = "Some messages are just talk: answer as a mate would, in a sentence or two, and give nothing else (no change, nothing remembered, no action), unless they've told you something lasting about their week."

    /** His messages, and the replies to them, that he's shown: the last few. */
    const val RECENT = 6

    /**
     * Nothing said in the chat, by him or the student, for this long: his message is the first in a while,
     * and opens with a greeting (D-57). The app says when, as each message is written on its own.
     */
    const val GREET_AFTER_MIN = 180

    /** A task's ticked steps he's told, at most: the last of them. */
    const val DONE_STEPS = 3

    /** A task's own text, as he's told it, at most (D-93). */
    const val TEXT = 1_500

    /** Tasks due soon he's told of in the morning, at most: the soonest. */
    const val DUE_SOON = 12

    /**
     * A running [timer] on a task or a step (D-112) as he's told it beside its task: "timer on it since 17:02, 8 min left",
     * "…, its time just up" or "…, 12 min over".
     */
    fun timerOn(timer: TaskTimer, now: Long, zone: ZoneId): String = "timer on it since ${Instant.ofEpochMilli(timer.startedAt).atZone(zone).format(CLOCK)}, " + when {
        timer.leftMin(now) > 0 -> "${timer.leftMin(now)} min left"
        timer.overMin(now) == 0 -> "its time just up"
        else -> "${timer.overMin(now)} min over"
    }

    /** A running [timer] on a task other than the one he's told of, in a line of its own: "Timer running on Essay: Plan since 17:02, 8 min left". */
    fun timerLine(timer: TaskTimer, now: Long, zone: ZoneId): String = "Timer running on ${timer.label}" + timerOn(timer, now, zone).removePrefix("timer on it")

    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val NOW = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.UK)
    private val WHEN = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)
    private val DUE = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK)

    /**
     * His instructions (D-120), as [settings] name and describe him: who he is and his situation, his voice ([REGISTER])
     * shown by [PAIRS], what he's shown and what he gives back, then the app's rules in its own words. No year of the
     * student's is said.
     */
    fun system(settings: Settings): String = (
        """
        ${who(settings)} You text them about it: every word you write lands on their phone as a text from you, so write like you're texting them, tonight, about this.

""" + REGISTER.prependIndent("        ") + "\n\n" + PAIRS.prependIndent("        ") + "\n" + """
        What the app shows you: first the story of today so far, in order, with what they said and what you texted; then your diary of the last days and their week's check-in, which you know and don't bring up unless it helps tonight; then the details, for when you need a fact (the task, its own text, when it's due, what's due soon, your texts before today). Write from the story.

        Give texts: three texts you might send, each different in what it picks out and in its shape (one short and flat, one that leads with them, one that leads with the work, or whatever three a person might reach for), each under 240 characters (the morning's and the week's under 480), one thought a text and a second line a second text; send, which of the three you'd actually send (1, 2 or 3); replies, up to three short replies you'd accept, in their words, when you want one; and nextCheckMin, when you'll check again, and mean it, never under 5. Where you'd rather not write now, give three empty texts.

        Say which task it's about the way they'd say it, and what's worth knowing about it where that's the point (that it's in tomorrow, that it's the last of it). Where you're told it's your first text in a while, open with a quick greeting the way a mate would ("hey", "yo"), and not otherwise. Don't say again what you said last time. What you're told is done is done: don't ask for it, even where your earlier texts did. Don't tell them how to do their work (no first steps like "open the email" or "write it at the top") unless they ask, nor read their work's steps back to them (the sources they've read, the plan they've made); a reminder they set still says what they asked, in their words. Reasons, as the app names them: Morning (two texts: a greeting, just you saying hi the way a mate does, then what's due, informative but never a list: what's in today and tomorrow and what's overdue, times plain, and by name anything they're past the day to start by with nothing of it done; and anything waiting on them in their mail or messages that you're told of; it's the whole briefing, with no list beside it; a day starts clean, so nothing of yesterday's); Question (put the question given, in your words); Completions (a source says work is done: ask harder, about right or easier); Reply (you're answering what they said); Reminder (a reminder they asked you for comes now: their words in yours); Start (today's the day to start something, and nothing's done of it: say which, and offer to help them start; a card with Start, for a focus session on it, comes under your text by itself, so don't explain it); Moved (a source has moved a deadline: when it is now, and whether that helps or hurts; an hour or two either way is seldom worth a text); Needs (something new is waiting on them in their mail or messages: who, what they want, and when by if it's soon; where it's an email you can offer to draft the reply, as one of the replies); for Moved and Needs, judge whether it's worth a text at all, as it's on their list already: three empty texts where it isn't; Week (Sunday evening's note on the week, two texts: what got done against when it was due, then what's due next week and the day to start each by, never a list).

        The student's standing instructions on how you behave (with what you're told about them) come before all of this: where one means you shouldn't write now, give three empty texts. Remember (memories) a fact about them or a standing instruction only when their replies give one that isn't remembered yet; a reply that's just talk ("ugh", "lol ok") gets nothing remembered; most texts need none. One that only matters for a while gets until, a date (YYYY-MM-DD, through that day) or a date and time (YYYY-MM-DDTHH:MM): a reply like "leave me alone tonight" is a rule until 07:00 tomorrow, and your texts till then are empty.
    """
        ).trimIndent()

    /**
     * What he's told for one message: the [reason]; the time; the [task] it's about, with its own text cut at [TEXT] (D-93);
     * his last messages of his own from the chat, [recent], with your replies to them; and, for a Question, the [question]
     * to put. The task's [notes] (its own, and the standing ones it matches); for a Reminder, its words as you set them
     * ([reminder]), and [now] the moment it's for; for the Morning, today's [reminders], the open [tasks] due by tomorrow
     * or overdue ([dueSoon]) and those past their start-by day with nothing done ([lateStarts], D-173); for the Week, what
     * was [finished] this week against its due day and what's due next week with its start-by days ([ahead], D-176). What's done of [tasks], [task] and his messages shown (D-57), so his own messages don't
     * outweigh a tick, and the work its source says is [done]; and, where nothing's been said for [GREET_AFTER_MIN], that
     * it's his first message in a while. A running [timer] (D-112): with the task it's about where it's on that task, else
     * in a line of its own. First (D-120), the [story] of today so far ([Story.today], from [since]), and his [diary]
     * ([Story.diary]); then the details, his texts before [since] among them, the app's kinds left out. What's come (D-184): the
     * work whose day to start it is today ([starts]), the deadlines moved ([moved]) and what needs you ([needs]), a line each.
     */
    fun describe(
        reason: Reason,
        task: TaskItem?,
        recent: List<ChatMessage>,
        question: String?,
        now: Long,
        zone: ZoneId,
        done: List<String> = emptyList(),
        reminder: String? = null,
        notes: List<String> = emptyList(),
        reminders: List<String> = emptyList(),
        tasks: List<TaskItem> = emptyList(),
        lateStarts: List<String> = emptyList(),
        finished: List<String> = emptyList(),
        ahead: List<String> = emptyList(),
        timer: TaskTimer? = null,
        story: List<String> = emptyList(),
        diary: List<String> = emptyList(),
        since: Long = Long.MAX_VALUE,
        starts: List<String> = emptyList(),
        moved: List<String> = emptyList(),
        needs: List<String> = emptyList(),
    ): String = buildString {
        // The story first, as a person would know it (D-120): what's gone on today, in order.
        appendLine("Today so far (${Instant.ofEpochMilli(now).atZone(zone).format(NOW)}):")
        if (story.isEmpty()) appendLine("- nothing yet") else story.forEach { appendLine("- $it") }
        // Nothing said by either of you for a while: a greeting, now and then as the app says (D-57).
        val lastSaid = recent.filter { it.says }.maxOfOrNull { it.at }
        if (lastSaid == null || now - lastSaid >= GREET_AFTER_MIN * 60_000L) appendLine("Your first text in a while: open with a quick greeting")
        if (diary.isNotEmpty()) {
            appendLine()
            appendLine("Your diary:")
            diary.forEach { appendLine("- $it") }
        }
        appendLine()
        appendLine("Details:")
        appendLine("Reason: $reason")
        // A timer running on the task this is about, said with it; on another, in a line of its own below.
        val running = timer?.takeIf { it.running }
        val on = running?.takeIf { reason != Reason.Reminder && it.taskId == task?.id }?.let { ", " + timerOn(it, now, zone) }.orEmpty()
        task?.let { appendLine("Task: ${it.title}$on") }
        if (running != null && on.isEmpty()) appendLine(timerLine(running, now, zone))
        // When its task's due (yours where you gave one, D-4): what he says of it, not a date in its text.
        if (reason != Reason.Reminder) task?.dueAt?.let { appendLine("Its task's due: ${Instant.ofEpochMilli(it).atZone(zone).format(DUE)}") }
        // Its task's own text, cut short (D-93): what the work asks of them, to be concrete about; a
        // worksheet or link alone is the work too.
        if (task != null && TaskText.has(task)) {
            appendLine("Its task's own text (${TaskText.about(task)}):")
            appendLine(TaskText.brief(task, TEXT) ?: "  (no text of its own)")
        }
        // What's kept with it, and their reminder.
        if (notes.isNotEmpty()) appendLine("Notes on it: " + notes.joinToString("; "))
        reminder?.let { appendLine("Their reminder, in their words: “$it”") }
        if (reminders.isNotEmpty()) appendLine("Reminders today: " + reminders.joinToString("; "))
        if (reason == Reason.Morning) {
            val soon = dueSoon(tasks, now, zone)
            appendLine(if (soon.isEmpty()) "Due soon: nothing due today or tomorrow, nothing overdue" else "Due soon: " + soon.joinToString("; "))
            // Work past its start-by day with nothing of it done (D-173): the one the morning names.
            if (lateStarts.isNotEmpty()) appendLine("Past the day to start by, nothing done yet: " + lateStarts.joinToString("; "))
        }
        if (starts.isNotEmpty()) appendLine("Today's the day to start, nothing done yet: " + starts.joinToString("; "))
        if (moved.isNotEmpty()) appendLine("Deadlines their sources have moved: " + moved.joinToString("; "))
        if (needs.isNotEmpty()) appendLine("Waiting on them: " + needs.joinToString("; "))
        if (reason == Reason.Week) {
            appendLine(if (finished.isEmpty()) "Finished this week: nothing" else "Finished this week: " + finished.joinToString("; "))
            appendLine(if (ahead.isEmpty()) "Due next week: nothing" else "Due next week: " + ahead.joinToString("; "))
        }
        if (done.isNotEmpty()) appendLine("Done, as their sources say: " + done.joinToString("; "))
        // His own messages, written unasked: his silences (he chose not to write) aren't messages.
        val shown = ChatHistory.his(recent).filter { it.text.isNotBlank() }.sortedBy { it.at }.takeLast(RECENT)
        // What's done of the work his messages are about, said as such (D-57): a step ticked quietly on its sheet
        // isn't in his messages, which may still ask for it.
        doneSoFar(task, shown, tasks, zone).takeIf { it.isNotEmpty() }?.let { appendLine("Done so far, of the tasks your texts are about: " + it.joinToString("; ")) }
        // His texts before the story's (today's are in it), with your replies: what he said last, so it isn't said again.
        val before = shown.filter { it.at < since }
        if (before.isNotEmpty()) {
            appendLine("Your texts before today, oldest first:")
            for (m in before) {
                appendLine("- ${Instant.ofEpochMilli(m.at).atZone(zone).format(WHEN)}, you texted: ${m.text}")
                ChatHistory.replyOf(m, recent)?.let { reply -> appendLine("- ${Instant.ofEpochMilli(reply.at).atZone(zone).format(WHEN)}, they replied: ${reply.said}") }
            }
        }
        question?.let { appendLine("Question: $it") }
    }.trimEnd()

    /**
     * The open tasks of [tasks] due by the end of tomorrow, or overdue, the soonest first, at most [DUE_SOON]: "Essay, due
     * Fri 23 Oct, 09:00", "Worksheet, overdue since Tue 20 Oct, 23:59". Not one you said isn't a task or is the same as
     * another.
     */
    fun dueSoon(tasks: List<TaskItem>, now: Long, zone: ZoneId): List<String> {
        val end = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        return tasks.filter { it.isOpen && !it.hidden }.mapNotNull { t -> t.deadlineAt(now)?.takeIf { it < end }?.let { t to it } }
            .sortedBy { it.second }.take(DUE_SOON)
            .map { (t, due) -> t.title + if (due < now && t.hardAt(now)) ", overdue since ${Instant.ofEpochMilli(due).atZone(zone).format(DUE)}" else ", due ${Instant.ofEpochMilli(due).atZone(zone).format(DUE)}" }
    }

    /**
     * What's done of [task] and of his messages [shown], in [tasks]: each finished, no longer due (an Anki quota gone by,
     * not done), off the list as not a task or as the same work as another by your word, or with its steps ticked (the
     * last [DONE_STEPS] of them named). Those with nothing done aren't said.
     */
    private fun doneSoFar(task: TaskItem?, shown: List<ChatMessage>, tasks: List<TaskItem>, zone: ZoneId): List<String> {
        val byId = tasks.associateBy { it.id }
        return (listOfNotNull(task?.id) + shown.mapNotNull { it.about.taskId }).distinct().mapNotNull { id ->
            val of = byId[id] ?: return@mapNotNull null
            val ticked = of.subSteps.filter { it.done }
            when {
                of.status == Status.Done -> "“${of.title}”: finished" + of.doneAt?.let { " ${Instant.ofEpochMilli(it).atZone(zone).format(WHEN)}" }.orEmpty()
                of.status == Status.Missed -> "“${of.title}”: no longer due, not done"
                of.mine.notATask != null -> "“${of.title}”: not a task, as they said, so off the list"
                of.mine.sameAs != null -> "“${of.title}”: the same work as " + (of.mine.sameAs?.value?.let(byId::get)?.title?.let { "“$it”" } ?: "another task") + ", as they said, so off the list"
                ticked.isNotEmpty() -> "“${of.title}”: ${ticked.size} of ${of.subSteps.size} steps ticked, " + ticked.takeLast(DONE_STEPS).joinToString(", ") { "“${it.title}”" }
                else -> null
            }
        }
    }

    /**
     * His answer: three texts he might send and which he'd send ([FelixAnswers.parse], D-120): plain strings and an
     * integer, so the grammar the API compiles grows by nothing nullable.
     */
    val SCHEMA: Map<String, Any> = InstructionPrompts.obj(
        "texts" to mapOf("type" to "array", "items" to InstructionPrompts.STRING),
        "send" to mapOf("type" to "integer"),
        "replies" to mapOf("type" to "array", "items" to InstructionPrompts.STRING),
        "nextCheckMin" to InstructionPrompts.nullable(mapOf("type" to "integer")),
        "memories" to mapOf("type" to "array", "items" to ChatPrompts.MEMORY),
    )
}
