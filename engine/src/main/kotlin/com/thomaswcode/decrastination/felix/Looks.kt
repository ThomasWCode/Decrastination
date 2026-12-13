package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.ChatState
import com.thomaswcode.decrastination.core.FelixAnswer
import com.thomaswcode.decrastination.core.FelixEvent
import com.thomaswcode.decrastination.core.FelixRetry
import com.thomaswcode.decrastination.core.Given
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.MemoryEdit
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Notes
import com.thomaswcode.decrastination.core.Proposal
import com.thomaswcode.decrastination.core.Reminder
import com.thomaswcode.decrastination.core.Reminders
import com.thomaswcode.decrastination.core.SessionOffer
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.TOLD_MS
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.FelixStore
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.enrich.Called
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.enrich.ModelCalls
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Profile
import com.thomaswcode.decrastination.learn.Assessment
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.ui.Format
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Felix (LR-03): looks for a reason to write ([FelixRules]) at the check he set, at his look's alarm and on the focus
 * service's half-minute tick; writes through the model (AI-22) when there is one,
 * and sends it with its replies (AI-24) through his [outbox], so it's in the chat first and his
 * notification after. Cheap when there's none: the rules are pure, and the model is asked only for a
 * message. Its looks write nothing while Claude is off; your reminders still go, in your words
 * ([sweepReminders]). Built like [Focus]: its stores, the clock and small callbacks
 * in its constructor, so it's tested on temporary stores.
 */
