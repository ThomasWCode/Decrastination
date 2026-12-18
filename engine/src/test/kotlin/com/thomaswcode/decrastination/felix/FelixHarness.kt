package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.TaskPhoto
import com.thomaswcode.decrastination.data.PaceWord
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.enrich.KeyProblem
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.learn.EventJudge
import com.thomaswcode.decrastination.learn.Learning
import com.thomaswcode.decrastination.notify.NoticeId
import com.thomaswcode.decrastination.notify.Notices
import com.thomaswcode.decrastination.sync.GmailFinishes
import com.thomaswcode.decrastination.tasks.Instructions
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher

/**
 * Felix's service on temporary stores (docs/plan_v4/architecture.md §The rules), for the flows' tests: the real stores,
 * gateway, focus and outbox, and his calls through the real readers, answered by a stand-in for
 * Claude's API ([server]). Android is a list of what it was asked ([ports]); the other owners
 * ([owners]: your own tasks and your instructions) do, simply, what AppGraph's
 * functions do. For the chat's eval ([com.thomaswcode.decrastination.enrich.EvalRunTest]): the stores
 * [seed]ed with a copy of the phone's before they're read, the calendar as [calendar] gives it, and with
 * a [key] his calls go to Claude's API itself, paid for.
 */
class FelixHarness(
    start: String = "2026-10-19T16:30",
    seed: (File) -> Unit = {},
    private val key: String? = null,
    private val calendar: (Stores) -> EventJudge.Time = { NO_CALENDAR },
    /** Your answers to his questions read by the real instructions' service ([instructions]), as AppGraph's are, not only kept. */
    private val readInstructions: Boolean = false,
) : AutoCloseable {
    private val dir = Files.createTempDirectory("felix").toFile().also(seed)
    val clock = FixedClock(Fixtures.at(start), LONDON)
    val stores = Stores(dir, Reverse, { clock.now() })
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    val server = MockWebServer().apply { start() }
    private val gateway = ModelGateway(stores.settings, { key ?: "test-key" }, stores.model, stores.tasks, clock, NoAlerts, scope) {}
        .also { if (key == null) it.endpoint = server.url("").toString().trimEnd('/') }
    val ports = Ports()
    val owners = Owners()

    /** The school's mail asked to be read now (D-177): how often, and whether the PC's there to read it. */
    @Volatile var schoolReads = 0
    @Volatile var pcThere = false

    /** Whether the chat is on screen, as its screen says so. */
    @Volatile var chatOnScreen = false

    /** Whether the chat on screen has been seen (Q120): so, unless a test says otherwise, as on screen meant before. */
    @Volatile var chatSeen = true

    /** His channel shown, as Android says. */
    @Volatile var shown = true

    /** Whether the server writes what he says by himself and asks Claude, the phone keeping in step by commands (D-142). */
    @Volatile var byServer = false
    val focus: Focus = Focus(stores.tasks, stores.settings, stores.session, stores.learning, stores.log, clock)
    /** Android's notifications, as the morning's briefing posts what the night held back to them. */
    val notices: Notices = Shown()
    val outbox = Outbox(stores.chat, stores.chatArchive, stores.settings, notices, ports, { chatOnScreen }, { chatSeen }, clock)
    /** Where he looks in your mail and messages (D-182): what each look brings, and what was asked of it. None there, as on a phone, till a test says so. */
    val reach = FakeReach()
    val conversation: Conversation = Conversation(
        stores.tasks, stores.settings, stores.learning, stores.log, stores.instructions, stores.chat, stores.school, stores.memory, stores.felix,
        clock, scope, gateway, notices, focus, ports, outbox, owners,
        calendarTime = { calendar(stores) },
        answered = { message, words -> looks.answered(message, words) },
        draftReminders = { now -> looks.draftReminders(now) },
        requestSync = { synced += it; syncAsked },
        readSchoolMail = { schoolReads++; pcThere },
        requestTeamsSync = { teamsSyncs++; teamsRefusal },
        teamsOnPhone = { teamsOnPhone },
        byServer = { byServer },
        reach = reach,
        needs = { stores.needs.value },
    )

    /** Teams read on the phone, as the server's Conversation has it. */
    var teamsOnPhone = false

    /** Whether his `sync` could be asked: not, on the server, where no phone can be reached. */
    var syncAsked = true

    /** How often the Teams widget was asked to sync (D-11), and why it didn't start, as the test says. */
    var teamsSyncs = 0
    var teamsRefusal: String? = null

    /** The sources his `sync` asked to read (G2), in order. */
    val synced: MutableList<Set<Source>> = Collections.synchronizedList(mutableListOf())
    val looks: Looks = Looks(
        stores.tasks, stores.settings, stores.log, stores.chat, stores.felix, clock, scope, gateway, focus, ports, outbox,
        profile = { conversation.profile(it) },
        remember = { conversation.remember(it) },
        addInstruction = { text, about, answer, question -> if (readInstructions) instructions.addInstruction(text, about, answer, question) else owners.instruction(text, about, answer) },
        assess = { taskId, doneAt, answer -> assessed += Triple(taskId, doneAt, answer) },
        applyProposal = { messageId, proposalId -> conversation.applyProposal(messageId, proposalId) },
        byServer = { byServer },
        calibration = { stores.learning.value.calibration },
        needs = { stores.needs.value },
        schoolDay = { schoolDay },
        noticed = { lookRound.found(it) },
    )

    /** The day's look round (D-197), as the server has it: its looks the chat's own ([reach]). */
    val lookRound: LookRound = LookRound(stores.tasks, stores.settings, stores.chat, clock, gateway, reach, { calendar(stores) }, profile = { conversation.profile(it) }, needs = { stores.needs.value })

    /** Whether today's a school day, as his looks are told. */
    @Volatile var schoolDay = true

    /** Your mail and messages, faked. */
    class FakeReach : Reach {
        override var there = false
        val brings: MutableMap<String, String> = Collections.synchronizedMap(mutableMapOf())
        val looked: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val schoolAsked: MutableList<Triple<String, String, String>> = Collections.synchronizedList(mutableListOf())
        val drafts: MutableList<DraftAsk> = Collections.synchronizedList(mutableListOf())
        var pcThere = true
        var noDraft: String? = null

        /** The jobs asked of the PC (D-190), and why the next is refused, if it is; files' PDFs and pictures, and emails' attachments put in Files (D-191). */
        val pcs: MutableList<PcJob> = Collections.synchronizedList(mutableListOf())
        var noPc: String? = null
        val attachedFiles: MutableMap<String, Attached> = Collections.synchronizedMap(mutableMapOf())
        val puts: MutableMap<String, Put> = Collections.synchronizedMap(mutableMapOf())

        override suspend fun look(look: LookUp): String {
            looked += look.word
            return brings[look.word] ?: throw java.io.IOException("unreachable")
        }

        override suspend fun askSchool(words: String, messageId: String, question: String): Boolean {
            schoolAsked += Triple(words, messageId, question)
            return pcThere
        }

        override suspend fun draft(ask: DraftAsk): String? {
            drafts += ask
            return noDraft
        }

        override suspend fun pc(job: PcJob): String? {
            pcs += job
            return noPc
        }

        override suspend fun attached(id: String): Attached? = attachedFiles[id]

        override suspend fun put(look: LookUp.Attachments): Put {
            looked += look.word
            return puts[look.threadId] ?: Put(ReachText.failed(look, "unreachable"), emptyList())
        }
    }

    /**
     * Your instructions as AppGraph keeps them ([Instructions]), read through the real reader to the stand-in, your
     * answers to his questions handed to [looks] once read: what [readInstructions] has his flows use.
     */
    val instructions: Instructions = Instructions(
        stores.instructions, stores.tasks, stores.school, stores.chat, clock, scope, gateway,
        calendarTime = { calendar(stores) },
        profile = { conversation.profile() },
        redraw = {},
        answerRead = { instruction, answers, changed -> looks.answerRead(instruction, answers, changed) },
        question = { looks.questionFor(it) },
        byServer = { byServer },
    )

    /** How work went, as it was put on record ([Looks.answered]): the task, when it was done, the answer. */
    val assessed: MutableList<Triple<String, Long, String>> = Collections.synchronizedList(mutableListOf())

    init {
        // Claude on, with its key in use: his calls go to the stand-in.
        runBlocking { stores.settings.update { it.copy(aiEnabled = true, aiKeyActive = true) } }
    }

    /** A call nothing's queued for answered at once with a failure, not waited on for ever: for a test that shows none's made. */
    fun failFast() {
        (server.dispatcher as QueueDispatcher).setFailFast(true)
    }

    /** Claude's next answer from the stand-in: a message whose text is [text], the JSON a reader parses, sent [delayMs] late. */
    fun answers(text: String, delayMs: Long = 0) {
        server.enqueue(answer(text).setHeadersDelay(delayMs, TimeUnit.MILLISECONDS))
    }

    /** Claude's answer whose text is [text], as the stand-in sends it: for a test's own dispatcher. */
    fun answer(text: String): MockResponse {
        val body = JsonObject(
            mapOf(
                "id" to JsonPrimitive("msg_test"),
                "type" to JsonPrimitive("message"),
                "role" to JsonPrimitive("assistant"),
                "model" to JsonPrimitive("claude-opus-5-5"),
                "content" to JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(text))))),
                "stop_reason" to JsonPrimitive("end_turn"),
                "stop_sequence" to JsonNull,
                "usage" to JsonObject(mapOf("input_tokens" to JsonPrimitive(1_200), "output_tokens" to JsonPrimitive(80))),
            ),
        )
        return MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString())
    }

    /** The chat's answer [reply], with the tasks and changes it offers (the schema's JSON for them), what it names [answered], the actions it takes ([actions]), the [replies] it offers, and nothing else. */
    fun chatAnswer(reply: String, newTasks: String = "[]", changes: String = "[]", answered: String = "[]", actions: String = "[]", replies: String = "[]", details: String = "[]", photos: String = ""): String =
        """{"reply":"$reply","newTasks":$newTasks,"changes":$changes,"memories":[],"suggestedReplies":$replies,"actions":$actions,"research":"","details":$details,"answered":$answered,"photos":"$photos"}"""

    /** What the service started in the background (an answer asked for as a message is kept), finished. */
    fun settle() = runBlocking {
        while (job.children.any { it.isActive }) job.children.toList().joinAll()
    }

    override fun close() {
        settle()
        server.shutdown()
        dir.deleteRecursively()
    }

    /** What Android was asked to do: his notification made and taken away, his looks set, the work asked for. */
    open class Ports : FelixPorts {
        /** His notification as each was made: the last is what's showing, unless taken away since ([showing]). */
        val shown: MutableList<Outbox.Notice> = Collections.synchronizedList(mutableListOf())
        val looks: MutableList<Long?> = Collections.synchronizedList(mutableListOf())
        @Volatile var cancelled = 0
        @Volatile var showing: Outbox.Notice? = null
        @Volatile var readAgain = 0
        @Volatile var schedules = 0
        @Volatile var reviews = 0
        @Volatile var forms = 0
        @Volatile var later = 0

        override fun show(notice: Outbox.Notice) {
            shown += notice
            showing = notice
        }

        override fun cancel() {
            cancelled++
            showing = null
        }

        override fun armLook(at: Long?) {
            looks += at
        }

        /** Your reminders' words asked for as work of their own ([Looks.remindNow]). */
        @Volatile var reminders = 0

        override fun remindLater() {
            reminders++
        }

        override fun readAgain() {
            readAgain++
        }

        override fun scheduleReminders() {
            schedules++
        }

        override fun review() {
            reviews++
        }

        override fun answerLater() {
            later++
        }

        /** Your answers to his questions read as work of their own. */
        @Volatile var readLater = 0

        override fun readLater() {
            readLater++
        }

        override fun remindForm() {
            forms++
        }

        /** The tasks opened where they live (G3), in order: each opened. */
        val opened: MutableList<String> = Collections.synchronizedList(mutableListOf())

        /** Done as each opens, as if you'd done it meanwhile (the chat left). */
        var whileOpening: () -> Unit = {}

        override suspend fun openSource(task: TaskItem): Pair<Boolean, String?> {
            whileOpening()
            opened += task.id
            return true to null
        }
    }

    /** Your own tasks and your instructions, as AppGraph keeps them: made, applied and taken back on the stores, the checks left out. */
    inner class Owners : Conversation.Owners {
        private val learning by lazy { Learning(stores.log, stores.learning, stores.settings, stores.memory, clock, gateway, resets = { 0 }, profile = { _, _ -> conversation.profile() }, forgetExpired = {}) }

        override suspend fun sayPace(task: TaskItem, times: Double): PaceWord = learning.sayPace(task, times)

        override suspend fun takeBackPace(id: String): Boolean = learning.takeBackPace(id)

        override suspend fun saveOwnTask(sourceId: String, task: OwnTask): Boolean {
            if (OwnTaskRules.problem(task) != null) return false
            val made = OwnTaskRules.create(task, sourceId, clock.now())
            stores.tasks.update { s -> s.copy(tasks = s.tasks.filterNot { it.id == made.id } + made) }
            return true
        }

        override suspend fun finishOwnTask(taskId: String) = Unit

        override suspend fun createOwnTask(sourceId: String, task: OwnTask): TaskItem? =
            if (saveOwnTask(sourceId, task)) stores.tasks.value.tasks.single { it.id == TaskItem.id(Source.Own, sourceId) } else null

        override suspend fun undoCreatedTask(taskId: String, created: String): Boolean {
            val task = stores.tasks.value.tasks.firstOrNull { it.id == taskId } ?: return false
            if (com.thomaswcode.decrastination.tasks.TaskEdit.fingerprint(task) != created || stores.session.value.timer?.taskId == taskId) return false
            deleteOwnTask(taskId)
            return true
        }

        override suspend fun reopenOwnTask(taskId: String) = Unit

        override suspend fun deleteOwnTask(taskId: String) {
            stores.tasks.update { s -> s.copy(tasks = s.tasks.filterNot { it.id == taskId && it.source == Source.Own }) }
        }

        override suspend fun applyInstruction(id: String) {
            stores.instructions.update { s ->
                s.copy(instructions = s.instructions.map { if (it.id == id && it.state == InstructionStatus.Understood) it.copy(state = InstructionStatus.Applied, appliedAt = clock.now()) else it })
            }
        }

        override suspend fun deleteInstruction(id: String) {
            stores.instructions.update { s -> s.copy(instructions = s.instructions.filterNot { it.id == id }) }
        }

        override suspend fun layTaskOverrides() = Unit

        override suspend fun changeSettings(change: (Settings) -> Settings) {
            stores.settings.update(change)
        }

        /** The week's check-in on record once a week, by the rule `Learning.recordCheckIn` keeps it by. */
        override suspend fun recordCheckIn(checkIn: CheckIn, now: Long): Boolean {
            var added = false
            stores.log.update { l -> Learning.withCheckIn(l, checkIn, now)?.also { added = true } ?: l }
            return added
        }

        /** The starred emails finished by his done, each coming to [gmailFinish]. */
        val gmailFinished = mutableListOf<String>()
        var gmailFinish = GmailFinishes.Finish.Going

        override suspend fun finishGmail(taskId: String): GmailFinishes.Finish = gmailFinish.also { gmailFinished += taskId }

        /** The finishes taken back. */
        val gmailUnfinished = mutableListOf<String>()

        override suspend fun unfinishGmail(taskId: String, writeId: String?): Boolean = taskId in gmailFinished && writeId == "w-$taskId" && gmailUnfinished.add(taskId)

        override fun gmailWriteOf(taskId: String): String? = "w-$taskId".takeIf { taskId in gmailFinished }

        /** The chat's photos here (6.8.0), by hash, as the app's folder holds them. */
        val chatPhotos: MutableMap<String, ByteArray> = Collections.synchronizedMap(mutableMapOf())

        override fun chatPhoto(hash: String): ByteArray? = chatPhotos[hash]

        override fun hasChatPhoto(hash: String): Boolean = hash in chatPhotos

        override suspend fun keepPhotoFromChat(taskId: String, hash: String, jpeg: ByteArray) {
            stores.tasks.update { s -> s.copy(tasks = s.tasks.map { if (it.id == taskId) it.copy(photo = TaskPhoto("photos/$taskId.jpg", hash, clock.now())) else it }) }
        }

        override suspend fun restoreTaskPhoto(taskId: String, photo: TaskPhoto?) {
            stores.tasks.update { s -> s.copy(tasks = s.tasks.map { if (it.id == taskId) it.copy(photo = photo) else it }) }
        }

        /** Your answer to his question, kept to be read, as `Instructions.addInstruction` keeps one. */
        suspend fun instruction(text: String, about: About, answer: Boolean): String {
            val id = UUID.randomUUID().toString()
            stores.instructions.update { it.copy(instructions = it.instructions + Instruction(id, text.trim().take(InstructionPrompts.MAX_TEXT), about, clock.now(), answer = answer)) }
            return id
        }
    }

    /** His channel shown while [shown] says, and nothing posted through it here: his notification is the ports'. */
    private inner class Shown : Notices {
        override fun cancel(id: NoticeId, tag: String?) = Unit
        override fun shown(channel: String): Boolean = shown
        override suspend fun postHeld() = Unit
    }

    private object NoAlerts : ModelGateway.Alerts {
        override fun keyProblem(problem: KeyProblem): Boolean = false
        override fun keyFixed() = Unit
        override fun dropped(task: TaskItem, why: String): Boolean = false
        override fun withdrawExcept(standing: Set<String>) = Unit
    }

    /** A cipher for the secrets that only reverses the bytes: no keystore on a PC. */
    private object Reverse : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(sealed: ByteArray) = sealed.reversedArray()
    }

    private companion object {
        /** No calendar: no event. */
        val NO_CALENDAR = EventJudge.Time()
    }
}
