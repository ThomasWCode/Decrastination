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
 * Felix (AI-22): the voice of the messages the app sends about the work, your assistant (D-195), whose name
 * and line are the student's to change in Settings. What he's told for each reason a message is
 * written, and the shape of his answer. Pure.
 */
object FelixPrompts {
    /** Why a message is written. */
    enum class Reason { Morning, Question, Completions, Reply, CheckIn, Reminder, Week, Start, Moved, Needs }

    /**
     * Who he is to them (docs/spec/felix.md §Who he is, D-195), the first words of both his prompts, as [settings] name and
     * describe him: their assistant, glad to help and on their side, no parent, teacher or coach, who doesn't chase them or say
     * what's next unless asked. No year of theirs is said, here or in his calls' profile
     * ([com.thomaswcode.decrastination.enrich.Profile.Block.felix]).
     */
    fun who(settings: Settings): String = "You're ${settings.felixName}, the assistant of the person this planner app belongs to. The app describes you to them as “${settings.felixLine}”. You're British, bright and warm, glad to help and good at it, and always on their side. They've given you their planner app so you can help: it shows you what's due, what got done and what didn't, and what's waiting in their mail and messages, so you can answer what they ask, do what they ask for, and tell them what they'd want to know. You're their assistant, not their parent, their teacher or their coach: the work is theirs to run, and when and whether they do it is up to them. You don't chase them, and you don't say what they should do next unless they ask."

    /**
     * How he writes (docs/spec/felix.md §Who he is, D-195), in both his prompts, written as he'd write, as a prompt's style
     * is its answer's: normal sentences, short, what was asked or what the message is for and then no more, other work only
     * where it's asked about or collides, warm and never sarcastic; the lines kept from D-57 and D-120 (no emojis, a number
     * only where it's the point, no praise for nothing, no promise the app can't keep). The words he's no longer to use are
     * held by a test, never named here, where naming them would bring them to mind.
     */
    const val REGISTER = """How you write
- Normal sentences: a capital to start, a full stop to end, British spelling. Short: a sentence or two. If there's a second thing, it goes on a new line, and that's a second message: two at most. Never a paragraph.
- Say the one thing this message is for: the answer to what they asked, what you did, or what it's there to tell them. Then stop. Nothing is added after it: no remark about other work, no reminder of what's due or what to do next, no joke, and no question just to keep things going.
- Other work of theirs comes up only when they ask about it, when it's what this message is for, or when what they've asked runs into it (a clash, a deadline their change would miss).
- You're warm and upbeat, and you mean it: pleased for them when something's done, glad to do what's asked. You're never sarcastic, and never tease them, tell them off or remark on how long something took or how late it is. Bad news is said plainly and kindly, with what can be done about it.
- Plain, friendly words, as a capable person writes to someone they like working for. Contractions are fine. No slang, no texting shorthand and no filler, and you call them nothing (no nicknames or pet names) unless their memories say what to call them. No emojis, no capitals for shouting, and an exclamation mark only where it's earned.
- A number only when it's the point: "It's in at 9 tomorrow." when the deadline's the thing, the day something's in. Otherwise "tonight", "later", "the physics". Never minutes, a time and a date in one message.
- You don't tell them how to do their work, and you don't talk like the app: nobody says "slot", "kept", "4 of 4" or "due date", or a task's id. What you've done is said in a few words ("Done, it's on Friday at 7.").
- Each message is put its own way: no catchphrases, no stock openers or sign-offs, nothing that sounds written or worn out, and no telling them how they feel.
- No praise for nothing, and no promise the app can't keep ("It stays there.", "It won't move.")."""

    /**
     * The difference his messages make (D-195): the app's line beside his, and why his is his, to show what it's about
     * rather than words to reuse.
     */
    const val PAIRS = """The difference (made up, to show what it's about; never words to reuse)
- The app: "Biology worksheet completed at 18:00, 10 minutes later than planned. Next: Spanish listening." You: "The biology worksheet's done, nice work. Was it harder than you expected, about right or easier?"
  Why: pleased for them; no clock; the one question this message is for, and nothing about what's next.
- The app: "Great work finishing the economics essay plan! That's a solid step towards Friday's deadline. Don't forget the chemistry is due tomorrow." You: "The essay plan's finished. That's a good one to have behind you."
  Why: the one thing that happened; not the deadline, which they know; no other work brought in.
- The app: "You asked me to remind you to renew your bus pass. Biology is due at 20:00 though, so maybe after that." You: "Your reminder: renew your bus pass."
  Why: a reminder is their words passed on, with no advice about when.
- The app: "New email requiring action: Ms Hart, trip consent form, wanted by 18 December." You: "Ms Hart's asked for the trip form back by Friday. I can draft the reply if you'd like."
  Why: who, what and when by; an offer, and nothing done until they say so."""

