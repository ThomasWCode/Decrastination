package com.thomaswcode.decrastination.enrich

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.SpendWatch
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.ModelState
import com.thomaswcode.decrastination.data.SpendAlert
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.plusCall
import com.thomaswcode.decrastination.ports.Log
import java.time.Instant
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** How a model call went ([ModelGateway.call]): held before it was sent, failed, or answered. */
sealed interface Called<out T> {
    data class Held(val hold: ModelHold) : Called<Nothing>
    data class Failed(val error: Throwable) : Called<Nothing>
    data class Answered<T>(val value: T) : Called<T>
}

/**
 * A piece of work that asks Claude more than once, its calls one (D-189): a chat's answer, over its rounds and its searches. Said as
 * one while it runs ([ModelGateway.running]), and let finish as one when Claude's switched off ([ModelGateway.stopping]).
 */
class ModelTask internal constructor(val running: Running) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelTask>
}

/** What's asking Claude now (D-189), as the switches say it: [words], and [since] when. */
@Serializable
data class Running(val words: String, val since: Long)

/**
 * Every call to Claude (docs/plan_v4/architecture.md §`ModelGateway`): whether it can be asked
 * now ([hold]); each call made under the monthly cap and through its rests (AC-04, AC-05), counted,
 * put on record (AC-07) and, failed, classed, with the key's alert; and the dropped plans' alerts.
 * Its state is `model.json`'s `ModelState`.
 */
