package com.thomaswcode.decrastination.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Asking Claude (Q29), Felix (AI-24): one chat for everything you'd say about
 * your work. You write; he answers, asks when something's missing, and puts what he does on cards
 * ([Proposal]): everything is made at once, its card's Undo taking it back (D-60). Every word in his
 * name is a message here first, what he writes unasked among them (docs/spec/felix.md §The chat): this
 * is the live window of the conversation, kept in `chat.json`, and what's past it is in [ChatArchive].
 */
@Serializable
data class ChatState(
    val messages: List<ChatMessage> = emptyList(),
    /** When you last left the chat, or opened it from his notification: his messages after it are unread. */
    val readAt: Long = 0,
    /** His state between looks (LR-03): his next check, what he wrote ahead, what waits to be asked, the check-in's answers so far. */
    val felix: FelixState = FelixState(),
    /** The shape this is in ([com.thomaswcode.decrastination.data.Migration]): raised with each change of it. */
    val version: Int = 22,
) {
    /**
     * Your newest message still waiting for his answer: a message of his written since, unasked, doesn't
     * answer it, nor does a reply of yours taken with no call (a check-in's answer), which comes answered.
     */
    val unanswered: ChatMessage? get() = messages.lastOrNull { it.from == Speaker.You && it.answeredAt == null }
}

/** Who wrote a message: you, or Felix (the model writing as him), stored as "Claude", his name till 4.0.1. */
@Serializable
enum class Speaker {
    You,

    @SerialName("Claude")
    Felix,
}

/**
 * Why a message was written (docs/spec/felix.md §His messages): [Chat] for yours and his answers to you;
 * else why he wrote unasked: the morning, a reading's question, how the day's completions went, the week's
 * check-in; a reminder and a note of the app's; his note on the week (D-176); and what he speaks up
 * about (D-184): work whose day to start it has come, a deadline its source moved, something new that needs you; what a job on your PC
 * did ([Pc]), and a step of one asked of you ([Ask], D-190).
 */
@Serializable
enum class MessageKind { Chat, Morning, Question, Completions, CheckIn, Reminder, Note, Week, Start, Moved, Needs, Pc, Ask }

