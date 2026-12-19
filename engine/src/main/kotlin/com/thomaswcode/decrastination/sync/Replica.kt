package com.thomaswcode.decrastination.sync

import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.core.ChatArchive
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.TaskPhoto
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.ChatArchiveStore
import com.thomaswcode.decrastination.data.ImportResult
import com.thomaswcode.decrastination.data.RestoreControls
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.Reset
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.data.SyncState
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.PhotoTasks
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sync.protocol.AttachPhoto
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.Commands
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.ResetData
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.sync.protocol.SendMessage
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.sync.protocol.StartTimer
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.sync.protocol.StopTimer
import com.thomaswcode.decrastination.sync.protocol.UndoProposal
import com.thomaswcode.decrastination.ui.Format
import com.thomaswcode.decrastination.ui.SwitchesPage
import com.thomaswcode.decrastination.views.Asked
import com.thomaswcode.decrastination.views.PhotoRead
import com.thomaswcode.decrastination.views.SettingsView
import com.thomaswcode.decrastination.views.StorageView
import com.thomaswcode.decrastination.views.SetupView
import com.thomaswcode.decrastination.views.SwitchesChange
import com.thomaswcode.decrastination.views.SwitchesView
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The phone and the server (docs/spec/sync.md). This phone pairs with a code the website shows, and sends what the server
 * keeps a copy of: each store whole, those changed since it was last accepted. The phone is the only writer in mirror
 * mode, so nothing here changes a store but [sync]'s own; what it can't send now it sends next time, and being offline
 * changes nothing else on the phone.
 */
