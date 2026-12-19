package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.ChatState
import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.PcJobs
import com.thomaswcode.decrastination.core.PcStep
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.felix.ChatPrompts
import com.thomaswcode.decrastination.felix.FelixWords
import com.thomaswcode.decrastination.felix.PcJob
import com.thomaswcode.decrastination.needs.PcPrompts
import com.thomaswcode.decrastination.ports.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** What the PC's worker asks of you for a job (D-190): the [job]'s step, by its [tool], [what] in full, and whether it'd read your [keys]. */
@Serializable
data class WorkerAsk(val job: String, val tool: String = "", val what: String, val keys: Boolean = false, val jsonDetail: Boolean? = null)

/** Its answer: the ask's [id], and later its [state] ("waiting", "allowed", "denied", "unanswered"). */
@Serializable
data class WorkerAsked(val id: String = "", val state: String = "")

/**
 * Jobs on your PC (D-190, A-14): asked for by Felix from your words, queued for the PC alone, run there as you by the worker under
 * Claude Code's auto mode, a delete or a read of your keys asked of you on the phone first, and what it did said in the chat with the
 * files it sent you. One asked for today runs as the PC comes on; past its midnight you're asked first, and past two days it's let go
 * and you're told (your word, [PcJobs]). Never run here, never run twice: one that fails, runs late or is cut off is over.
 */