class Looks(
    private val tasks: JsonStore<TaskState>,
    private val settings: JsonStore<Settings>,
    private val log: JsonStore<ActivityLog>,
    /** The chat: his messages, and his state between looks ([ChatState.felix]). */
    private val chat: JsonStore<ChatState>,
    /** His notes and reminders: the reminders delivered as they come, and written for just before. */
    private val felix: JsonStore<FelixStore>,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    private val gateway: ModelGateway,
    private val focus: Focus,
    private val ports: FelixPorts,
    private val outbox: Outbox,
    /** Who the student is, as every call sends it ([Conversation.profile]). */
    private val profile: (Long) -> Profile.Block,
    /** What he remembered, kept ([Conversation.remember]). */
    private val remember: suspend (List<Given>) -> List<MemoryEdit>,
    /** Your answer to his question about a task, as an instruction on it, read by Claude shown the question ([com.thomaswcode.decrastination.tasks.Instructions.addInstruction]). */
    private val addInstruction: suspend (text: String, about: About, answer: Boolean, question: String?) -> String,
    /** How a completion went, on record ([com.thomaswcode.decrastination.learn.Learning.recordAssessment]). */
    private val assess: suspend (taskId: String, doneAt: Long, answer: String) -> Unit,
    /** A change of his under a message of his made at once, as the chat's are ([Conversation.applyProposal]). */
    private val applyProposal: suspend (messageId: String, proposalId: String) -> Unit,
    /** Waits till no command's open, on the server, where one can be rolled back: what a call's for then stands. */
    private val settled: suspend () -> Unit = {},
    /**
     * Whether the server writes Felix's looks, mornings and reminders' words, the phone keeping in step by commands (D-142): none
     * written here then, and nothing asked of Claude. A reminder whose words are written still comes here at its time ([sweepReminders]).
     */
    private val byServer: () -> Boolean = { false },
    /** What's learned of your pace: the start-by days he's told go by it (D-173). */
    private val calibration: () -> Calibration = { Calibration() },
    /** What's waiting on you (D-178): what's new of it he may speak up about (D-184). */
    private val needs: () -> NeedsState = { NeedsState() },
    /** Whether a day's a school day: when the work to start is said goes by it (Q209). */
    private val schoolDay: (LocalDate) -> Boolean = { it.dayOfWeek.value <= 5 },
    /** What today's look round found (D-197, [LookRound.found]), for his morning to tell. */
    private val noticed: (Long) -> List<String> = { emptyList() },
) {
    /** One look at a time: a check while one writes is covered by it. */
    private val writing = Mutex()

    /** Something done on [taskIds] (LR-03): opened, or studied in AnkiDroid. A tick or a photo is on record already. */
    suspend fun noteActivity(taskIds: Collection<String>, now: Long = clock.now()) {
        if (taskIds.isEmpty()) return
        chat.update { it.copy(felix = it.felix.withActivity(taskIds, now)) }
    }

    /** Writes if there's a reason to now, then sets his next look. Writing already, he looks again in a minute. */
    suspend fun check(now: Long = clock.now()) {
        if (byServer()) return
        if (!writing.tryLock()) {
            ports.armLook(now + BUSY_RETRY_MS)
            return
        }
        try {
            // Reminders gone by first, Claude on or off: they're yours, and never nothing.
            sweepReminders(now)
            letGo(now)
            due(now)?.let { write(it, now) }
            writeReminders(now)
            arm(now)
        } finally {
            writing.unlock()
        }
    }

    /** New items that need you, [opened] by a read (D-184): waiting for him to speak up about, but those you've told him to leave. */
    suspend fun needsOpened(opened: List<Need>, now: Long = clock.now()) {
        if (byServer()) return
        val told = opened.filterNot { NeedRules.left(it, settings.value.felixLeaves) }
        if (told.isEmpty()) return
        chat.update { s -> s.copy(felix = told.fold(s.felix) { f, need -> f.withEvent(FelixEvent(FelixEvent.Kind.Needs, need.key, now)) }) }
    }

    /**
     * Deadlines their source has [moved], each with when it was due before (D-184): waiting for him to speak up about. Not Power
     * Planner's, whose dates are yours to move, nor AnkiDroid's, which come round; nor one he's asked a source to read about, which is
     * said by itself ([watched], [Conversation.afterSync]).
     */
    suspend fun deadlinesMoved(moved: List<Pair<TaskItem, Long>>, watched: (String) -> Boolean, now: Long = clock.now()) {
        if (byServer()) return
        val told = moved.filter { (task, _) -> task.source != Source.PowerPlanner && task.source != Source.Anki && !task.hidden && !watched(task.id) }
        if (told.isEmpty()) return
        chat.update { s -> s.copy(felix = told.fold(s.felix) { f, (task, was) -> f.withEvent(FelixEvent(FelixEvent.Kind.Moved, task.id, now, was)) }) }
    }

    /** Whether [event] is still so at [now], and lately enough to say: its item open and its sender not one he's to leave, or its task open and due another time than it was. */
    private fun stands(event: FelixEvent, now: Long): Boolean = event.at > now - EVENT_KEPT_MS && when (event.kind) {
        FelixEvent.Kind.Needs -> needs().needs.any { it.key == event.ref && it.open && !NeedRules.left(it, settings.value.felixLeaves) }
        FelixEvent.Kind.Moved -> tasks.value.tasks.any { it.id == event.ref && it.isOpen && !it.hidden && it.dueAt != null && it.dueAt != event.was }
    }

    /** What's come that's no longer so let go (D-184), unsaid. */
    private suspend fun letGo(now: Long) {
        if (chat.value.felix.events.all { stands(it, now) }) return
        chat.update { s -> s.copy(felix = s.felix.copy(events = s.felix.events.filter { stands(it, now) })) }
    }

    /** What's come that he may speak up about now (D-184): what's still so, none he's been told of within the day. */
    private fun come(now: Long): FelixRules.Come {
        val state = chat.value.felix
        return FelixRules.Come(
            starts = WeekNote.startsToday(tasks.value.tasks, calibration(), now, clock.zone()),
            startFrom = if (schoolDay(today(now))) FelixRules.START_SCHOOL_MIN else FelixRules.START_OTHER_MIN,
            events = state.events.filter { stands(it, now) && (state.told[it.key] ?: 0) <= now - TOLD_MS },
            working = focus.timer?.let { it.running && it.leftMin(now) > 0 } == true,
        )
    }

    /** What [events] say as he's told them, the deadlines moved apart from what needs you. */
    private fun lines(events: List<FelixEvent>, now: Long): Pair<List<String>, List<String>> {
        val byId = tasks.value.tasks.associateBy { it.id }
        val items = needs().needs.associateBy { it.key }
        val moved = events.filter { it.kind == FelixEvent.Kind.Moved }.mapNotNull { e -> byId[e.ref]?.let { t -> e.was?.let { WeekNote.moved(t, it, now, clock.zone()) } } }
        return moved to events.filter { it.kind == FelixEvent.Kind.Needs }.mapNotNull { e -> items[e.ref]?.let(WeekNote::need) }
    }

    /** Held while reminders are delivered, so each is sent once: its alarm, his looks and a start can come together. */
    private val sweeping = Mutex()

    /**
     * Your reminders as they come (docs/spec/felix.md §His messages): each one
     * whose moment has come by [now] delivered as his message, kind Reminder, about its task, with its
     * replies (*Done* and two snoozes), through his outbox, so it's in the chat and on his notification,
     * whatever the hour (D-100); one gone by more than [Reminders.LATE_MS] (the phone off) marked late.
     * His words asked for its moment, with nothing said since, where it's on time; else, where he can be
     * asked, his words asked for afresh as work of its own ([remindNow], [FelixPorts.remindLater]), and it
     * goes once they're kept: a call can take longer than an alarm's receiver or a plan's hooks are given,
     * so this makes none. Else yours as you set them, the app's ([FelixWords.reminder]). One whose task
     * closed before it came is let go first, said in a note of his in the app's words. At its alarm, at each
     * of his looks, and at a start. Whether one waits for his words so; [askLater] false where the caller asks for them
     * itself ([remindNow]).
     */
    suspend fun sweepReminders(now: Long = clock.now(), askLater: Boolean = true): Boolean = sweeping.withLock {
        if (felix.value.reminders.none { Reminders.pending(it) || it.letGoAt != null }) return@withLock false
        val tasks = this.tasks.value.tasks.associateBy { it.id }
        // What was said before this sweep: what it says itself (a let-go, another reminder) doesn't make a reminder's words out of date.
        val said = lastSaid()
        for (r in Reminders.letGo(felix.value.reminders, tasks, now) { s -> this.tasks.value.status(s).lastSuccessAt }) {
            val task = r.taskId?.let(tasks::get)
            val why = when {
                task == null -> "is no longer listed"
                !task.isOpen -> "is done"
                else -> "has no due date now"
            }
            // Said first, under an id of its own, then marked: a failure between leaves it to be let go again, its
            // message replacing itself, rather than gone with nothing said.
            outbox.send(ChatMessage("letgo-${r.id}", Speaker.Felix, FelixWords.letGo(r.text, task?.title ?: "its task", why), now, About(taskId = r.taskId, taskTitle = task?.title), kind = MessageKind.Note, byApp = true))
            // Only as it was let go: one moved meanwhile is another moment's, to come then.
            felix.update { s -> s.copy(reminders = s.reminders.map { if (it.id == r.id && it.undrafted() == r.undrafted() && Reminders.unsent(it)) it.copy(letGoAt = now).undrafted() else it }) }
        }
        // One let go whose task is to do again (a tick undone, a source's read that took it away a while) is back, said
        // under its let-go's id, so the chat holds one note for it as it now is; said first, then marked, as a let-go is.
        for (r in Reminders.back(felix.value.reminders, tasks, now) { s -> this.tasks.value.status(s).lastSuccessAt }) {
            val task = r.taskId?.let(tasks::get)
            val why = "is due again"
            outbox.send(ChatMessage("letgo-${r.id}", Speaker.Felix, FelixWords.back(r.text, task?.title ?: "its task", why), now, About(taskId = r.taskId, taskTitle = task?.title), kind = MessageKind.Note, byApp = true))
            felix.update { s -> s.copy(reminders = s.reminders.map { if (it == r) it.copy(letGoAt = null) else it }) }
        }
        var asking = false
        for ((r, moment) in Reminders.due(felix.value.reminders, tasks, now)) if (!deliver(r, moment, now, tasks, said)) asking = true
        if (asking && askLater && remindQueued.compareAndSet(false, true)) ports.remindLater()
        asking
    }

    /**
     * [r], due at [moment], sent as his message at [now]: in the chat first, under an id of its moment's,
     * so one sent again after a stop between the chat's write and its own replaces itself; then marked sent.
     * [said]: when something was last said in the chat before this sweep. False, not sent, where his words
     * are to be asked for afresh first ([remindNow]).
     */
    private suspend fun deliver(r: Reminder, moment: Long, now: Long, tasks: Map<String, TaskItem>, said: Long?): Boolean {
        val late = now - moment > Reminders.LATE_MS
        // His words written for this moment, with nothing said in the chat since, go as written. Otherwise (none written,
        // none that came back ahead, written for another moment, or something said since, which they'd talk past: their
        // greeting, D-57) he's asked again, as of this moment, as work of its own, and it goes then ([toAsk]). Late, the
        // moment's gone: your words go, as they do when he can't be asked, or gives none at its moment.
        if (!late && toAsk(r, moment, said) && gateway.available()) return false
        val draft = if (late) null else written(r, moment, said)
        val words = draft?.message ?: FelixWords.reminder(r.text)
        val zone = clock.zone()
        val at = Instant.ofEpochMilli(moment).atZone(zone)
        val time = at.format(if (at.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) CLOCK else WHEN)
        val task = r.taskId?.let(tasks::get)
        val message = ChatMessage(
            "reminder-${r.id}-$moment", Speaker.Felix, if (late) "$words ${FelixWords.late(time)}" else words, now, About(taskId = r.taskId, taskTitle = task?.title),
            kind = MessageKind.Reminder, byApp = draft == null, reminderId = r.id, suggestedReplies = FelixWords.REMINDER_REPLIES,
            // The texts he wrote beside his words, where they go (D-120): read beside your rating of it.
            unsent = draft?.unsent.orEmpty(),
        )
        outbox.send(message)
        // Marked sent only as it was sent: moved, snoozed or cancelled while it went, it's another moment's, to come then.
        felix.update { s -> s.copy(reminders = s.reminders.map { if (it.id == r.id && it.undrafted() == r.undrafted()) it.copy(sentAt = now).undrafted() else it }) }
        draft?.memories?.takeIf { it.isNotEmpty() }?.let { remember(it) }
        Log.i(Log.TAG, "A reminder came${if (late) ", late" else ""}, in ${if (draft != null) "his words" else "yours"}")
        return true
    }

    /** His words written for [r]'s [moment], with nothing said in the chat since ([said]): to go as written. */
    private fun written(r: Reminder, moment: Long, said: Long?): FelixAnswer? {
        val fresh = (said ?: Long.MIN_VALUE) <= (r.draftedAt ?: Long.MIN_VALUE)
        return r.draft?.let(FelixAnswers::bounded)?.takeIf { fresh && it.message.isNotBlank() && Reminders.drafted(r, moment) }
    }

    /**
     * Whether his words for [r]'s [moment] are to be asked for afresh, as of it: none [written], and none asked for at
     * it already, with nothing said since, that came back with none (refused, unreadable, or he couldn't be reached),
     * when yours go. Asked ahead and none came back, they're asked once more at its moment.
     */
    private fun toAsk(r: Reminder, moment: Long, said: Long?): Boolean {
        val askedAt = r.draftedAt ?: Long.MIN_VALUE
        val noneAtIt = (said ?: Long.MIN_VALUE) <= askedAt && Reminders.asked(r, moment) && askedAt >= moment
        return written(r, moment, said) == null && !noneAtIt
    }

    /**
     * Held while reminders due are written for at their moment ([remindNow]), so each is asked for once: apart from
     * [drafting], which words written ahead hold across their batch, so one due doesn't wait on calls for others.
     */
    private val reminding = Mutex()

    /**
     * The reminders whose words are being written ahead now ([writeReminders]), each with its call's end: not asked for
     * again at their moment meanwhile, but waited for ([remindNow]).
     */
    private val askingAhead = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Whether a run of [remindNow] is queued and not yet begun ([FelixPorts.remindLater]): a sweep doesn't queue another. */
    private val remindQueued = AtomicBoolean(false)

    /**
     * Your reminders whose moment has come and whose words are to be asked for afresh ([sweepReminders] leaves them
     * to this, as work of its own: `ReminderWorker`): his asked for each as of its moment, outside the sweep's lock,
     * so a sweep from an alarm or a plan never waits on a call; kept on the reminder as asked for that moment, words
     * or none, unless it changed meanwhile (a cancel, a move, a snooze); then the sweep, which sends them as they now
     * are. One whose call is held or fails, or comes back with none, goes in your words. Not while a command's open ([settled]).
     */
    suspend fun remindNow(now: Long = clock.now()) {
        if (byServer()) return
        settled()
        // Begun: a sweep from now on that finds one still to ask for queues the next run.
        remindQueued.set(false)
        reminding.withLock {
            val tasks = this.tasks.value.tasks.associateBy { it.id }
            val said = lastSaid()
            val due = Reminders.due(felix.value.reminders, tasks, now).filter { (r, moment) ->
                now - moment <= Reminders.LATE_MS && toAsk(r, moment, said)
            }
            if (due.isEmpty()) return@withLock
            val caller = gateway.client(ModelEffort.Job.Felix)?.takeIf { gateway.available() }?.let { FelixCaller(it) }
            for ((r, moment) in due) {
                // Its words being written ahead still, its moment come during that call: that call's waited for, not made
                // again, so it isn't paid for twice; what it kept is looked at as it then is.
                askingAhead[r.id]?.await()
                // As it now is: one sent, let go or late since (by the sweep after an earlier one's words), or cancelled,
                // moved or snoozed meanwhile, isn't paid for; nor one whose words its call ahead kept, which go with the sweep.
                val current = felix.value.reminders.firstOrNull { it.id == r.id }
                if (current == null || !Reminders.pending(current) || current.undrafted() != r.undrafted() || clock.now() - moment > Reminders.LATE_MS) continue
                if (!toAsk(current, moment, said)) {
                    sweepReminders(now = clock.now(), askLater = false)
                    continue
                }
                val askedAt = clock.now()
                val answer = caller?.let { (askReminder(it, r, moment, tasks) as? Called.Answered)?.value?.answer }
                felix.update { s -> s.copy(reminders = s.reminders.map { if (it.id == r.id && it.undrafted() == r.undrafted()) it.copy(draft = answer, draftedAt = askedAt, draftFor = moment) else it }) }
                if (answer == null) Log.w(Log.TAG, "Felix's words for a reminder at its moment came back with none: yours go")
                // Sent as soon as its words are kept, as it now is, not after the others' calls, which could make it late;
                // those still to ask for are this run's.
                sweepReminders(now = clock.now(), askLater = false)
            }
        }
        // Any come due meanwhile, asked for in a run of their own.
        sweepReminders(now = clock.now())
    }

    /** A message for [reason] now, whatever the rules say (a PC's `felix-say`, to try his prompt). Null while Claude is off. */
    suspend fun say(reason: FelixPrompts.Reason, now: Long = clock.now()): ChatMessage? = writing.withLock { write(FelixRules.Trigger(reason), now) }

    /**
     * The morning's message (LR-04): his sentence or two on what's due, whole, as the briefing,
     * with no list beside it (D-65), so it has [FelixAnswers.MAX_MORNING]
     * characters. With it, what's come since he last spoke up, and what needs you by tomorrow (D-184), so it isn't a message of its own
     * after. False, the list going instead in the app's words, with none of that, nothing due today or tomorrow,
     * nothing overdue and nothing past its start-by day untouched (D-173), Claude off or resting, no answer within [MORNING_MS], or an empty one. It sets no check.
     */
    suspend fun morning(now: Long = clock.now()): Boolean {
        if (byServer()) return false
        return writingMorning(now)
    }

    private suspend fun writingMorning(now: Long): Boolean = writing.withLock {
        val open = tasks.value.tasks
        val late = WeekNote.lateStarts(open, calibration(), now, clock.zone())
        val come = come(now).events
        val (moved, new) = lines(come, now)
        val tomorrow = today(now).plusDays(1).toString()
        // Not who you told him to leave (D-183): they're no more his to bring up in the morning than at any other time.
        val soon = NeedRules.listed(needs().needs)
            .filter { n -> NeedRules.isDay(n.by) && n.by <= tomorrow && come.none { it.ref == n.key } && !NeedRules.left(n, settings.value.felixLeaves) }
            .map(WeekNote::need)
        val waiting = new + soon
        // What the day's look round found (D-197): reason enough for a morning by itself.
        val noticed = noticed(now)
        if (FelixPrompts.dueSoon(open, now, clock.zone()).isEmpty() && late.isEmpty() && moved.isEmpty() && waiting.isEmpty() && noticed.isEmpty()) return@withLock false
        val caller = gateway.client(ModelEffort.Job.Felix)?.let { FelixCaller(it) } ?: return@withLock false
        val settings = this.settings.value
        val profile = this.profile(now)
        val user = FelixPrompts.describe(
            FelixPrompts.Reason.Morning, null, chat.value.messages, null, now, clock.zone(), reminders = remindersToday(now), tasks = open,
            lateStarts = late, timer = focus.timer, story = story(now), diary = diary(now), since = dayStart(now), moved = moved, needs = waiting, noticed = noticed,
        )
        // Asked in the app's scope, not the briefing's: past [MORNING_MS] the briefing goes without
        // it, and the call, paid for, comes back and is counted all the same.
        val call = scope.async {
            gateway.call(interactive = false, record = ModelCalls.OnRecord(ModelEffort.Job.Felix, "Morning") { r: FelixCaller.Result -> r.usage to ModelCalls.outcome(r.refused, r.answer == null) }, cost = { r: FelixCaller.Result -> r.costUsd to r.refused }) { caller.say(FelixPrompts.system(settings), profile.felix, user, maxMessage = FelixAnswers.MAX_MORNING) }
        }
        val called = withTimeoutOrNull(MORNING_MS) { call.await() }
        val answer = (called as? Called.Answered)?.value?.answer?.takeIf { it.message.isNotBlank() } ?: return@withLock false
        // His message whole, with no list beside it (D-65): the room is his.
        outbox.send(ChatMessage(Ids.next(), Speaker.Felix, answer.message, now, kind = MessageKind.Morning, suggestedReplies = answer.replies, unsent = answer.unsent)) { it.toldOf(come.map(FelixEvent::key), now) }
        answer.memories.takeIf { it.isNotEmpty() }?.let { remember(it) }
        true
    }

    /**
     * His note on the week from [monday] (D-176), at its record on Sunday evening (or one made midweek, of the week so far, or
     * after midnight, of the week before, D-123): what was finished in it against its due day, then what's due the week after
     * with the day to start each by. Where he can't write it (Claude
     * off, no answer), the same in the app's words ([WeekNote.appWords]), so every week has one. Not on the phone while the
     * server writes his messages (D-142).
     */
    suspend fun week(monday: LocalDate, now: Long = clock.now()) {
        if (byServer()) return
        val written = runCatching { writingWeek(monday, now) }.onFailure { Log.w(Log.TAG, "Felix's note on the week failed", it) }.getOrDefault(false)
        if (!written) outbox.send(ChatMessage(Ids.next(), Speaker.Felix, WeekNote.appWords(log.value.completions, tasks.value.tasks, calibration(), monday, now, clock.zone()), now, kind = MessageKind.Week, byApp = true))
    }

    private suspend fun writingWeek(monday: LocalDate, now: Long): Boolean = writing.withLock {
        val caller = gateway.client(ModelEffort.Job.Felix)?.let { FelixCaller(it) } ?: return@withLock false
        val zone = clock.zone()
        val open = tasks.value.tasks
        val user = FelixPrompts.describe(
            FelixPrompts.Reason.Week, null, chat.value.messages, null, now, zone, tasks = open,
            finished = WeekNote.finished(log.value.completions, monday, zone), ahead = WeekNote.ahead(open, calibration(), monday, now, zone),
            timer = focus.timer, story = story(now), diary = diary(now), since = dayStart(now),
        )
        val settings = this.settings.value
        val profile = this.profile(now)
        val called = gateway.call(interactive = false, record = ModelCalls.OnRecord(ModelEffort.Job.Felix, "Week") { r: FelixCaller.Result -> r.usage to ModelCalls.outcome(r.refused, r.answer == null) }, cost = { r: FelixCaller.Result -> r.costUsd to r.refused }) {
            caller.say(FelixPrompts.system(settings), profile.felix, user, maxMessage = FelixAnswers.MAX_MORNING)
        }
        val answer = (called as? Called.Answered)?.value?.answer?.takeIf { it.message.isNotBlank() } ?: return@withLock false
        outbox.send(ChatMessage(Ids.next(), Speaker.Felix, answer.message, now, kind = MessageKind.Week, suggestedReplies = answer.replies, unsent = answer.unsent))
        answer.memories.takeIf { it.isNotEmpty() }?.let { remember(it) }
        true
    }

    /** The day [now] is in, where you are. */
    private fun today(now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(clock.zone()).toLocalDate()

    /** When the day of [now] began: today's story is from then (D-120). */
    private fun dayStart(now: Long): Long = today(now).atStartOfDay(clock.zone()).toInstant().toEpochMilli()

    /** Today's story as of [now] (D-120): what's been finished and said today, his notes with his. */
    private fun story(now: Long): List<String> = Story.today(log.value.completions, chat.value.messages, dayStart(now), clock.zone())

    /** His diary as of [now] (D-120): the week's days, the week before, and the week's check-in. */
    private fun diary(now: Long): List<String> = log.value.let { Story.diary(it.completions, it.checkIns, today(now), clock.zone()) }

    private fun due(now: Long): FelixRules.Trigger? {
        // Claude off: he has no voice, nothing's asked of the model, and nothing's put in the chat, so
        // it's all there for later. His notifications off silence only them: the chat is his voice.
        if (gateway.claudeKey() == null) return null
        val zone = clock.zone()
        val conversation = chat.value
        return FelixRules.due(
            state = conversation.felix,
            sent = FelixRules.sent(conversation.messages, dayStart(now)),
            now = now,
            // The completions waiting to be asked about (LR-05): today's, and any kept from a day he couldn't ask (Claude off).
            toAsk = conversation.felix.assessLater,
            zone = zone,
            come = come(now),
        )
    }

    /**
     * [trigger]'s message: asked of the model with what it's about, through a rest as it's due now,
     * and sent through his outbox (an empty one, his choice not to write, as is an answer refused or
     * unread, paid for, is kept in the chat shown nowhere, so it isn't asked for again); his next check
     * set by what he said (20 minutes if he didn't), and what he remembered kept. A call held or failed
     * writes nothing: it's tried again past [FelixRules.RETRY_MS] while it's still to say.
     */
    private suspend fun write(trigger: FelixRules.Trigger, now: Long): ChatMessage? {
        val caller = gateway.client(ModelEffort.Job.Felix)?.let { FelixCaller(it) } ?: return null
        val settings = this.settings.value
        val zone = clock.zone()
        val task = trigger.taskId?.let { id -> tasks.value.tasks.firstOrNull { it.id == id } }
        val called = ask(caller, trigger, now, interactive = true)
        val answer = (called as? Called.Answered)?.value?.answer
        val text = answer?.message.orEmpty()
        val next = now + (answer?.nextCheckMin ?: settings.felixDefaultCheckMin).coerceAtLeast(FelixAnswers.MIN_CHECK_MIN) * 60_000L
        // Asking how the completions went, the replies are the three answers (LR-05).
        val replies = when (trigger.reason) {
            FelixPrompts.Reason.Completions -> FelixWords.HOW_IT_WENT_REPLIES
            // A question's answer is in your words (AI-10).
            FelixPrompts.Reason.Question -> emptyList()
            else -> answer?.replies.orEmpty()
        }
        val message = ChatMessage(
            Ids.next(), Speaker.Felix, text, now, About(taskId = trigger.taskId, taskTitle = task?.title),
            // Why he wrote it, its kind (his answer, the chat's).
            kind = MessageKind.entries.firstOrNull { it.name == trigger.reason.name } ?: MessageKind.Chat, nextCheckAt = next, asks = trigger.asks, suggestedReplies = replies,
            // The texts he wrote beside it (D-120): read beside your rating of it.
            unsent = answer?.unsent.orEmpty(),
            // Work to start (D-185): a card each, the first few, whose Start is a focus session on its first step still to do. None with no words.
            proposals = if (text.isBlank()) emptyList() else trigger.starts.take(MAX_START_CARDS).map { t ->
                val step = t.subSteps.firstOrNull { !it.done }
                Proposal(Ids.next(), open = t.id, session = SessionOffer(step?.id.orEmpty(), step?.title.orEmpty()))
            },
        )
        // Held or failed, or a question or completions with no answer it could read: nothing written,
        // tried again from his next look past the wait.
        if (called !is Called.Answered || (answer == null && (trigger.question != null || trigger.asks.isNotEmpty()))) {
            val retry = FelixRetry(trigger.reason.name, null, now + FelixRules.RETRY_MS)
            chat.update { it.copy(felix = it.felix.copy(nextCheckAt = next, retry = retry)) }
            return null
        }
        val dayStart = dayStart(now)
        // In the chat with what it settles of his state: the question put, the completions asked (with
        // any older than today's), what's come that he's been told of, said or not (D-184), off their lists; his next check; the retry it was, done.
        outbox.send(message) { s ->
            s.toldOf(trigger.events.map(FelixEvent::key), now).copy(
                questions = trigger.question?.let { q -> s.questions - q } ?: s.questions,
                assessLater = if (trigger.asks.isEmpty()) s.assessLater else s.assessLater.filter { a -> a !in trigger.asks && (a.doneAt ?: 0L) >= dayStart },
                nextCheckAt = next,
                lastSentAt = if (text.isNotBlank()) now else s.lastSentAt,
                retry = s.retry?.takeUnless { it.reason == trigger.reason.name },
            )
        }
        answer?.memories?.takeIf { it.isNotEmpty() }?.let { remember(it) }
        Log.i(Log.TAG, "Felix, ${trigger.reason}: ${if (text.isBlank()) "nothing" else "a message"}, next look in ${(next - now) / 60_000L} min")
        return message
    }

    /** When something was last said in the chat, by him or you: a message written ahead before it would talk past it (D-57). */
    private fun lastSaid(): Long? = chat.value.messages.filter { it.says }.maxOfOrNull { it.at }

    private companion object {
        /** A late reminder's time, as it says it: the day's, or another day's. */
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
        val WHEN: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.UK)

        /** How long the morning's briefing waits for his sentence. */
        const val MORNING_MS = 20_000L

        /** How soon he looks again when a look finds him writing. */
        const val BUSY_RETRY_MS = 60_000L

        /** A task's answers kept: the latest. */
        const val MAX_ANSWERS = 5

        /** What's come waits this long to be said (D-184): past it, it's old news. */
        const val EVENT_KEPT_MS = 2 * 24 * 3_600_000L

        /** The cards under his message on work to start, the soonest due. */
        const val MAX_START_CARDS = 3
    }

    /**
     * [task] read as done in its lesson (D-196): said once, in the app's words, through his outbox, about the task, so a reading
     * that's wrong can be put right; its reply, *It's homework*, is a turn of the chat, which he takes as that change.
     */
    suspend fun lessonRead(task: TaskItem, now: Long = clock.now()) {
        val due = task.deadlineAt(now) ?: task.dueAt ?: return
        val id = "lesson-${task.id}"
        if (chat.value.messages.any { it.id == id }) return
        val day = Format.day(Instant.ofEpochMilli(due).atZone(clock.zone()).toLocalDate(), now, clock.zone())
        outbox.send(
            ChatMessage(
                id, Speaker.Felix, FelixWords.lessonWork(task.title, day), now, About(taskId = task.id, taskTitle = task.title),
                kind = MessageKind.Note, byApp = true, suggestedReplies = listOf(FelixWords.LESSON_HOMEWORK),
            ),
        )
    }

    /**
     * The model's [question] about [taskId]'s newest reading (AI-10), to be put when he can, in place
     * of one waiting from an older reading; none (null) takes that away, the reading having settled
     * it. Not again within a day of the last he put about it.
     */
    suspend fun queueQuestion(taskId: String, question: String?, now: Long = clock.now()) {
        val lately = chat.value.messages.any { it.kind == MessageKind.Question && it.about.taskId == taskId && it.at > now - 24 * 3_600_000L }
        chat.update { s -> s.copy(felix = s.felix.withQuestion(taskId, question.takeUnless { lately }, now)) }
    }

    /**
     * [text] in reply to his [message], if it's a Completions one and [text] one of its three
     * answers (LR-05): put on each completion it asked about;
     * or, a Question's (AI-10), an instruction on its task, read shown his question, and kept
     * with it once it's read as its answer ([answerRead]). False for anything else, which goes on in the chat.
     */
    suspend fun answered(message: ChatMessage, text: String): Boolean {
        val about = message.about.taskId
        if (message.kind == MessageKind.Question && about != null) {
            val task = this.tasks.value.tasks.firstOrNull { it.id == about } ?: return false
            // Its read shown the question you replied to, not one found by its task: your reply isn't kept yet as it begins.
            addInstruction(text, About(taskId = task.id, taskTitle = task.title), true, message.text.takeIf { it.isNotBlank() })
            return true
        }
        if (message.kind != MessageKind.Completions || message.asks.isEmpty()) return false
        val answer = Assessment.ANSWERS.firstOrNull { it.first.equals(FelixWords.chip(text), ignoreCase = true) }?.second ?: return false
        message.asks.forEach { assess(it.taskId, it.doneAt ?: 0L, answer) }
        return true
    }

    /**
     * Your reply to his question about [instruction]'s task, read (AI-10): one that [answers] it is
     * kept with the task, which is read again with it now, as it's what settles the reading. One that
     * doesn't (a question of yours, or about something else) isn't kept, and his question waits for its
     * answer again (D-19); where it [changed] nothing, it's a turn of the chat, answered there.
     */
    suspend fun answerRead(instruction: Instruction, answers: Boolean, changed: Boolean) {
        val taskId = instruction.about.taskId ?: return
        val reply = replyOf(instruction, chat.value.messages)
        if (answers) {
            // Your words as the chat kept them, whole (the instruction's are cut shorter), and kept once: the same
            // words again are the newest, not a second answer.
            val text = (reply?.text ?: instruction.text).trim()
            tasks.update { s -> s.copy(tasks = s.tasks.map { if (it.id == taskId) it.copy(answers = (it.answers.filterNot { a -> a == text } + text).takeLast(MAX_ANSWERS)) else it }) }
            // Read again with it now, not at the next sync: it's what settles the reading.
            ports.readAgain()
            return
        }
        // Your reply gone from the live chat (read a fortnight on, Claude held that long): too late for the chat to
        // take on, it's let go, neither kept nor answered.
        if (reply == null) return
        // No longer his question's reply, so his question waits for its answer again (D-19, D-99), in the archive too
        // where it was answered from there. A change of it made is what it was for, shown in Your changes: it stays as
        // said and done, its question's kind kept, so it's no turn of the chat, nor sent to him as one
        // ([com.thomaswcode.decrastination.core.ChatHistory.doneWith]); one that made none is a turn of the chat now, answered there.
        chat.update { s ->
            s.copy(
                messages = s.messages.map {
                    when (it.id) {
                        reply.id -> if (changed) it.copy(replyTo = null) else it.copy(kind = MessageKind.Chat, answeredAt = null, replyTo = null)
                        reply.replyTo -> it.copy(answeredAt = null)
                        else -> it
                    }
                },
            )
        }
        reply.replyTo?.let { outbox.waitingInArchive(it) }
        // A change made, nothing's to answer: his notification made again, his question back in it where it's unread.
        if (changed) outbox.notify(clock.now()) else ports.answerLater()
    }

    /**
     * His question that [instruction], your reply to it, answers, in his words as he put it, from the chat or the
     * archive: for its reading (AI-10). Your reply not kept yet (its reading begun as it's kept), his newest
     * question about its task by then, the one it most often answers.
     */
    fun questionFor(instruction: Instruction): String? {
        val messages = chat.value.messages
        val asked = replyOf(instruction, messages)?.replyTo?.let(outbox::find)
            ?: messages.lastOrNull { it.from == Speaker.Felix && it.kind == MessageKind.Question && it.about.taskId == instruction.about.taskId && it.at <= instruction.at }
        return asked?.text?.takeIf { it.isNotBlank() }
    }

    /**
     * Your reply that [instruction] reads, as it was kept under his question as its answer: the last of yours about
     * its task by then in its words (the instruction's are them, cut as it cuts them), so an older reply isn't taken for it.
     */
    private fun replyOf(instruction: Instruction, messages: List<ChatMessage>): ChatMessage? {
        val taskId = instruction.about.taskId ?: return null
        return messages.lastOrNull {
            it.from == Speaker.You && it.kind == MessageKind.Question && it.about.taskId == taskId && it.at <= instruction.at &&
                it.text.trim().take(InstructionPrompts.MAX_TEXT) == instruction.text
        }
    }

    /**
     * His answer for [trigger] as it stands at [at] (now, or when a reminder's words are for), as the call went;
     * [interactive], due now, it goes through a rest (AC-04: as the chat does, but for a key that
     * failed or the cap). About [task] (its trigger's, or a reminder's), with your [reminder]'s words
     * and the task's [notes] where there are any.
     */
    private suspend fun ask(
        caller: FelixCaller,
        trigger: FelixRules.Trigger,
        at: Long,
        interactive: Boolean,
        task: TaskItem? = trigger.taskId?.let { id -> this.tasks.value.tasks.firstOrNull { it.id == id } },
        reminder: String? = null,
        notes: List<String> = task?.let(::notesOf).orEmpty(),
    ): Called<FelixCaller.Result> {
        val settings = this.settings.value
        val profile = this.profile(at)
        val (moved, new) = lines(trigger.events, at)
        val user = FelixPrompts.describe(
            trigger.reason, task, chat.value.messages, trigger.question?.question, at, clock.zone(), trigger.asks.map { it.title }, reminder = reminder, notes = notes, tasks = tasks.value.tasks, timer = focus.timer, story = story(at), diary = diary(at), since = dayStart(at),
            starts = trigger.starts.map { WeekNote.start(it, calibration(), at, clock.zone()) }, moved = moved, needs = new,
        )
        val called = gateway.call(interactive = interactive, record = ModelCalls.OnRecord(ModelEffort.Job.Felix, trigger.reason.name) { r: FelixCaller.Result -> r.usage to ModelCalls.outcome(r.refused, r.answer == null) }, cost = { r: FelixCaller.Result -> r.costUsd to r.refused }) { caller.say(FelixPrompts.system(settings), profile.felix, user) }
        if (called is Called.Failed) Log.w(Log.TAG, "Felix's message failed", called.error)
        return called
    }

    /** [task]'s notes, its own and the standing ones it matches, as he's told them. */
    private fun notesOf(task: TaskItem): List<String> = Notes.forTask(task, felix.value.notes, settings.value.classMap).map { it.text }

    /** Your reminders that come today, as his morning's told them: "16:00 dentist". */
    private fun remindersToday(now: Long): List<String> {
        val zone = clock.zone()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val tasks = this.tasks.value.tasks.associateBy { it.id }
        return felix.value.reminders.filter(Reminders::pending).mapNotNull { r -> Reminders.moment(r, tasks, now)?.let { r to it } }
            .filter { (_, at) -> Instant.ofEpochMilli(at).atZone(zone).toLocalDate() == today }.sortedBy { it.second }
            .map { (r, at) -> "${Instant.ofEpochMilli(at).atZone(zone).format(CLOCK)} ${r.text}" }
    }

    /**
     * His words for the reminders due within [FelixRules.AHEAD_MS]: at once after one's set,
     * moved or brought back, so one due inside the window has them without waiting for a look. Set off by a command,
     * it waits for that to close ([settled]), so a reminder rolled back with it isn't written for.
     */
    suspend fun draftReminders(now: Long = clock.now()) {
        if (byServer()) return
        settled()
        writeReminders(now)
    }

    /** Held while his words for reminders are written, so each is asked for once. */
    private val drafting = Mutex()

    /**
     * His words for each reminder of yours due within [FelixRules.AHEAD_MS] of [now] and not
     * asked for its moment yet ([Reminders.asked]): one call each (D-100), written as of its
     * moment, kept on it unless it changed meanwhile; one that came back with none isn't asked again for
     * that moment. None with Claude off, resting or over the cap: the sweep sends your words then.
     */
    private suspend fun writeReminders(now: Long): Unit = drafting.withLock {
        val tasks = this.tasks.value.tasks.associateBy { it.id }
        val due = felix.value.reminders.filter(Reminders::pending).mapNotNull { r ->
            Reminders.moment(r, tasks, now)?.takeIf { it > now && it - now <= FelixRules.AHEAD_MS && !Reminders.asked(r, it) }?.let { r to it }
        }
        if (due.isEmpty() || !gateway.available()) return@withLock
        val caller = gateway.client(ModelEffort.Job.Felix)?.let { FelixCaller(it) } ?: return@withLock
        for ((r, moment) in due) {
            // While its call's out, it's this one's ([askingAhead]): its moment coming meanwhile, it isn't asked for twice.
            // Marked before the clock's looked at, so the work at its moment either waits for this call or is asked for alone.
            val call = CompletableDeferred<Unit>()
            askingAhead[r.id] = call
            try {
                // Its moment come by now (a batch's later one): it's asked for at its moment ([remindNow]), not ahead.
                if (clock.now() >= moment) continue
                val called = askReminder(caller, r, moment, tasks) as? Called.Answered ?: continue
                // Refused, or none that could be read, it's paid for all the same: its moment's kept as asked for, so the next look doesn't ask again.
                val answer = called.value.answer
                // Kept only on the reminder as it was asked for: moved, snoozed, sent or cancelled meanwhile, it's another moment's.
                felix.update { s -> s.copy(reminders = s.reminders.map { if (it.id == r.id && it.undrafted() == r.undrafted()) it.copy(draft = answer, draftedAt = now, draftFor = moment) else it }) }
                if (answer == null) Log.w(Log.TAG, "Felix's words for a reminder came back with none: yours go")
                else Log.i(Log.TAG, "Felix wrote ahead for a reminder, due at ${Instant.ofEpochMilli(moment).atZone(clock.zone()).toLocalTime()}")
            } finally {
                askingAhead.remove(r.id)
                call.complete(Unit)
            }
        }
    }

    /** His call for [r] as of its [moment] (D-100): your words, and its task's text and notes. */
    private suspend fun askReminder(caller: FelixCaller, r: Reminder, moment: Long, tasks: Map<String, TaskItem>): Called<FelixCaller.Result> {
        val task = r.taskId?.let(tasks::get)
        val notes = task?.let { Notes.forTask(it, felix.value.notes, settings.value.classMap).map { n -> n.text } }.orEmpty()
        return ask(caller, FelixRules.Trigger(FelixPrompts.Reason.Reminder), moment, interactive = false, task = task, reminder = r.text, notes = notes)
    }

    /**
     * His next look, by alarm: the phone may be asleep through the service's ticks.
     */
    private fun arm(now: Long) {
        val zone = clock.zone()
        val conversation = chat.value
        ports.armLook(
            FelixRules.next(conversation.felix, now, zone, sent = FelixRules.sent(conversation.messages, dayStart(now)), come = come(now)),
        )
    }
}