class Replica(
    private val stores: Stores,
    private val http: Http,
    private val clock: WallClock,
    /** This build, for the server's record. */
    private val build: String,
    /** The calendar as last read, which only this phone can read. */
    private val calendar: () -> CalendarRead,
    /** Where a pull goes through: no command applied half-way, and none waiting, as what a command made is already in the stores. */
    private val commands: Commands? = null,
    /** Where a photo's reading goes: its answer waits on Claude's call on the server, so this waits [PHOTO_WAIT_MS] for it. */
    private val photoHttp: Http = http,
    /** Where the switch's seed is kept till it's answered ([switchOver]), so it goes again the same whatever stops this process. */
    private val seedFile: File? = null,
    /** This phone mirroring again, however it came back to it ([backToMirroring]): what's its own again then, set going. */
    private val mirroringAgain: () -> Unit = {},
    /** A chat photo's bytes here, by its hash (6.8.0), sent ahead of the message that names it. */
    private val chatPhoto: (String) -> ByteArray? = { null },
    /** The server's limit, including the envelope, in UTF-8 bytes. */
    private val commandBytes: Int = Protocol.MAX_COMMANDS_BYTES,
    /** Local duties a reset leaves to this phone, once the server has committed its copy and change. */
    private val resetHere: suspend (Reset, Long) -> Unit = { _, _ -> },
    /** The chat's messages a pull brought, none of them here before: Felix's, said on the server, heard here as his notification. */
    private val heard: (List<ChatMessage>) -> Unit = {},
) {
    private val sync: JsonStore<SyncState> = stores.sync

    /** One at a time: a screen's, a job's. */
    private val sending = Mutex()

    /** The archive's change count as last in step, to save reading its months where none has changed. */
    @Volatile
    private var archiveSent = NOT_SENT

    /** Each pairing's count in this process, so an id sent under one is never taken as sent to the next. */
    @Volatile
    private var pairings = 0

    /**
     * The id Firebase reaches this phone by, as this process last had the server take it, and under which pairing: sent once a
     * process, so a server that's lost it hears it again, and once a pairing. A send under a pairing since let go of, its answer
     * heard after the new one's made, is then no answer for the new one, without any lock that [pair] would wait on.
     */
    @Volatile
    private var pushSent: Pair<Int, String>? = null

    val state: StateFlow<SyncState> get() = sync.state

    /** Last authenticated report in this process. A local secret never stands in for an unknown server setting. */
    private val reportedKeys = MutableStateFlow<ServiceKeys?>(null)
    val keys: StateFlow<ServiceKeys?> get() = reportedKeys

    suspend fun refreshKeys() = withContext(Dispatchers.IO) {
        sending.withLock {
            val current = sync.value
            if (current.mode != SyncState.COMMANDS) return@withLock
            val token = stores.secrets[Secret.DeviceToken] ?: return@withLock
            val headers = mapOf("Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
            val answer = runCatching { http.get("${current.server}/api/views/setup", headers) }.getOrNull()?.takeIf { it.ok }
            val found = answer?.let { runCatching { JSON.decodeFromString(SetupView.serializer(), it.body).keys }.getOrNull() }
            if (sync.value.server == current.server && stores.secrets[Secret.DeviceToken] == token) reportedKeys.value = found
        }
    }

    /** Whether this phone is paired. */
    val paired: Boolean get() = stores.secrets.has(Secret.DeviceToken)

    /** Pairs with [code], the website's, this phone called [name]. What went wrong, or null. */
    suspend fun pair(code: String, name: String): String? {
        val body = JSON.encodeToString(DeviceClaim.serializer(), DeviceClaim(code.trim(), name))
        val answer = try {
            http.post("${sync.value.server}/api/devices/claim", mapOf("Content-Type" to "application/json"), body)
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Pairing failed: ${failed::class.simpleName}")
            return "The server can't be reached"
        }
        if (!answer.ok) return if (answer.code == 403) "That code isn't right, or it's run out" else "The server said no (${answer.code})"
        val token = JSON.decodeFromString(DeviceToken.serializer(), answer.body)
        stores.secrets.put(Secret.DeviceToken, token.token)
        reportedKeys.value = null
        sync.update { it.copy(deviceId = token.id, sent = emptyMap(), lastError = null, refused = emptyList(), parentCodeSent = null) }
        pairings++
        return null
    }

    /**
     * This phone paired no more: its token let go. Nothing else changes, and pairing again sends everything, the id Firebase
     * reaches it by among it, which is this phone's and stays.
     */
    suspend fun forget() {
        stores.secrets.put(Secret.DeviceToken, null)
        reportedKeys.value = null
        sync.update { SyncState(server = it.server, pushId = it.pushId) }
        archiveSent = NOT_SENT
    }

    /** Firebase has registered this phone as [fid] (W-18): kept, and sent with the next upload that goes through. */
    suspend fun registered(fid: String) {
        if (sync.value.pushId != fid) sync.update { it.copy(pushId = fid) }
    }

    /**
     * The server's word that it's changed, at [revision]: an exchange, unless what it said is here already and nothing's waiting
     * to go, as a phone that made the change pulled it in the same exchange. While mirroring, an upload as any other.
     */
    suspend fun told(revision: Long): Boolean {
        val state = sync.value
        if (state.mode == SyncState.COMMANDS && revision <= state.revision && !state.fullPull && !state.reconcile &&
            state.minimum == state.revision && stores.outbox.value.commands.isEmpty()) return true
        return upload()
    }

    /** The server asked to tell this phone through Firebase now, whatever its mode: what came of it, null if it isn't paired. */
    suspend fun testPush(): PushTried? {
        val token = stores.secrets[Secret.DeviceToken] ?: return null
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        return try {
            val answer = http.post("${sync.value.server}/api/devices/push/test", headers, "")
            if (answer.ok) JSON.decodeFromString(PushTried.serializer(), answer.body) else PushTried(false, problem(answer.code))
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Asking to be told failed: ${failed::class.simpleName}")
            PushTried(false, "The server can't be reached")
        }
    }

    /** The next pull to be of everything: what's here may hold what the server's run of a command won't change. */
    suspend fun pullEverything() {
        sync.update { it.copy(fullPull = true) }
    }

    /** What the server didn't apply, read and put away. */
    suspend fun clearDropped() {
        sync.update { it.copy(dropped = emptyList()) }
    }

    /** A retry of the same review must never create a second task, even after a restart between save and dismissal. */
    suspend fun saveTaskDraftAsNew(id: String, task: OwnTask): Boolean {
        if (stores.outbox.value.taskDrafts.none { it.id == id && it.action is SaveOwnTask }) return false
        val sourceId = UUID.nameUUIDFromBytes("reviewed-draft:$id".encodeToByteArray()).toString()
        val fresh = task.copy(steps = task.steps.map { it.copy(id = "", wasIndex = null) })
        if (commands?.act(SaveOwnTask.of(sourceId, fresh)) != true) return false
        dismissTaskDraft(id)
        return true
    }

    /** A recovered draft stays on the phone until explicitly discarded or successfully saved as a new task. */
    suspend fun dismissTaskDraft(id: String) {
        stores.outbox.update { state -> state.copy(taskDrafts = state.taskDrafts.filterNot { it.id == id }) }
    }

    /** The server's address, for a test on a PC. */
    suspend fun server(url: String) {
        sync.update { it.copy(server = url.trimEnd('/')) }
        reportedKeys.value = null
    }

    /**
     * What the server doesn't hold, sent. Whether it took it: a failure's kept for Setup, and tried again next time. Once it's gone
     * through, where Firebase reaches this phone, if the server's yet to take it ([sendPushId]).
     */
    suspend fun upload(): Boolean = sending.withLock {
        if (sync.value.mode == SyncState.COMMANDS) {
            if (sync.value.reconcile) return@withLock recovery()
            // The switch's seed first, where its answer's still to come (D-141): nothing else goes till the server's taken it.
            if (sync.value.switching != null && !switchAgain()) return@withLock false
            return@withLock exchange().also { if (it) sendPushId() }
        }
        // Again where a send leaves something behind: the server holds less than it should (it's been restored, say), or a store
        // changed while it went, which work already running can't be asked for a second time.
        var sent = send()
        var rounds = 1
        while (rounds < ROUNDS && sync.value.mode != SyncState.COMMANDS && (sent == Sent.Behind || (sent == Sent.InStep && unsent()))) {
            sent = send()
            rounds++
        }
        (sent != Sent.Failed).also { if (it) sendPushId() }
    }

    /**
     * The id Firebase reaches this phone by, to the server: once a process, so a server restored without it hears it again, and
     * at once when Firebase gives a new one. One that doesn't go is tried at the next upload, and says nothing on Setup: the phone
     * still hears at its own sync.
     */
    private suspend fun sendPushId() {
        val fid = sync.value.pushId ?: return
        val pairing = pairings
        if (pushSent == pairing to fid) return
        val token = stores.secrets[Secret.DeviceToken] ?: return
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        val answer = try {
            http.post("${sync.value.server}/api/devices/push", headers, JSON.encodeToString(PushId.serializer(), PushId(fid)))
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Sending where Firebase reaches this phone failed: ${failed::class.simpleName}")
            return
        }
        if (answer.ok) pushSent = pairing to fid
    }

    /** Whether this process has been through an exchange: what it found waiting at its start has been looked at. */
    private var started = false

    private enum class Sent { InStep, Behind, Failed }

    /** The server's mode, as it says it; null if it won't. */
    private fun serverMode(headers: Map<String, String>): String? = try {
        val answer = http.get("${sync.value.server}/api/version", headers)
        if (answer.ok) JSON.decodeFromString(ServerVersion.serializer(), answer.body).mode else null
    } catch (failed: IOException) {
        Log.w(Log.TAG, "Asking the server its mode failed: ${failed::class.simpleName}")
        null
    }

    /** Whether the server says it now applies commands: this phone then keeps in step that way, at its next upload. */
    private suspend fun switched(headers: Map<String, String>): Boolean {
        if (serverMode(headers) != SyncState.COMMANDS) return false
        // What was last sent kept, as the first pull's checked against it (W-26): a store changed here since is one the server never took.
        sync.update { it.copy(mode = SyncState.COMMANDS, firstPull = true, lastError = null) }
        return true
    }

    /**
     * Why [pulled], a first pull ([SyncState.firstPull]), is refused (W-26), or null where it's taken: a server behind this phone's last
     * seed, restored from before it; or a store here that's neither as this phone last sent it nor as the server has it now, a change
     * the server never took, which a pull taking stores whole would lose. Refused, nothing's taken, and Setup says what's next.
     */
    private fun firstPullRefused(pulled: PulledState): String? {
        if (pulled.revision < sync.value.seedRevision) return "The server is behind what this phone last sent (restored from before it?): nothing's taken from it. See its restore steps."
        // Only those a pull takes: the calendar as read is this phone's, and never taken from the server; the archive's months are,
        // and one changes here too (a rating of a message in it).
        val here = stores.mirrored.associate { it.name to it.text() } + stores.chatArchive.texts().associate { it.name to it.text }
        val lost = pulled.stores.filter { store ->
            val text = here[store.name] ?: return@filter false
            Protocol.hash(text) != sync.value.sent[store.name] && runCatching { JSON.parseToJsonElement(text) }.getOrNull() != store.json
        }
        if (lost.isEmpty()) return null
        return "A first pull would lose what's changed here in ${lost.joinToString { it.name }}: nothing's taken. See Setup for the ways on."
    }

    /** A deliberate return to mirroring. Nothing waiting is discarded, even if the server says it's mirroring again. */
    private suspend fun backToMirroring(): Boolean {
        val over: suspend () -> Unit = {
            sync.update {
                it.copy(
                    mode = SyncState.MIRROR, revision = 0, sent = emptyMap(), lastError = null, letGoSeen = 0, parentCodeSent = null,
                    firstPull = false, switching = null, seedRevision = 0, acknowledged = 0, fullPull = false, reconcile = false,
                )
            }
        }
        if (commands != null) {
            if (!commands.replacing(over)) return recovery()
        } else if (stores.outbox.value.commands.isEmpty()) over() else return recovery()
        archiveSent = NOT_SENT
        reportedKeys.value = null
        mirroringAgain()
        return true
    }

    private suspend fun recovery(): Boolean {
        sync.update { it.copy(reconcile = true, lastError = RECOVERY) }
        return false
    }

    /** How many fit, including the envelope and separators. A command may cost more bytes than it has characters. */
    private fun prefix(waiting: List<Command>): Int {
        var room = commandBytes - EMPTY_BATCH_BYTES
        for ((index, command) in waiting.withIndex()) {
            if (index > 0) room-- // The comma.
            val text = JSON.encodeToString(Command.serializer(), command)
            if (text.length > room) return index
            room -= text.encodeToByteArray().size
            if (room < 0) return index
        }
        return waiting.size
    }

    /** One bounded batch. The outbox stays intact unless the answer accounts for this exact prefix, in order. */
    private suspend fun sendBatch(server: String, headers: Map<String, String>, batch: List<Command>): Boolean {
        // A task's photo on the box ahead of the command that keeps it, so the server's reading of the task has it (D-148).
        for (photo in batch.mapNotNull { (it.action as? AttachPhoto)?.photo }) {
            if (!sendTaskPhoto(server, headers, photo)) return failed("A task's photo couldn't be sent")
        }
        for (hash in batch.flatMap { (it.action as? SendMessage)?.photos.orEmpty() }.map { it.hash }.distinct()) {
            if (!sendChatPhoto(server, headers, hash)) return failed("A photo in the chat couldn't be sent")
        }
        val body = JSON.encodeToString(CommandBatch.serializer(), CommandBatch(batch))
        if (body.encodeToByteArray().size > commandBytes) return failed("Those commands are too big to send")
        val checked = buildMap {
            putAll(headers)
            put(Protocol.MIN_REVISION, sync.value.minimum.toString())
            stores.outbox.value.preparedReset?.takeIf { id -> batch.any { it.id == id } }?.let { put(Protocol.PREPARED_RESET, it) }
        }
        // A save with no base may be an edit queued before the upgrade. An older server would apply it over
        // a newer task, undo an edited Add card or let an earlier timer button replace a different session.
        val guarded = batch.any {
            when (it.action) {
                is SaveOwnTask, is UndoProposal, is StartTimer, StopTimer, is StartSession, is StopSession -> true
                else -> false
            }
        }
        val route = if (guarded) "checked-tasks" else "checked"
        val answer = http.post("$server/api/commands/$route", checked, body)
        if (!answer.ok) return when (answer.code) {
            404 -> failed(if (guarded) "The server needs updating to check tasks and timers. Changes are still waiting." else "The server needs updating before it can check this phone's revision. Changes are still waiting.")
            409 -> if (serverMode(headers) == SyncState.MIRROR) recovery() else failed(said(answer.body) ?: problem(answer.code))
            412 -> failed(GONE_BACK)
            else -> failed(problem(answer.code))
        }
        val outcomes = try {
            JSON.decodeFromString(ListSerializer(Outcome.serializer()), answer.body)
        } catch (_: SerializationException) {
            return failed("The server's answer couldn't be read. The batch is still waiting.")
        }
        if (outcomes.size != batch.size || outcomes.indices.any { outcomes[it].id != batch[it].id || outcomes[it].state !in ANSWERS }) {
            return failed("The server didn't account for every change. The batch is still waiting.")
        }
        // First save what's known of the server and whether every store is needed. A crash before removing the commands just
        // sends them again and the server answers from its receipts. No command made during the upload is let go with them.
        val dropped = outcomes.mapIndexedNotNull { index, outcome ->
            if (outcome.state == Outcome.DROPPED || (outcome.state == Outcome.REFUSED && batch[index].action is SaveOwnTask)) {
                droppedLine(batch[index], outcome.why ?: "It couldn't be applied")
            } else null
        }
        val revision = outcomes.maxOf { it.revision }
        val index = batch.indexOfFirst { it.action is ResetData }
        val reset = outcomes.getOrNull(index)
        if (reset?.state == Outcome.APPLIED) {
            val command = batch[index]
            resetHere((command.action as ResetData).what, command.at)
        }
        sync.update {
            it.copy(
                dropped = (it.dropped + dropped).takeLast(DROPPED_KEPT),
                fullPull = it.fullPull || reset != null || outcomes.any { outcome -> outcome.state != Outcome.APPLIED },
                acknowledged = maxOf(it.acknowledged, revision),
            )
        }
        stores.outbox.update { state ->
            check(state.commands.take(batch.size) == batch)
            val drafts = batch.filterIndexed { i, command -> command.action is SaveOwnTask && outcomes[i].state != Outcome.APPLIED }
            val kept = state.copy(commands = state.commands.drop(batch.size), taskDrafts = state.taskDrafts + drafts)
            if (reset == null) kept else kept.copy(
                preparedReset = null,
                resetResult = reset.said ?: reset.why ?: if (reset.state == Outcome.APPLIED) "The server accepted the reset." else "The server refused the reset.",
            )
        }
        return true
    }

    /**
     * The commands waiting sent, in order, and the stores changed since the last pull taken in their place (docs/spec/sync.md).
     * What's been answered leaves the outbox; a command the server dropped is said, and what it did here goes with the pull of
     * everything that follows. A pull that follows no answer isn't made, and one that finds a command made meanwhile isn't taken:
     * stores are replaced only with nothing waiting ([Commands.replacing]).
     * A store newer than this build can read stops the pull whole: the stores change together, and half of them new is worse than
     * all of them old. So does a server behind what this phone last took: it's been restored, and what's here is all that's left of
     * what it's lost.
     */
    private suspend fun exchange(): Boolean {
        if (sync.value.reconcile) return recovery()
        // No command can precede the switch's final seed while its answer is outstanding (D-141).
        if (sync.value.switching != null && !switchAgain()) return false
        val token = stores.secrets[Secret.DeviceToken] ?: return false
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString(), Protocol.ZONE_HEADER to clock.zone().id)
        val server = sync.value.server
        // Marked as they're read, so none is merged into on its way ([Commands.sending]).
        val waiting = commands?.sending() ?: stores.outbox.value.commands
        // A stopped process may have left a command half made, or not made at all. What the server makes of it comes in the pull,
        // but not what's left of it in a store the server doesn't change: so the first pull after such a start is of everything.
        if (!started) {
            if (waiting.isNotEmpty()) pullEverything()
            started = true
        }
        try {
            var sent = 0
            // A previous build queued even a refused reset. Send up to it, never it or anything after it.
            val prepared = stores.outbox.value.preparedReset
            val held = waiting.indexOfFirst { it.action is ResetData && it.id != prepared }.let { if (it < 0) waiting.size else it }
            while (sent < held) {
                val count = prefix(waiting.subList(sent, held))
                if (count == 0) return failed("${named(waiting[sent])} is too big to send. Check the oldest waiting change in Setup.")
                if (!sendBatch(server, headers, waiting.subList(sent, sent + count))) return false
                sent += count
            }
            if (held < waiting.size) return failed("An earlier reset may have been refused. Check both copies and the server receipt before letting it go in Setup.")
            val pulled = pull(server, headers, if (sync.value.fullPull) 0 else sync.value.revision) ?: return false
            if (pulled.mode == SyncState.MIRROR) return recovery()
            if (sync.value.firstPull) firstPullRefused(pulled)?.let { why -> return failed(why) }
            if (pulled.revision < sync.value.minimum) return failed(GONE_BACK)
            val here = stores.mirrored.associateBy { it.name }
            val taken = pulled.stores.filter { it.name in here || ChatArchiveStore.isMonth(it.name) }
            val newer = taken.filter { (here[it.name]?.version ?: stores.chatArchive.version) < it.version }.map { it.name }
            if (newer.isNotEmpty()) {
                sync.update { it.copy(refused = newer, lastError = "The server is ahead of this app: install the latest") }
                return false
            }
            // The chat's messages new to it, read in the same turn as it's taken, so none made here meanwhile is counted.
            var fresh: List<ChatMessage>? = null
            val adopt: suspend () -> Unit = {
                // An interruption between two stores must not allow a subsequent pull from an older copy.
                if (pulled.revision > sync.value.minimum) sync.update { it.copy(acknowledged = pulled.revision) }
                val before = stores.chat.value.messages.mapTo(HashSet()) { it.id }
                for (store in taken) {
                    val text = store.json.toString()
                    if (ChatArchiveStore.isMonth(store.name)) stores.chatArchive.adopt(store.name, store.version, text) else here.getValue(store.name).adopt(store.version, text)
                }
                if (taken.any { it.name == stores.chat.name }) fresh = stores.chat.value.messages.filter { it.id !in before }
                // What a clear or a reset made elsewhere took isn't kept here in a copy either (D-94): those not yet acted on, as a
                // pull of everything says them all, and a copy made here since one is what a migration that fails is put right from.
                stores.letGoOfCopiesOf(pulled.letGo.filterValues { it > sync.value.letGoSeen }.keys)
                val seen = pulled.letGo.values.maxOrNull() ?: 0
                sync.update {
                    it.copy(
                        revision = pulled.revision, lastSyncAt = clock.now(), lastError = null, refused = emptyList(),
                        letGoSeen = maxOf(it.letGoSeen, seen), firstPull = false, fullPull = false,
                    )
                }
            }
            // A command made since this began: its turn first, and this pull's asked for again after it.
            if (commands == null) adopt() else if (!commands.replacing(adopt)) return true
            if (server == sync.value.server && stores.secrets[Secret.DeviceToken] == token) reportedKeys.value = pulled.keys
            fresh?.let { runCatching { heard(it) }.onFailure { e -> Log.w(Log.TAG, "Hearing the chat failed: ${e::class.simpleName}") } }
            return true
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Keeping in step with the server failed: ${failed::class.simpleName}")
            return failed("The server can't be reached")
        }
    }

    /**
     * [photo]'s file to the server, by its hash, as a task's photo is kept there (D-148): whether it went, or needn't, its file here gone
     * or another photo since (one task's are kept under one name here), as the command then keeps a photo that's no more.
     */
    private fun sendTaskPhoto(server: String, headers: Map<String, String>, photo: TaskPhoto): Boolean {
        val jpeg = runCatching { File(photo.path).readBytes() }.getOrNull()?.takeIf { Photos.hashOf(it) == photo.hash } ?: return true
        return http.postBytes("$server/api/task-photos/${photo.hash}", headers + ("Content-Type" to "image/jpeg"), jpeg).ok
    }

    /**
     * The chat photo [hash]'s file to the server (6.8.0), as a task's is: whether it went, or needn't, its file here gone (let go
     * since: the message is answered, or taken back), as the server then has it, or its message no need of it.
     */
    private fun sendChatPhoto(server: String, headers: Map<String, String>, hash: String): Boolean {
        val jpeg = chatPhoto(hash)?.takeIf { Photos.hashOf(it) == hash } ?: return true
        return http.postBytes("$server/api/chat-photos/$hash", headers + ("Content-Type" to "image/jpeg"), jpeg).ok
    }

    /** The chat's photos still needed now ([ChatPhoto.live]), by hash (6.8.0): those a switch takes to the server. */
    private fun liveChatPhotos(): List<String> = clock.now().let { now -> stores.chat.value.messages.flatMap { m -> m.photos.filter { it.live(m, now) }.map { it.hash } }.distinct() }

    /** The storage as the server last read it (6.10.0), from its Settings' view; null where it can't be had (not paired, no reading yet). */
    suspend fun storage(): StorageView? = withContext(Dispatchers.IO) {
        val token = stores.secrets[Secret.DeviceToken] ?: return@withContext null
        val headers = mapOf("Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        val answer = runCatching { http.get("${sync.value.server}/api/views/settings", headers) }.getOrNull()?.takeIf { it.ok } ?: return@withContext null
        runCatching { JSON.decodeFromString(SettingsView.serializer(), answer.body).storage }.getOrNull()
    }

    /**
     * The switches (D-189), as the server has them, with [change] made first where one's given: the view, or what stopped it, in
     * words. Answered while the box is asleep too, as they're how it's woken (Q211).
     */
    suspend fun switches(change: SwitchesChange? = null): Pair<SwitchesView?, String?> = withContext(Dispatchers.IO) {
        val token = stores.secrets[Secret.DeviceToken] ?: return@withContext null to "Pair this phone with the website first: the switches are the box's."
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        val url = "${sync.value.server}/api/switches"
        val answer = try {
            if (change == null) http.get(url, headers) else http.post(url, headers, JSON.encodeToString(SwitchesChange.serializer(), change))
        } catch (failed: IOException) {
            Log.w(Log.TAG, "The switches couldn't be had: ${failed::class.simpleName}")
            return@withContext null to SwitchesPage.UNREACHED
        }
        if (!answer.ok) return@withContext null to problem(answer.code)
        runCatching { JSON.decodeFromString(SwitchesView.serializer(), answer.body) }.getOrNull()?.let { it to null } ?: (null to SwitchesPage.UNREACHED)
    }

    /** A chat photo from the server (6.8.0): one sent from the website, for its bubble here; null where it's gone, or can't be had. */
    suspend fun fetchChatPhoto(hash: String): ByteArray? = withContext(Dispatchers.IO) {
        val token = stores.secrets[Secret.DeviceToken] ?: return@withContext null
        if (!Photos.HASH.matches(hash)) return@withContext null
        val headers = mapOf("Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        runCatching { http.getBytes("${sync.value.server}/api/chat-photos/$hash", headers) }.getOrNull()?.takeIf { Photos.hashOf(it) == hash }
    }

    /** What's said of a command the server dropped: which it was and when, as a reason alone can't say what's to be done again. */
    private fun droppedLine(command: Command?, why: String): String = listOfNotNull(command?.let(::named), why).joinToString(": ")

    /** Which [command] is and when it was made, in words: "Spend free time, today 14:05". */
    fun named(command: Command): String {
        val name = command.action::class.simpleName.orEmpty().replace(WORD, " $0").trim().lowercase().replaceFirstChar(Char::uppercase)
        return "$name, ${Format.at(command.at, clock.now(), clock.zone())}"
    }

    /**
     * The switch to commands (D-141), at your word. This phone in step with the server first, and the server mirroring; a backup of
     * its own written ([backup], W-26); then, with no command half made, it goes over, and every store's sent whole as the last seed
     * ([SwitchSeed]), with when it last ran the jobs that are the server's from then ([ran]). The seed's kept in [seedFile] till it's
     * answered, so it goes again the same, under its id, whatever stops this process: the server says its answer again. What's made
     * meanwhile is a command, sent once the seed's answered. Why it wasn't made, or null where it was, or is under way.
     */
    suspend fun switchOver(backup: suspend () -> Boolean, ran: Map<String, Long>): String? = sending.withLock {
        val commands = commands ?: return@withLock "Nothing here keeps in step by commands"
        val file = seedFile ?: return@withLock "Nowhere to keep the switch's seed"
        val token = stores.secrets[Secret.DeviceToken] ?: return@withLock "This phone isn't paired"
        if (sync.value.mode != SyncState.MIRROR) return@withLock "This phone keeps in step by commands already"
        if (send() != Sent.InStep) return@withLock "Not in step with the server yet: ${(sync.value.lastError ?: "a store's still to be taken").replaceFirstChar { it.lowercase() }}"
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        if (serverMode(headers) != SyncState.MIRROR) return@withLock "The server doesn't say it's mirroring"
        // The tasks' photos on the box first, as the server reads a task with its photo from then (D-148): one attached while
        // mirroring has no command to take it there. The server keeps one a day ahead of any task's holding it. One attached as
        // these go is sent with the seed ([sendSwitch]).
        val photosSent = HashSet<String>()
        for (photo in stores.tasks.value.tasks.mapNotNull { it.photo }) {
            val sent = try {
                sendTaskPhoto(sync.value.server, headers, photo)
            } catch (failed: IOException) {
                false
            }
            if (!sent) return@withLock "Nothing switched: a task's photo couldn't be sent first"
            photosSent += photo.hash
        }
        // The chat's photos still needed likewise (6.8.0): one sent while mirroring has no command to take it there.
        val chatSent = HashSet<String>()
        for (hash in liveChatPhotos()) {
            val sent = try {
                sendChatPhoto(sync.value.server, headers, hash)
            } catch (failed: IOException) {
                false
            }
            if (!sent) return@withLock "Nothing switched: a photo in the chat couldn't be sent first"
            chatSent += hash
        }
        if (!backup()) return@withLock "Nothing switched: a backup couldn't be saved first"
        val id = UUID.randomUUID().toString()
        val seed = commands.switching(
            over = { sync.update { it.copy(mode = SyncState.COMMANDS, switching = id, revision = 0, lastError = null) } },
            read = {
                SwitchSeed(id, SeedBatch(clock.zone().id, build, texts(months())), ran).also { seed ->
                    // Whole or not at all, as a seed half written would go again half.
                    val part = File(file.path + ".part")
                    part.writeText(JSON.encodeToString(SwitchSeed.serializer(), seed))
                    Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                }
            },
        )
        sendSwitch(seed, headers, photosSent, chatSent)
    }

    /**
     * A first pull refused (W-26) taken all the same, at your word, once a copy of everything here is saved to go back to ([backup]),
     * as a phone that found the server gone over without its switch saved none: the next exchange takes the server's stores whole.
     * Also how a phone installed afresh takes the server's copy. Whether it's taken: not where the copy couldn't be saved, which
     * Setup then says.
     */
    suspend fun takeServersCopy(backup: suspend () -> Boolean): Boolean = sending.withLock {
        if (stores.outbox.value.commands.isNotEmpty() || sync.value.switching != null) return@withLock recovery()
        if (!backup()) {
            sync.update { it.copy(lastError = "Not taken: a copy of what's here couldn't be saved first, so nothing here can go yet.") }
            return@withLock false
        }
        val take: suspend () -> Unit = {
            sync.update { it.copy(firstPull = false, lastError = null, reconcile = false, fullPull = true, revision = 0, acknowledged = 0, seedRevision = 0) }
        }
        if (commands == null) take() else if (!commands.replacing(take)) return@withLock recovery()
        true
    }

    /**
     * Back to mirroring at your word, the other way on from a first pull refused (W-26), once the server's back to mirroring by its
     * restore steps (docs/spec/server.md): what's here is sent whole from the next upload, so the switch can be made again.
     */
    suspend fun mirrorAgain(): Boolean = sending.withLock {
        if (!isMirror()) return@withLock failed("Not switched: check the server is mirroring before trying again.")
        backToMirroring()
    }

    /** Release only the oldest command, identified and reconciled against both copies during an isolated recovery. */
    suspend fun reconciled(id: String): Boolean = sending.withLock {
        if (id != stores.outbox.value.commands.firstOrNull()?.id || !isMirror()) return@withLock false
        recovery()
        stores.outbox.update { it.without(id) }
        true
    }

    private suspend fun isMirror(): Boolean = withContext(Dispatchers.IO) {
        val token = stores.secrets[Secret.DeviceToken] ?: return@withContext false
        serverMode(mapOf("Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())) == SyncState.MIRROR
    }

    /**
     * The switch's seed sent again, where its answer's still to come: whether the server's taken it, so the rest can go.
     * A missing file can't prove the server never saw it. Keep waiting changes and ask for reconciliation.
     */
    private suspend fun switchAgain(): Boolean {
        val token = stores.secrets[Secret.DeviceToken] ?: return false
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        val seed = runCatching { JSON.decodeFromString(SwitchSeed.serializer(), seedFile!!.readText()) }.getOrNull()?.takeIf { it.id == sync.value.switching }
        if (seed == null) {
            sync.update { it.copy(switching = null, reconcile = true, lastError = RECOVERY) }
            return false
        }
        return sendSwitch(seed, headers) == null
    }

    /**
     * [seed], the switch's, to the server, and its answer taken: this phone then at the answer's revision, as what the server holds is
     * what was sent, and what's been made since goes. Refused by a server still mirroring (it can't read a store of this build's:
     * deploy it first), it's mirroring again, nothing lost, as what was made since is in the stores, sent whole next time; by one
     * gone over already, the next pull's a first one, checked (W-26). The tasks' photos not yet on the box ([photosSent] are) go
     * first: one attached as the switch began is in the seed, and its command's never made. Why it isn't made, or null where it is.
     */
    private suspend fun sendSwitch(seed: SwitchSeed, headers: Map<String, String>, photosSent: Set<String> = emptySet(), chatSent: Set<String> = emptySet()): String? {
        for (photo in stores.tasks.value.tasks.mapNotNull { it.photo }.filter { it.hash !in photosSent }) {
            val sent = try {
                sendTaskPhoto(sync.value.server, headers, photo)
            } catch (failed: IOException) {
                false
            }
            if (!sent) {
                failed("The switch's seed is waiting: a task's photo couldn't be sent ahead of it")
                return "Under way: a task's photo couldn't be sent ahead of the seed, so the switch goes at the next sync"
            }
        }
        // The chat's photos still needed (6.8.0), those not sent as the switch began ([chatSent]).
        for (hash in liveChatPhotos().filter { it !in chatSent }) {
            val sent = try {
                sendChatPhoto(sync.value.server, headers, hash)
            } catch (failed: IOException) {
                false
            }
            if (!sent) {
                failed("The switch's seed is waiting: a photo in the chat couldn't be sent ahead of it")
                return "Under way: a photo in the chat couldn't be sent ahead of the seed, so the switch goes at the next sync"
            }
        }
        val answer = try {
            http.post("${sync.value.server}/api/stores/switch", headers, JSON.encodeToString(SwitchSeed.serializer(), seed))
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Sending the switch failed: ${failed::class.simpleName}")
            failed("The switch's seed is waiting: the server can't be reached")
            return "Under way: the server can't be reached, so it goes at the next sync"
        }
        if (answer.code == 409) {
            val why = said(answer.body)?.replaceFirstChar { it.lowercase() } ?: "the server refused it"
            when (serverMode(headers)) {
                SyncState.COMMANDS -> sync.update { it.copy(switching = null, firstPull = true, lastError = null) }
                SyncState.MIRROR -> {
                    if (backToMirroring()) sync.update { it.copy(lastError = "Not switched: $why") }
                }
                else -> {
                    failed("The server's mode couldn't be checked. The switch is still waiting.")
                    return "Under way: the switch goes again at the next sync"
                }
            }
            seedFile?.delete()
            return "Not switched: $why"
        }
        if (!answer.ok) {
            failed(problem(answer.code))
            return "Under way: the server said no (${answer.code}), so it goes again at the next sync"
        }
        val taken = JSON.decodeFromString(SeedAnswer.serializer(), answer.body)
        if (taken.revision < sync.value.minimum) {
            recovery()
            return RECOVERY
        }
        sync.update {
            it.copy(
                revision = taken.revision, letGoSeen = taken.revision, sent = taken.holds, seedRevision = taken.revision, switching = null,
                lastSyncAt = clock.now(), serverVersion = taken.server.ifEmpty { null }, lastError = null, refused = taken.refused,
            )
        }
        seedFile?.delete()
        // What's been made since, sent, and what the server's made since pulled.
        exchange()
        return null
    }

    /**
     * [id], the oldest change waiting, let go at your word: Setup's way out of a queue a change holds up that a release can't mend
     * soon. With no exchange under way, it's said among those the server didn't apply, and leaves the outbox, and the next pull is
     * of everything, so what it did here goes, as for one the server dropped. Whether it was still waiting.
     */
    suspend fun letGo(id: String): Boolean = sending.withLock {
        val command = stores.outbox.value.commands.firstOrNull { it.id == id } ?: return@withLock false
        // Said first, as a dropped one is: a process stopped between the two hears it again.
        sync.update { it.copy(dropped = (it.dropped + droppedLine(command, "Let go at your word")).takeLast(DROPPED_KEPT), fullPull = true) }
        stores.outbox.update { it.without(id) }
        true
    }

    /**
     * [text], a backup, imported on the server, once the two keep in step by commands: an Import here alone would go at the next
     * pull. What's waiting goes first, so the backup's taken in after the changes made before it, and the next pull is of
     * everything, as the import changed stores the server hasn't said since. What the server said of it, or why nothing was. Off
     * the thread it's asked from, a screen's being the main one, which may make no call over the network.
     */
    suspend fun importOnServer(text: String, preview: (RestoreControls) -> Unit = {}): Asked = withContext(Dispatchers.IO) {
        sending.withLock {
            val token = stores.secrets[Secret.DeviceToken] ?: return@withLock Asked(false, "Nothing was restored: this phone isn't paired.")
            if (sync.value.reconcile) return@withLock Asked(false, "Nothing was restored. $RECOVERY")
            if (stores.outbox.value.commands.isNotEmpty() && (!exchange() || stores.outbox.value.commands.isNotEmpty())) {
                return@withLock Asked(false, "Nothing was restored: what's changed here hasn't reached the server yet (Setup says why).")
            }
            val headers = mapOf("Content-Type" to "application/octet-stream", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
            val answer = try {
                http.post("${sync.value.server}/api/backup/import/keep-controls", headers, text)
            } catch (failed: IOException) {
                Log.w(Log.TAG, "Importing on the server failed: ${failed::class.simpleName}")
                return@withLock Asked(false, "Nothing was restored: the server can't be reached.")
            }
            if (!answer.ok) return@withLock Asked(false, "Nothing was restored: the server said no (${answer.code}).")
            pullEverything()
            val result = JSON.decodeFromString(ImportResult.serializer(), answer.body)
            result.controls?.let(preview)
            Asked(result.done, result.said)
        }
    }

    /**
     * Your words waiting for Felix asked of him again, by the server, once the two keep in step by commands: Claude's the server's
     * to ask then (D-142). What's waiting goes first, your words perhaps among it; his answer comes as the server's changes do.
     * Whether the server heard. Off the thread it's asked from, as [importOnServer] is.
     */
    suspend fun askAgainOnServer(): Boolean = withContext(Dispatchers.IO) {
        sending.withLock {
            val token = stores.secrets[Secret.DeviceToken] ?: return@withLock false
            if (stores.outbox.value.commands.isNotEmpty() && !exchange()) return@withLock false
            val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
            try {
                http.post("${sync.value.server}/api/chat/try-again", headers, "").ok
            } catch (failed: IOException) {
                Log.w(Log.TAG, "Asking the server to try again failed: ${failed::class.simpleName}")
                false
            }
        }
    }

    /**
     * [jpeg], a photo of homework, read into tasks by the server, once the two keep in step by commands: Claude's the server's to ask
     * then (D-142). What it read, or why not. Off the thread it's asked from, as [importOnServer] is.
     */
    suspend fun readPhotoOnServer(jpeg: ByteArray): Pair<PhotoTasks.Reading?, String?> = withContext(Dispatchers.IO) {
        val token = stores.secrets[Secret.DeviceToken] ?: return@withContext null to "The photo couldn't be read (this phone isn't paired)."
        val headers = mapOf("Content-Type" to "image/jpeg", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        val answer = try {
            photoHttp.postBytes("${sync.value.server}/api/photos/tasks", headers, jpeg)
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Reading a photo on the server failed: ${failed::class.simpleName}")
            return@withContext null to "The photo couldn't be read (the server can't be reached)."
        }
        // In the server's words where it gave them, as one refusal can mean more than one thing: it's mirroring, or reading another.
        if (!answer.ok) return@withContext null to "The photo couldn't be read (${said(answer.body)?.replaceFirstChar { it.lowercase() } ?: "the server said no, ${answer.code}"})."
        val read = JSON.decodeFromString(PhotoRead.serializer(), answer.body)
        // As the server's reader answered: why it read nothing, or what it read, perhaps no task at all, which the sheet says.
        read.why?.let { return@withContext null to it }
        PhotoTasks.Reading(read.tasks.map { it.task }, read.leftOut, read.question) to null
    }

    /**
     * Task [taskId] read again by Claude on the server, once the two keep in step by commands, as Claude's the server's to ask then
     * (D-142): begun there, its reading coming as it's pulled. What was said of it. Off the thread it's asked from, as [importOnServer] is.
     */
    suspend fun readAgainOnServer(taskId: String): String = withContext(Dispatchers.IO) {
        sending.withLock {
            val token = stores.secrets[Secret.DeviceToken] ?: return@withLock "The server couldn't be asked: this phone isn't paired."
            // What's waiting first, as the task may be new, or changed, in it: the server reads it as the sheet shows it.
            if (stores.outbox.value.commands.isNotEmpty() && !exchange()) return@withLock "The server couldn't be asked: what's changed here hasn't reached it yet (Setup says why)."
            val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
            val answer = try {
                // As a path's segment: a space is %20 there, not a form's +.
                http.post("${sync.value.server}/api/tasks/${URLEncoder.encode(taskId, Charsets.UTF_8).replace("+", "%20")}/read-again", headers, "")
            } catch (failed: IOException) {
                Log.w(Log.TAG, "Asking the server to read a task again failed: ${failed::class.simpleName}")
                return@withLock "The server couldn't be reached: try again later."
            }
            if (!answer.ok) return@withLock "The server couldn't be asked: ${said(answer.body)?.replaceFirstChar { it.lowercase() } ?: "it said no (${answer.code})"}."
            JSON.decodeFromString(Asked.serializer(), answer.body).said.orEmpty()
        }
    }

    /** The error a refusal's body names, or null where it names none. */
    private fun said(body: String): String? = runCatching { JSON.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull()

    /** Every store changed on the server since [revision], or null, said, if it wouldn't answer. */
    private suspend fun pull(server: String, headers: Map<String, String>, revision: Long): PulledState? {
        val answer = http.get("$server/api/state?since=$revision", headers)
        if (!answer.ok) {
            failed(problem(answer.code))
            return null
        }
        return JSON.decodeFromString(PulledState.serializer(), answer.body)
    }

    private suspend fun failed(why: String): Boolean {
        sync.update { it.copy(lastError = why) }
        return false
    }

    /** Each store as it stands, the archive's [months] among them. */
    private fun texts(months: List<StoreText>): List<StoreText> = stores.mirrored.map { StoreText(it.name, it.version, it.text()) } +
        StoreText(CalendarRead.NAME, CALENDAR_VERSION, JSON.encodeToString(CalendarRead.serializer(), calendar())) + months

    /** Whether anything here isn't on the server, but what it's refused: that goes at the next send, not round again now. */
    private fun unsent(): Boolean {
        val state = sync.value
        val monthsWaiting = stores.chatArchive.changes.value != archiveSent && state.refused.none { ChatArchiveStore.isMonth(it) }
        return monthsWaiting || texts(emptyList()).any { it.name !in state.refused && state.sent[it.name] != Protocol.hash(it.text) }
    }

    private suspend fun send(): Sent {
        val token = stores.secrets[Secret.DeviceToken] ?: return Sent.Failed
        val archived = stores.chatArchive.changes.value
        val months = if (archived != archiveSent) months() else emptyList()
        val texts = texts(months)
        val hashes = texts.associate { it.name to Protocol.hash(it.text) }
        val holds = sync.value.sent
        val batch = SeedBatch(clock.zone().id, build, texts.filter { holds[it.name] != hashes[it.name] })
        val headers = mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $token", Protocol.HEADER to Protocol.VERSION.toString())
        val answer = try {
            http.post("${sync.value.server}/api/stores/seed", headers, JSON.encodeToString(SeedBatch.serializer(), batch))
        } catch (failed: IOException) {
            Log.w(Log.TAG, "Sending to the server failed: ${failed::class.simpleName}")
            sync.update { it.copy(lastError = "The server can't be reached") }
            return Sent.Failed
        }
        if (!answer.ok) {
            // The server's gone over to commands: this phone goes over with it, from what it's sent.
            if (answer.code == 409 && switched(headers)) return Sent.InStep
            sync.update { it.copy(lastError = problem(answer.code)) }
            return Sent.Failed
        }
        val seed = JSON.decodeFromString(SeedAnswer.serializer(), answer.body)
        sync.update { it.copy(sent = seed.holds, lastSyncAt = clock.now(), lastError = null, serverVersion = seed.server.ifEmpty { null }, refused = seed.refused, seedRevision = seed.revision) }
        val refused = seed.refused.toSet()
        val inStep = seed.holds - refused == (holds + hashes) - refused
        // The months aren't read while the archive stands still: they're read again where one's still to be taken, or the server's lost one.
        archiveSent = if (inStep && refused.none { ChatArchiveStore.isMonth(it) }) archived else NOT_SENT
        return if (inStep) Sent.InStep else Sent.Behind
    }

    /** The archive's months as they stand, one the server holds and this phone no longer does sent empty: a chat cleared here is cleared there. */
    private fun months(): List<StoreText> {
        val here = stores.chatArchive.texts()
        val gone = sync.value.sent.keys.filter { ChatArchiveStore.isMonth(it) } - here.map { it.name }.toSet()
        return here + gone.map { StoreText(it, ChatArchive().version, EMPTY_MONTH) }
    }

    private fun problem(code: Int): String = when (code) {
        401 -> "The server doesn't know this phone: pair it again"
        409 -> "The server needs a newer app: install the latest"
        // The box asleep (Q211): nothing's lost, as what wasn't sent waits here.
        503 -> ASLEEP
        else -> "The server said no ($code)"
    }

    companion object {
        /** What a refusal while the box is asleep (Q211) says: what wasn't sent waits on the phone. */
        const val ASLEEP = "The box is asleep: what you change waits here till it's woken (Settings, Switches)"

        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val EMPTY_BATCH_BYTES = JSON.encodeToString(CommandBatch.serializer(), CommandBatch(emptyList())).encodeToByteArray().size
        private val ANSWERS = setOf(Outcome.APPLIED, Outcome.DROPPED, Outcome.REFUSED)

        /** [CalendarRead]'s version: it isn't a store of this phone's. */
        private val CALENDAR_VERSION = CalendarRead().version

        private const val NOT_SENT = -1L

        /** The commands said to have been dropped, kept for Setup. */
        private const val DROPPED_KEPT = 20

        /** The start of each word of an action's name. */
        private val WORD = Regex("[A-Z]")

        private const val GONE_BACK = "The server has gone back to an earlier copy: nothing's been taken from it. See its restore steps."
        private const val RECOVERY = "Check both copies and any waiting changes before recovering. No changes have been sent or taken."

        /** The most sends one upload makes: the first, and two to catch what it left. */
        private const val ROUNDS = 3

        private val EMPTY_MONTH = JSON.encodeToString(ChatArchive.serializer(), ChatArchive())

        /** How long a photo's reading is waited for: as long as Claude's call on the server may take, and a minute over. */
        val PHOTO_WAIT_MS: Int = ModelEffort.timeout(ModelEffort.Job.PhotoToTask).plusMinutes(1).toMillis().toInt()
    }
}