@Serializable
data class ChatMessage(
    val id: String,
    val from: Speaker,
    val text: String,
    val at: Long,
    /** What your message was written about: a task, an event or a day (from its page), or nothing in particular. His: what he wrote about. */
    val about: About = About(),
    /** Why it was written: a message of his written unasked has a kind of its own; yours answering his question (not a turn of the chat), its question's. */
    val kind: MessageKind = MessageKind.Chat,
    /** His, in the app's own words, with no call made (a check-in's question, the morning's list, how work went with Claude off). */
    val byApp: Boolean = false,
    /** The message this one answers: a reply from his notification, one of his chips, or a swipe or Reply on a message in the chat. */
    val replyTo: String? = null,
    /** His: when he said he'd look again. */
    val nextCheckAt: Long? = null,
    /** His Completions message's completions (LR-05): one of its three answers goes on each. */
    val asks: List<AssessLater> = emptyList(),
    /** His Reminder message's reminder: what its *Done* and snoozes act on. */
    val reminderId: String? = null,
    /** Claude's: what it would do, each on a card. */
    val proposals: List<Proposal> = emptyList(),
    /**
     * Yours: when Claude answered it; null while it waits. His question (a check-in's, a reading's, how
     * work went, a calendar event's): when it was answered, here or elsewhere, so it leaves his notification.
     */
    val answeredAt: Long? = null,
    /** Yours, while it waits: why (Claude off, resting, a failed call). Claude's: what it suggested that the app couldn't use. */
    val note: String? = null,
    /**
     * Yours: Claude answered it, but with nothing the app could use (it declined, was cut off, or
     * couldn't be read). Each try is paid for, so it's asked again only when you tap *Try again*,
     * never by itself.
     */
    val stuck: Boolean = false,
    /** Claude's: what it remembered or forgot with it (AI-21), each with what its Undo takes back. */
    val memoryEdits: List<MemoryEdit> = emptyList(),
    /**
     * Claude's: what its actions did (a step ticked or unticked, a task done, open again or deleted, a
     * setting set), each with its Undo; and what came of the answer with nothing to undo (a text read
     * in full, something not made), a line each.
     */
    val acts: List<Act> = emptyList(),
    /** Claude's: up to three short replies you might send next, in your words (AI-24, UI-06). */
    val suggestedReplies: List<String> = emptyList(),
    /** Claude's: what he searched the web for to answer it, and the pages the searches found, the first few. */
    val searched: List<String> = emptyList(),
    val sources: List<WebSource> = emptyList(),
    /**
     * His, as you rated it, holding it: "Up" or "Down", empty for none; what you wrote of it ([feedback]) and when
     * ([ratedAt], 0 for never). Read off the phone to tune his prompts; never sent to him.
     */
    val rating: String = "",
    val feedback: String = "",
    val ratedAt: Long = 0,
    /**
     * His, from a call: the texts he wrote beside it and didn't send (D-120), shown as you rate it, and the one of them
     * you'd rather he had sent ([preferred], empty for none). Read off the phone with your rating; never sent to him.
     */
    val unsent: List<String> = emptyList(),
    val preferred: String = "",
    /** Yours, the photos sent with it (6.8.0), by their hashes alone: a file each, the app's and the server's, let go once it's done with. */
    val photos: List<ChatPhoto> = emptyList(),
    /**
     * Files on the box (D-191): yours, sent with it, for him to read or the PC to have; his, a job on your PC's or an email's, to
     * download. Each kept a week there, its name kept here after.
     */
    val files: List<ChatFile> = emptyList(),
    /** His [MessageKind.Ask]: what a job on your PC asks of you, and your answer (D-190). */
    val ask: PcAsk? = null,
    /** His [MessageKind.Pc]: what the job did, a step each, and how each was let (D-190). */
    val steps: List<PcStep> = emptyList(),
) {
    /** Whether it says anything: words, or a photo of yours, which counts as words (6.8.0). */
    val says: Boolean get() = text.isNotBlank() || photos.isNotEmpty()

    /**
     * What it says where a message is its text alone (a notification's line, a quote, his story of the day, the record): each photo
     * "[photo]", with Felix's note of it where he's seen it, then its words (6.8.0).
     */
    val said: String get() = (photos.map { if (it.note.isBlank()) "[photo]" else "[photo: ${it.note}]" } + files.map { "[file: ${it.name}]" } + listOfNotNull(text.trim().takeIf { it.isNotEmpty() })).joinToString(" ")
}

/**
 * A file on the box (D-191): its [id] there, its [name], [size] in bytes and [type] (`application/pdf`), as Files lists it. It's kept a
 * week, or till it's deleted: a message keeps its name after.
 */
@Serializable
data class ChatFile(val id: String, val name: String, val size: Long = 0, val type: String = "")

/**
 * What a job on your PC asks of you (D-190): a [Kind.Step] it wants to take that its rules don't let by themselves (a delete, a command
 * that reads your keys), or whether a [Kind.Run] asked for before today still runs now the PC's on. [what] is the command or path in
 * full, or the job's brief; [keys] marks a command that would read your keys. Unanswered by [until], a step is denied and a run let go.
 */
@Serializable
data class PcAsk(
    val job: String,
    val kind: Kind,
    val what: String,
    /** The tool the step is of ("Bash", "Write"): empty for a run. */
    val tool: String = "",
    val keys: Boolean = false,
    val state: State = State.Waiting,
    val until: Long = 0,
    val answeredAt: Long? = null,
) {
    @Serializable
    enum class Kind { Step, Run }

    @Serializable
    enum class State { Waiting, Allowed, Denied, Unanswered }

    /** Whether it still waits for your answer at [now]. */
    fun waiting(now: Long): Boolean = state == State.Waiting && now < until

    companion object {
        /** How long a step waits for your answer: then it's denied (Q213). */
        const val STEP_MS = 5 * 60_000L
    }
}

