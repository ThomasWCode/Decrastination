package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatNeeds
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
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.enrich.ModelCalls
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Pricing
import com.thomaswcode.decrastination.enrich.Running
import com.thomaswcode.decrastination.enrich.WorkReader
import com.thomaswcode.decrastination.felix.DraftAsk
import com.thomaswcode.decrastination.felix.FelixWords
import com.thomaswcode.decrastination.felix.LookUp
import com.thomaswcode.decrastination.felix.Reach
import com.thomaswcode.decrastination.felix.ReachText
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.needs.Needs
import com.thomaswcode.decrastination.needs.NeedsAnswers
import com.thomaswcode.decrastination.needs.NeedsPrompts
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sources.SourceUnavailable
import com.thomaswcode.decrastination.sources.gmail.DraftThere
import com.thomaswcode.decrastination.sources.gmail.MailDrafts
import com.thomaswcode.decrastination.sources.gmail.MailReader
import java.io.IOException
import java.sql.SQLException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
data class WorkAnswer(val ok: Boolean, val answer: String = "", val seconds: Int = 0, val why: String = "", val ended: Boolean = false, val claim: String? = null)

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
    /** WhatsApp's messages (D-181), and the calendar's events as the phone last read them: what a chat's reading is made from (D-183). */
    private val messages: () -> MessageStore,
    private val calendar: () -> List<CalendarEvent>,
    /** What comes of what Felix asked for (D-182), said in the chat. */
    private val felix: Felix,
    private val awaitWake: suspend () -> Unit = {},
) {
    /** What the jobs Felix set going come back to: the conversation. */
    interface Felix {
        /** What the PC [found] in the school's mail for [words], to answer message [messageId] with. */
        suspend fun found(messageId: String, words: String, question: String, found: String)

        /** That search not made, [why]. */
        suspend fun notFound(words: String, why: String)

        /** [line], what came of a draft, as a note in the chat. */
        suspend fun say(line: String)

        /** Him asked, with what's been found, if he can be. */
        suspend fun answer()
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** A conversation a reading was asked of, kept with its job: what its answer is laid on. */
    @Serializable
    private data class ThreadRef(val key: String, val version: String, val who: String, val subject: String, val receivedAt: Long, val address: String? = null)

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

    /** Sleeping polls don't update presence. Give a paired worker time to poll before paying for its work. */
    private fun waitingAfterWake(now: Long): Boolean = queue.reconnecting(now, LEFT_TO_PC_MS) && hasWorker()

    /** Keep the last displayed state during reconnect. Only a real poll can make an absent PC present. */
    suspend fun presence() {
        val now = clock.now()
        val there = pcThere(now)
        if (there || !waitingAfterWake(now)) needs.pc(there)
    }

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
        val (events, tasks) = beside(now, zone)
        batches(needs.observed(Place.Gmail, threads, taskKeys, since = now), events, tasks, now, zone).forEach { batch ->
            val refs = batch.map { ThreadRef(it.key, it.version, it.who, it.subject, it.receivedAt, it.address) }
            queue.add(
                TRIAGE,
                WorkPayload(NeedsPrompts.TRIAGE, profile(), NeedsPrompts.triage(batch, events, tasks, now, zone), schema(NeedsPrompts.TRIAGE_SCHEMA), about = mapOf(THREADS to json.encodeToString(ListSerializer(ThreadRef.serializer()), refs))),
                needsPc = false, keys = batch.map { it.key }, now = now,
            )
        }
    }

    /**
     * WhatsApp's chats looked over for what needs you beyond a reply (D-183): what's listed settled by them, and those left a few hours,
     * of which WhatsApp told you, queued for a reading, a few a job, beside the fortnight's calendar and the open tasks. Nothing while
     * no message is held, as that says nothing of the chats.
     */
    suspend fun readChats() {
        val now = clock.now()
        val zone = clock.zone()
        val held = messages().chats(since = now - ChatNeeds.AGED_MS)
        if (held.isEmpty()) return
        val wanted = needs.chatsSeen(held.map { it.now }).mapTo(HashSet()) { it.key }
        if (gateway.claudeKey() == null && !hasWorker()) return
        val pending = queue.pending(CHATS)
        val (events, tasks) = beside(now, zone)
        val refs = mutableListOf<ThreadRef>()
        val texts = mutableListOf<NeedsPrompts.ChatText>()
        fun enqueue() {
            if (refs.isEmpty()) return
            // The queue is replicated. Keep the hashed keys and times in it, never the messages or the rendered prompt.
            queue.add(
                CHATS,
                WorkPayload("", prompt = "", schema = JsonObject(emptyMap()), about = mapOf(THREADS to json.encodeToString(ListSerializer(ThreadRef.serializer()), refs))),
                needsPc = false, keys = refs.map { it.key }, now = now,
            )
            refs.clear()
            texts.clear()
        }
        fun fits(next: NeedsPrompts.ChatText) = NeedsPrompts.chats(texts + next, events, tasks, now, zone).length <= Pricing.MAX_INPUT_CHARS
        var tooLong = false
        for (one in held) {
            if (one.now.key !in wanted || one.now.key in pending) continue
            val text = chatText(one) ?: continue
            if (texts.isNotEmpty() && (texts.size == CHAT_BATCH || !fits(text))) enqueue()
            if (texts.isEmpty() && !fits(text)) {
                tooLong = true
                continue
            }
            texts += text
            refs += ThreadRef(one.now.key, one.now.newest.toString(), "", "", one.now.theirs)
        }
        enqueue()
        if (tooLong) needs.readFailed(Place.WhatsApp, "A chat with the calendar and tasks is too long to read in full. It will be tried again.")
    }

    private fun chatText(one: MessageStore.ChatHeld): NeedsPrompts.ChatText? {
        val said = messages().last(one.chat, CHAT_MESSAGES)
        if (said.lastOrNull()?.at != one.now.newest) return null
        return NeedsPrompts.ChatText(one.now.name.ifBlank { "a number with no name" }, said.any { it.group }, said)
    }

    /** Prepare either runner's input only in memory. A changed source or a batch that no longer fits needs a fresh read. */
    private fun forReading(work: Work): WorkPayload? {
        if (work.kind != CHATS) return work.payload
        return try {
            chatPayload(work)
        } catch (failed: Exception) {
            // No runner took delivery. A transient read failure mustn't strand a claim until the server restarts.
            queue.release(work.id)
            throw failed
        }
    }

    private fun chatPayload(work: Work): WorkPayload? {
        val refs = threads(work)
        if (refs.isEmpty()) return null
        val held = messages().chats(clock.now() - ChatNeeds.AGED_MS).associateBy { it.now.key }
        val texts = refs.map { ref ->
            val one = held[ref.key] ?: return null
            if (one.now.newest.toString() != ref.version || one.now.theirs != ref.receivedAt) return null
            chatText(one) ?: return null
        }
        val zone = clock.zone()
        val (events, tasks) = beside(work.createdAt, zone)
        val prompt = NeedsPrompts.chats(texts, events, tasks, work.createdAt, zone)
        if (prompt.length > Pricing.MAX_INPUT_CHARS) return null
        return WorkPayload(NeedsPrompts.CHATS, profile(), prompt, schema(NeedsPrompts.CHATS_SCHEMA))
    }

    /** What a reading's shown beside what it reads, for what's worth knowing (D-183, D-197): the fortnight's calendar and the open tasks, a line each. */
    private fun beside(now: Long, zone: ZoneId): Pair<List<String>, List<String>> {
        val events = calendar().filter { it.end > now && it.start < now + InstructionPrompts.EVENTS_AHEAD_MS }.sortedBy { it.start }.take(InstructionPrompts.MAX_EVENTS).map { eventLine(it, zone) }
        val tasks = stores.tasks.value.tasks.filter { it.isOpen && !it.hidden }.sortedBy { it.dueAt ?: Long.MAX_VALUE }.take(MAX_TASKS)
            .map { t -> t.title + t.dueAt?.let { ", due " + Instant.ofEpochMilli(it).atZone(zone).format(WHEN) }.orEmpty() }
        return events to tasks
    }

    /** [e] as a chat's reading is shown it: "Driving lesson, Fri 18 Dec 16:00 to 17:00"; an all-day one by its day, as the calendar keeps it, in UTC. */
    private fun eventLine(e: CalendarEvent, zone: ZoneId): String =
        if (e.allDay) "${e.title}, all day ${Instant.ofEpochMilli(e.start).atZone(ZoneId.of("UTC")).format(DAY)}"
        else "${e.title}, ${Instant.ofEpochMilli(e.start).atZone(zone).format(WHEN)} to ${Instant.ofEpochMilli(e.end).atZone(zone).format(if (e.end - e.start < DAY_MS) TIME else WHEN)}"

    /** Those of [asked], chats a reading was asked of, with nothing said in them since: a newer message is read by itself, once it's been left a while. */
    private fun chatsAsAsked(asked: List<MailThread>): List<MailThread> {
        val now = messages().chats(since = clock.now() - ChatNeeds.AGED_MS).associate { it.now.key to it.now }
        return asked.mapNotNull { ref ->
            val chat = now[ref.key]?.takeIf { ChatNeeds.same(ref.version, it.newest) } ?: return@mapNotNull null
            ref.copy(who = chat.name.ifBlank { "A chat" })
        }
    }

    /** The Gmail conversations that are tasks already, by their keys: never listed beside their task. */
    private fun taskKeys(): Set<String> = stores.tasks.value.tasks.filter { it.source == Source.Gmail && it.isOpen }.mapTo(HashSet()) { NeedRules.key(Place.Gmail, it.sourceId) }

    /**
     * [threads] a few a job, and no more in one than a call's text holds whole ([Pricing.MAX_INPUT_CHARS]): the server's call
     * cuts what's longer, and a conversation cut short would be judged without its newest words.
     */
    private fun batches(threads: List<MailThread>, events: List<String>, tasks: List<String>, now: Long, zone: ZoneId): List<List<MailThread>> {
        val batches = mutableListOf<List<MailThread>>()
        var batch = emptyList<MailThread>()
        for (thread in threads) {
            if (batch.isNotEmpty() && (batch.size == BATCH || NeedsPrompts.triage(batch + thread, events, tasks, now, zone).length > Pricing.MAX_INPUT_CHARS)) {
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
     * where one's been asked for, else every few hours, at any hour (D-194).
     */
    suspend fun schoolDue() {
        if (!hasWorker() || queue.any(SCHOOL_MAIL)) return
        val now = clock.now()
        val asked = stores.needs.value.school.askedAt != null
        val last = db.meta(SCHOOL_QUEUED)?.toLongOrNull() ?: 0
        if (!asked && now - last < SCHOOL_EVERY_MS) return
        val zone = clock.zone()
        val state = stores.needs.value
        val known = NeedsPrompts.schoolKnown(state.needs, state.dates, state.judged)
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

    /**
     * Where Felix looks in your mail and messages, has the PC search the school's, and has an email drafted (D-182). Each look reads and
     * changes nothing; a look that fails is said in what it brings, as his answer's to go on without it.
     */
    val reach = object : Reach {
        override val there = true

        override suspend fun look(look: LookUp): String {
            val zone = clock.zone()
            return try {
                when (look) {
                    is LookUp.Mail -> ReachText.mail(look.words, reader.search(look.words), zone)
                    is LookUp.Email -> reader.whole(look.id, zone).let { found -> ReachText.email(look.id, found?.first, found?.second) }
                    is LookUp.Chats -> withContext(Dispatchers.IO) { ReachText.messages(look.words, messages().search(look.words.split(Regex("""\s+""")).filter { it.isNotEmpty() }.take(MAX_SEARCH_WORDS), MAX_FOUND), zone) }
                    is LookUp.Recent -> withContext(Dispatchers.IO) { recent(zone) }
                    is LookUp.Chat -> withContext(Dispatchers.IO) { chat(look, zone) }
                    // Files' are the box's (D-191), looked at by [FileLooks]: none reaches here.
                    is LookUp.File, is LookUp.Attachments -> ReachText.failed(look, "it isn't the mail's to look at")
                }
            } catch (unavailable: SourceUnavailable) {
                ReachText.failed(look, unavailable.message.orEmpty())
            } catch (failed: SQLException) {
                Log.w(Log.TAG, "A look in the messages failed: ${failed::class.simpleName}")
                ReachText.failed(look, "the messages couldn't be read")
            }
        }

        /** The newest in each chat spoken in within the last few days. */
        private fun recent(zone: ZoneId): String =
            ReachText.recent(messages().chats(since = clock.now() - RECENT_MS).take(MAX_RECENT).map { it.now.name to messages().last(it.chat, RECENT_EACH) }, zone)

        /** What was last said in the chat [look] names, or on its day and a little either side. */
        private fun chat(look: LookUp.Chat, zone: ZoneId): String {
            val chats = messages().named(look.name)
            val (id, name) = chats.firstOrNull() ?: return ReachText.chat(messages().label(look.name), null, emptyList(), emptyList(), zone)
            val found = look.day.let { day ->
                if (day == null) messages().last(id, CHAT_READ)
                else messages().last(id, CHAT_READ, before = day.plusDays(1).atStartOfDay(zone).plusHours(6).toInstant().toEpochMilli(), from = day.atStartOfDay(zone).toInstant().toEpochMilli())
            }
            return ReachText.chat(look.name, name, found, chats.drop(1).map { it.second }.distinct().take(MAX_OTHERS), zone)
        }

        override suspend fun askSchool(words: String, messageId: String, question: String): Boolean {
            val now = clock.now()
            val key = "$messageId|$words"
            if (key !in queue.pending(SCHOOL_SEARCH)) queue.add(
                SCHOOL_SEARCH,
                WorkPayload(
                    NeedsPrompts.SCHOOL_SEARCH, "", NeedsPrompts.schoolSearch(words, question, now, clock.zone()), schema(NeedsPrompts.SCHOOL_SEARCH_SCHEMA), chrome = true, maxTurns = SCHOOL_TURNS, minutes = SCHOOL_MINUTES,
                    about = mapOf(WORDS to words, MESSAGE to messageId, QUESTION to question),
                ),
                needsPc = true, keys = listOf(key), now = now,
            )
            return pcThere(now)
        }

        override suspend fun draft(ask: DraftAsk): String? {
            val listed = ask.replyTo?.let { key -> stores.needs.value.needs.firstOrNull { it.key == key && it.open } }
            if (listed != null) return when {
                needs.askDraft(listed.key, ask.say) -> null
                listed.draft?.state == NeedDraft.State.Saved -> "there's one saved for it already: open it in your mail"
                else -> "one's being written for it already"
            }
            if (ask.place == Place.School && ask.replyTo != null) return "that conversation isn't waiting on you any more"
            later("Queuing a draft") { queueDraft(ask) }
            return null
        }
    }

    /** [ask]'s draft queued, a reply in a conversation that isn't listed, or a new email (D-182): what it's about goes with the job, as nothing else keeps it. */
    private suspend fun queueDraft(ask: DraftAsk) {
        val now = clock.now()
        val zone = clock.zone()
        val voice = NeedsPrompts.voice(stores.settings.value.mailVoice)
        val second = listOf(profile(), voice).filter { it.isNotBlank() }.joinToString("\n\n")
        if (ask.place == Place.School) {
            queue.add(
                SCHOOL_DRAFT,
                WorkPayload(NeedsPrompts.SCHOOL_DRAFT, voice, NeedsPrompts.schoolFresh(ask.to, ask.say, now, zone), schema(NeedsPrompts.SCHOOL_DRAFT_SCHEMA), chrome = true, maxTurns = SCHOOL_TURNS, minutes = SCHOOL_MINUTES, about = mapOf(TO to ask.to)),
                needsPc = true, keys = emptyList(), now = now,
            )
            return
        }
        val thread = ask.replyTo?.substringAfter(':')
        if (thread == null) {
            queue.add(DRAFT, WorkPayload(NeedsPrompts.FRESH, second, NeedsPrompts.fresh(Place.Gmail, ask.to, ask.say, now, zone), schema(NeedsPrompts.FRESH_SCHEMA), about = mapOf(TO to ask.to)), needsPc = false, keys = emptyList(), now = now)
            return
        }
        val (subject, conversation) = try {
            // Read as a draft's always is, so one there already stops it ([DraftThere]); its subject beside it.
            val text = reader.conversation(thread, zone)
            reader.whole(thread, zone)?.first.orEmpty() to text
        } catch (there: DraftThere) {
            return felix.say(FelixWords.notDrafted(null, NeedRules.DRAFT_THERE.lowerFirst()))
        } catch (failed: IOException) {
            "" to null
        } catch (unavailable: SourceUnavailable) {
            "" to null
        }
        if (conversation == null) return felix.say(FelixWords.notDrafted(null, "its conversation couldn't be read in Gmail"))
        queue.add(DRAFT, WorkPayload(NeedsPrompts.DRAFT, second, NeedsPrompts.reply(subject, ask.say, conversation, now, zone), schema(NeedsPrompts.DRAFT_SCHEMA), about = mapOf(THREAD to thread)), needsPc = false, keys = emptyList(), now = now)
    }

    private fun String.lowerFirst() = replaceFirstChar(Char::lowercase)

    /** The draft of [key] saved, its words [text]: said on its item, and in the chat where it was asked for there (D-182). */
    private suspend fun saved(key: String, text: String) {
        val need = stores.needs.value.needs.firstOrNull { it.key == key }
        needs.drafted(key, text)
        if (need?.draft?.say != null) felix.say(FelixWords.drafted(need.place, need.who, reply = true, text))
    }

    /** The draft of [key] not made, [why]: said as [saved] is. */
    private suspend fun notSaved(key: String, why: String) {
        val need = stores.needs.value.needs.firstOrNull { it.key == key }
        needs.draftFailed(key, why)
        if (need?.draft?.say != null) felix.say(FelixWords.notDrafted(need.who, why.lowerFirst().trimEnd('.')))
    }

    /** The PC's searches nobody's come to make in two days let go, and said (D-182): an answer that late is no answer. */
    suspend fun oldSearches() = queue.waitingSince(SCHOOL_SEARCH, clock.now() - SEARCH_KEPT_MS).forEach { work ->
        queue.done(work.id, OVERTAKEN, clock.now())
        felix.notFound(work.payload.about[WORDS].orEmpty(), "the PC hasn't been on for two days")
    }

    /** The drafts asked for with no job of theirs to finish, queued: what a stop between the asking and the queuing left. */
    suspend fun rearm() {
        stores.needs.value.needs.filter { it.open && it.draft?.state == NeedDraft.State.Asked }.forEach {
            awaitWake()
            queueDraft(it.key)
        }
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
            return notSaved(key, NeedRules.DRAFT_THERE)
        } catch (failed: IOException) {
            null
        } catch (unavailable: SourceUnavailable) {
            null
        } ?: return notSaved(key, "its conversation couldn't be read in Gmail")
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

    /** Whether [work] is an item's draft's job that's been overtaken ([asked]): not worth running, as its words would answer nothing. */
    private fun overtaken(work: Work): Boolean = (work.kind == DRAFT || work.kind == SCHOOL_DRAFT) && KEY in work.payload.about && asked(work) == null

    /** What the PC's running now, as the switches say it (D-189): its job, in words, and since when. */
    fun runningOnPc(): List<Running> = queue.takenByPc().map { Running("Your PC: ${KIND_WORDS[it.kind] ?: "a job"}", it.at) }

    fun stoppingOnPc(): List<Running> = queue.takenByPc(stopping = true).map {
        Running("Stopping on your PC: ${KIND_WORDS[it.kind] ?: "a job"}. Waiting for confirmation.", it.at)
    }

    /** The oldest job waiting, for the PC's worker [worker] to run: what to run, never what it's about. A draft's overtaken is let go, never run. */
    fun forPc(worker: String): WorkJob? {
        while (true) {
            val work = queue.takeForPc(worker, clock.now()) ?: return null
            val payload = forReading(work)
            if (payload == null || overtaken(work)) {
                queue.done(work.id, OVERTAKEN, clock.now())
                continue
            }
            return WorkJob(work.id, work.kind, payload.system, payload.second, payload.prompt, payload.schema, payload.chrome, payload.maxTurns, payload.minutes, queue.claim(worker))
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
        oldSearches()
        repeat(MAX_A_TURN) {
            if (gateway.claudeKey() == null || !gateway.available()) return
            val now = clock.now()
            // Even work returned to the queue during sleep can be older than the normal waiting period.
            if (waitingAfterWake(now)) return
            // With the PC there a job is left to it for a few minutes: past that it's busy (the school's mail has it a quarter of an hour) or paused.
            val work = queue.takeForServer(now, queuedBy = if (pcThere(now)) now - LEFT_TO_PC_MS else now) ?: return
            if (overtaken(work)) queue.done(work.id, OVERTAKEN, now) else run(work)
        }
    }

    private suspend fun run(work: Work) {
        val payload = forReading(work) ?: return queue.done(work.id, OVERTAKEN, clock.now())
        val job = if (work.kind == DRAFT) ModelEffort.Job.Draft else ModelEffort.Job.Mail
        val client = gateway.client(job) ?: return queue.release(work.id)
        val reader = WorkReader(client)
        val called = try {
            gateway.call(
                interactive = false,
                record = ModelCalls.OnRecord(job, TITLES[work.kind]) { r: WorkReader.Result -> r.usage to ModelCalls.outcome(r.refused, r.text == null) },
                cost = { r: WorkReader.Result -> r.costUsd to r.refused },
            ) { reader.ask(job, payload.system, payload.second, payload.prompt, plain(payload.schema)) }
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
            DRAFT, SCHOOL_DRAFT -> if (KEY in work.payload.about) asked(work)?.let { notSaved(it.key, why) } else felix.say(FelixWords.notDrafted(work.payload.about[TO], why))
            SCHOOL_MAIL -> needs.readFailed(Place.School, "The school's mail couldn't be read: $why")
            SCHOOL_SEARCH -> felix.notFound(work.payload.about[WORDS].orEmpty(), why)
            TRIAGE, CHATS -> needs.unjudged(threads(work))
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
            CHATS -> {
                val asked = threads(work)
                val judged = NeedsAnswers.chats(text, asked) ?: return false
                needs.judged(chatsAsAsked(asked), judged)
            }
            SCHOOL_SEARCH -> {
                val search = NeedsAnswers.schoolSearch(text) ?: return false
                val about = work.payload.about
                val words = about[WORDS].orEmpty()
                search.failed?.let { felix.notFound(words, it) } ?: run {
                    felix.found(about[MESSAGE].orEmpty(), words, about[QUESTION].orEmpty(), search.text)
                    // Asked on its own time: the PC's answer is being taken in, and a call can take a minute.
                    later("Answering from the school's mail") { felix.answer() }
                }
            }
            // One with no item of its own, asked for in the chat (D-182): what comes of it is said there.
            DRAFT if KEY !in work.payload.about -> return unlisted(work, text)
            SCHOOL_DRAFT if KEY !in work.payload.about -> {
                val drafted = NeedsAnswers.schoolDraft(text) ?: return false
                val to = work.payload.about[TO]
                felix.say(drafted.text?.let { FelixWords.drafted(Place.School, to, reply = false, it) } ?: FelixWords.notDrafted(to, drafted.why.lowerFirst().trimEnd('.')))
            }
            DRAFT -> {
                // Overtaken while it was written: its words answer messages no longer the newest, or an asking since made again.
                val key = asked(work)?.key ?: return true
                val body = NeedsAnswers.draft(text) ?: return false
                put { drafts.reply(key.substringAfter(':'), body) }?.let { why -> notSaved(key, why) } ?: saved(key, body)
            }
            SCHOOL_MAIL -> {
                val read = NeedsAnswers.school(text, clock.now(), clock.zone()) ?: return false
                if (read.failed != null) needs.readFailed(Place.School, read.failed!!) else needs.schoolRead(read.threads, read.judged)
            }
            SCHOOL_DRAFT -> {
                val key = asked(work)?.key ?: return true
                val drafted = NeedsAnswers.schoolDraft(text) ?: return false
                drafted.text?.let { saved(key, it) } ?: notSaved(key, drafted.why)
            }
            else -> return false
        }
        return true
    }

    /** A draft put into Gmail: null where it was, else why not. */
    private suspend fun put(draft: suspend () -> Unit): String? = try {
        draft()
        null
    } catch (there: DraftThere) {
        // One came while this was written: it stays the only one.
        NeedRules.DRAFT_THERE
    } catch (failed: IOException) {
        Log.w(Log.TAG, "A draft couldn't be put into Gmail: ${failed::class.simpleName}")
        "Gmail didn't take it"
    } catch (unavailable: SourceUnavailable) {
        unavailable.message.orEmpty()
    }

    /** [text], the words of a Gmail draft with no item of its own (D-182), put there, a reply or a new email, and what came of it said in the chat. */
    private suspend fun unlisted(work: Work, text: String): Boolean {
        val to = work.payload.about[TO]
        val thread = work.payload.about[THREAD]
        val (subject, body) = (if (thread != null) NeedsAnswers.draft(text)?.let { "" to it } else NeedsAnswers.fresh(text)) ?: return false
        val why = put { if (thread != null) drafts.reply(thread, body) else drafts.fresh(to.orEmpty(), subject, body) }
        felix.say(if (why == null) FelixWords.drafted(Place.Gmail, to, reply = thread != null, body) else FelixWords.notDrafted(to, why.lowerFirst().trimEnd('.')))
        return true
    }

    /** The conversations [work], a reading, was asked of. */
    private fun threads(work: Work): List<MailThread> =
        work.payload.about[THREADS]?.let { runCatching { json.decodeFromString(ListSerializer(ThreadRef.serializer()), it) }.getOrNull() }.orEmpty()
            .map { MailThread(it.key, if (work.kind == CHATS) Place.WhatsApp else Place.Gmail, it.version, it.who, it.address, it.subject, it.receivedAt, newestMine = false, inInbox = true, starred = false) }

    /** The jobs long finished let go. */
    fun tidy() = queue.tidy(clock.now() - KEEP_DONE_MS)

    private fun later(what: String, work: suspend () -> Unit) {
        scope.launch {
            try {
                awaitWake()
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
        const val SCHOOL_SEARCH = "school-search"
        const val CHATS = "chat-triage"

        /** Each job's kind in words, as the PC's worker says it too (worker/worker.py's KINDS). */
        private val KIND_WORDS = mapOf(
            TRIAGE to "reading what's waiting on you", DRAFT to "writing a reply's draft", SCHOOL_MAIL to "reading school mail",
            SCHOOL_DRAFT to "writing a draft in school mail", SCHOOL_SEARCH to "searching school mail", CHATS to "reading chats for what needs you",
            PcWork.PC to "doing a job you asked for",
        )

        /** What each kind is called on the record of calls. */
        private val TITLES = mapOf(TRIAGE to "what's waiting on you", DRAFT to "a reply's draft", SCHOOL_MAIL to "the school's mail read", SCHOOL_DRAFT to "a draft in the school's mail", SCHOOL_SEARCH to "the school's mail searched", CHATS to "what's waiting in your chats")

        /** What a job Felix asked for holds: who a new email's to, or the conversation it answers; the words searched for, and the message and question they're for. */
        private const val TO = "to"
        private const val THREAD = "thread"
        private const val WORDS = "words"
        private const val MESSAGE = "message"
        private const val QUESTION = "question"

        /** How long a search waits for the PC. */
        const val SEARCH_KEPT_MS = 2 * 24 * 3_600_000L

        /** A chat's reading: the chats a job, the newest messages of each, and the tasks beside them. */
        private const val CHAT_BATCH = 6
        private const val CHAT_MESSAGES = 25
        private const val MAX_TASKS = 40

        /** A look in the messages: the words it goes by, what it finds, and a chat's newest; and the other chats of a name it says. */
        private const val MAX_SEARCH_WORDS = 6
        private const val MAX_FOUND = 25
        private const val CHAT_READ = 40

        /** What's newest in the chats ([LookUp.Recent]): how far back a chat counts, how many of them, and how many messages of each. */
        private const val RECENT_MS = 4 * 24 * 3_600_000L
        private const val MAX_RECENT = 10
        private const val RECENT_EACH = 12
        private const val MAX_OTHERS = 5

        private const val DAY_MS = 24 * 3_600_000L
        private val WHEN = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.UK)
        private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
        private const val THREADS = "threads"
        private const val KEY = "key"
        private const val ASKED = "asked"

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
