package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.core.GmailWrites
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.ReplayClock
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.Uptime
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.BackupNames
import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.data.RestoreControls
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.data.SecretStore
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.enrich.AiUsage
import com.thomaswcode.decrastination.enrich.KeyProblem
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.PhotoTasks
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.PcStep
import com.thomaswcode.decrastination.felix.Attached
import com.thomaswcode.decrastination.views.FilesView
import com.thomaswcode.decrastination.views.FilesViews
import com.thomaswcode.decrastination.felix.DraftAsk
import com.thomaswcode.decrastination.felix.LookUp
import com.thomaswcode.decrastination.felix.Outbox
import com.thomaswcode.decrastination.felix.PcJob
import com.thomaswcode.decrastination.felix.Put
import com.thomaswcode.decrastination.felix.Reach
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.learn.Daily
import com.thomaswcode.decrastination.learn.EventJudge
import com.thomaswcode.decrastination.learn.Export
import com.thomaswcode.decrastination.learn.Stats
import com.thomaswcode.decrastination.needs.Needs
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.net.UrlConnectionHttp
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sources.gmail.GmailDrafts
import com.thomaswcode.decrastination.sources.gmail.GmailInbox
import com.thomaswcode.decrastination.sources.gmail.GmailWriter
import com.thomaswcode.decrastination.sources.gmail.ImapGmailWriter
import com.thomaswcode.decrastination.sources.gmail.MailDrafts
import com.thomaswcode.decrastination.sources.gmail.MailReader
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.ServiceKeys
import com.thomaswcode.decrastination.sync.SeedAnswer
import com.thomaswcode.decrastination.sync.SeedBatch
import com.thomaswcode.decrastination.sync.ServerVersion
import com.thomaswcode.decrastination.sync.SwitchSeed
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.Commands
import com.thomaswcode.decrastination.sync.protocol.EndCheckInFlow
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.RecordCheckIn
import com.thomaswcode.decrastination.tasks.ChangeWatcher
import com.thomaswcode.decrastination.ui.ChatRows
import com.thomaswcode.decrastination.ui.SetupPage
import com.thomaswcode.decrastination.ui.StatsPage
import com.thomaswcode.decrastination.ui.timerOverText
import com.thomaswcode.decrastination.ui.timerOverTitle
import com.thomaswcode.decrastination.views.Asked
import com.thomaswcode.decrastination.views.BackupView
import com.thomaswcode.decrastination.views.BackupViews
import com.thomaswcode.decrastination.views.ChatView
import com.thomaswcode.decrastination.views.ChatViews
import com.thomaswcode.decrastination.views.CheckInAsk
import com.thomaswcode.decrastination.views.NoticesView
import com.thomaswcode.decrastination.views.OwnTaskEdit
import com.thomaswcode.decrastination.views.PhotoRead
import com.thomaswcode.decrastination.views.ReviewsView
import com.thomaswcode.decrastination.views.SettingsView
import com.thomaswcode.decrastination.views.SettingsViews
import com.thomaswcode.decrastination.views.SetupView
import com.thomaswcode.decrastination.views.SetupViews
import com.thomaswcode.decrastination.views.StatsView
import com.thomaswcode.decrastination.views.StatsViews
import com.thomaswcode.decrastination.views.SwitchesChange
import com.thomaswcode.decrastination.views.SwitchesView
import com.thomaswcode.decrastination.views.TaskAsk
import com.thomaswcode.decrastination.views.TaskAsks
import com.thomaswcode.decrastination.views.TaskView
import com.thomaswcode.decrastination.views.TaskViews
import com.thomaswcode.decrastination.views.WeekView
import com.thomaswcode.decrastination.views.WorkView
import com.thomaswcode.decrastination.views.WorkViews
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The server's clock: its own time, in the zone the phone last said, as a day is the owner's wherever they are. */
class ServerClock(private val db: Database) : WallClock {
    @Volatile
    private var zone: ZoneId = db.meta(ZONE)?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("Europe/London")

    override fun now(): Long = System.currentTimeMillis()

    override fun zone(): ZoneId = zone

    /**
     * What a loosening's wait is counted by (W-23). The phone counts by its uptime, as its date is the owner's to set; this clock
     * isn't, so its time is its uptime, one count across a restart, and a mark of the phone's is another clock's.
     */
    override fun uptime() = Uptime(BOOT, now())

    /** The phone's zone, as it says it. A zone that isn't one is left. */
    fun setZone(id: String) {
        val told = runCatching { ZoneId.of(id) }.getOrNull() ?: return
        if (told != zone) {
            zone = told
            db.setMeta(ZONE, id)
        }
    }

    private companion object {
        const val ZONE = "zone"

        /** No phone's count of its starts, nor the one for a count unread ([Uptime.UNKNOWN_BOOT]): a mark of the phone's is never taken for this clock's. */
        const val BOOT = -2
    }
}

/**
 * The server's state and what it computes (docs/spec/server.md §The state), made here as `AppGraph` makes the
 * phone's. The same stores are kept in rows. In mirror mode (stage 1) the phone is the only writer: a
 * whole store comes in, and nothing here changes one.
 */