/** A step a job on your PC took or tried (D-190): its [tool], the recorded command or path ([what]), and how it went ([how]). */
@Serializable
data class PcStep(val tool: String, val what: String, val how: How) {
    /** Its line under what the job said: how it went, its tool, and what was recorded. */
    val line: String
        get() = when (how) {
            How.Ran -> ""
            How.Allowed -> "You allowed: "
            How.Denied -> "You denied: "
            How.Blocked -> "Not let: "
        } + (if (tool.isEmpty()) "" else "$tool: ") + what

    @Serializable
    enum class How {
        /** Let by its rules (Claude Code's auto mode), and run. */
        Ran,

        /** Asked of you, and you allowed it. */
        Allowed,

        /** Asked of you, and you denied it, or didn't answer in time. */
        Denied,

        /** Refused by its rules: auto mode's check, or the worker's own. */
        Blocked,
    }
}

/**
 * A photo sent with a message of yours (6.8.0): its file's [hash] (`Photos.hashOf`), the name it's kept and sent under; whether it's
 * [kept] (*Delete after use* unticked), and Felix's [note] of what it is once he's seen it, shown in its place once it's gone.
 */
@Serializable
data class ChatPhoto(val hash: String, val kept: Boolean = false, val note: String = "") {
    /**
     * Whether its file's kept still at [now], [message] the one it came with: a ticked one's till the message is answered, a kept
     * one's a fortnight from when it was sent; neither past the fortnight, so one whose message is never answered goes too.
     */
    fun live(message: ChatMessage, now: Long): Boolean = now - message.at < KEPT_MS && (kept || message.answeredAt == null)

    companion object {
        /** How long a photo's file is kept at most, from when its message was sent: the owner's answer, 19 Nov. */
        const val KEPT_MS = 14 * 24 * 3_600_000L

        /** The most photos a message holds: proof of more pages is the photo check's own door. */
        const val MAX = 4
    }
}

/** A page a web search found ([ChatMessage.sources]): its title and where it is. */
@Serializable
data class WebSource(val title: String, val url: String)

/**
 * The conversation before the live window ([ChatState]), oldest first: every message kept for you to
 * read, never sent to the model, shown only on scrolling back. Kept in `chat-archive.json`.
 */
@Serializable
data class ChatArchive(
    val messages: List<ChatMessage> = emptyList(),
    /** The shape this is in ([com.thomaswcode.decrastination.data.Migration]): raised with each change of it. */
    val version: Int = 21,
)

/** The conversation read as a thread. Pure. */
object ChatHistory {
    /** How long after a message of his a message of yours with no [ChatMessage.replyTo] is taken as your reply to it. */
    const val REPLY_WITHIN_MS = 10 * 60_000L

    /** His own messages in [messages], written unasked (not his answers to you), as they were kept on record. */
    fun his(messages: List<ChatMessage>): List<ChatMessage> = messages.filter { it.from == Speaker.Felix && it.kind != MessageKind.Chat }

    /**
     * Your reply to [message], his, in [messages]: the message of yours that says it answers it
     * ([ChatMessage.replyTo]); or else the next of yours within [REPLY_WITHIN_MS] that answers nothing
     * else, where his [message] is the last of his with words before it. Never one [doneWith].
     */
    fun replyOf(message: ChatMessage, messages: List<ChatMessage>): ChatMessage? {
        messages.firstOrNull { it.from == Speaker.You && it.replyTo == message.id }?.let { return it }
        val next = messages.filter { it.from == Speaker.You && it.replyTo == null && !doneWith(it) && it.at > message.at && it.at - message.at <= REPLY_WITHIN_MS }.minByOrNull { it.at } ?: return null
        val lastOfHis = messages.filter { it.from == Speaker.Felix && it.text.isNotBlank() && it.at <= next.at }.maxByOrNull { it.at }
        return next.takeIf { lastOfHis?.id == message.id }
    }

    /**
     * Whether [message] is a reply of yours to his question read since as another instruction, and made (D-19): its
     * question's kind kept, no longer its reply, so his question waits for its answer again. Done with as said: neither
     * that question's answer nor a turn of the chat, so never sent to him as one.
     */
    fun doneWith(message: ChatMessage): Boolean = message.from == Speaker.You && message.kind != MessageKind.Chat && message.replyTo == null
}

/**
 * One thing Claude would do: add [task], a task of your own, or make [changes] (as an instruction
 * does). [made]: the task or instruction it made, once applied, so it can be undone.
 */
