package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.block.QuietHours
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.enrich.Called
import com.thomaswcode.decrastination.enrich.ModelCalls
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Pricing
import com.thomaswcode.decrastination.enrich.WorkReader
import com.thomaswcode.decrastination.needs.Needs
import com.thomaswcode.decrastination.needs.NeedsAnswers
import com.thomaswcode.decrastination.needs.NeedsPrompts
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sources.SourceUnavailable
import com.thomaswcode.decrastination.sources.gmail.DraftThere
import com.thomaswcode.decrastination.sources.gmail.MailDrafts
import com.thomaswcode.decrastination.sources.gmail.MailReader
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** What the PC's worker says of a job it ran: its answer's text where it [ok], else [why]; and how long it took. */
@Serializable
data class WorkAnswer(val ok: Boolean, val answer: String = "", val seconds: Int = 0, val why: String = "")

/**
 * The mail's work on the server (docs/spec/needs.md, D-177 to D-179): Gmail's inbox read for what's waiting on you, the
 * readings and drafts queued, each run by the PC's worker while it's there and here otherwise, and what comes of each taken in,
 * the same way whoever ran it. The school's mail is the PC's alone to read, so its jobs wait for it. Nothing here is inside a
 * command: a read or a call can take a minute.
 */
class MailWork(
    private val db: Database,
    private val stores: Stores,
    private val needs: Needs,
    private val queue: WorkQueue,
    private val gateway: ModelGateway,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    private val reader: MailReader,
    private val drafts: MailDrafts,
    /** What every call's told of you, as the readings' are. */
    private val profile: () -> String,
    /** Whether a PC's worker is paired, and when one was last heard from. */
    private val hasWorker: () -> Boolean,
    private val workerSeen: () -> Long?,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** A conversation a reading was asked of, kept with its job: what its answer is laid on. */
    @Serializable
    private data class ThreadRef(val key: String, val version: String, val who: String, val subject: String, val receivedAt: Long)

    /**
     * Gmail's conversations as the last read here found them, by their keys and without their text: what a reading's answer is
     * held against ([asAsked]). Null till a read's been made since the start.
     */
    @Volatile
    private var lastRead: Map<String, MailThread>? = null

    /**
     * The jobs whose answers are being taken in. A worker sends its answer again when the first is slow to be answered, and
     * taking one in can be a whole session with Gmail: only one is taken, or a draft would be put there twice.
     */
    private val answering: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Whether the PC's worker is there: heard from within the last few minutes, as it says so each minute. */
    fun pcThere(now: Long = clock.now()): Boolean = workerSeen()?.let { it > now - PC_AWAY_MS } == true

    /** Whether the PC's there, kept for the phone and the website to show: written as it changes. */
    suspend fun presence() = needs.pc(pcThere())

    /**
     * Gmail read for what's waiting on you (D-178): every conversation of the last weeks by its flags, what's open settled by
     * them, and those that may be waiting, not judged as they are nor in a job already, queued for a reading, a few a job.
     * Their text is fetched only while something can read it, Claude here or a worker paired: otherwise the jobs would only pile up.
     */
    suspend fun readGmail() {
        val present = stores.secrets.present.value
        if (Secret.GmailAddress !in present || Secret.GmailAppPassword !in present) return needs.readFailed(Place.Gmail, "Gmail's inbox isn't read: no sign-in is saved on the website")
        val now = clock.now()
        val zone = clock.zone()
        val taskKeys = taskKeys()
        val state = stores.needs.value
        val judged = state.judged
        val listed = state.needs.filter { it.open && it.place == Place.Gmail }.mapTo(HashSet()) { it.key }
        val pending = queue.pending(TRIAGE)
        val readable = gateway.claudeKey() != null || hasWorker()
        val threads = try {
            reader.read(MailReader.Ask(now - WINDOW_MS, zone, wanted = { readable && it.key !in pending && NeedRules.candidate(it, judged, taskKeys) }, listed = listed))
        } catch (unavailable: SourceUnavailable) {
            return needs.readFailed(Place.Gmail, "Gmail's inbox isn't read: ${unavailable.message}")
        }
        lastRead = threads.associate { it.key to it.copy(text = null) }
        // Those in a job already came with no text (they weren't wanted), so they aren't among these.
        batches(needs.observed(Place.Gmail, threads, taskKeys), now, zone).forEach { batch ->
            val refs = batch.map { ThreadRef(it.key, it.version, it.who, it.subject, it.receivedAt) }
            queue.add(
                TRIAGE,
                WorkPayload(NeedsPrompts.TRIAGE, profile(), NeedsPrompts.triage(batch, now, zone), schema(NeedsPrompts.TRIAGE_SCHEMA), about = mapOf(THREADS to json.encodeToString(ListSerializer(ThreadRef.serializer()), refs))),
                needsPc = false, keys = batch.map { it.key }, now = now,
            )
        }
    }

    /** The Gmail conversations that are tasks already, by their keys: never listed beside their task. */
    private fun taskKeys(): Set<String> = stores.tasks.value.tasks.filter { it.source == Source.Gmail && it.isOpen }.mapTo(HashSet()) { NeedRules.key(Place.Gmail, it.sourceId) }

    /**
     * [threads] a few a job, and no more in one than a call's text holds whole ([Pricing.MAX_INPUT_CHARS]): the server's call
     * cuts what's longer, and a conversation cut short would be judged without its newest words.
     */
    private fun batches(threads: List<MailThread>, now: Long, zone: ZoneId): List<List<MailThread>> {
        val batches = mutableListOf<List<MailThread>>()
        var batch = emptyList<MailThread>()
        for (thread in threads) {
            if (batch.isNotEmpty() && (batch.size == BATCH || NeedsPrompts.triage(batch + thread, now, zone).length > Pricing.MAX_INPUT_CHARS)) {
                batches += batch
                batch = emptyList()
            }
            batch = batch + thread
        }
        if (batch.isNotEmpty()) batches += batch
        return batches
    }

    /**
     * Those of [asked], a reading's conversations, still as they were asked of. A reading can wait a while for its answer, and
     * what the mail has shown since stands over it: a newer message, your reply or theirs (theirs the next read asks of
     * afresh), the conversation out of the inbox, starred or a task now. With no read made since the start, all but the tasks,
     * and the next read settles the rest.
     */
    private fun asAsked(asked: List<MailThread>): List<MailThread> {
        val taskKeys = taskKeys()
        val seen = lastRead
        return asked.filter { ref -> ref.key !in taskKeys && (seen == null || seen[ref.key]?.let { it.version == ref.version && it.inInbox && !it.starred } == true) }
    }

    /**
     * The school's mail queued to be read by the PC (D-177), where a worker's paired and no read is waiting already: at once
     * where one's been asked for, else every few hours, outside quiet hours, as a read has the PC's browser for some minutes.
     */
    suspend fun schoolDue() {
        if (!hasWorker() || queue.any(SCHOOL_MAIL)) return
        val now = clock.now()
        val asked = stores.needs.value.school.askedAt != null
        val last = db.meta(SCHOOL_QUEUED)?.toLongOrNull() ?: 0
        if (!asked && (now - last < SCHOOL_EVERY_MS || QuietHours.isQuiet(now, clock.zone(), stores.settings.value))) return
        val zone = clock.zone()
        val state = stores.needs.value
        // What's judged already, so the PC doesn't open those again as they are: the open items, by what the list shows of each.
        val known = state.needs.filter { it.place == Place.School && it.open }.map { NeedsPrompts.SchoolKnown(it.who, it.subject, it.version.substringBefore('|'), waiting = true, it.what) }
        queue.add(
            SCHOOL_MAIL,
            WorkPayload(NeedsPrompts.SCHOOL_READ, "", NeedsPrompts.schoolRead(known, now, zone), schema(NeedsPrompts.SCHOOL_READ_SCHEMA), chrome = true, maxTurns = SCHOOL_TURNS, minutes = SCHOOL_MINUTES),
            needsPc = true, keys = emptyList(), now = now,
        )
        db.setMeta(SCHOOL_QUEUED, now.toString())
    }

    /** What the stores set going here ([Needs.Ports]): each once what asked for it stands, on its own time, as a read or a call can take a minute. */
    val ports = object : Needs.Ports {
        override fun draft(need: Need) = db.afterCommit { later("Queuing a draft") { queueDraft(need.key) } }

        override fun readSchool() = db.afterCommit { later("Queuing a read of the school's mail") { schoolDue() } }
    }

    /** The drafts asked for with no job of theirs to finish, queued: what a stop between the asking and the queuing left. */
    suspend fun rearm() {
        stores.needs.value.needs.filter { it.open && it.draft?.state == NeedDraft.State.Asked }.forEach { queueDraft(it.key) }
    }

    /**
     * [key]'s draft queued (D-179). Gmail's: its conversation read now, and the writing a job anyone can run, its answer put into
     * Gmail's drafts here. The school's: the PC's alone, which finds the conversation in Outlook, writes the reply and leaves it there.
     * A job is one asking's ([asking]): asked again of newer messages while an old job waits, it's queued again, and the old
     * job's answer is nobody's ([asked]).
     */
    private suspend fun queueDraft(key: String) {
        val need = stores.needs.value.needs.firstOrNull { it.key == key && it.open && it.draft?.state == NeedDraft.State.Asked } ?: return
        val now = clock.now()
        val zone = clock.zone()
        val voice = NeedsPrompts.voice(stores.settings.value.mailVoice)
        val about = mapOf(KEY to key, ASKED to need.draft?.at.toString())
        if (need.place == Place.School) {
            if (asking(need) in queue.pending(SCHOOL_DRAFT)) return
            queue.add(
                SCHOOL_DRAFT,
                WorkPayload(NeedsPrompts.SCHOOL_DRAFT, voice, NeedsPrompts.schoolDraft(need, now, zone), schema(NeedsPrompts.SCHOOL_DRAFT_SCHEMA), chrome = true, maxTurns = SCHOOL_TURNS, minutes = SCHOOL_MINUTES, about = about),
                needsPc = true, keys = listOf(asking(need)), now = now,
            )
            return
        }
        if (asking(need) in queue.pending(DRAFT)) return
        val conversation = try {
            reader.conversation(key.substringAfter(':'), zone)
        } catch (there: DraftThere) {
            // Nothing's written for it: a second draft would hide the one that's there.
            return needs.draftFailed(key, DRAFT_THERE)
        } catch (failed: IOException) {
            null
        } catch (unavailable: SourceUnavailable) {
            null
        } ?: return needs.draftFailed(key, "its conversation couldn't be read in Gmail")
        queue.add(
            DRAFT,
            WorkPayload(NeedsPrompts.DRAFT, listOf(profile(), voice).filter { it.isNotBlank() }.joinToString("\n\n"), NeedsPrompts.draft(need, conversation, now, zone), schema(NeedsPrompts.DRAFT_SCHEMA), about = about),
            needsPc = false, keys = listOf(asking(need)), now = now,
        )
    }

    /** What a draft's job is queued under: its item and that asking of it, so each asking has a job of its own. */
    private fun asking(need: Need): String = "${need.key}@${need.draft?.at}"

    /**
     * The item [work], a draft's job, was asked for, while it's still the asking the job answers: open, and that request
     * still waiting. Null once it's been overtaken: it was closed, or a newer message came, which drops what was asked of the
     * older ones ([NeedRules.judged]), whether or not a draft's been asked for again since.
     */
    private fun asked(work: Work): Need? {
        val about = work.payload.about
        return stores.needs.value.needs.firstOrNull { it.key == about[KEY] && it.open && it.draft?.state == NeedDraft.State.Asked && it.draft?.at.toString() == about[ASKED] }
    }

    /** Whether [work] is a draft's job that's been overtaken ([asked]): not worth running, as its words would answer nothing. */
    private fun overtaken(work: Work): Boolean = (work.kind == DRAFT || work.kind == SCHOOL_DRAFT) && asked(work) == null

    /** The oldest job waiting, for the PC's worker [worker] to run: what to run, never what it's about. A draft's overtaken is let go, never run. */
    fun forPc(worker: String): WorkJob? {
        while (true) {
            val work = queue.takeForPc(worker, clock.now()) ?: return null
            if (overtaken(work)) {
                queue.done(work.id, OVERTAKEN, clock.now())
                continue
            }
            return WorkJob(work.id, work.kind, work.payload.system, work.payload.second, work.payload.prompt, work.payload.schema, work.payload.chrome, work.payload.maxTurns, work.payload.minutes)
        }
    }

    /**
     * The worker [worker]'s [answer] for job [id], taken in as the server's own would be, and put on record beside Claude's
     * calls, as it cost none (D-177). Whether the job was theirs to answer: one given back for running late isn't, nor one
     * whose answer is being taken in already ([answering]).
     */
    suspend fun answered(id: String, worker: String, answer: WorkAnswer): Boolean {
        if (!answering.add(id)) return false
        try {
            val work = queue.taken(id, worker) ?: return false
            val outcome = if (answer.ok) settled(work, answer.answer, "Its answer couldn't be read") else failed(work, answer.why.ifBlank { "The PC couldn't run it" })
            gateway.pcJob(TITLES[work.kind] ?: work.kind, answer.seconds.coerceIn(0, MAX_SECONDS), outcome)
            return true
        } finally {
            answering.remove(id)
        }
    }

    /**
     * [text], [work]'s answer, taken in ([taken]), and how the job went, for the record: done, or failed, [unread] why where
     * it can't be read as an answer. Something going wrong in the taking in (a store that can't be written, Gmail failing
     * some new way) fails the job too: it's never left taken with nobody running it, which nothing but a restart would undo.
     */
    private suspend fun settled(work: Work, text: String?, unread: String): String {
        val used = try {
            text != null && taken(work, text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Log.w(Log.TAG, "A job's answer couldn't be taken in (${work.kind}): ${failed::class.simpleName}")
            return failed(work, "Its answer couldn't be taken in")
        }
        if (!used) return failed(work, unread)
        queue.done(work.id, "used", clock.now())
        return "used"
    }

    /**
     * What the server does of the queue each minute: a job the PC took and never answered given back; and the jobs it can run
     * itself run here, through the API and under the cap, a few a turn: at once with the PC away, and once one's waited a few
     * minutes with it there, so nothing waits for the PC but what only it can do. With Claude off or resting they wait, for the
     * PC or for Claude.
     */
    suspend fun runHere() {
        queue.overdue(clock.now()).forEach { gaveUp(it, "the PC didn't answer in time") }
        repeat(MAX_A_TURN) {
            if (gateway.claudeKey() == null || !gateway.available()) return
            val now = clock.now()
            // With the PC there a job is left to it for a few minutes: past that it's busy (the school's mail has it a quarter of an hour) or paused.
            val work = queue.takeForServer(now, queuedBy = if (pcThere(now)) now - LEFT_TO_PC_MS else now) ?: return
            if (overtaken(work)) queue.done(work.id, OVERTAKEN, now) else run(work)
        }
    }

    private suspend fun run(work: Work) {
        val job = if (work.kind == DRAFT) ModelEffort.Job.Draft else ModelEffort.Job.Mail
        val client = gateway.client(job) ?: return queue.release(work.id)
        val reader = WorkReader(client)
        val called = try {
            gateway.call(
                interactive = false,
                record = ModelCalls.OnRecord(job, TITLES[work.kind]) { r: WorkReader.Result -> r.usage to ModelCalls.outcome(r.refused, r.text == null) },
                cost = { r: WorkReader.Result -> r.costUsd to r.refused },
            ) { reader.ask(job, work.payload.system, work.payload.second, work.payload.prompt, plain(work.payload.schema)) }
        } catch (cancelled: CancellationException) {
            queue.release(work.id)
            throw cancelled
        }
        when (called) {
            is Called.Held -> queue.release(work.id)
            is Called.Failed -> failed(work, "Claude couldn't be asked")
            is Called.Answered -> try {
                settled(work, called.value.text, if (called.value.refused) "Claude declined it" else "Its answer couldn't be read")
            } catch (cancelled: CancellationException) {
                queue.release(work.id)
                throw cancelled
            }
        }
    }

    /** [work] failed, [why]: tried once more by whoever takes it next, or given up, and what it was for told. How it went, for the record. */
    private suspend fun failed(work: Work, why: String): String {
        if (queue.failed(work.id, why, clock.now())) gaveUp(work, why.replaceFirstChar(Char::lowercase))
        return "failed"
    }

    /** [work] given up, [why]: a draft's item says so, a read of the school's mail too, and a reading's conversations aren't asked of again as they are, what's listed left alone. */
    private suspend fun gaveUp(work: Work, why: String) {
        Log.w(Log.TAG, "A job of the queue was given up (${work.kind})")
        when (work.kind) {
            DRAFT, SCHOOL_DRAFT -> asked(work)?.let { needs.draftFailed(it.key, why) }
            SCHOOL_MAIL -> needs.readFailed(Place.School, "The school's mail couldn't be read: $why")
            TRIAGE -> needs.unjudged(threads(work))
        }
    }

    /** [text], [work]'s answer, taken in: whether it could be read as one. */
    private suspend fun taken(work: Work, text: String): Boolean {
        when (work.kind) {
            TRIAGE -> {
                val asked = threads(work)
                val judged = NeedsAnswers.triage(text, asked) ?: return false
                needs.judged(asAsked(asked), judged)
            }
            DRAFT -> {
                // Overtaken while it was written: its words answer messages no longer the newest, or an asking since made again.
                val key = asked(work)?.key ?: return true
                val body = NeedsAnswers.draft(text) ?: return false
                try {
                    drafts.reply(key.substringAfter(':'), body)
                    needs.drafted(key, body)
                } catch (there: DraftThere) {
                    // One came while this was written: it stays the only one.
                    needs.draftFailed(key, DRAFT_THERE)
                } catch (failed: IOException) {
                    Log.w(Log.TAG, "A draft couldn't be put into Gmail: ${failed::class.simpleName}")
                    needs.draftFailed(key, "Gmail didn't take it")
                } catch (unavailable: SourceUnavailable) {
                    needs.draftFailed(key, unavailable.message.orEmpty())
                }
            }
            SCHOOL_MAIL -> {
                val read = NeedsAnswers.school(text, clock.now(), clock.zone()) ?: return false
                if (read.failed != null) needs.readFailed(Place.School, read.failed!!) else needs.schoolRead(read.threads, read.judged)
            }
            SCHOOL_DRAFT -> {
                val key = asked(work)?.key ?: return true
                val drafted = NeedsAnswers.schoolDraft(text) ?: return false
                drafted.text?.let { needs.drafted(key, it) } ?: needs.draftFailed(key, drafted.why)
            }
            else -> return false
        }
        return true
    }

    /** The conversations [work], a reading, was asked of. */
    private fun threads(work: Work): List<MailThread> =
        work.payload.about[THREADS]?.let { runCatching { json.decodeFromString(ListSerializer(ThreadRef.serializer()), it) }.getOrNull() }.orEmpty()
            .map { MailThread(it.key, Place.Gmail, it.version, it.who, null, it.subject, it.receivedAt, newestMine = false, inInbox = true, starred = false) }

    /** The jobs long finished let go. */
    fun tidy() = queue.tidy(clock.now() - KEEP_DONE_MS)

    private fun later(what: String, work: suspend () -> Unit) {
        scope.launch {
            try {
                work()
            } catch (failed: IOException) {
                Log.w(Log.TAG, "$what failed: ${failed::class.simpleName}")
            }
        }
    }

    companion object {
        const val TRIAGE = "mail-triage"
        const val DRAFT = "mail-draft"
        const val SCHOOL_MAIL = "school-mail"
        const val SCHOOL_DRAFT = "school-draft"

        /** What each kind is called on the record of calls. */
        private val TITLES = mapOf(TRIAGE to "what's waiting on you", DRAFT to "a reply's draft", SCHOOL_MAIL to "the school's mail read", SCHOOL_DRAFT to "a draft in the school's mail")
        private const val THREADS = "threads"
        private const val KEY = "key"
        private const val ASKED = "asked"

        /** Why no draft's made for a conversation that holds one already (D-179), as an item says it: after "The draft wasn't made: ". */
        const val DRAFT_THERE = "there's a draft in this conversation already, and Gmail shows only one: send or delete it, then try again"

        /** How a draft's job overtaken before it ran is said to have gone. */
        private const val OVERTAKEN = "overtaken"
        private const val SCHOOL_QUEUED = "school-queued"

        /** How far back the mail is read: three weeks, as a conversation older than that is no longer waiting on anything. */
        const val WINDOW_MS = 21 * 24 * 3_600_000L

        /** Conversations a reading's asked of at once. */
        private const val BATCH = 8

        /** How often the PC reads the school's mail while it's on (D-177). */
        const val SCHOOL_EVERY_MS = 3 * 3_600_000L
        private const val SCHOOL_TURNS = 120
        private const val SCHOOL_MINUTES = 15

        /** The PC's away once it's said nothing for this long: it says it's there each minute. */
        const val PC_AWAY_MS = 3 * 60_000L

        /** How long a job's left for a PC that's there before the server runs it itself. */
        const val LEFT_TO_PC_MS = 3 * 60_000L

        /** The most jobs the server runs itself in a minute's turn. */
        private const val MAX_A_TURN = 3
        private const val MAX_SECONDS = 3_600
        private const val KEEP_DONE_MS = 7 * 24 * 3_600_000L

        /** [schema], one of the prompts', as a job holds it. */
        fun schema(schema: Map<String, Any>): JsonObject = element(schema) as JsonObject

        private fun element(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to element(v) })
            is List<*> -> JsonArray(value.map(::element))
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }

        /** A job's schema as a call's own takes it. */
        fun plain(schema: JsonObject): Map<String, Any> = schema.mapValues { (_, v) -> plainOf(v) ?: "" }

        private fun plainOf(element: JsonElement): Any? = when (element) {
            is JsonNull -> null
            is JsonObject -> element.mapValues { (_, v) -> plainOf(v) }
            is JsonArray -> element.map(::plainOf)
            is JsonPrimitive -> if (element.isString) element.content else element.booleanOrNull ?: element.longOrNull ?: element.content
        }
    }
}