class ServerGraph(
    val db: Database,
    dataDir: File,
    cipher: SecretCipher,
    private val version: String,
    /** Claude's key, from the box's `.env` (W-12): none, and the rules do what they can. */
    private val claudeKey: String? = null,
    /** Where Claude's calls go instead of Anthropic: a test's stand-in, and only a test's. */
    claudeEndpoint: String? = null,
    /** Where a minute's heartbeat is sent (healthchecks.io), if anywhere. */
    private val heartbeatUrl: String? = null,
    private val http: Http = UrlConnectionHttp(),
    /** Where the nightly file goes (W-20), if it's set up. */
    nightly: BackupService.Folder? = null,
    /** How a browser's told (W-9), with the box's keys, if they're set. */
    pushSender: Pushes.Sender? = null,
    /** The public one of those keys, as a browser asks for it. */
    private val pushKey: String? = null,
    /** How a phone's told at once (W-18), with the box's service account, if it's set. */
    phoneSender: PhonePushes.Sender? = null,
    /** Where Litestream says what it's uploaded, if it's watched. */
    streamMetrics: String? = null,
    /** R2's sizes and requests, from Cloudflare's analytics, if the box has a token that can read them (6.10.0). */
    storageR2: CloudflareR2? = null,
    /** What makes the journal's writes to Gmail, by the sign-ins held here: IMAP's, but for a test's stand-in. */
    private val gmailWriter: (SecretStore) -> GmailWriter = { ImapGmailWriter(it) },
    /** What reads Gmail for what's waiting on you, and what puts a draft into it, by the sign-ins held here: IMAP's, but for a test's stand-ins. */
    mailReader: (SecretStore) -> MailReader = { GmailInbox(it) },
    mailDrafts: (SecretStore) -> MailDrafts = { GmailDrafts(it) },
    /** Only the recovery command sets this. Even after the switch, nothing runs until an ordinary start. */
    internal val recovering: Boolean = false,
    /** A missing destination remains a failure unless the operator explicitly disabled B2. */
    nightlyEnabled: Boolean = true,
) {
    /** The clock the phone's zone is told to. */
    val serverClock = ServerClock(db)

    /** What the owners read: a command's own moment while one's applied. */
    val clock: WallClock = ReplayClock(serverClock)

    /**
     * Whether the server is taking the phone's stores whole, or commands: read once, at a start, so everything that hangs on it goes
     * together, and set once more by the switch ([switchOver]), which does what a start in commands mode does.
     */
    @Volatile
    var mode: String = db.meta(MODE) ?: MIRROR
        private set

    val backend = SqliteBackend(db).apply { writable = mode != MIRROR && !recovering }
    private val scope = CoroutineScope(SupervisorJob(db.lifetime) + Dispatchers.Default)

    /**
     * The credentials, sealed under `MASTER_KEY` (W-19), in the database as well as beside it, so a restore carries them: a
     * file on a rebuilt box comes back from there before it's read.
     */
    private val secrets: SecretStore = File(dataDir, SECRETS).let { file ->
        if (!file.exists()) db.credentials(SECRETS)?.let(file::writeBytes)
        SecretStore(file, cipher, saved = { db.setCredentials(SECRETS, it, serverClock.now()) })
    }

    val stores = Stores(backend, secrets)
    val calendarRead = JsonStore(backend, CalendarRead.NAME, CalendarRead.serializer(), ::CalendarRead, migrations = CalendarRead.MIGRATIONS)
    val devices = Devices(db)

    /** The browsers told with their tabs closed. */
    val pushes = Pushes(db, scope, pushSender)

    /** The phones told at once of a change they didn't make, once the server applies commands. */
    val phones = PhonePushes(db, scope, phoneSender, telling = { mode == COMMANDS })

    /** The box's switches (D-189): its sleep (Q211) and R2. Claude's is Settings'. */
    val switches = Switches(db, dataDir)
    private val switching = Mutex()

    private val gateway = ModelGateway(stores.settings, { claudeKey }, stores.model, stores.tasks, clock, Alerts(), scope, keyInUse = { true }, asleep = { switches.asleep }) {}.apply { endpoint = claudeEndpoint }

    /** What follows a change of the tasks, as the phone's, less what's its own (its alarms, its widget): the timer on a task done, ended. */
    val changes: ChangeWatcher = ChangeWatcher(
        scope, stores.tasks.state,
        hooks = listOf({ owners.focus.settleTimer() }),
        onFailure = { Log.w(Log.TAG, "What follows a change failed: ${it::class.simpleName}") },
    )

    init {
        backend.written = { revision ->
            _revisions.tryEmit(revision)
            phones.changed(revision, PhonePushes.SERVER)
        }
    }

    /** Where a task's photo is kept here, by its hash, the phone sending it ahead of the command that keeps it (D-148). */
    private val taskPhotos = File(dataDir, "photos")

    /** The owners: what they do is what a command asks, a job, and what [start] has watch the stores. */
    val owners: ServerOwners = ServerOwners(
        stores, clock, scope, gateway,
        calendarTime = { calendarTime() },
        photosFolder = taskPhotos,
        // Storage totals include both scheduled backups and reset copies. Only a scheduled upload satisfies NightlyWatch.
        nightly = nightly?.takeIf { nightlyEnabled }?.let { folder -> NotedFolder(folder) { bytes -> storage.noteB2(bytes) } },
        resetCopies = File(dataDir, "reset-copies"),
        version = version,
        settled = { read -> db.betweenCommands(read) },
        awaitWake = switches::awaitWake,
        told = { notice -> pushFelix(notice) },
        afterCommands = { db.betweenCommands {} },
        // The phone's calendar as read: its events, and your answers about them, which only the phone can take.
        seenCalendar = { read -> calendarRead.update { read } },
        committed = { block -> db.betweenCommands(block) },
        askPhoneToRead = { sources -> phones.askToRead(sources) },
        // Another database's, which no rollback of a command's reaches: let go once the command stands.
        clearMessages = { db.afterCommit { messages.clear() } },
        // The queue's, made after the owners it works through: reached only once something's asked.
        needsPorts = object : Needs.Ports {
            override fun draft(need: Need) = mail.ports.draft(need)

            override fun readSchool() = mail.ports.readSchool()
        },
        reach = object : Reach {
            override val there = true

            override suspend fun askSchool(words: String, messageId: String, question: String): Boolean = mail.reach.askSchool(words, messageId, question)

            override suspend fun draft(ask: DraftAsk): String? = mail.reach.draft(ask)

            // Files (D-191) and the PC's jobs (D-190): the box's own.
            override suspend fun look(look: LookUp): String = if (look is LookUp.File) fileLooks.look(look) else mail.reach.look(look)

            override suspend fun pc(job: PcJob): String? = pc.queue(job)

            override suspend fun attached(id: String): Attached? = fileLooks.attached(id)

            override suspend fun put(look: LookUp.Attachments): Put = fileLooks.put(look)
        },
    )

    /** The queue of jobs the PC's worker runs while it's there, and this server otherwise (D-177); a job on your PC is run once at most (D-190). */
    val queue = WorkQueue(db, once = setOf(PcWork.PC))

    /** Files through the box (D-191): in the data folder, never the database. */
    val files = FileStore(File(dataDir, FILES), clock)

    /** Felix's looks at Files, and an email's attachments put there (D-191). */
    private val fileLooks = FileLooks(files, mailReader(stores.secrets))

    /** Jobs on your PC (D-190): queued from Felix's word, their asks and what they did said in the chat. */
    val pc: PcWork = PcWork(
        queue, files, clock, chat = { stores.chat.value },
        felix = object : PcWork.Felix {
            override suspend fun ask(ask: PcAsk): String = owners.conversation.askPc(ask)

            override suspend fun settle(id: String, state: PcAsk.State): Boolean = owners.conversation.settlePcAsk(id, state)

            override suspend fun done(text: String, files: List<ChatFile>, steps: List<PcStep>) = owners.conversation.pcDone(text, files, steps)

            override suspend fun note(line: String) = owners.conversation.note(line)
        },
        pcThere = { mail.pcThere() },
        profile = { owners.conversation.profile().text },
        record = { title, seconds, outcome -> gateway.pcJob(title, seconds, outcome) },
        commit = { action ->
            check(applier.alone("PC result", PhonePushes.SERVER, false) { action(); true })
        },
    )

    /** Files as the phone's screen and the website's page show them (D-191). */
    fun filesView(): FilesView = files.contents().let { kept ->
        val view = FilesViews.of(kept.files.map { FilesViews.Kept(it.id, it.name, it.size, it.type, it.at, it.from) }, kept.bytes, FileStore.MAX_TOTAL, FileStore.MAX_FILE, FileStore.KEPT_MS, clock.now(), clock.zone())
        kept.warning?.let { view.copy(about = "${view.about} $it") } ?: view
    }

    /** The PC finished these jobs. Saving a draft can take a whole Gmail session, outside the switches' lock. */
    private val accepting = ConcurrentHashMap.newKeySet<String>()

    /** The worker keeps its sealed reply until wake. A 404 would tell it to discard it. */
    class DeferAnswer : Exception()

    /** Decide once, under the switches' lock, whether this answer or a request to stop came first. */
    suspend fun answered(id: String, worker: String, answer: WorkAnswer): Boolean {
        switching.withLock {
            if (mode != COMMANDS || answer.claim != null && answer.claim != queue.claim(worker)) return false
            val work = queue.taken(id, worker, includeStopping = true) ?: return queue.completedBy(id, worker)
            if (switches.asleep && work.state != WorkQueue.STOPPING) throw DeferAnswer()
            if (work.state == WorkQueue.STOPPING) {
                if (!answer.ended || answer.claim != queue.claim(worker)) return false
                if (work.kind != PcWork.PC) return queue.releaseStopped(id, worker)
            }
            if (work.kind == PcWork.PC) {
                pc.answered(work, answer, awake = !switches.asleep)
                return true
            }
            if (!accepting.add(id)) return false
        }
        try {
            return mail.answered(id, worker, answer)
        } finally {
            accepting.remove(id)
        }
    }

    /** The mail's work: Gmail read for what's waiting on you, the readings and drafts queued, and their answers taken in (D-178, D-179). */
    val mail: MailWork = MailWork(
        db, stores, owners.needs, queue, gateway, clock, scope, mailReader(stores.secrets), mailDrafts(stores.secrets),
        profile = { owners.conversation.profile().text },
        hasWorker = { devices.hasWorker() },
        workerSeen = { devices.workerSeen() },
        awaitWake = switches::awaitWake,
        messages = { messages },
        calendar = { calendarTime().events },
        felix = object : MailWork.Felix {
            override suspend fun found(messageId: String, words: String, question: String, found: String) = owners.conversation.schoolFound(messageId, words, question, found)

            override suspend fun notFound(words: String, why: String) = owners.conversation.schoolNotFound(words, why)

            override suspend fun say(line: String) = owners.conversation.note(line)

            override suspend fun answer() = owners.conversation.answerFound()
        },
    )

    internal val nights = NightlyWatch(db, clock, nightlyEnabled, nightly != null, stores.runtime.value.lastBackupAt)

    private val commands = Commands(owners, clock)

    private val _revisions = MutableSharedFlow<Long>(extraBufferCapacity = 16)

    /** Each revision as it's committed, for the website's event stream: a phone's told through [phones]. */
    val revisions: SharedFlow<Long> = _revisions.asSharedFlow()

    /** Held while a batch is written and the stores read again: one at a time. */
    private val writing = Mutex()

    /** The stores by name, for the seeds. */
    private val byName: Map<String, JsonStore<*>> = stores.mirrored.associateBy { it.name } + (CalendarRead.NAME to calendarRead)

    /** The newest version each store can be: a store from a newer build is refused, as this one can't read it. */
    private val versions: Map<String, Int> = byName.mapValues { it.value.version } + (stores.chatArchive.name to stores.chatArchive.version)

    /** WhatsApp's messages, as the phone sends them (D-181): beside the state, and in none of its copies. */
    val messages: MessageStore = MessageStore(File(dataDir, MESSAGES))

    /** The months of the archive read once they're asked for. */
    private val archiveReads = ConcurrentHashMap<String, Long>()

    init {
        if (!recovering) startMaintenance()
    }

    private fun startMaintenance() {
        scope.launch(Dispatchers.IO) {
            while (true) {
                switching.withLock { maintain() }
                delay(TIDY_EVERY_MS)
            }
        }
    }

    /** The host's retention rules apply in either mode, at start, daily and on wake. */
    internal suspend fun maintain() {
        if (recovering || switches.asleep) return
        aside("Tidying history") { tidy() }
        aside("Tidying photos") { owners.photos.sweepPhotos(keptBefore = clock.now() - PHOTO_GRACE_MS) }
        aside("Tidying the queue") { mail.tidy() }
        aside("Tidying Files") { files.sweep() }
    }

    fun calendarTime(): EventJudge.Time = calendarRead.value.time()

    fun version() = ServerVersion(version, Protocol.VERSION, mode, versions)

    /**
     * [batch], a phone's stores as they are, kept whole: all of them, each with its history, as one revision. One of a
     * version newer than this build reads isn't kept, and is said. The server's copies are read again, for what it computes.
     * Null, and nothing kept, once the server takes commands: asked here, under the lock the switch takes, as a seed that passed
     * the route's look before the switch and waited for the lock would put the phone's older copy over what's applied since.
     */
    suspend fun seed(batch: SeedBatch, device: String): SeedAnswer? = writing.withLock {
        if (mode == COMMANDS) return@withLock null
        serverClock.setZone(batch.zone)
        val refused = mutableListOf<String>()
        val written = mutableListOf<String>()
        backend.cause = "seed:$device"
        db.transaction {
            for (store in batch.stores) {
                val known = if (Archives.isMonth(store.name)) stores.chatArchive.version else versions[store.name]
                if (known == null || store.version > known || (recovering && !Recovery.safeMonth(store, backend))) {
                    refused += store.name
                    continue
                }
                if (backend.read(store.name) == store.text) continue
                backend.keep(store.name, store.version, store.text)
                written += store.name
            }
        }
        written.forEach { byName[it]?.reload() }
        if (written.any(Archives::isMonth)) stores.chatArchive.forget()
        val revision = db.currentRevision()
        if (written.isNotEmpty()) _revisions.tryEmit(revision)
        SeedAnswer(revision, refused, version, backend.hashes())
    }

    /** What came of a phone's last whole seed: gone over, its answer what the phone goes over with; or not, and why. */
    sealed interface Switched {
        data class Over(val answer: SeedAnswer) : Switched

        data class Refused(val why: String) : Switched
    }

    /**
     * The phone's last whole seed ([SwitchSeed], D-141): every store it holds kept, as [seed] keeps them, and the server gone over to
     * commands in the same transaction, the answer kept there under the seed's id. Asked again with that id, in either mode, the
     * answer's said again and nothing's applied: an answer lost on the way needs no pull. Gone over here at once ([goneOver]), as a
     * start in commands mode would go. Not with a store this build can't read: the phone can't go over to a server behind it.
     */
    suspend fun switchOver(asked: SwitchSeed, device: String): Switched = writing.withLock {
        switchedUnder(asked.id)?.let { return@withLock Switched.Over(it) }
        if (mode == COMMANDS) return@withLock Switched.Refused("The server takes commands already")
        if (recovering && !Recovery.whole(asked.seed, backend)) return@withLock Switched.Refused("Check the phone's stores and archive before switching")
        val newer = asked.seed.stores.filter { store ->
            val known = if (Archives.isMonth(store.name)) stores.chatArchive.version else versions[store.name]
            known == null || store.version > known
        }
        if (newer.isNotEmpty()) return@withLock Switched.Refused("The server can't read this app's ${newer.joinToString { it.name }}: deploy it first")
        serverClock.setZone(asked.seed.zone)
        backend.cause = "switch:$device"
        val written = mutableListOf<String>()
        val answer = db.transaction {
            for (store in asked.seed.stores) {
                if (backend.read(store.name) == store.text) continue
                backend.keep(store.name, store.version, store.text)
                written += store.name
            }
            // When the phone last ran the jobs at a set time, as it says, on record as their last runs here, with the mode, so a stop
            // straight after can't have one run again, and the next comes at its time as if this server had run them all along.
            jobs.ranAt(asked.ran.filterKeys { it in PHONES_TODAY })
            db.setMeta(MODE, COMMANDS)
            if (recovering) db.setMeta(Recovery.PHASE, Recovery.SWITCHED)
            SeedAnswer(db.currentRevision(), emptyList(), version, backend.hashes()).also { answer ->
                db.setMeta(SWITCHED, switchJson.encodeToString(SwitchRecord.serializer(), SwitchRecord(asked.id, answer)))
            }
        }
        written.forEach { byName[it]?.reload() }
        if (written.any(Archives::isMonth)) stores.chatArchive.forget()
        if (recovering) mode = COMMANDS else goneOver()
        if (written.isNotEmpty()) _revisions.tryEmit(answer.revision)
        Switched.Over(answer)
    }

    /** The answer the switch was made with, if it was made under [id]. */
    private fun switchedUnder(id: String): SeedAnswer? = db.meta(SWITCHED)?.let { switchJson.decodeFromString(SwitchRecord.serializer(), it) }?.takeIf { it.id == id }?.answer

    /**
     * What a start in commands mode does, done now (D-141): the owners' writes kept, the mode said, and what watches the stores
     * begun. The jobs' loop runs what's due from its next turn.
     */
    private fun goneOver() {
        backend.writable = true
        mode = COMMANDS
        watchStores()
        startQueue()
    }

    /** Watch only while awake and applying commands. The fresh subscriptions see the current stores at wake. */
    private var watchers: Job? = null

    private fun watchStores() {
        if (switches.asleep || mode != COMMANDS || watchers != null) return
        val job = SupervisorJob(scope.coroutineContext.job)
        watchers = job
        val watching = CoroutineScope(scope.coroutineContext + job)
        owners.start(watching)
        changes.start(watching)
        watching.launch(Dispatchers.IO) {
            stores.chat.state.map { Photos.chatPhotos(it.messages) }.distinctUntilChanged().drop(1).collect {
                aside("Tidying chat photos") { owners.photos.sweepPhotos(keptBefore = clock.now() - PHOTO_GRACE_MS) }
            }
        }
    }

    /** The queue as a start finds it: what this server had taken itself waits again, and a draft asked for with no job gets one. */
    private fun startQueue() {
        scope.launch(Dispatchers.IO) {
            aside("Starting the queue") {
                switches.awaitWake()
                queue.releaseServers()
                switching.withLock { if (!switches.asleep) mail.presence() }
                // Rearming a draft can involve Gmail. It mustn't hold up a switch.
                mail.rearm()
            }
        }
    }

    /**
     * The PC's worker [worker] saying it's there (D-177), and, unless it's [busy], the oldest job waiting, taken: none while the
     * server mirrors, as nothing's queued then.
     */
    suspend fun polled(worker: String, busy: Boolean): WorkJob? = switching.withLock {
        if (mode != COMMANDS || switches.asleep) return@withLock null
        mail.presence()
        // The PC's jobs held for your yes first, so it's never given one you haven't said still runs (D-190).
        pc.gate()
        // Nothing for it while Claude's off or the box asleep (D-189): its jobs are Claude's too. Under the switches' lock, so a job
        // isn't given as a switch turns Claude off, after it asked what's running and before Claude's off.
        if (busy || !stores.settings.value.aiEnabled) null else mail.forPc(worker)
    }

    /** A poll cannot confirm a stop. An older worker gives no job id, so tell it the oldest still waiting. */
    fun stopFor(worker: String, current: String?): String? =
        queue.takenByPc(stopping = true).firstOrNull { it.by == worker && (current == null || it.id == current) }?.id

    /** Enough to identify the stopped process on the PC. No job text, token or claim. */
    @Serializable
    data class RevokedStop(val job: String, val worker: String, val name: String, val since: Long, val retry: Boolean)

    /** Revocation takes away the worker's way to acknowledge a stop. It does not prove the process ended. */
    fun revokedStops(): List<RevokedStop> {
        if (mode != COMMANDS || switches.asleep) return emptyList()
        return db.read { c ->
            c.prepareStatement(
                """SELECT w.id, d.id, d.name, w.taken_at, w.kind FROM work w JOIN devices d ON d.id = w.taken_by
                   WHERE w.state = ? AND d.kind = ? AND d.revoked_at IS NOT NULL ORDER BY w.taken_at, w.id""",
            ).use { q ->
                q.setString(1, WorkQueue.STOPPING)
                q.setString(2, Devices.WORKER)
                q.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) add(RevokedStop(rows.getString(1), rows.getString(2), rows.getString(3), rows.getLong(4), rows.getString(5) != PcWork.PC))
                    }
                }
            }
        }
    }

    /** An ordinary retry can keep its job id. Check the revoked pairing and the start of this run too. */
    suspend fun confirmRevokedStop(job: String, worker: String, since: Long): Boolean = switching.withLock {
        if (revokedStops().none { it.job == job && it.worker == worker && it.since == since }) return@withLock false
        val work = queue.taken(job, worker, includeStopping = true)?.takeIf { it.state == WorkQueue.STOPPING } ?: return@withLock false
        if (work.kind != PcWork.PC) return@withLock queue.releaseStopped(job, worker)
        pc.answered(work, WorkAnswer(ok = false, ended = true))
        true
    }

    /** The switches as they stand (D-189), with what's asking Claude now: the server's calls and tasks, and the PC's job. */
    fun switchesView(ask: Boolean = false): SwitchesView {
        val running = (gateway.running() + mail.runningOnPc() + mail.stoppingOnPc()).sortedBy { it.since }
        val on = stores.settings.value.aiEnabled && !switches.asleep
        // Let finish: the gateway's tasks so let, and the PC's job still running while Claude's off, as one cut off is given back.
        // A call cut off that's still out is neither: it's only on its way back.
        val finishing = gateway.finishingNow() || (!on && mail.runningOnPc().isNotEmpty())
        val r2 = switches.r2
        return SwitchesView(claude = stores.settings.value.aiEnabled, asleep = switches.asleep, r2 = r2, running = running, finishing = finishing, ask = ask,
            r2Status = switches.status(clock.now(), r2, stream.progress))
    }

    /**
     * A change to the switches (D-189, Q210). One that stops Claude (it switched off, or the box put to sleep while it's on) while
     * something's asking it is made only with your word on that ([SwitchesChange.running]), else it's asked ([SwitchesView.ask]):
     * cut off, the PC's job told to stop, or let finish. Only ordinary work can be given out again after a confirmed stop.
     */
    suspend fun switch(change: SwitchesChange): SwitchesView = switching.withLock {
        val restore = change.restore
        if (restore != null) {
            if (change.claude != null || change.asleep != null || change.r2 != null || change.running !in listOf(null, SwitchesChange.CUT, SwitchesChange.FINISH)) {
                return@withLock switchesView().copy(problem = "Restore the Claude controls separately.")
            }
            restore.problem(stores.settings.value)?.let { return@withLock switchesView().copy(problem = it) }
        }
        val wanted = restore?.saved?.claude ?: change.claude
        val on = stores.settings.value.aiEnabled && !switches.asleep
        val now = switchesView()
        // Claude stopped while something asks it, or asked to again while what was let finish still runs: so a let-finish can
        // still be cut off.
        val stopsClaude = (on || now.finishing) && (wanted == false || change.asleep == true)
        if (stopsClaude) {
            if (change.running == null && (now.finishing || now.running.isNotEmpty())) return@withLock switchesView(ask = true)
            val finish = change.running == SwitchesChange.FINISH
            // Let finish again with Claude off already: what was let finish stays so, and nothing that's come since joins it.
            if (on || !finish) gateway.stopping(finish)
            if (!finish) queue.stopOnPc(accepting)
        }
        if (restore != null) owners.preferences.change { restore.saved.applyTo(it) }
        else wanted?.takeIf { it != stores.settings.value.aiEnabled }?.let { claude -> owners.preferences.change { it.copy(aiEnabled = claude) } }
        change.asleep?.takeIf { it != switches.asleep }?.let { asleep ->
            switches.sleep(asleep) { if (mode == COMMANDS) pc.sleepChanged(asleep) }
            if (asleep) {
                watchers?.cancelAndJoin()
                watchers = null
            } else {
                maintain()
                if (mode == COMMANDS) {
                    aside("Checking PC requests after sleep") { pc.gate() }
                    aside("Checking PC presence after sleep") { mail.presence() }
                    watchStores()
                }
            }
        }
        change.r2?.takeIf { it != switches.r2 }?.let(switches::r2)
        // On again, nothing's let finish: what runs runs as any task does. And your message that waited for it is answered now, on
        // its own time, not only at Try again or the chat opened again.
        if (mode == COMMANDS && stores.settings.value.aiEnabled && !switches.asleep) {
            gateway.stopping(finish = false)
            if (!on) {
                scope.launch {
                    try {
                        owners.conversation.answerChat()
                    } catch (failed: IOException) {
                        Log.w(Log.TAG, "Asking Claude failed: ${failed::class.simpleName}")
                    }
                }
            }
        }
        Log.i(Log.TAG, "Switches: Claude ${stores.settings.value.aiEnabled}, asleep ${switches.asleep}, R2 ${switches.r2}" + if (stopsClaude) ", what ran ${change.running}" else "")
        switchesView()
    }

    /** Commands applied as they arrive, one at a time. */
    val applier = CommandApplier(db, backend, commands, owners, clock, reload = { reloadAll() }) { revision, by ->
        _revisions.tryEmit(revision)
        phones.changed(revision, by)
    }

    /** Jobs in commands mode, plus heartbeat and storage in mirror mode. Only the heartbeat runs asleep. */
    val jobs = ServerJobs(
        db, clock, running = { mode == COMMANDS },
        listOf(
            ServerJob.every("looks", MINUTE_MS) {
                owners.looks.check()
                owners.looks.sweepReminders()
            },
            ServerJob.every("pushes", MINUTE_MS) { pushDue() },
            ServerJob.every("gmail", MINUTE_MS) { gmailDue() },
            ServerJob.every("sources", SOURCES_EVERY_MS) { owners.syncer.sync(setOf(Source.PowerPlanner, Source.Gmail)) },
            // All of Gmail read for what's waiting on you (D-178), after the sources' read, so a conversation starred since is a task first.
            ServerJob.every("mail", SOURCES_EVERY_MS) { mail.readGmail() },
            // WhatsApp's chats looked over for what needs you beyond a reply (D-183): by what's held here, so no one's asked for it.
            ServerJob.every("chats", SOURCES_EVERY_MS) { mail.readChats() },
            // The queue (D-177): whether the PC's there, the school's mail queued for it, and what the server runs itself while it's away.
            ServerJob.every("work", MINUTE_MS) {
                switching.withLock {
                    if (!switches.asleep) {
                        mail.presence()
                        mail.schoolDue()
                        pc.gate()
                    }
                }
                if (!switches.asleep) mail.runHere()
                if (!switches.asleep) owners.conversation.answerFound()
            },
            ServerJob("morning", due = { last, now -> morningDue(last, now) }) {
                morning({ owners.conversation.forgetExpired() }, { owners.ownTasks.rollWeeks() }, { owners.briefing.run() }, { owners.conversation.pruneFelix() }, look = { owners.lookRound.run() })
            },
            ServerJob("check-in", due = { last, now -> sundayDue(last, now, stores.settings.value.checkInMin) }) { owners.conversation.remindCheckIn() },
            ServerJob("review", due = { last, now -> sundayDue(last, now, stores.settings.value.checkInMin + Daily.REVIEW_AFTER_MIN) }) { owners.learning.review(ifDue = true) },
            ServerJob("nightly", due = { _, now -> nights.due(now) }, retryMs = HOUR_MS) { nightly() },
            // What the box, R2 and B2 hold, once a day (6.10.0): what can't be read is said in Settings, never failing the job.
            ServerJob.every("storage", DAY_MS, inMirror = true) { storage.read() },
            ServerJob.every("heartbeat", MINUTE_MS, inMirror = true, whileAsleep = true) { heartbeat() },
        ),
        asleep = { switches.asleep },
    )

    /** Whether Litestream's still carrying the database off the box. */
    private val stream = StreamWatch(http, streamMetrics, db)

    /** What the box, R2 and B2 hold, read daily, with an alert near each free allowance's end (6.10.0, D-161): to the phone, and the website's notices. */
    val storage: StorageWatch = StorageWatch(File(dataDir, "storage.json"), dataDir, storageR2, clock, messages = { messages.bytes }) { words -> phones.tellStorage(words) }

    /** Whether it was, at the last beat: a change is said once. */
    @Volatile
    private var streamGoing = true

    /**
     * The minute's heartbeat, only from a box that can still write: one whose disk is full answers its health check and does nothing
     * else, with what's waiting on it held up unseen. A brief fault costs a beat or two, which the check's grace allows for. It's in
     * the jobs' own loop in either mode, so a job that never returns stops it too, and it runs while mirroring as a stopped box is worth
     * hearing of from the day it goes up, not from the switch. With Litestream stopped, it says it failed, so the check's owner hears
     * of that too: R2's copy is what a box that's gone comes back from.
     */
    internal fun heartbeat(now: Long = clock.now()) {
        db.setMeta(BEAT, now.toString())
        val going = stream.going(now, switches.r2, switches.observed(now))
        if (going != streamGoing) {
            streamGoing = going
            if (going) Log.i(Log.TAG, "Litestream check recovered") else Log.w(Log.TAG, "Litestream stalled or its requested state is unconfirmed")
        }
        val missed = mode == COMMANDS && !switches.asleep && nights.overdue(now)
        if (missed != missedNight) {
            missedNight = missed
            if (missed) Log.w(Log.TAG, "Nightly backup overdue: ${nights.status}") else Log.i(Log.TAG, "Nightly backup alert cleared")
        }
        heartbeatUrl?.let { http.get(if (going && !missed) it else "${it.trimEnd('/')}/fail", emptyMap()) }
    }

    /**
     * His newest message, as a browser shows it: all its texts (D-120), from the chat, as his notification's lines are cut to its
     * room, the opening first. Once it stands: a command's may yet be rolled back.
     */
    private fun pushFelix(notice: Outbox.Notice) {
        val newest = stores.chat.value.messages.lastOrNull { it.id == notice.replyTo } ?: return
        val told = PushMessage(notice.name, Pushes.words(Outbox.lines(newest).joinToString("\n") { it.text }), "/", Pushes.FELIX)
        db.afterCommit { pushes.push(Pushes.FELIX, told) }
    }

    /**
     * The writes to Gmail due now (D-106), made by the server's own sign-in: the journal sets the next itself as it goes. A run that
     * fails outside a write's tries (the journal unread or unwritten) leaves the time as it was, to be tried after the job's wait.
     */
    internal suspend fun gmailDue() {
        val due = owners.gmailDueAt ?: return
        if (due > clock.now()) return
        owners.gmailDueAt = null
        try {
            owners.gmailFinishes.write(gmailWriter(stores.secrets))
        } catch (failed: Exception) {
            if (owners.gmailDueAt == null) owners.gmailDueAt = due
            throw failed
        }
    }

    /**
     * What's come due since the last look, for the browsers that asked: a timer's zero. Only read: a timer's being told is the
     * phone's to mark, or its own "time's up" wouldn't sound. A look missed isn't made up past a few minutes, as what's long past
     * is no use.
     */
    internal fun pushDue() {
        if (!pushes.on) return
        val now = clock.now()
        val since = maxOf(db.meta(PUSHED)?.toLongOrNull() ?: now, now - PUSH_REACH_MS)
        due(stores.session.value.timer, since, now).forEach { (channel, message) -> pushes.push(channel, message) }
        db.setMeta(PUSHED, now.toString())
    }

    /** What's come due after [since], up to [now], by the channel it's told on. */
    internal fun due(timer: TaskTimer?, since: Long, now: Long): List<Pair<String, PushMessage>> {
        fun passed(at: Long) = at > since && at <= now
        return listOfNotNull(timer?.takeIf { it.running && passed(it.endsAt) }?.let { Pushes.TIMER to PushMessage(timerOverTitle(it), timerOverText(it), "/work", Pushes.TIMER) })
    }

    private var missedNight = false

    /** Tonight's file, or a failure, so it's tried again rather than the night going without. */
    internal suspend fun nightly() = nights.send { owners.backups.backupNow() }

    /** The mode set at once, for a test: what a restart does. */
    internal fun modeForATest(set: String) {
        db.setMeta(MODE, set)
        mode = set
        backend.writable = set != MIRROR
    }

    /** Commands from now on, for the browser tests' server, which starts in mirror mode to be seeded. */
    fun commandsForATest() = modeForATest(COMMANDS)

    /** What it's set going stopped and finished, for a test, before its database is closed under it. */
    internal suspend fun stopForATest() = scope.coroutineContext.job.cancelAndJoin()

    /** What runs by itself: the jobs, and, once the server applies commands, what watches the stores. */
    fun start(scope: CoroutineScope) {
        check(!recovering)
        if (mode == COMMANDS) {
            watchStores()
            startQueue()
        }
        jobs.start(scope)
    }

    /** What the phone's morning alarm does, as it does it: only the [briefing] can fail the job, as a retry would say it again. */
    internal suspend fun morning(forget: suspend () -> Unit, roll: suspend () -> Unit, briefing: suspend () -> Unit, prune: suspend () -> Unit, look: suspend () -> Unit = {}) {
        aside("Forgetting what's run out", forget)
        aside("Rolling the weeks", roll)
        // The day's look round (D-197), whose finds the briefing tells: a morning goes without it where it fails.
        aside("Looking round", look)
        briefing()
        aside("Pruning Felix's notes", prune)
    }

    private suspend fun aside(what: String, step: suspend () -> Unit) {
        try {
            step()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Log.w(Log.TAG, "$what failed: ${failed::class.simpleName}")
        }
    }

    /** The last moment before today, so a time at today's very start is still to come. */
    private fun beforeToday(now: Long): Long = Instant.ofEpochMilli(now).atZone(clock.zone()).toLocalDate().atStartOfDay(clock.zone()).toInstant().toEpochMilli() - 1

    /**
     * Whether the morning's work is due: today's, once its time comes. A run today stands for today, even with its time moved
     * later since (as `Daily.from` has it on the phone), and a day gone by isn't caught up on: `Briefing` says today's whenever it
     * runs, so running it early would say it twice.
     */
    internal fun morningDue(last: Long?, now: Long): Boolean {
        val zone = clock.zone()
        val ranToday = last != null && Instant.ofEpochMilli(last).atZone(zone).toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return !ranToday && Daily.nextBriefing(beforeToday(now), zone, stores.settings.value, stores.school.value) <= now
    }

    /** Whether Sunday's work at [minute] is due: its next time since it last ran, or, never run, since today began, so a first run says nothing of a Sunday gone by. */
    internal fun sundayDue(last: Long?, now: Long, minute: Int): Boolean = Daily.nextSunday(last ?: beforeToday(now), clock.zone(), minute) <= now

    /** Your message that waits asked for again, at your Try again: on its own time, as a call can take a minute. */
    fun tryAgain() {
        scope.launch {
            try {
                owners.conversation.answerChat(retry = true)
            } catch (failed: IOException) {
                Log.w(Log.TAG, "Asking Claude failed: ${failed::class.simpleName}")
            }
        }
    }

    /** The credentials held, by name. Never their values. */
    fun credentials(): Set<String> = stores.secrets.present.value.map { it.name }.toSet()

    fun serviceKeys(): ServiceKeys? = if (mode == COMMANDS) ServiceKeys.of(credentials(), !claudeKey.isNullOrBlank()) else null

    /** Credentials as the website's given them: those it may set, a blank one taken away. */
    suspend fun setCredentials(given: Map<String, String>) {
        val changed = CREDENTIALS.filter { it.name in given }.associateWith<Secret, String?> { given[it.name] }
        val login = changed.keys.any { it == Secret.PowerPlannerUsername || it == Secret.PowerPlannerPassword }
        stores.secrets.put(changed + if (login) Secret.POWER_PLANNER_SESSION.associateWith { null } else emptyMap())
    }

    /** Every store read again from what's committed: those that aren't mirrored too, as a failed change may have touched them. */
    private suspend fun reloadAll() {
        stores.stored.forEach { it.reload() }
        calendarRead.reload()
        stores.chatArchive.forget()
    }

    /**
     * Every store above revision [since], whole, with the revision they're as of, and the stores whose copies were let go since:
     * all read together, so a cursor can't pass a commit it hasn't seen.
     */
    fun state(since: Long): StateAnswer = db.read { c ->
        val texts = c.prepareStatement("SELECT name, version, revision, json FROM stores WHERE revision > ? ORDER BY name").use { q ->
            q.setLong(1, since)
            q.executeQuery().use { r ->
                buildList { while (r.next()) add(StoreRow(r.getString(1), r.getInt(2), r.getLong(3), r.getString(4))) }
            }
        }
        val revision = c.prepareStatement("SELECT value FROM meta WHERE key = 'revision'").use { q -> q.executeQuery().use { r -> if (r.next()) r.getString(1).toLong() else 0L } }
        StateAnswer(revision, texts, backend.letGoSince(c, since))
    }

    /**
     * The history let go of as its rule says: older than [SqliteBackend.HISTORY_MS], and past [SqliteBackend.HISTORY_WHOLE_MS] one row
     * a store an hour, but each store's last few; the commands on record past [SqliteBackend.COMMANDS_MS]; and what was heard from
     * WhatsApp that no backup ever came for.
     */
    fun tidy() {
        if (switches.asleep || recovering) return
        val now = clock.now()
        backend.trimHistory(before = now - SqliteBackend.HISTORY_MS, thinBefore = now - SqliteBackend.HISTORY_WHOLE_MS)
        backend.trimCommands(now - SqliteBackend.COMMANDS_MS)
        // On its own: a fault in a database that's no one's only copy mustn't stop the rest being tidied, today or after.
        runCatching { messages.tidy(now) }.onFailure { Log.w(Log.TAG, "What's been heard from WhatsApp couldn't be tidied: ${it::class.simpleName}") }
    }

    fun work(): WorkView = WorkViews.of(stores.tasks.value, stores.settings.value, clock.now(), clock.zone(), devices.lastSeen(), writable = mode == COMMANDS, readsPhotos = readsPhotos, calibration = stores.learning.value.calibration, needs = stores.needs.value)

    /** Whether a photo can be read into tasks here: tasks can be saved, Claude's on, and its key's on the box. */
    private val readsPhotos: Boolean get() = mode == COMMANDS && claudeOn

    /** Whether a photo is being read: one at a time, as on the phone, as each is a paid call. */
    private val readingPhoto = AtomicBoolean()

    /**
     * [jpeg], a photo of homework, read into tasks to check (NF-01), each under an id of its own: never in a command, as a call can
     * take a minute. Null while another's being read.
     */
    suspend fun readPhoto(jpeg: ByteArray): PhotoRead? = readPhoto(jpeg) { owners.photos.readPhotoTasks(it) }

    internal suspend fun readPhoto(jpeg: ByteArray, read: suspend (ByteArray) -> Pair<PhotoTasks.Reading?, String?>): PhotoRead? {
        if (!readingPhoto.compareAndSet(false, true)) return null
        try {
            val (reading, why) = read(jpeg)
            return PhotoRead(reading?.tasks.orEmpty().map { OwnTaskEdit(Ids.next(), it) }, reading?.leftOut.orEmpty(), reading?.question, why)
        } finally {
            readingPhoto.set(false)
        }
    }

    /** A chat photo, kept only if the bytes match the hash. */
    fun keepChatPhoto(hash: String, jpeg: ByteArray): Boolean = owners.photos.keepChatPhoto(hash, jpeg)

    /** A chat photo's bytes (6.8.0), while its file's here. */
    fun chatPhoto(hash: String): ByteArray? = owners.photos.chatPhoto(hash)

    /** Keep a task's [jpeg] by its [hash] (D-148). Verify the bytes first and publish the whole file atomically. */
    fun keepTaskPhoto(hash: String, jpeg: ByteArray): Boolean {
        if (Photos.hashOf(jpeg) != hash) return false
        taskPhotos.mkdirs()
        val part = File.createTempFile("photo", ".part", taskPhotos)
        try {
            part.writeBytes(jpeg)
            Files.move(part.toPath(), File(taskPhotos, "$hash.jpg").toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            part.delete()
        }
        return true
    }

    /** Settings as the website draws them. */
    fun settings(): SettingsView {
        val now = clock.now()
        val zone = clock.zone()
        val usage = stores.model.value.aiUsage.forMonth(AiUsage.monthOf(now, zone))
        return SettingsViews.of(
            stores.settings.value, stores.tasks.value, stores.school.value, stores.memory.value, usage,
            credentials(), now, zone, writable = mode == COMMANDS, calls = stores.model.value.calls, pushKey = pushKey.takeIf { pushes.on },
        ).copy(storage = StorageRules.view(storage.record(), zone))
    }

    /**
     * The chat as the website draws it: [earlier] of the archive's newest over the window, or as far back as message [reach], a reply's
     * quote followed. Claude's on by this box's key where it's asked here, and by the phone's while it's asked there.
     */
    fun chat(earlier: Int, reach: String?): ChatView {
        val now = clock.now()
        val chat = stores.chat.value
        val archive = stores.chatArchive
        val writable = mode == COMMANDS
        val settings = stores.settings.value
        val back = reach?.let(archive::back) ?: 0
        // However far a page asks: it's added to a page's length below.
        val shown = minOf(maxOf(earlier, back), Int.MAX_VALUE - ChatRows.PAGE)
        val read = if (shown > 0) archive.recent(shown + ChatRows.PAGE) else emptyList()
        val known = (chat.messages + read).mapTo(HashSet()) { it.id }
        val quotes = (read.takeLast(shown) + chat.messages).mapNotNull { message -> message.replyTo?.takeIf { it !in known } }.distinct().mapNotNull(archive::find)
        return ChatViews.of(
            chat, read, shown, older = shown == 0 && archive.recent(1).isNotEmpty(), quotes, stores.tasks.value, settings, stores.memory.value, stores.felix.value, stores.instructions.value,
            owners.conversation.answeringSince.value, claudeOn,
            Instant.ofEpochMilli(now).atZone(clock.zone()).toLocalDate(), now, clock.zone(), writable,
            finishing = GmailWrites.standing(stores.gmailWrites.value.writes),
            timer = stores.session.value.timer,
            photoHere = { owners.photos.chatPhotoFile(it).isFile },
            fileHere = { files.kept(it) != null },
        )
    }

    /** Whether Claude's on, by this box's key where it's asked here, and by the phone's while it's asked there. */
    private val claudeOn: Boolean
        get() = stores.model.value.aiUsage.keyProblem == null &&
            if (mode == COMMANDS) gateway.claudeKey() != null else stores.settings.value.let { it.aiEnabled && it.aiKeyActive }

    /** Stats for the [period] named, for the website. */
    fun stats(period: String?): StatsView {
        val now = clock.now()
        val zone = clock.zone()
        val settings = stores.settings.value
        val usage = stores.model.value.aiUsage.forMonth(AiUsage.monthOf(now, zone))
        val today = StatsPage.Today(
            usage.spentUsd,
            usage.calls,
            settings.aiMonthlyCapUsd,
            claudeOff = !claudeOn && usage.calls == 0,
        )
        val messages = stores.chat.value.messages + stores.chatArchive.recent(Stats.ARCHIVE_READ)
        return StatsViews.of(stores.log.value, stores.learning.value.calibration, stores.school.value, settings, today, period, now, zone, mode == COMMANDS, messages)
    }

    /** The week's form and the latest review, for the website. */
    fun week(): WeekView = StatsViews.week(stores.log.value, stores.settings.value, clock.now(), clock.zone(), mode == COMMANDS)

    /** The reviews, for the website. */
    fun reviews(): ReviewsView = StatsViews.reviews(stores.log.value, stores.memory.value, clock.zone(), mode == COMMANDS)

    /** The week's [ask]ed check-in, as the phone's form keeps it; and, kept, which is what's said whatever comes of the rest, Felix's questions ended and the review set off, on its own time. */
    suspend fun checkIn(ask: CheckInAsk): Asked {
        val now = clock.now()
        val checkIn = CheckIn(ask.week, now, ask.feel, ask.avoided.trim(), ask.inTheWay.trim(), ask.change.trim(), ask.energy.trim())
        val kept = website(RecordCheckIn(checkIn, now))
        if (kept.state != Outcome.APPLIED) return Asked(false, kept.why)
        following(EndCheckInFlow)
        owners.reviewSoon()
        return Asked(true)
    }

    /** The record as CSV files in a zip, as the phone's Export gives it. */
    fun record(): ByteArray = Export.zipped(Export.csv(stores.log.value, stores.learning.value.calibration, clock.zone(), stores.chatArchive.value.messages + stores.chat.value.messages))

    /** The Backup page, by what a backup of things as they stand comes to: on a thread of its own, as the chat's archive is read whole for it. */
    suspend fun backupView(): BackupView = withContext(Dispatchers.IO) {
        val fit = fitNow()
        val view = BackupViews.of(
            fit?.first ?: 0, fit?.second ?: false, fit?.third, stores.runtime.value.lastBackupAt, owners.backups.resetCopies(),
            stores.instructions.value.applied, clock.now(), mode == COMMANDS,
        )
        if (fit == null) view.copy(canDownload = false, fit = "The backup couldn't be checked. Try again or wait a minute.", assessmentFailed = true) else view
    }

    /** What a backup came to, and at which revision. */
    @Volatile
    private var backupFit: Pair<Long, Triple<Int, Boolean, String?>>? = null

    /** What a backup comes to: asked for at each change and each minute the page is open, and it takes a whole backup to say, so once a revision. */
    private fun fitNow(): Triple<Int, Boolean, String?>? {
        val revision = db.currentRevision()
        backupFit?.takeIf { it.first == revision }?.let { return it.second }
        val backups = owners.backups
        val fit = try {
            val (text, leftOut) = backups.encoded()
            Triple(leftOut, backups.tooBig(text), backups.unrestorable(text))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        backupFit = revision to fit
        return fit
    }

    /**
     * A backup to download, no command half done in it, nor a seed: the stores are read one by one, as a seed reads them again one
     * by one. None if it's more than Import reads, as it couldn't be restored.
     */
    suspend fun backup(): String? = writing.withLock { db.betweenCommands { withContext(Dispatchers.IO) { owners.backups.exportBackup() } } }.takeUnless(owners.backups::tooBig)

    /** What a backup's called today. */
    fun backupName(): String = BackupNames.nightlyName(Instant.ofEpochMilli(clock.now()).atZone(clock.zone()).toLocalDate().toString())

    /** The backup [text] taken in as the phone's Import takes it, but whole: all of it or none, one revision, no command between, [by] who sent it. What came of it, in words. */
    suspend fun importBackup(text: String, by: String = Client.WEBSITE, preview: (RestoreControls) -> Unit = {}): String =
        applier.alone("import", by, NOT_RESTORED) { owners.backups.importBackup(text, preview) }

    /** The reset's copy [name] taken in the same way. */
    suspend fun restoreCopy(name: String, preview: (RestoreControls) -> Unit = {}): String =
        applier.alone("import", Client.WEBSITE, NOT_RESTORED) { owners.backups.restoreResetCopy(name, preview) }

    /** Setup for the website. */
    fun setup(): SetupView {
        val now = clock.now()
        val zone = clock.zone()
        val usage = stores.model.value.aiUsage.forMonth(AiUsage.monthOf(now, zone))
        val givenUp = if (mode == COMMANDS) GmailWrites.givenUp(stores.gmailWrites.value.writes) else emptyList()
        return SetupViews.of(stores.tasks.value, unreadable(), stores::holds, stores.settings.value, usage, credentials(), !claudeKey.isNullOrBlank(), now, zone, mode == COMMANDS, givenUp, runCatching { messages.held() }.getOrNull())
    }

    /** What couldn't be read at this start: the calendar's copy is a store of the server's own, beside the rest. */
    private fun unreadable(): List<JsonStore.Unreadable> = stores.problems + listOfNotNull(calendarRead.problem)

    /** What's said wherever you are on the website. */
    fun notices(): NoticesView {
        val settings = stores.settings.value
        val keyProblem = SetupPage.Access(mode == COMMANDS, serviceKeys()).problem(settings, stores.model.value.aiUsage.keyProblem)
        // Gmail's writes given up are this server's to say once it makes them.
        val gmailGivenUp = mode == COMMANDS && GmailWrites.givenUp(stores.gmailWrites.value.writes).isNotEmpty()
        return NoticesView(Outbox.unreadOf(stores.chat.value).size, SetupPage.attention(stores.tasks.value, gmailGivenUp = gmailGivenUp, keyProblem = keyProblem, unreadable = unreadable().isNotEmpty()), StorageRules.notice(storage.record()), spendNotice())
    }

    /** Today's spend on Claude looking wrong, as it was said (D-188), while it's still today. */
    private fun spendNotice(): String? = stores.model.value.unusual?.takeIf { it.day == Instant.ofEpochMilli(clock.now()).atZone(clock.zone()).toLocalDate().toString() }?.says

    /** Task [id]'s sheet, if there's such a task. */
    fun task(id: String): TaskView? {
        val state = stores.tasks.value
        val task = state.tasks.firstOrNull { it.id == id } ?: return null
        return TaskViews.of(task, state.tasks.associateBy { it.id }, stores.settings.value, stores.instructions.value.applied, stores.felix.value.notes, clock.now(), clock.zone(), writable = mode == COMMANDS, timer = stores.session.value.timer, calibration = stores.learning.value.calibration)
    }

    /**
     * Task [id] read again by Claude (AC-06), a phone's *Read again* once it sends commands (D-142): begun here on its own time, its
     * reading coming as it's pulled. What was said of it.
     */
    fun readAgain(id: String): Asked = when {
        stores.tasks.value.tasks.none { it.id == id } -> Asked(false, GONE)
        owners.readAgainSoon(id) -> Asked(true, "Asked of the server: its new reading comes as it's pulled")
        else -> Asked(false, "Claude can't be asked now: try again later")
    }

    /** [ask] of task [id], made the commands the phone's sheet would make, and applied as the website's. */
    suspend fun ask(id: String, ask: TaskAsk): Asked {
        val task = stores.tasks.value.tasks.firstOrNull { it.id == id } ?: return Asked(false, GONE)
        return made(TaskAsks.decide(task, ask, clock.zone()))
    }

    /** What's been [decided], applied as the website's: a step at a time, stopping at the first that doesn't go through. */
    private suspend fun made(decided: TaskAsks.Decided): Asked {
        decided.why?.let { return Asked(false, it) }
        decided.actions.forEachIndexed { step, action ->
            val outcome = (if (step == 0) website(action) else following(action)) ?: return Asked(false, PART_OF_IT)
            if (outcome.state != Outcome.APPLIED) return Asked(false, outcome.why)
        }
        return Asked(true)
    }

    /** [action], following one that's gone through, which no failure here takes back: logged, and none, not thrown for a page to say nothing happened. */
    private suspend fun following(action: Action): Outcome? = try {
        website(action)
    } catch (failed: Exception) {
        Log.w(Log.TAG, "What follows a command failed: ${failed::class.simpleName} at ${failed.stackTrace.firstOrNull { it.className.startsWith("com.thomaswcode") }}")
        null
    }

    /** [action] as one of the website's commands, made here. */
    private suspend fun website(action: Action): Outcome = applier.apply(CommandBatch(listOf(Command(Ids.next(), clock.now(), action))), Client.WEBSITE).single()

    companion object {
        /** The mode where commands apply: `meta.mode`, one way, from mirror mode. */
        const val COMMANDS = "commands"
        private const val SECRETS = "secrets.bin"
        private const val MESSAGES = "messages.db"

        /** Where Files keeps its files, in the data folder (D-191). */
        private const val FILES = "files"
        private const val GONE = "That task had gone"
        private const val NOT_RESTORED = "Nothing was restored: it couldn't be applied."
        private const val PART_OF_IT = "Only part of that went through"
        private const val PUSHED = "pushed"
        private const val BEAT = "beat"

        /** The most that's made up after a look missed. */
        private const val PUSH_REACH_MS = 5 * 60_000L
        private const val MINUTE_MS = 60_000L
        private const val HOUR_MS = 60 * MINUTE_MS
        private const val DAY_MS = 24 * HOUR_MS
        private const val SOURCES_EVERY_MS = 15 * MINUTE_MS

        /** What the website can set: the sources' sign-ins, entered there (W-19). Claude's key is the box's, and the parent code's the phone's. */
        private val CREDENTIALS = setOf(Secret.PowerPlannerUsername, Secret.PowerPlannerPassword, Secret.GmailAddress, Secret.GmailAppPassword)
        private const val MIRROR = "mirror"
        private const val MODE = "mode"

        /** Where the switch's answer is kept, under its seed's id. */
        private const val SWITCHED = "switch"

        /** The jobs at a set time the phone ran itself until the switch, whose last runs it sends with its final seed. */
        private val PHONES_TODAY = setOf("morning", "check-in", "review")

        private val switchJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        private const val TIDY_EVERY_MS = 24 * 3_600_000L

        /** How long a task's photo no task holds yet is kept: its command's to come. */
        private const val PHOTO_GRACE_MS = 24 * 3_600_000L
    }

    /** What the gateway warns of, as the server says it: an unusual day's spend (D-188), to the phone; the rest is on the website's Setup. */
    private inner class Alerts : ModelGateway.Alerts {
        override fun unusualSpend(says: String) = phones.tellSpend(says)

        override fun keyProblem(problem: KeyProblem): Boolean = false

        override fun keyFixed() = Unit

        override fun dropped(task: TaskItem, why: String): Boolean = false

        override fun withdrawExcept(standing: Set<String>) = Unit
    }
}

/** The switch as it was made: the final seed's id, and what it was answered. */
@Serializable
internal data class SwitchRecord(val id: String, val answer: SeedAnswer)

/** A month's store of the chat's archive, by its name. */
object Archives {
    private val MONTH = Regex("""chat-archive-\+?\d{4,}-\d{2}\.json""")

    fun isMonth(name: String): Boolean = MONTH.matches(name)
}

/** A store's row. */
data class StoreRow(val name: String, val version: Int, val revision: Long, val text: String)

/** The stores above a revision, the newest revision there is, and the stores whose copies were let go since. */
data class StateAnswer(val revision: Long, val stores: List<StoreRow>, val letGo: Map<String, Long> = emptyMap())