@Serializable
data class Proposal(
    val id: String,
    val task: OwnTask? = null,
    val changes: List<Change> = emptyList(),
    /**
     * [changes] in words as Claude proposed them, against the tasks as they were then: once made, a
     * task's estimate is the new one, or the task gone (a card undone), and the words would say so.
     */
    val lines: List<String> = emptyList(),
    val state: ProposalState = ProposalState.Proposed,
    /** Made as it was given (AI-24): a change to what exists, applied at once, Undo taking it back. */
    val instant: Boolean = false,
    val made: String? = null,
    /** Fingerprint of the task immediately after this card created it. An older card can't prove the task is unchanged. */
    val created: String? = null,
    /**
     * Your own tasks its changes were made on, by id, as they were before: what *Undo* puts back, as
     * no instruction holds those changes to take back.
     */
    val before: Map<String, OwnTask> = emptyMap(),
    /** Why applying it didn't work, if it didn't. */
    val note: String? = null,
    /** A task to show you (AI-14: the chat's open), by id: a card with its Open. */
    val open: String? = null,
    /** With [open]: a focus session offered on it (D-185), the card's Start beside its Open. Nothing starts till it's tapped. */
    val session: SessionOffer? = null,
    /**
     * The school calendar as it was before its days off and half-days went in (PL-16), and as they
     * left it: what *Undo* takes back, as no instruction holds them either.
     */
    val schoolBefore: SchoolCalendar? = null,
    val schoolAfter: SchoolCalendar? = null,
)

/**
 * A focus session offered on a task (D-185): on the step named as he was shown it, by its id where it had one and its title, or on
 * the whole task where both are empty. Where that step is now is looked for as Start is tapped ([stepIn]).
 */
@Serializable
data class SessionOffer(val stepId: String = "", val stepTitle: String = "") {
    /** The step's place in [task] now, while it's still to do; null for the whole task, or where the step's gone or done. */
    fun stepIn(task: TaskItem): Int? {
        if (stepId.isEmpty() && stepTitle.isEmpty()) return null
        val at = task.subSteps.indexOfFirst { stepId.isNotEmpty() && it.id == stepId }.takeIf { it >= 0 }
            ?: task.subSteps.indices.filter { task.subSteps[it].title == stepTitle }.singleOrNull()
        return at?.takeIf { !task.subSteps[it].done }
    }
}

/**
 * Something the chat does for you beyond a change (AI-14): a step of a task ticked, or a task shown;
 * a step unticked, a task of yours done, open again or deleted, and a setting about the work set (D-61),
 * [setting] to [value] ([FelixSettings]; [taskId] empty); a reminder set, moved or cancelled, and a note
 * added or deleted, the reminder's or the note's id its [value] ([taskId] its task's, or empty); a chat
 * photo kept with a task, its hash its [value]; what you said of your pace kept (D-186), its record's id its [value]; and a source asked to read, its name its [setting], the task asked about its [taskId] (G2: said, with no Undo). A step's
 * action names the step as he was shown it: its place then ([stepIndex]), its [stepTitle], and its [stepId]
 * where it had one, so it lands on that step, wherever it is now, or on none ([ChatActs.stepOf]).
 */
@Serializable
data class ChatAction(
    val type: Type,
    val taskId: String,
    val stepIndex: Int? = null,
    val setting: String? = null,
    val value: String? = null,
    val stepTitle: String? = null,
    val stepId: String? = null,
) {
    enum class Type { TickStep, Open, UntickStep, Done, Reopen, Delete, Setting, SetReminder, MoveReminder, CancelReminder, AddNote, DeleteNote, Sync, KeepPhoto, Pace }
}

/**
 * What one of the chat's actions did, said under its answer as [line], with what its Undo
 * needs: the [action]; the task as it was before it ([was]: deleted, or finished before it was
 * opened again), and the cards that had added a deleted one ([cards], "message|card"); a setting's
 * value before and after ([before], [after]); how a step was ticked ([after]); a reminder before it was moved ([reminder]). [undone]
 * once Undo has taken it back. With no [action],
 * a line saying what came of the answer, with nothing to undo; a [problem] where something wasn't
 * made or looked up.
 */