class PcWork(
    private val queue: WorkQueue,
    private val files: FileStore,
    private val clock: WallClock,
    private val chat: () -> ChatState,
    private val felix: Felix,
    /** Whether the PC's worker is there now. */
    private val pcThere: () -> Boolean,
    /** What every call's told of you. */
    private val profile: () -> String,
    /** A job the PC ran, on the record of calls at no cost: its title, how long, how it went. */
    private val record: suspend (String, Int, String) -> Unit,
    /** In production the delivery, call record and queue change share one command transaction. */
    private val commit: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    /** What a job on the PC comes back to: the chat. */
    interface Felix {
        /** [ask] put to you, with its card: its message's id. */
        suspend fun ask(ask: PcAsk): String

        /** Ask [id] settled as [state] while it still waits. */
        suspend fun settle(id: String, state: PcAsk.State): Boolean

        /** What a job did: [text], his words as the PC wrote them, the [files] it sent you and its [steps]. */
        suspend fun done(text: String, files: List<ChatFile>, steps: List<PcStep>)

        /** [line] in the app's words. */
        suspend fun note(line: String)
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** One gate at a time: the poll's and the minute's could meet, and a job would be asked about twice. */
    private val gating = Mutex()

    /** [job] queued for the PC (Felix's `Pc`): null where it was, else why not. Its files must still be in Files. */
    suspend fun queue(job: PcJob): String? {
        val given = job.files.map { id -> files.kept(id) ?: return "a file it needs isn't in Files any more" }
        if (job.messageId in queue.pending(PC)) return null
        val now = clock.now()
        queue.add(
            PC,
            WorkPayload(
                PcPrompts.SYSTEM, profile(), PcPrompts.job(job.said, job.brief, given.map { it.file }, now, clock.zone()), MailWork.schema(PcPrompts.SCHEMA),
                maxTurns = MAX_TURNS, minutes = MINUTES, about = mapOf(BRIEF to job.brief.take(PcJobs.MAX_BRIEF)),
            ),
            needsPc = true, keys = listOf(job.messageId), now = now,
        )
        Log.i(Log.TAG, "A job for the PC queued")
        return null
    }

    /**
     * The PC's jobs waiting, as the time says (your word, [PcJobs.fate]): before each poll, so the PC's never given one you haven't
     * said yes to, and each minute. Today's wait to be taken; one from before today is held and you're asked once the PC's there, given
     * out at your yes and let go at your no; one two days old is let go, and you're told.
     */
    suspend fun gate() = gating.withLock {
        queue.pendingResults().forEach { deliver(it) }
        val now = clock.now()
        val zone = clock.zone()
        chat().messages.filter { it.ask?.let { ask -> ask.state == PcAsk.State.Waiting && now >= ask.until } == true }
            .forEach { felix.settle(it.id, PcAsk.State.Unanswered) }
        val runs = chat().messages.mapNotNull { m -> m.ask?.takeIf { it.kind == PcAsk.Kind.Run }?.let { m.id to it } }
        for (work in queue.list(PC, WorkQueue.WAITING) + queue.list(PC, WorkQueue.HELD)) {
            val held = work.state == WorkQueue.HELD
            val run = runs.lastOrNull { it.second.job == work.id }
            when (PcJobs.fate(work.createdAt, now, zone)) {
                PcJobs.Fate.Run -> Unit
                PcJobs.Fate.Drop -> {
                    queue.done(work.id, DROPPED, now)
                    run?.takeIf { it.second.state == PcAsk.State.Waiting }?.let { felix.settle(it.first, PcAsk.State.Unanswered) }
                    felix.note(FelixWords.pcDropped(brief(work)))
                }
                PcJobs.Fate.Ask -> when (run?.second?.state) {
                    PcAsk.State.Allowed -> if (held) queue.move(work.id, WorkQueue.HELD, WorkQueue.WAITING)
                    PcAsk.State.Denied, PcAsk.State.Unanswered -> queue.done(work.id, NOT_RUN, now)
                    PcAsk.State.Waiting -> if (!held) queue.move(work.id, WorkQueue.WAITING, WorkQueue.HELD)
                    // Asked only once the PC's there to run it: till then it can't take it anyway.
                    null -> if (pcThere()) {
                        queue.move(work.id, WorkQueue.WAITING, WorkQueue.HELD)
                        felix.ask(PcAsk(work.id, PcAsk.Kind.Run, brief(work), until = work.createdAt + PcJobs.KEPT_MS))
                    }
                }
            }
        }
        // One the PC took and never answered, past its minutes: over, never run again, as it may have done some of it.
        queue.late(PC, now).forEach { over(it, FelixWords.pcFailed("the PC didn't answer in time"), emptyList(), emptyList(), "late", 0) }
    }

    /** Old workers may send a prefix of a JSON object where there's no command or path. It must be complete too. */
    internal fun canShow(ask: WorkerAsk): Boolean {
        if (ask.tool.isBlank() || ask.tool.length > MAX_TOOL || ask.what.isBlank() || ask.what.length > MAX_WHAT) return false
        // Older workers used json.dumps(given)[:2000] only for the fallback. A path or glob can start with a brace.
        val legacy = ask.tool != "Bash" && ask.what.length == 2_000 && ask.what.startsWith('{')
        if (!(ask.jsonDetail ?: legacy)) return true
        return runCatching { json.parseToJsonElement(ask.what) as JsonObject }.isSuccess
    }

    /** Null for an action that can't be shown in full or a job that isn't this worker's. */
    suspend fun ask(worker: String, ask: WorkerAsk): String? {
        if (!canShow(ask)) return null
        val work = queue.taken(ask.job, worker)?.takeIf { it.kind == PC } ?: return null
        return felix.ask(PcAsk(work.id, PcAsk.Kind.Step, ask.what, tool = ask.tool, keys = ask.keys, until = clock.now() + PcAsk.STEP_MS))
    }

    /** A step whose deadline fell during sleep can't start on wake, even if a yes had been waiting for the PC. */
    internal fun sleepChanged(asleep: Boolean) {
        if (asleep) queue.slept(clock.now())
        else queue.woke(clock.now(), chat().messages.mapNotNull { it.ask?.takeIf { ask -> ask.kind == PcAsk.Kind.Step }?.until })
    }

    /** An ordinary late poll can still collect a decision made on time. */
    private fun answer(ask: PcAsk): String =
        if (ask.state == PcAsk.State.Allowed && ask.kind == PcAsk.Kind.Step && queue.expiredDuringSleep(ask.until)) UNANSWERED
        else ask.state.name.lowercase()

    /** How ask [id] stands for worker [worker]: past its time unanswered it's denied now; one of a job that's no longer its, unanswered. */
    suspend fun asked(worker: String, id: String): String {
        val message = chat().messages.firstOrNull { it.id == id }
        val ask = message?.ask ?: return UNANSWERED
        if (queue.taken(ask.job, worker) == null) return UNANSWERED
        if (ask.state == PcAsk.State.Waiting && clock.now() >= ask.until) {
            if (felix.settle(id, PcAsk.State.Unanswered)) return UNANSWERED
            // An in-time answer may have won while this poll waited for the chat lock.
            if (queue.taken(ask.job, worker) == null) return UNANSWERED
            val final = chat().messages.firstOrNull { it.id == id }?.ask ?: return UNANSWERED
            return if (final.state == PcAsk.State.Waiting) UNANSWERED else answer(final)
        }
        return answer(ask)
    }

    /** What the worker sends back of a job: what it said, the steps it took, and the files it sent you, by their ids. */
    @Serializable
    private data class Done(val said: String = "", val steps: List<PcStep> = emptyList(), val files: List<String> = emptyList(), val shortened: Boolean? = null)

    /** [answer], [work]'s from the PC, taken in: said in the chat with its files and steps, whatever came of it, and the job over. */
    suspend fun answered(work: Work, answer: WorkAnswer, awake: Boolean = true) {
        val done = runCatching { json.decodeFromString(Done.serializer(), answer.answer) }.getOrNull() ?: Done()
        val said = done.said.trim()
        val text = if (answer.ok && said.isNotEmpty()) said else if (answer.ok) FelixWords.PC_DONE else FelixWords.pcFailed(answer.why.ifBlank { "it stopped" }) + if (said.isNotEmpty()) "\n\n$said" else ""
        val shortened = done.shortened == true || done.steps.size > MAX_STEPS || done.steps.any { it.tool.length > MAX_TOOL || it.what.length > MAX_WHAT }
        // An older worker doesn't say whether its record stopped exactly at the limit.
        val history = when {
            shortened -> FelixWords.PC_SHORT_HISTORY
            done.shortened == null && (done.steps.size == MAX_STEPS || done.steps.any {
                it.what.length == MAX_WHAT || (it.what.length == 500 && it.what.startsWith('{'))
            }) -> FelixWords.PC_UNCERTAIN_HISTORY
            else -> ""
        }
        val stopped = work.state == WorkQueue.STOPPING && !answer.ok
        val outcome = if (stopped) "cut off" else if (answer.ok) "done" else "failed"
        val report = if (stopped) FelixWords.PC_CUT + if (said.isEmpty()) "" else "\n\n$said" else text
        over(work, history + report, done.files, done.steps, outcome, answer.seconds, awake)
    }

    @Serializable
    private data class Result(val text: String, val files: List<String>, val steps: List<PcStep>, val outcome: String, val seconds: Int)

    /** A crash after this write can retry delivery by id. No process may claim the job again. */
    private suspend fun over(work: Work, text: String, sent: List<String>, steps: List<PcStep>, outcome: String, seconds: Int, awake: Boolean = true) {
        val result = Result(
            text.prefix(ChatPrompts.MAX_TEXT), sent.filter { it.length == 20 }.distinct().take(MAX_STEPS),
            steps.take(MAX_STEPS).map { it.copy(tool = it.tool.prefix(MAX_TOOL), what = it.what.prefix(MAX_WHAT)) },
            outcome, seconds.coerceIn(0, MINUTES * 60 * 2),
        )
        if (queue.completed(work, json.encodeToString(Result.serializer(), result)) && awake) deliver(work.id)
    }

    /** Check the id inside the transaction too. A retry may meet a scheduled delivery. */
    private suspend fun deliver(id: String) = commit {
        val result = queue.result(id)?.let { json.decodeFromString(Result.serializer(), it) } ?: return@commit
        chat().messages.filter { it.ask?.job == id && it.ask?.state == PcAsk.State.Waiting }.forEach { felix.settle(it.id, PcAsk.State.Unanswered) }
        val kept = result.files.mapNotNull { files.kept(it)?.file }
        felix.done(result.text, kept, result.steps)
        record(TITLE, result.seconds, result.outcome)
        queue.done(id, result.outcome, clock.now())
    }

    private fun String.prefix(limit: Int) = take(limit).dropLastWhile { it.isHighSurrogate() }

    private fun brief(work: Work): String = work.payload.about[BRIEF].orEmpty()

    companion object {
        /** The queue's kind for a job on the PC. */
        const val PC = "pc-task"

        /** What a job on the PC is called on the record of calls. */
        const val TITLE = "a job on your PC"

        /** How long a job may run on the PC, and its turns: its asks wait up to five minutes each. */
        const val MINUTES = 30
        private const val MAX_TURNS = 100

        /** What an ask's answer is while nobody's answered it in time, or its job's gone. */
        const val UNANSWERED = "unanswered"

        private const val BRIEF = "brief"
        private const val DROPPED = "dropped"
        private const val NOT_RUN = "not run"
        private const val MAX_WHAT = 4_000
        private const val MAX_TOOL = 40
        private const val MAX_STEPS = 200
    }
}