class ModelGateway(
    private val settings: JsonStore<Settings>,
    /** The API key kept in the secrets, or null. */
    private val savedKey: () -> String?,
    private val model: JsonStore<ModelState>,
    private val tasks: JsonStore<TaskState>,
    private val clock: WallClock,
    private val alerts: Alerts,
    private val scope: CoroutineScope,
    /** Whether the key's in use, as [Settings] holds it: the phone's flag, which a server's own key has nothing to do with. */
    private val keyInUse: (Settings) -> Boolean = Settings::aiKeyActive,
    /** Whether the box is asleep (D-189): Claude's off while it is, whatever Settings says. The phone's never is. */
    private val asleep: () -> Boolean = { false },
    /** A failure's rest over after this long: what only the rules have read is asked again then. */
    private val retryAfter: (Long) -> Unit,
) {
    /** Claude's warnings, as notifications (`ModelAlerts` on the phone, a list in a test). */
    interface Alerts {
        /** [problem] with the key or the account said; false if it couldn't be shown. */
        fun keyProblem(problem: KeyProblem): Boolean

        fun keyFixed()

        /** [task]'s plan from the model dropped, [why], said; false if it couldn't be shown. */
        fun dropped(task: TaskItem, why: String): Boolean

        /** Withdraws the dropped plans' warnings but those of [standing] (task ids). */
        fun withdrawExcept(standing: Set<String>)

        /** The day's spend on Claude looks wrong (D-188), [says] what it came to: said once a day at most. */
        fun unusualSpend(says: String) = Unit
    }

    /**
     * Debug only (`ai-endpoint`): where the model's calls go instead of Anthropic, a stand-in on the
     * PC, so its failures and answers can be tried on the phone through the real paths without a
     * paid call. Never stored: a restart forgets it.
     */
    @Volatile
    var endpoint: String? = null

    /** The one client, and the key and endpoint it was made for: made again only when either changes. */
    private var made: Triple<String, String?, AnthropicClient>? = null

    /**
     * What [job]'s reader sends through, while Claude is on with its key: the one client for the key
     * and the endpoint, kept between calls (its connections with it), with [job]'s timeout
     * ([ModelEffort.timeout]). Null while Claude is off.
     */
    @Synchronized
    fun client(job: ModelEffort.Job): AnthropicClient? {
        val key = claudeKey() ?: return null
        // Read once: the client is made for the endpoint it's kept under.
        val at = endpoint
        val client = made?.takeIf { it.first == key && it.second == at }?.third ?: build(key, at).also {
            made = Triple(key, at, it)
            // Said loudly each time a client is made with one.
            if (at != null) Log.w(TAG, "Claude's calls go to $at, not Anthropic (debug ai-endpoint)")
        }
        return client.withOptions { it.timeout(ModelEffort.timeout(job)) }
    }

    /** Claude's API key, while Claude is switched on, the box awake and the key in use; else null. */
    fun claudeKey(): String? {
        val s = settings.value
        if (!s.aiEnabled || asleep() || !keyInUse(s)) return null
        return savedKey()?.takeIf { it.isNotBlank() }
    }

    /** What's asking Claude now (D-189): the tasks under way ([task]) and the calls sent outside one, the oldest first. */
    private val under = Collections.synchronizedMap(mutableMapOf<Any, Running>())

    /** The tasks let finish when Claude was last switched off (D-189): the only calls sent while it's off are theirs. */
    @Volatile
    private var finishing: Set<ModelTask> = emptySet()

    /**
     * [block] as one task (D-189), said by [job] and [title] while it runs: its calls go on to its end where it's let finish as Claude's
     * switched off. One inside another is the outer's.
     */
    suspend fun <T> task(job: ModelEffort.Job, title: String?, block: suspend () -> T): T {
        if (currentCoroutineContext()[ModelTask] != null) return block()
        val task = ModelTask(Running(words(job, title), clock.now()))
        under[task] = task.running
        try {
            return withContext(task) { block() }
        } finally {
            synchronized(under) {
                under.remove(task)
                finishing = finishing - task
            }
        }
    }

    /** What's asking Claude now (D-189), the oldest first: what the switches ask about before they turn it off. */
    fun running(): List<Running> = synchronized(under) {
        // Sorting a singleton reads its size and then its first item. A task can finish between those reads.
        under.values.sortedBy { it.since }
    }

    /** Whether anything let finish (D-189) is still running. */
    fun finishingNow(): Boolean = finishing.isNotEmpty()

    /**
     * Claude switched off with what's running [finish]ed: its tasks' calls can continue while awake. Cut
     * off, nothing more is sent: a call already sent comes back, as it's paid for, and the next is held as Claude's off.
     */
    fun stopping(finish: Boolean) {
        synchronized(under) {
            finishing = if (finish) under.keys.filterIsInstance<ModelTask>().toSet() else emptySet()
        }
    }

    /**
     * A failed model call, counted in [month] (or a newer one counted since): the model rests ([ModelHold.Resting]), and one showing
     * that the key or the account can't be used ([KeyProblem]) is alerted, once a stretch of it,
     * not at each hourly retry. The rules stand in meanwhile.
     */
    suspend fun failed(error: Throwable, month: String, at: Long, task: TaskItem? = null) {
        val problem = KeyProblem.of(error)
        // Rested by what failed (AC-04): busy, the server, a timeout, no network, a request it won't take.
        val kind = Failures.classify(error)
        var rest = 0L
        val after = model.update { state ->
            val usage = state.aiUsage.forCall(month)
            // Older than a call that's gone through since: no rest comes of it.
            rest = if (usage.stale(at)) 0L else usage.restAfter(kind, at, Failures.retryAfterMs(error))
            state.copy(
                aiUsage = usage.failure(error.message ?: error.javaClass.simpleName, at, problem, rest, kind),
                // A task the API won't take as asked isn't sent again till it changes.
                enrichFailed = if (kind == Failure.BadRequest && task != null) (state.enrichFailed + (task.id to Enrichments.inputHash(task))).entries.toList().takeLast(MAX_ENRICH_FAILED).associate { it.key to it.value } else state.enrichFailed,
            )
        }
        Log.w(TAG, "Claude's call failed ($kind): resting ${rest / 60_000} min")
        alertKeyProblem(after.aiUsage)
        // Once its rest is over, it's tried again on what's still the rules' (a key topped up or put
        // right meanwhile works then), rather than at whatever next changes.
        if (rest > 0) retryAfter(rest + RETRY_SLACK_MS)
    }

    /**
     * Shows the alerts not shown yet, a key problem and dropped plans, as notifications may have
     * come on since (allowed, or the channel switched back on): at the start, whenever the app comes
     * to the front (back from notification settings), and once the permission is granted.
     */
    fun reconcileAlerts() {
        scope.launch {
            runCatching {
                alertKeyProblem(model.value.aiUsage)
                droppedAlerts(tasks.value.tasks)
            }.onFailure { Log.w(TAG, "Showing waiting alerts failed", it) }
        }
    }

    /**
     * The dropped-plan warnings in step with [all]: those whose task no longer has one withdrawn
     * (done or gone, which the enrichment loop never sees again, or planned since), and any not
     * shown yet shown, once notifications can show it.
     */
    suspend fun droppedAlerts(all: List<TaskItem>) {
        val standing = DroppedAlerts.standing(all)
        alerts.withdrawExcept(standing.mapTo(HashSet()) { it.first.id })
        val shown = DroppedAlerts.unshown(standing, model.value.droppedAlerted).filter { (task, why) -> alerts.dropped(task, why) }
        model.update { state ->
            val kept = state.droppedAlerted.filterKeys { id -> standing.any { it.first.id == id } }
            state.copy(droppedAlerted = kept + shown.mapNotNull { (task, _) -> task.enrichment?.let { task.id to it.inputHash } })
        }
    }

    /**
     * [usage]'s key problem alerted, if it hasn't been yet and can be seen: one that couldn't
     * (notifications off) is tried again at the next failed call and when the app starts.
     */
    private suspend fun alertKeyProblem(usage: AiUsage) {
        val problem = usage.keyProblem?.takeIf { usage.keyAlertDue } ?: return
        if (alerts.keyProblem(problem)) model.update { it.copy(aiUsage = it.aiUsage.alerted(problem)) }
    }

    /** A new key put in: the last key's failure isn't this one's, so it's tried at once, not after the rest. */
    suspend fun newKey() {
        model.update { it.copy(aiUsage = it.aiUsage.newKey()) }
    }

    /**
     * A model call that went through, counted in [month] (or a newer one counted since): its cost,
     * and the key working again if it wasn't, its alert then gone; not when a failure since, of a
     * call sent after it, found the problem standing.
     */
    suspend fun worked(costUsd: Double, refused: Boolean, month: String, at: Long) {
        var mended = false
        val day = Instant.ofEpochMilli(at).atZone(clock.zone()).toLocalDate().toString()
        var unusual: SpendAlert? = null
        model.update { state ->
            val before = state.aiUsage.forCall(month)
            val after = before.record(costUsd, refused, at)
            mended = before.keyProblem != null && after.keyProblem == null
            // The day's own count (D-188): with no cap, something going round in circles is told by what it costs.
            val days = SpendWatch.counted(state.days, day, costUsd)
            val lastHour = state.calls.count { it.job != CallRecord.PC_JOB && it.at > at - HOUR_MS } + 1
            unusual = SpendWatch.unusual(days, day, lastHour)?.takeIf { state.unusual?.day != day }?.let { SpendAlert(day, it) }
            state.copy(aiUsage = after, days = days, unusual = unusual ?: state.unusual)
        }
        if (mended) alerts.keyFixed()
        unusual?.let {
            Log.w(TAG, "Claude's spend today looks wrong: ${it.says}")
            alerts.unusualSpend(it.says)
        }
    }

    /**
     * What stops the model being asked now ([ModelHold]), or null: off, resting after a failed
     * call, or no room under the cap. Each call checks it under [calling] just before sending.
     */
    fun hold(interactive: Boolean = false): ModelHold? {
        val s = settings.value
        return ModelHold.of(claudeKey() != null, model.value.aiUsage, clock.now(), clock.zone(), s.aiMonthlyCapUsd, interactive)
    }

    /**
     * Held for each call to the model while its room is taken: the hold checked and the call counted
     * in flight, at its dearest, in one step ([call]), so calls made together can't pass the cap.
     */
    private val calling = Mutex()

    /** Calls sent and not back yet (AC-05): counted against the cap at their dearest. */
    private val inFlight = AtomicInteger()

    /**
     * A model call (AC-05): its room taken under [calling] for a moment (the model not held, an
     * [interactive] one through a rest; room under the cap beside the calls in flight), then [send]
     * with the lock let go, so the chat or a photo check doesn't wait behind an email's reading;
     * counted as it went, [cost] its price and whether it was declined, or its failure ([task], one
     * the API wouldn't take, isn't sent again till it changes).
     */
    suspend fun <T> call(interactive: Boolean, task: TaskItem? = null, record: ModelCalls.OnRecord<T>? = null, cost: (T) -> Pair<Double, Boolean>, send: suspend (at: Long) -> T): Called<T> {
        // A task let finish as Claude was switched off (D-189) goes on as if it were on: its rests and the cap still hold it.
        val mine = currentCoroutineContext()[ModelTask]
        val held = calling.withLock {
            // Let finish can outlive Claude's switch. Sleep still blocks any new paid request.
            val finishes = !asleep() && mine != null && mine in finishing && savedKey()?.isNotBlank() == true
            val hold = (if (finishes) ModelHold.of(true, model.value.aiUsage, clock.now(), clock.zone(), settings.value.aiMonthlyCapUsd, interactive) else hold(interactive))
                ?: ModelHold.Capped.takeIf {
                    !model.value.aiUsage.forMonth(AiUsage.monthOf(clock.now(), clock.zone())).allows(settings.value.aiMonthlyCapUsd, inFlight.get())
                }
            if (hold == null) inFlight.incrementAndGet()
            hold
        }
        if (held != null) return Called.Held(held)
        // Said as running while it's out, where it's no task's (D-189).
        val alone = Any().takeIf { mine == null }?.also { under[it] = Running(words(record?.job, record?.title), clock.now()) }
        // In flight from here: whatever follows, the count is let go.
        return try {
            // Counted in the month it's made in, as the cap was checked for (or a newer one counted since).
            val at = clock.now()
            val month = AiUsage.monthOf(at, clock.zone())
            // Sent, it's paid for: it comes back and is counted, whatever cancels its caller meanwhile (a
            // job stopped), which goes on at its next suspension.
            withContext<Called<T>>(NonCancellable) {
                try {
                    val value = send(at)
                    val (usd, refused) = cost(value)
                    worked(usd, refused, month, at)
                    record?.let { r -> r.read(value).let { (usage, outcome) -> keepCall(r, at, usage, outcome, usd) } }
                    Called.Answered(value)
                } catch (e: Throwable) {
                    failed(e, month, at, task)
                    record?.let { r -> keepCall(r, at, ModelCalls.Usage.NONE, "failed:" + Failures.classify(e).name.lowercase(), 0.0) }
                    Called.Failed(e)
                }
            }
        } finally {
            inFlight.decrementAndGet()
            alone?.let(under::remove)
        }
    }

    /** What [job]'s call about [title] is, in words (D-189): "Felix's answer: “Can I move the essay?”". */
    private fun words(job: ModelEffort.Job?, title: String?): String {
        val what = when (job) {
            ModelEffort.Job.Email, ModelEffort.Job.Assignment, ModelEffort.Job.Effort -> "A task read"
            ModelEffort.Job.Instruction -> "Something you told him, read"
            ModelEffort.Job.PhotoToTask -> "A photo read"
            ModelEffort.Job.Chat -> "Felix's answer"
            ModelEffort.Job.Reply -> "Felix's reply"
            ModelEffort.Job.Felix -> "A message from Felix"
            ModelEffort.Job.Tidy -> "The tidy"
            ModelEffort.Job.Research -> "A web search"
            ModelEffort.Job.Mail -> "Your mail read"
            ModelEffort.Job.Draft -> "A draft"
            ModelEffort.Job.LookRound -> "A look round your mail and messages"
            null -> "A call to Claude"
        }
        val about = title?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }?.let { if (it.length > MAX_WORDS_TITLE) it.take(MAX_WORDS_TITLE - 1).trimEnd() + "…" else it }
        return if (about == null) what else "$what: “$about”"
    }

    /** [r]'s call, made at [at], put on record (AC-07): what it used, how it went, what it cost. */
    private suspend fun keepCall(r: ModelCalls.OnRecord<*>, at: Long, usage: ModelCalls.Usage, outcome: String, usd: Double) {
        val call = CallRecord(
            at = at, job = r.job.name, title = r.title?.trim()?.take(MAX_CALL_TITLE), effort = ModelEffort.of(r.job).toString().lowercase(),
            inTokens = usage.inTokens, outTokens = usage.outTokens, cacheRead = usage.cacheRead, latencyMs = clock.now() - at, stop = usage.stop, outcome = outcome, costUsd = usd,
        )
        model.update { it.copy(calls = it.calls.plusCall(call)) }
    }

    /**
     * A job the PC's worker ran under Claude Code (D-177), put on record beside the calls: what it was, how long it took and how it
     * went. It made no call to the API, so it costs nothing here and the cap doesn't count it.
     */
    suspend fun pcJob(title: String, seconds: Int, outcome: String) {
        val call = CallRecord(at = clock.now() - seconds * 1000L, job = CallRecord.PC_JOB, title = title.take(MAX_CALL_TITLE), effort = CallRecord.ON_PC, latencyMs = seconds * 1000L, outcome = outcome)
        model.update { it.copy(calls = it.calls.plusCall(call)) }
    }

    /**
     * Whether the model can be asked now: on with its key in use, not resting after a failed call,
     * and with room under this month's cap for another. When it can't, what only the rules have
     * seen isn't due for it, so it isn't redone every sync while the cap is used up.
     */
    fun available(): Boolean = hold() == null

    /** Why a call waits, in words, by what [hold]s it: an instruction's or a chat message's note. */
    fun because(hold: ModelHold): String = when (hold) {
        ModelHold.Off -> "Waiting for Claude, which is off (Settings, Switches)"
        ModelHold.Resting -> "Waiting for Claude, resting ${ModelHold.restLeftMin(model.value.aiUsage, clock.now())} min more after a failed call"
        ModelHold.Capped -> "Waiting for Claude: this month's cap is reached"
    }

    /** When a failed call is tried again (AC-04): after its rest, or at the next chance where it has none. */
    fun retryWords(): String = ModelHold.restLeftMin(model.value.aiUsage, clock.now()).let { if (it > 0) "it's tried again in $it min" else "it's tried again at the next chance" }

    companion object {
        /**
         * A client for [key], at [endpoint] (Anthropic's, with none): the one place one's built, the
         * gateway's own and a stand-in's for the plumbing check (`ai-check`) alike.
         */
        fun build(key: String, endpoint: String? = null): AnthropicClient =
            AnthropicOkHttpClient.builder().apiKey(key).apply { if (endpoint != null) baseUrl(endpoint) }.maxRetries(2).build()

        private const val TAG = "Decrastination"

        /** Past the model's hour of rest, so the retry finds it over. */
        private const val RETRY_SLACK_MS = 60_000L

        private const val HOUR_MS = 3_600_000L

        /** The most of what a call was about that its record keeps (AC-07). */
        private const val MAX_CALL_TITLE = 80

        /** The most of what a call's about that the switches say of it (D-189). */
        private const val MAX_WORDS_TITLE = 60

        /** The most tasks remembered as refused as asked (AC-04): far more than there are. */
        private const val MAX_ENRICH_FAILED = 200
    }
}