@Serializable
data class Act(
    val line: String,
    val action: ChatAction? = null,
    val was: TaskItem? = null,
    val cards: List<String> = emptyList(),
    val before: String? = null,
    val after: String? = null,
    val undone: Boolean = false,
    val problem: Boolean = false,
    /** A reminder as it was before a move ([ChatAction.Type.MoveReminder]): the due and words its Undo puts back. */
    val reminder: Reminder? = null,
) {
    companion object {
        /** How a [problem]'s line starts where a card of the answer couldn't be made, and where a search he asked for wasn't looked up: each said apart in the message's label ([ChatSummary.line]). */
        const val NOT_MADE = "Not made: "
        const val NOT_LOOKED_UP = "Not looked up: "

        /** How a [problem]'s line starts where he asked for more after the last round a message has. */
        const val NOT_BROUGHT = "Not brought: "
    }
}

/**
 * What's said under a message of his, folded behind a chevron at its bubble's corner, and the label that
 * says it in a line (docs/spec/felix.md §The chat). Pure.
 */
object ChatSummary {
    /**
     * Whether [message] has anything under its words to fold (Q4: A): its cards but a task to open (the
     * point of a message that shows you one), what it did and said of it, what it remembered, what was
     * searched and found. A message that's just talk has none: no chevron, no label. What was left out is
     * in the chat itself (6.10.1).
     */
    fun folds(message: ChatMessage): Boolean =
        message.proposals.any { it.open == null } || message.acts.isNotEmpty() || message.memoryEdits.isNotEmpty() ||
            message.searched.isNotEmpty() || message.sources.isNotEmpty() || message.steps.isNotEmpty()

    /**
     * How many things folded under [message] went wrong (Q5: A): a card not made, a search not looked up;
     * and a card from before everything was made as it came whose making failed, said only on it. Any, and
     * its chevron is red.
     */
    fun problems(message: ChatMessage): Int = message.acts.count { it.problem } + failedBefore(message)

    /** Cards from before everything was made as it came whose making failed: their note says why, with no line of their own. */
    private fun failedBefore(message: ChatMessage): Int =
        message.proposals.count { !it.instant && it.open == null && it.note != null && it.state != ProposalState.Applied }

    /** A label's words: what he did ([did], "Changes: 2 · Remembered · Searched") and what went wrong ([wrong], in red, "1 not made"), each part only where it applies. */
    data class Line(val did: String, val wrong: String) {
        val isEmpty: Boolean get() = did.isEmpty() && wrong.isEmpty()
    }

    /**
     * [message]'s label (Q5: A): "Changes" counting what he made that still stands, each one thing he
     * did (a change, a task added, an action: a step ticked, a setting); "Remembered" where he
     * remembered or forgot something; "Searched" where he looked something up; and what wasn't made,
     * looked up or used.
     */
    fun line(message: ChatMessage): Line {
        val made = message.proposals.filter { it.open == null && it.state == ProposalState.Applied }.sumOf { if (it.task != null) 1 else it.changes.size }
        val changes = made + message.acts.count { it.action != null && !it.undone }
        val notMade = message.acts.count { it.problem && it.line.startsWith(Act.NOT_MADE) } + failedBefore(message)
        return Line(
            listOfNotNull(
                "Changes: $changes".takeIf { changes > 0 },
                "Remembered".takeIf { message.memoryEdits.any { !it.undone } },
                "Searched".takeIf { message.searched.isNotEmpty() },
                // What a job on your PC did (D-190), its steps folded.
                "Steps: ${message.steps.size}".takeIf { message.steps.isNotEmpty() },
            ).joinToString(" · "),
            listOfNotNull(
                "$notMade not made".takeIf { notMade > 0 },
                "not looked up".takeIf { message.acts.any { it.problem && it.line.startsWith(Act.NOT_LOOKED_UP) } },
                "not brought".takeIf { message.acts.any { it.problem && it.line.startsWith(Act.NOT_BROUGHT) } },
            ).joinToString(" · "),
        )
    }
}

@Serializable
enum class ProposalState { Proposed, Applied, Discarded }