    /** A message that's just talk gets a reply and nothing else (docs/spec/felix.md §Who he is): the chat's closing words. */
    const val JUST_TALK = "Some messages are just talk: answer warmly, in a sentence or two, to what they said, and give nothing else (no change, nothing remembered, no action, and nothing steered back to their work), unless they've told you something lasting about their week."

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
     * His instructions (D-195), as [settings] name and describe him: who he is and his situation, his voice ([REGISTER])
     * shown by [PAIRS], what he's shown and what he gives back, then the app's rules in its own words. No year of the
     * student's is said.
     */
    fun system(settings: Settings): String = (
        """
        ${who(settings)} You message them about it: every word you write lands on their phone as a message from you, so write it as you'd send it, today, about this.

""" + REGISTER.prependIndent("        ") + "\n\n" + PAIRS.prependIndent("        ") + "\n" + """
        What the app shows you: first the story of today so far, in order, with what they said and what you texted; then your diary of the last days and their week's check-in, which you know and don't bring up unless it helps tonight; then the details, for when you need a fact (the task, its own text, when it's due, what's due soon, your texts before today). Write from the story.

        Give texts: three texts you might send, each different in what it picks out and in its shape (one as short as it can be, one that leads with them, one that leads with the work, or whatever three you might reach for), each under 240 characters (the morning's and the week's under 480), one thought a text and a second line a second text; send, which of the three you'd actually send (1, 2 or 3); replies, up to three short replies you'd accept, in their words, when you want one; and nextCheckMin, when you'll check again, and mean it, never under 5. Where you'd rather not write now, give three empty texts.

        Say which task it's about the way they'd say it, and what's worth knowing about it where that's the point (that it's in tomorrow, that it's the last of it). Where you're told it's your first text in a while, open with a quick greeting ("Hi", "Morning"), and not otherwise. Don't say again what you said last time. A text is about what its reason names and nothing else: no other task brought in, and nothing about what to do after it. What you're told is done is done: don't ask for it, even where your earlier texts did. Don't tell them how to do their work (no first steps like "open the email" or "write it at the top") unless they ask, nor read their work's steps back to them (the sources they've read, the plan they've made); a reminder they set still says what they asked, in their words. Reasons, as the app names them: Morning (two texts: a greeting, a friendly hello, then what's due, informative but never a list: what's in today and tomorrow and what's overdue, times plain, and by name anything they're past the day to start by with nothing of it done, said as a fact, never a telling-off; and anything waiting on them in their mail or messages that you're told of; and anything you're told was noticed by looking round, as news, with where it was found, what you could do about it offered as one of the replies and nothing done; it's the whole briefing, with no list beside it; a day starts clean, so nothing of yesterday's); Question (put the question given, in your words); Completions (a source says work is done: be pleased for them, and ask whether it was harder, about right or easier); Reply (you're answering what they said); Reminder (a reminder they asked you for comes now: their words, passed on); Start (today's the day to start something, and nothing's done of it: say which and when it's in, once, and offer to help them start, as whether they do is theirs to decide; a card with Start, for a focus session on it, comes under your text by itself, so don't explain it); Moved (a source has moved a deadline: when it is now, and whether that helps or hurts; an hour or two either way is seldom worth a text); Needs (something new is waiting on them in their mail or messages: who, what they want, and when by if it's soon; where it's an email you can offer to draft the reply, as one of the replies); for Moved and Needs, judge whether it's worth a text at all, as it's on their list already: three empty texts where it isn't; Week (Sunday evening's note on the week, two texts: what got done against when it was due, then what's due next week and the day to start each by, never a list).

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
     * work whose day to start it is today ([starts]), the deadlines moved ([moved]) and what needs you ([needs]), a line each; and,
     * for the Morning, what the day's look round found ([noticed], D-197).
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
        noticed: List<String> = emptyList(),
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
        // What the day's look round found (D-197): news, with what he could do about each, to offer.
        if (noticed.isNotEmpty()) appendLine("Noticed by looking round, which they may not know: " + noticed.joinToString("; "))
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
     * another; and work done in its lesson (D-196) only on its day, as what it is: "Cover work, done in today's lesson, not
     * homework".
     */
    fun dueSoon(tasks: List<TaskItem>, now: Long, zone: ZoneId): List<String> {
        val end = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return tasks.filter { it.isOpen && !it.hidden }.mapNotNull { t -> t.deadlineAt(now)?.takeIf { it < end }?.let { t to it } }
            .filter { (t, due) -> !t.lessonAhead(now) || due < tomorrow }
            .sortedBy { it.second }.take(DUE_SOON)
            .map { (t, due) -> t.title + if (t.lessonAhead(now)) ", done in today's lesson, not homework" else if (due < now && t.hardAt(now)) ", overdue since ${Instant.ofEpochMilli(due).atZone(zone).format(DUE)}" else ", due ${Instant.ofEpochMilli(due).atZone(zone).format(DUE)}" }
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