/** Whether the chat's actions can still be taken back, as their Undo shows and makes them. Pure. */
object ChatActs {

    /**
     * Whether [act] can still be taken back, with [tasks], [settings], the chat's [messages] and Felix's
     * [notes] and [reminders] as they are, [messageId] the message holding it (where known: an act can read
     * the same as an earlier one), at [now] (where given, a reminder brought back is one that would still come, its
     * task gone by its source's last read, [readAt]): a step ticked still done (one of yours, or one done by its tick, it finished, too); one unticked still to do;
     * a task done still done; one opened again still as that left it ([asReopened]); one deleted
     * still gone, and none of the cards that had added it made again since (Redo makes it anew); a
     * setting still as it was set; a reminder set or moved still unsent, not snoozed nor cancelled, and
     * not moved again since; one cancelled still cancelled, with room for it among those still to come; a
     * note added still there; one deleted still deleted, and kept, with room for it on its task; a chat photo kept
     * with a task while the task has it still.
     */
    fun canUndo(act: Act, tasks: List<TaskItem>, settings: Settings, messages: List<ChatMessage>, notes: List<Note> = emptyList(), reminders: List<Reminder> = emptyList(), messageId: String? = null, now: Long? = null, finishing: Set<String> = emptySet(), readAt: (Source) -> Long? = { null }): Boolean {
        if (act.undone) return false
        val a = act.action ?: return false
        val task = tasks.firstOrNull { it.id == a.taskId }
        val at = task?.let { stepOf(act, it) }
        val step = at?.let { task.subSteps[it] }
        val reminder = reminders.firstOrNull { it.id == a.value }
        val note = notes.firstOrNull { it.id == a.value }
        return when (a.type) {
            ChatAction.Type.Open -> false
            ChatAction.Type.TickStep -> task != null && step?.done == true && (task.isOpen || task.source == Source.Own || task.tickDone) && tickedBy(act, step)
            ChatAction.Type.UntickStep -> task?.isOpen == true && step?.done == false
            // A starred email's finish while it, the act's own ([Act.after]), stands in the journal ([finishing], by id),
            // its task here or not (a backup restored brings back the receipt, but no read brings back an email unstarred).
            ChatAction.Type.Done -> if (task?.source == Source.Gmail || task == null) act.after != null && act.after in finishing else task?.isOpen == false && (task.source == Source.Own || task.tickDone)
            ChatAction.Type.Reopen -> task != null && act.was != null && asReopened(task, act.was)
            ChatAction.Type.Delete -> act.was != null && task == null && !redone(act.cards, messages)
            ChatAction.Type.Setting -> act.before != null && FelixSettings.field(a.setting.orEmpty())?.get(settings) == act.after
            ChatAction.Type.SetReminder -> reminder != null && Reminders.unsent(reminder) && !movedSince(act, messages, messageId)
            ChatAction.Type.MoveReminder -> reminder != null && act.reminder != null && Reminders.unsent(reminder) && !movedSince(act, messages, messageId) &&
                comes(reminder.copy(text = act.reminder.text, due = act.reminder.due, taskId = act.reminder.taskId), tasks, now, readAt)
            // Brought back only where there's room for it: not past the reminders still to come, nor a task's notes, kept.
            ChatAction.Type.CancelReminder -> reminder?.cancelledAt != null && reminders.count(Reminders::pending) < Reminders.MAX_PENDING && comes(reminder.copy(cancelledAt = null), tasks, now, readAt)
            ChatAction.Type.AddNote -> note != null && note.deletedAt == null
            ChatAction.Type.DeleteNote -> note?.deletedAt != null && Notes.hasRoom(note, notes)
            ChatAction.Type.Sync -> false
            // What you said of your pace: taken back by its record's id, whatever's been learned since.
            ChatAction.Type.Pace -> a.value != null
            // A chat photo kept with a task (6.8.0): while the task has that photo still, the one before it goes back.
            ChatAction.Type.KeepPhoto -> act.was != null && task?.photo?.hash == a.value
        }
    }

    /** Whether [r], brought back, would still come at [now]: not let go at once, its task finished, gone or with no deadline ([Reminders.letGo]). */
    private fun comes(r: Reminder, tasks: List<TaskItem>, now: Long?, readAt: (Source) -> Long?): Boolean = now == null || Reminders.letGo(listOf(r), tasks.associateBy { it.id }, now, readAt).isEmpty()

    /**
     * Whether [step] is still done by [act]'s tick ([Act.after]): by hand while the step's still ticked by hand, which a
     * later tick by hand looks the same as (a step keeps no time of its tick), and is taken back with it. An act from before
     * this says nothing, and is as before; one that kept a slot (before 7.0.0) can't be taken back.
     */
    fun tickedBy(act: Act, step: SubStep): Boolean = when (act.after) {
        null -> true
        TICKED_BY_HAND -> step.byHand
        else -> false
    }

    /** A tick's [Act.after] where it was by hand, not a keep of its piece ([tickedBy]). */
    const val TICKED_BY_HAND = "hand"

    /**
     * Where the step [act] names is in [task] now: by its id where it had one and still has it, else by its title, at
     * its old place or, moved, the only one of that title; null where it's gone or can't be told, so nothing's done to
     * another step that took its place. An act from before steps were named (4.9.4) names its place alone: that place,
     * only while its step is the one its line says.
     */
    fun stepOf(act: Act, task: TaskItem): Int? {
        val a = act.action ?: return null
        val i = a.stepIndex ?: return null
        val steps = task.subSteps
        if (a.stepTitle == null && a.stepId == null) {
            val step = steps.getOrNull(i) ?: return null
            return i.takeIf { act.line.startsWith("Ticked: ${step.title}, of ") || act.line.startsWith("To do again: ${step.title}, of ") }
        }
        a.stepId?.let { id -> steps.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { return it } }
        val title = a.stepTitle ?: return null
        if (steps.getOrNull(i)?.title == title) return i
        return steps.indices.filter { steps[it].title == title }.singleOrNull()
    }

    /**
     * Whether a message after the one holding [act] in [messages] ([messageId], else the first holding one
     * like it) moves its reminder again, by an act not undone: taking [act] back then would put back a time or
     * words since changed.
     */
    private fun movedSince(act: Act, messages: List<ChatMessage>, messageId: String? = null): Boolean {
        val id = act.action?.value ?: return false
        val at = messageId?.let { m -> messages.indexOfFirst { it.id == m } } ?: messages.indexOfFirst { act in it.acts }
        if (at < 0) return false
        return messages.drop(at + 1).any { m -> m.acts.any { it.action?.type == ChatAction.Type.MoveReminder && it.action.value == id && !it.undone } }
    }

    /**
     * The ids that an act in [messages] not undone can still bring back: a deleted note's, a cancelled
     * reminder's, and a deleted task's (its act keeps the task). What they name is kept while they can
     * ([Notes.prune], [Reminders.prune]).
     */
    fun held(messages: List<ChatMessage>): Set<String> = messages.flatMap { it.acts }.filter { !it.undone }.mapNotNullTo(HashSet()) { act ->
        val a = act.action ?: return@mapNotNullTo null
        when (a.type) {
            ChatAction.Type.DeleteNote, ChatAction.Type.CancelReminder -> a.value
            // A deleted task while its act stands, the card that had added it made again too: that card's Undo
            // brings the delete's back.
            ChatAction.Type.Delete -> a.taskId.takeIf { act.was != null }
            else -> null
        }
    }

    /**
     * Whether [task] is as opening [was] again left it ([OwnTaskRules.reopened]): open, its steps' marks
     * and its minutes worked unchanged. Anything done on it since stands, and the Undo is gone.
     */
    fun asReopened(task: TaskItem, was: TaskItem): Boolean {
        val left = OwnTaskRules.reopened(was)
        return task.isOpen && task.subSteps == left.subSteps && task.workedMin == left.workedMin
    }

    /** Whether any of [cards] ("message|card") is made again (added): a deleted task's Undo would then make a second. */
    fun redone(cards: List<String>, messages: List<ChatMessage>): Boolean = cards.any { key ->
        val (message, card) = key.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        messages.firstOrNull { it.id == message }?.proposals?.firstOrNull { it.id == card }?.state == ProposalState.Applied
    }
}
