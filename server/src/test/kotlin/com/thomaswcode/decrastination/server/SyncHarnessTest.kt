package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatArchive
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Proposal
import com.thomaswcode.decrastination.core.ProposalState
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.OutboxState
import com.thomaswcode.decrastination.data.Backups
import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.SyncState
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.net.HttpResponse
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.PushId
import com.thomaswcode.decrastination.sync.Replica
import com.thomaswcode.decrastination.sync.SeedAnswer
import com.thomaswcode.decrastination.sync.SeedBatch
import com.thomaswcode.decrastination.sync.SwitchSeed
import com.thomaswcode.decrastination.sync.ServerVersion
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.AddNote
import com.thomaswcode.decrastination.sync.protocol.ApplyInstruction
import com.thomaswcode.decrastination.sync.protocol.AddOwnChange
import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.Commands
import com.thomaswcode.decrastination.sync.protocol.Owners
import com.thomaswcode.decrastination.sync.protocol.DeleteOwnTask
import com.thomaswcode.decrastination.sync.protocol.FinishOwnTask
import com.thomaswcode.decrastination.sync.protocol.ResetData
import com.thomaswcode.decrastination.data.Reset
import com.thomaswcode.decrastination.core.Fetched
import com.thomaswcode.decrastination.core.GmailWrite
import com.thomaswcode.decrastination.core.GmailWrites
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.sources.gmail.GmailWriter
import com.thomaswcode.decrastination.sync.GmailFinishes
import com.thomaswcode.decrastination.sync.protocol.FinishGmail
import com.thomaswcode.decrastination.core.TaskPhoto
import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.learn.AnkiReading
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.learn.DeckCount
import com.thomaswcode.decrastination.sources.ReadContext
import com.thomaswcode.decrastination.sources.SourceRead
import com.thomaswcode.decrastination.sources.TaskSource
import com.thomaswcode.decrastination.sync.Syncer
import com.thomaswcode.decrastination.sync.protocol.AnkiCame
import com.thomaswcode.decrastination.sync.protocol.AnkiWent
import com.thomaswcode.decrastination.sync.protocol.AttachPhoto
import com.thomaswcode.decrastination.sync.protocol.NoteSource
import com.thomaswcode.decrastination.sync.protocol.ObserveCalendar
import com.thomaswcode.decrastination.sync.protocol.ObserveSources
import com.thomaswcode.decrastination.sync.protocol.Outcome
import com.thomaswcode.decrastination.sync.protocol.SaveOwnTask
import com.thomaswcode.decrastination.sync.protocol.ApplyProposal
import com.thomaswcode.decrastination.sync.protocol.UndoProposal
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.sync.protocol.StartTimer
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.sync.protocol.StopTimer
import com.thomaswcode.decrastination.tasks.TasksHarness
import com.thomaswcode.decrastination.tasks.TaskEdit
import com.thomaswcode.decrastination.views.Asked
import java.net.URLDecoder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.sql.SQLException
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A server and two phones in one JVM (docs/spec/sync.md §Testing): the real applier over a real
 * database, each phone's commands, outbox and exchange on stores of its own, and between them a wire a test can cut.
 */
class SyncHarnessTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val dir: File = Files.createTempDirectory("harness").toFile()
    private val db = Database(File(dir, "test.db").path).apply { setMeta("mode", ServerGraph.COMMANDS) }
    /** What the server's Gmail was asked to change, in order: one message, starred, in the inbox. */
    private val gmailStored = mutableListOf<GmailWriter.Change>()
    private val gmail = object : GmailWriter {
        override suspend fun <T> open(block: suspend (GmailWriter.Session) -> T): T = block(object : GmailWriter.Session {
            override fun thread(threadId: String): List<Long> = listOf(11L)
            override fun messages(uids: List<Long>): List<GmailWriter.Message> = listOf(GmailWriter.Message(11, "101", starred = true, inbox = true))
            override fun store(uids: List<Long>, change: GmailWriter.Change): List<Long> {
                gmailStored += change
                return emptyList()
            }
        })
    }
    private val graph = ServerGraph(db, dir, Plain, "test", gmailWriter = { gmail })
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /** The wire to the server: cut, or losing an answer after the server's acted on what it was sent. */
    private inner class Wire(private val device: String) : Http {
        var cut = false
        var losesAnswers = 0
        var oldServer = false
        /** 7.10.6 accepts revision-checked batches but has no route for guarded task and timer changes. */
        var revisionOnly = false
        var loseBatch = 0
        val batches = mutableListOf<List<String>>()
        var lastStates = emptyList<String>()
        val sizes = mutableListOf<Int>()
        var partial = false
        var seeds = 0

        /** The pulls it's carried. */
        var pulls = 0

        /** Where Firebase reaches the phone, each as it was sent. */
        val pushIds = mutableListOf<String>()

        /** The times the server was asked to try your words again. */
        var triedAgain = 0

        /** Pulls answered with a failure, every other route as it would. */
        var pullFails = false

        /** The tasks' photos' and the commands' requests, in the order they came. */
        val routes = mutableListOf<String>()

        /** The tasks' photos' route answering with a failure. */
        var photosFail = false

        override fun postBytes(url: String, headers: Map<String, String>, body: ByteArray): HttpResponse {
            if (cut) throw IOException("cut")
            check(url.contains("/api/task-photos/")) { url }
            routes += "task-photos"
            if (photosFail) return HttpResponse(500, "{}")
            return if (graph.keepTaskPhoto(url.substringAfterLast('/'), body)) HttpResponse(204, "") else HttpResponse(400, "{}")
        }

        /** What the server's routes answer a request that throws. */
        private fun failing(request: () -> HttpResponse): HttpResponse = try {
            request()
        } catch (failed: SQLException) {
            HttpResponse(500, "{}")
        }

        /** What happens on the phone while its pull is on its way, once. */
        var duringPull: (() -> Unit)? = null

        /** Where each pull began, by the revision it asked for what's changed since. */
        val sinces = mutableListOf<Long>()

        /** The switch's seeds it's carried, answers to lose after the server's taken one, and a refusal to give in its place. */
        var switches = 0
        var losesSwitchAnswers = 0
        var refusesSwitch: String? = null

        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            if (cut) throw IOException("cut")
            if (url.endsWith("/api/stores/switch")) {
                switches++
                routes += "switch"
                refusesSwitch?.let { return HttpResponse(409, json.encodeToString(MapSerializer(String.serializer(), String.serializer()), mapOf("error" to it))) }
                val switched = runBlocking { graph.switchOver(json.decodeFromString(SwitchSeed.serializer(), body), device) }
                if (losesSwitchAnswers > 0) {
                    losesSwitchAnswers--
                    throw IOException("lost")
                }
                return when (switched) {
                    is ServerGraph.Switched.Over -> HttpResponse(200, json.encodeToString(SeedAnswer.serializer(), switched.answer))
                    is ServerGraph.Switched.Refused -> HttpResponse(409, json.encodeToString(MapSerializer(String.serializer(), String.serializer()), mapOf("error" to switched.why)))
                }
            }
            if (url.endsWith("/api/stores/seed")) {
                seeds++
                if (graph.mode == ServerGraph.COMMANDS) return HttpResponse(409, "{}")
                val answer = runBlocking { graph.seed(json.decodeFromString(SeedBatch.serializer(), body), device) } ?: return HttpResponse(409, "{}")
                return HttpResponse(200, json.encodeToString(SeedAnswer.serializer(), answer))
            }
            if (url.endsWith("/api/devices/push")) {
                pushIds += json.decodeFromString(PushId.serializer(), body).fid
                return HttpResponse(204, "")
            }
            if (url.endsWith("/read-again")) {
                routes += "read-again"
                val id = URLDecoder.decode(url.substringAfter("/api/tasks/").substringBefore("/read-again"), Charsets.UTF_8)
                return HttpResponse(200, json.encodeToString(Asked.serializer(), graph.readAgain(id)))
            }
            if (url.endsWith("/api/chat/try-again")) {
                if (graph.mode != ServerGraph.COMMANDS) return HttpResponse(409, "{}")
                triedAgain++
                graph.tryAgain()
                return HttpResponse(204, "")
            }
            if (url.endsWith("/api/backup/import/keep-controls")) {
                if (graph.mode != ServerGraph.COMMANDS) return HttpResponse(409, "{}")
                return HttpResponse(200, json.encodeToString(Asked.serializer(), Asked(true, runBlocking { graph.importBackup(body, device) })))
            }
            val guarded = url.endsWith("/api/commands/checked-tasks")
            val checked = url.endsWith("/api/commands/checked") || guarded
            check(checked || url.endsWith("/api/commands")) { url }
            if ((oldServer && checked) || (revisionOnly && guarded)) return HttpResponse(404, "{}")
            val minimum = if (checked) headers.getValue(Protocol.MIN_REVISION).toLong() else 0L
            routes += "commands"
            headers[Protocol.ZONE_HEADER]?.let(graph.serverClock::setZone)
            if (graph.mode != ServerGraph.COMMANDS) return HttpResponse(409, "{}")
            val batch = json.decodeFromString(CommandBatch.serializer(), body)
            batches += batch.commands.map { it.id }
            sizes += body.encodeToByteArray().size
            return failing {
                val outcomes = try {
                    runBlocking { graph.applier.apply(batch, device, minimum) }
                } catch (_: CommandApplier.Behind) {
                    return@failing HttpResponse(412, "{}")
                }
                lastStates = outcomes.map { it.state }
                if (losesAnswers > 0 || batches.size == loseBatch) {
                    if (losesAnswers > 0) losesAnswers--
                    throw IOException("lost")
                }
                HttpResponse(200, json.encodeToString(ListSerializer(Outcome.serializer()), if (partial) outcomes.take(1) else outcomes))
            }
        }

        override fun get(url: String, headers: Map<String, String>): HttpResponse {
            if (cut) throw IOException("cut")
            if (url.endsWith("/api/version")) return HttpResponse(200, json.encodeToString(ServerVersion.serializer(), graph.version()))
            pulls++
            if (pullFails) return HttpResponse(500, "{}")
            duringPull?.also { duringPull = null }?.invoke()
            headers[Protocol.ZONE_HEADER]?.let(graph.serverClock::setZone)
            val since = url.substringAfter("since=").toLong()
            sinces += since
            val state = graph.state(since)
            val body = buildJsonObject {
                put("revision", state.revision)
                put("mode", graph.mode)
                put("letGo", json.encodeToJsonElement(MapSerializer(String.serializer(), Long.serializer()), state.letGo))
                put("stores", json.encodeToJsonElement(ListSerializer(JsonElement.serializer()), state.stores.map { row ->
                    buildJsonObject {
                        put("name", row.name)
                        put("version", row.version)
                        put("revision", row.revision)
                        put("json", json.parseToJsonElement(row.text))
                    }
                }))
            }
            return HttpResponse(200, body.toString())
        }
    }

    private inner class Phone(name: String) {
        val wire = Wire(name)
        val h = TasksHarness()

        /** The chat's messages each pull brought, new to it. */
        val heard = mutableListOf<List<ChatMessage>>()
        /** The calendar as this phone reads it. */
        var calendar = CalendarRead()

        /** How often it's gone back to mirroring, its own work set going again each time. */
        var mirroringAgain = 0
        val replica = Replica(h.stores, wire, h.clock, "test", { calendar }, h.commands, seedFile = File(dir, "$name-switch-seed.json"), mirroringAgain = { mirroringAgain++ }) { heard += it }

        init {
            runBlocking {
                h.stores.secrets.put(Secret.DeviceToken, "token")
                h.stores.sync.update { it.copy(mode = SyncState.COMMANDS) }
            }
        }

        val titles get() = h.stores.tasks.value.tasks.map { it.title }.toSet()
        val waiting get() = h.stores.outbox.value.commands.size
    }

    private val phones = mutableListOf<Phone>()

    private fun phone(name: String = "phone") = Phone(name).also { phones += it }

    private fun own(title: String) = SaveOwnTask("s-$title", OwnTask(title = title))

    @Test
    fun `the old revision route cannot take a pending edit card Undo or timer button during a phone first upgrade`() = runBlocking {
        onTheWebsite("create", SaveOwnTask("example", OwnTask("Newer title")))
        onTheWebsite("start", StartSession("own:example", null, null, null))
        val task = graph.stores.tasks.value.tasks.single()
        val timer = assertNotNull(graph.stores.session.value.timer)
        val now = System.currentTimeMillis()
        val old = OwnTask("Earlier title")
        val proposal = Proposal("add", task = old, state = ProposalState.Applied, made = task.id)
        graph.stores.chat.update { it.copy(messages = listOf(ChatMessage("card", Speaker.Felix, "Added", now, proposals = listOf(proposal)))) }

        // 7.10.6 does accept the ordinary checked route. Failing every command here would hide a fallback.
        val ordinary = phone("ordinary")
        ordinary.wire.revisionOnly = true
        ordinary.h.commands.send(ObserveCalendar(CalendarRead()))
        assertTrue(ordinary.replica.upload())
        assertEquals(listOf(Outcome.APPLIED), ordinary.wire.lastStates)

        // Test each action in its own batch so none can hide a missing guard on another one.
        val actions = listOf(
            SaveOwnTask("example", old, fromForm = true), SaveOwnTask("gone", old, fromForm = true),
            UndoProposal("card", "add"), StartTimer(task.id), StopTimer,
            StartSession(task.id, null, "previous", null), StopSession("previous"),
        )
        for ((index, action) in actions.withIndex()) {
            val command = Command("pending-$index", now, action)
            val phone = phone(command.id)
            val outbox = phone.h.stores.outbox
            if (action is StartSession || action is StopSession) {
                outbox.update { it.copy(commands = listOf(command)) }
            } else {
                // As written before this release, with no editing base and no session ID.
                val saved = Json.encodeToString(Command.serializer(), command)
                assertFalse("\"base\"" in saved)
                outbox.adopt(6, """{"version":6,"commands":[$saved]}""")
            }
            phone.wire.revisionOnly = true
            assertFalse(phone.replica.upload())
            assertTrue("needs updating" in phone.h.stores.sync.value.lastError.orEmpty())
            assertTrue(phone.wire.batches.isEmpty())
            assertEquals(0, phone.wire.pulls)
            // A legacy edit can look like a creation once the task has been deleted elsewhere.
            val queued = if (action is SaveOwnTask) command.copy(action = action.copy(base = "unknown")) else command
            assertEquals(listOf(queued), outbox.value.commands)

            // The updated server may have committed already when the phone retries.
            phone.wire.revisionOnly = false
            phone.wire.losesAnswers = 1
            assertFalse(phone.replica.upload())
            assertEquals(listOf(queued), outbox.value.commands)
            assertTrue(phone.replica.upload())
            assertEquals(listOf(listOf(command.id), listOf(command.id)), phone.wire.batches)
            assertTrue(outbox.value.commands.isEmpty())
            if (action is SaveOwnTask) assertEquals(listOf(queued), outbox.value.taskDrafts)
            if (action is UndoProposal) {
                assertEquals(TaskEdit.CANNOT_UNDO, graph.stores.chat.value.messages.single().proposals.single().note)
            } else {
                assertEquals(listOf(Outcome.DROPPED), phone.wire.lastStates)
            }
            assertEquals(task, graph.stores.tasks.value.tasks.single())
            assertEquals(timer, graph.stores.session.value.timer)
            assertEquals(task, phone.h.stores.tasks.value.tasks.single())
            assertEquals(timer, phone.h.stores.session.value.timer)
        }
    }

    @Test
    fun `an offline edit never displaces reordered work and the rejected draft survives restart`() = runBlocking {
        val phone = phone()
        val draft = OwnTask("Essay", steps = listOf(OwnStep("Review", 10), OwnStep("Review", 20), OwnStep("Finish", 30)))
        onTheWebsite("add", SaveOwnTask("essay", draft))
        assertTrue(phone.replica.upload())
        val started = phone.h.stores.tasks.value.tasks.single()
        val title = OwnTaskRules.draftOf(started).copy(title = "Unsynced title", fromForm = true)
        val save = SaveOwnTask.of(started.sourceId, title, TaskEdit.fingerprint(started))
        assertTrue(phone.h.commands.act(save))
        val first = started.subSteps[0].copy(done = true, byHand = true)
        val second = started.subSteps[1].copy(timedMin = 5)
        val extra = started.subSteps[2].copy(id = "new", title = "Inserted")
        val changed = started.copy(subSteps = listOf(second, extra, first), workedMin = 5)
        graph.applier.alone("edit", Client.WEBSITE, Unit) {
            graph.stores.tasks.update { it.copy(tasks = listOf(changed)) }
        }
        phone.wire.revisionOnly = true
        assertFalse(phone.replica.upload())
        assertEquals(1, phone.waiting)
        assertEquals(changed, graph.stores.tasks.value.tasks.single())
        phone.wire.revisionOnly = false
        assertTrue(phone.replica.upload())
        assertEquals(changed, graph.stores.tasks.value.tasks.single())
        assertEquals(changed, phone.h.stores.tasks.value.tasks.single())
        val refused = Stores(phone.h.dir, Plain).outbox.value.taskDrafts.single().action as SaveOwnTask
        assertEquals(title.title, refused.task.title)
        assertEquals(title.steps.map { it.id }, refused.task.steps.map { it.id })
        assertFalse(phone.h.commands.act(save))
        assertEquals(0, phone.waiting)
        val legacy = Command("legacy", phone.h.clock.now(), save.copy(base = null))
        assertEquals(Outcome.DROPPED, graph.applier.apply(CommandBatch(listOf(legacy)), Client.WEBSITE).single().state)
        assertEquals(changed, graph.stores.tasks.value.tasks.single())
        val fresh = OwnTaskRules.draftOf(changed).copy(title = "Rechecked", fromForm = true)
        assertTrue(phone.h.commands.act(SaveOwnTask.of(changed.sourceId, fresh, TaskEdit.fingerprint(changed))))
        assertTrue(phone.replica.upload())
        val result = graph.stores.tasks.value.tasks.single()
        assertEquals(fresh.title, result.title)
        assertEquals(changed.subSteps, result.subSteps)
        val id = phone.h.stores.outbox.value.taskDrafts.single().id
        phone.replica.dismissTaskDraft(id)
        assertTrue(Stores(phone.h.dir, Plain).outbox.value.taskDrafts.isEmpty())
        assertEquals(result, graph.stores.tasks.value.tasks.single())
    }

    @Test
    fun `saving a reviewed draft creates one independent task and releases only that draft after success`() = runBlocking {
        val phone = phone()
        onTheWebsite("added", own("Original"))
        assertTrue(phone.replica.upload())
        val original = phone.h.stores.tasks.value.tasks.single()
        val task = OwnTask("Reviewed", steps = listOf(OwnStep("Plan", 10, id = "old", wasIndex = 0)))
        val draft = Command("review", phone.h.clock.now(), SaveOwnTask.of(original.sourceId, task))
        val other = draft.copy(id = "other")
        val outbox = phone.h.stores.outbox
        outbox.update { it.copy(taskDrafts = listOf(draft, other)) }
        fun onDisk() = json.decodeFromString(OutboxState.serializer(), phone.h.dir.resolve("outbox.json").readText())

        assertFalse(phone.replica.saveTaskDraftAsNew(draft.id, task.copy(title = "")))
        assertEquals(listOf(draft, other), outbox.value.taskDrafts)
        assertTrue(onDisk().commands.isEmpty())
        assertTrue(phone.replica.saveTaskDraftAsNew(draft.id, task))
        assertFalse(phone.replica.saveTaskDraftAsNew(draft.id, task))
        assertEquals(listOf(other.id), onDisk().taskDrafts.map { it.id })
        val saved = onDisk().commands.single().action as SaveOwnTask
        assertTrue(saved.sourceId != original.sourceId)
        assertTrue(saved.task.steps.single().id.isEmpty())
        assertEquals(listOf<Int?>(null), saved.wasIndexes)
        // A restart between the save and the removal of this draft cannot turn a retry into another task.
        outbox.update { it.copy(taskDrafts = it.taskDrafts + draft) }
        assertFalse(phone.replica.saveTaskDraftAsNew(draft.id, task))
        assertEquals(1, phone.waiting)
        phone.replica.dismissTaskDraft(draft.id)
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Original", "Reviewed"), serverTitles)
        assertEquals(2, graph.stores.tasks.value.tasks.size)
        assertEquals(original, graph.stores.tasks.value.tasks.single { it.id == original.id })
        assertEquals(listOf(other.id), onDisk().taskDrafts.map { it.id })
    }

    @Test
    fun `an offline Undo of an Add card cannot erase later edits ticks or timed work`() = runBlocking {
        val phone = phone()
        val draft = OwnTask("Essay", steps = listOf(OwnStep("Plan", 10), OwnStep("Write", 20)))
        graph.applier.alone("create", Client.WEBSITE, Unit) {
            graph.stores.chat.update { it.copy(messages = listOf(ChatMessage(
                "message", Speaker.Felix, "A task", System.currentTimeMillis(), proposals = listOf(Proposal("add", task = draft)),
            ))) }
        }
        onTheWebsite("apply", ApplyProposal("message", "add"))
        assertTrue(phone.replica.upload())
        val before = graph.stores.tasks.value.tasks.single()
        val changed = listOf(
            before.copy(detail = "New notes"),
            before.copy(subSteps = before.subSteps.mapIndexed { i, step -> if (i == 0) step.copy(done = true) else step }),
            before.copy(workedMin = 3, subSteps = before.subSteps.mapIndexed { i, step -> if (i == 0) step.copy(timedMin = 3) else step }),
        )
        for ((index, edit) in changed.withIndex()) {
            val undo = Command("offline-$index", phone.h.clock.now(), UndoProposal("message", "add"))
            phone.h.stores.outbox.update { it.copy(commands = listOf(undo)) }
            graph.applier.alone("edit", Client.WEBSITE, Unit) {
                graph.stores.tasks.update { it.copy(tasks = listOf(edit)) }
            }
            assertTrue(phone.replica.upload())
            assertEquals(edit, graph.stores.tasks.value.tasks.single())
            assertEquals(edit, phone.h.stores.tasks.value.tasks.single())
            val card = graph.stores.chat.value.messages.single().proposals.single()
            assertEquals(ProposalState.Applied, card.state)
            assertTrue(card.note.orEmpty().isNotBlank())
        }
    }

    private val serverTitles get() = graph.stores.tasks.value.tasks.map { it.title }.toSet()

    @AfterTest
    fun cleanUp() {
        phones.forEach { it.h.close() }
        db.close()
        dir.deleteRecursively()
    }

    /** No shared storage. A bad app folder or a very small [cap] can each cause a refusal on this phone. */
    private fun Phone.commandsWithCopies(copies: File, cap: Int = Backups.MAX_BYTES): Commands {
        val folder = object : BackupService.Folder {
            override val available = false
            override fun write(name: String, text: String) = false
            override fun names() = emptyList<String>()
            override fun delete(name: String) = false
        }
        val owners = object : Owners by h {
            override val backups = BackupService(
                h.stores, h.clock, folder, copies, "test",
                changeSettings = {}, applying = Mutex(), layInstructions = {}, layTaskOverrides = {}, schedule = {}, cancelFelix = {}, backupCap = cap,
            )
        }
        return Commands(owners, h.clock, h.stores.outbox, queuing = { true })
    }

    @Test
    fun `a local refusal survives a restart without any runnable reset`() = runBlocking {
        val phone = phone()
        val unavailable = File(phone.h.dir, "occupied").apply { writeText("occupied") }
        val commands = listOf(phone.commandsWithCopies(File(phone.h.dir, "small"), 1), phone.commandsWithCopies(unavailable))
        for (control in commands) {
            val said = control.act(ResetData(Reset.Calibration))
            assertTrue(said.startsWith(BackupService.NOTHING_RESET))
            assertEquals(0, phone.waiting)
            assertTrue(Stores(phone.h.dir, Plain).outbox.value.commands.isEmpty())
        }
        assertTrue(phone.replica.upload())
        assertTrue(phone.wire.batches.isEmpty())
    }

    @Test
    fun `legacy resets stop the queue at the reset until deliberately resolved`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("First"))
        val legacy = Command("unknown", phone.h.clock.now(), ResetData(Reset.Chat))
        phone.h.stores.outbox.update { it.copy(commands = it.commands + legacy) }
        phone.h.commands.act(own("Last"))
        assertFalse(phone.replica.upload())
        assertEquals(setOf("First"), serverTitles)
        assertEquals(legacy, phone.h.stores.outbox.value.commands.first())
        assertEquals(2, phone.waiting)
        assertFalse(phone.replica.upload())
        assertTrue(phone.replica.letGo(legacy.id))
        assertTrue(phone.replica.upload())
        assertEquals(setOf("First", "Last"), serverTitles)
        assertFalse(File(dir, "reset-copies").exists())
    }

    @Test
    fun `a prepared reset awaits the server and a lost reply cannot repeat it over newer chat`() = runBlocking {
        val phone = phone()
        val message = ChatMessage("old", Speaker.Felix, "Earlier", phone.h.clock.now())
        graph.stores.chat.update { it.copy(messages = listOf(message)) }
        assertTrue(phone.replica.upload())
        val commands = phone.commandsWithCopies(File(phone.h.dir, "copies"))
        assertEquals(BackupService.PENDING_RESET, commands.act(ResetData(Reset.Chat)))
        assertEquals(listOf(message), phone.h.stores.chat.value.messages)
        assertEquals(1, phone.waiting)
        val persisted = Stores(phone.h.dir, Plain).outbox.value
        assertEquals(persisted.commands.single().id, persisted.preparedReset)
        assertTrue(commands.act(ResetData(Reset.Chat)).startsWith(BackupService.NOTHING_RESET))
        assertEquals(1, phone.waiting)
        phone.wire.losesAnswers = 1
        assertFalse(phone.replica.upload())
        assertTrue(graph.stores.chat.value.messages.isEmpty())
        val newer = message.copy(id = "new", text = "Later")
        graph.stores.chat.update { it.copy(messages = listOf(newer)) }
        assertTrue(phone.replica.upload())
        assertEquals(listOf(newer), phone.h.stores.chat.value.messages)
        assertNull(phone.h.stores.outbox.value.preparedReset)
        assertTrue(assertNotNull(phone.h.stores.outbox.value.resetResult).contains("reset."))
        assertEquals(1, File(dir, "reset-copies").list().orEmpty().size)
    }

    @Test
    fun `a server refusal leaves both copies and later edits intact and is visible across a restart`() = runBlocking {
        val phone = phone()
        val message = ChatMessage("old", Speaker.Felix, "Earlier", phone.h.clock.now())
        graph.stores.chat.update { it.copy(messages = listOf(message)) }
        assertTrue(phone.replica.upload())
        val commands = phone.commandsWithCopies(File(phone.h.dir, "copies"))
        assertEquals(BackupService.PENDING_RESET, commands.act(ResetData(Reset.Chat)))
        File(dir, "reset-copies").writeText("occupied")
        phone.h.commands.act(own("Later"))
        assertTrue(phone.replica.upload())
        assertEquals(listOf(message), phone.h.stores.chat.value.messages)
        assertEquals(listOf(message), graph.stores.chat.value.messages)
        assertEquals(setOf("Later"), phone.titles)
        assertEquals(phone.titles, serverTitles)
        assertEquals(0, phone.waiting)
        assertTrue(assertNotNull(Stores(phone.h.dir, Plain).outbox.value.resetResult).startsWith(BackupService.NOTHING_RESET))
    }

    @Test
    fun `a restart with queued work checks the revision before replay even when a full pull is due`() = runBlocking {
        val phone = phone()
        db.setMeta("revision", "61")
        phone.h.stores.sync.update { it.copy(revision = 100) }
        phone.h.commands.act(own("Newest"))
        val pending = phone.h.stores.outbox.value
        repeat(2) {
            assertFalse(phone.replica.upload())
            assertEquals(61L, db.currentRevision())
            assertEquals(100L, phone.h.stores.sync.value.revision)
            assertEquals(pending, phone.h.stores.outbox.value)
            assertTrue(serverTitles.isEmpty())
            assertEquals(setOf("Newest"), phone.titles)
            assertEquals(0, phone.wire.pulls)
            phone.replica.pullEverything()
        }
        db.setMeta("revision", "100")
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Newest"), serverTitles)
        assertEquals(0, phone.waiting)
        assertEquals(listOf(0L), phone.wire.sinces)
    }

    @Test
    fun `a server that cannot check the revision may answer a pull but no command is sent unguarded`() = runBlocking {
        val phone = phone()
        phone.wire.oldServer = true
        assertTrue(phone.replica.upload())
        phone.h.commands.act(own("Wait for the server"))
        assertFalse(phone.replica.upload())
        assertEquals(1, phone.waiting)
        assertTrue(serverTitles.isEmpty())
        assertTrue(phone.wire.batches.isEmpty())
        phone.wire.oldServer = false
        assertTrue(phone.replica.upload())
        assertEquals(0, phone.waiting)
    }

    @Test
    fun `a refused or dropped command keeps the accepted revision through an interrupted full pull`() = runBlocking {
        for ((action, expected) in listOf(
            ApplyInstruction("missing") to Outcome.REFUSED,
            StopTimer to Outcome.DROPPED,
            FinishOwnTask("gone") to Outcome.DROPPED,
        )) {
            val phone = phone()
            db.setMeta("revision", "100")
            assertTrue(phone.replica.upload())
            phone.h.commands.send(action)
            phone.wire.pullFails = true
            assertFalse(phone.replica.upload())
            assertEquals(listOf(expected), phone.wire.lastStates)
            assertEquals(0, phone.waiting)
            assertEquals(100L, phone.h.stores.sync.value.revision)
            phone.wire.pullFails = false
            db.setMeta("revision", "61")
            assertFalse(phone.replica.upload())
            assertEquals(0L, phone.wire.sinces.last())
            assertEquals(100L, phone.h.stores.sync.value.revision)
        }
    }

    @Test
    fun `an unknown baseline blocks both replay and automatic pulls until a deliberate recovery`() = runBlocking {
        val phone = phone()
        phone.h.stores.sync.update { it.copy(reconcile = true) }
        phone.h.commands.act(own("Only here"))
        assertFalse(phone.replica.upload())
        assertFalse(phone.replica.takeServersCopy { true })
        assertEquals(1, phone.waiting)
        assertEquals(0, phone.wire.pulls)
        assertTrue(phone.wire.batches.isEmpty())
        assertEquals(setOf("Only here"), phone.titles)
        val id = phone.h.stores.outbox.value.commands.single().id
        mirroring()
        assertTrue(phone.replica.reconciled(id))
        assertTrue(phone.replica.mirrorAgain())
        assertTrue(phone.replica.upload())
        assertEquals(phone.titles, serverTitles)
    }

    @Test
    fun `a missing switch seed keeps the outbox and requires deliberate recovery`() = runBlocking {
        val phone = phone()
        phone.h.stores.sync.update { it.copy(switching = "missing", seedRevision = 100) }
        phone.h.commands.act(own("Only here"))
        assertFalse(phone.replica.upload())
        assertFalse(phone.replica.upload())
        assertTrue(phone.h.stores.sync.value.reconcile)
        assertEquals(100, phone.h.stores.sync.value.minimum)
        assertEquals(1, phone.waiting)
        assertEquals(0, phone.wire.pulls)
        assertTrue(phone.wire.batches.isEmpty())
    }

    @Test
    fun `a command answer is a revision floor until the corresponding pull is taken`() = runBlocking {
        val phone = phone()
        db.setMeta("revision", "100")
        assertTrue(phone.replica.upload())
        phone.h.commands.act(own("Newest"))
        phone.wire.duringPull = { db.setMeta("revision", "100") }
        assertFalse(phone.replica.upload())
        assertEquals(0, phone.waiting)
        assertEquals(setOf("Newest"), phone.titles)
        phone.h.commands.act(own("Waiting"))
        assertFalse(phone.replica.upload())
        assertEquals(setOf("Newest"), serverTitles)
        assertEquals(1, phone.waiting)
    }

    @Test
    fun `a partial reply leaves all ids waiting and no pull can overwrite the rest`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("One"))
        phone.h.commands.act(own("Two"))
        phone.wire.partial = true
        assertFalse(phone.replica.upload())
        assertEquals(2, phone.waiting)
        assertEquals(0, phone.wire.pulls)
        phone.wire.partial = false
        assertTrue(phone.replica.upload())
        assertEquals(0, phone.waiting)
        assertEquals(2L, db.currentRevision())
    }

    @Test
    fun `the phone sends utf8 prefixes, repeats only the unanswered one after a loss and pulls once`() = runBlocking {
        val phone = phone()
        for (name in listOf("漢印", "試文", "古字")) phone.h.commands.act(own(name))
        val queued = phone.h.stores.outbox.value.commands
        val encoded = json.encodeToString(CommandBatch.serializer(), CommandBatch(queued.take(1)))
        val limit = encoded.encodeToByteArray().size
        val replica = Replica(phone.h.stores, phone.wire, phone.h.clock, "test", { CalendarRead() }, phone.h.commands, commandBytes = limit)
        phone.wire.loseBatch = 2
        assertFalse(replica.upload())
        assertEquals(queued.drop(1), phone.h.stores.outbox.value.commands)
        assertEquals(0, phone.wire.pulls)
        assertEquals(2L, db.currentRevision())
        assertTrue(replica.upload())
        assertEquals(listOf(0, 1, 1, 2).map { listOf(queued[it].id) }, phone.wire.batches)
        assertEquals(listOf(limit, limit, limit, limit), phone.wire.sizes)
        assertEquals(3L, db.currentRevision())
        assertEquals(1, phone.wire.pulls)
        assertEquals(0, phone.waiting)
        assertEquals(serverTitles, phone.titles)
    }

    @Test
    fun `one over the byte ceiling waits at the front until its explicit resolution`() = runBlocking {
        val phone = phone()
        for (name in listOf("One", "漢字".repeat(10), "Two")) phone.h.commands.act(own(name))
        val queued = phone.h.stores.outbox.value.commands
        val limit = json.encodeToString(CommandBatch.serializer(), CommandBatch(queued.slice(1..1))).length
        val replica = Replica(phone.h.stores, phone.wire, phone.h.clock, "test", { CalendarRead() }, phone.h.commands, commandBytes = limit)
        assertFalse(replica.upload())
        assertEquals(queued.drop(1), phone.h.stores.outbox.value.commands)
        assertEquals(0, phone.wire.pulls)
        assertTrue(phone.h.stores.sync.value.lastError.orEmpty().contains("too big"))
        assertEquals(setOf("One"), serverTitles)
        assertTrue(replica.letGo(queued[1].id))
        assertTrue(replica.upload())
        assertEquals(setOf("One", "Two"), phone.titles)
        assertEquals(serverTitles, phone.titles)
    }

    @Test
    fun `a server restored to an earlier revision takes nothing from this phone, which holds what it's lost`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        // This phone has been further than the server now has: it took what a restore has since taken back.
        phone.h.stores.sync.update { it.copy(revision = 1_000) }
        phone.h.stores.tasks.update { state -> state.copy(tasks = state.tasks.map { it.copy(title = "Newer than the restore") }) }
        assertFalse(phone.replica.upload())
        assertEquals(setOf("Newer than the restore"), phone.titles)
        assertEquals(1_000, phone.h.stores.sync.value.revision, "it's not taken at its word")
        assertTrue(assertNotNull(phone.h.stores.sync.value.lastError).startsWith("The server has gone back"))
    }

    /** The server as a restore's steps leave it: back to taking seeds. */
    private fun mirroring() {
        db.setMeta("mode", "mirror")
        graph.modeForATest("mirror")
    }

    @Test
    fun `a server put back to mirroring takes no seed until the waiting ids are deliberately reconciled`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        phone.h.commands.act(own("Maths"))
        phone.h.stores.sync.update { it.copy(letGoSeen = 40) }
        val id = phone.h.stores.outbox.value.commands.single().id
        assertFalse(phone.replica.reconciled(id), "not a mirror")
        mirroring()
        assertFalse(phone.replica.upload())
        assertFalse(phone.replica.mirrorAgain(), "the pending change needs reconciling first")
        assertFalse(phone.replica.reconciled("other"))
        assertEquals(1, phone.waiting)
        assertTrue(phone.replica.reconciled(id))
        assertFalse(phone.replica.upload(), "no automatic change of mode")
        assertTrue(phone.replica.mirrorAgain())
        assertEquals(SyncState.MIRROR, phone.h.stores.sync.value.mode)
        assertEquals(0, phone.waiting, "it's in the stores, and goes with them")
        assertEquals(0, phone.h.stores.sync.value.letGoSeen, "a restored server's revisions start again below the let-gos acted on")
        assertEquals(setOf("Essay", "Maths"), phone.titles, "nothing's taken from here")
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), serverTitles)
    }

    @Test
    fun `a phone with nothing waiting hears the server's gone back to mirroring from its pull`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        phone.h.stores.tasks.update { state -> state.copy(tasks = state.tasks.map { it.copy(title = "Newer than the restore") }) }
        mirroring()
        assertFalse(phone.replica.upload())
        assertEquals(SyncState.COMMANDS, phone.h.stores.sync.value.mode)
        assertTrue(phone.replica.mirrorAgain())
        assertEquals(SyncState.MIRROR, phone.h.stores.sync.value.mode)
        assertEquals(setOf("Newer than the restore"), phone.titles)
    }

    @Test
    fun `going over to commands takes one seed, not three`() = runBlocking {
        val phone = phone()
        phone.h.stores.sync.update { it.copy(mode = SyncState.MIRROR) }
        assertTrue(phone.replica.upload())
        assertEquals(1, phone.wire.seeds)
        assertEquals(SyncState.COMMANDS, phone.h.stores.sync.value.mode)
    }

    @Test
    fun `a command that throws here makes the next pull one of everything, as a stopped process's does`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        assertTrue(phone.h.stores.sync.value.revision > 0)
        assertFailsWith<IllegalStateException> { phone.h.commands.act(AddNote("own:s-Essay", "a note")) }
        assertTrue(phone.h.stores.sync.value.fullPull)
        assertTrue(phone.h.stores.sync.value.revision > 0)
    }

    @Test
    fun `the phone's zone reaches the server with each exchange, with commands waiting or none`() = runBlocking {
        val phone = phone()
        fun replica(zone: String) = Replica(phone.h.stores, phone.wire, FixedClock(phone.h.clock.time, ZoneId.of(zone)), "test", { CalendarRead() }, phone.h.commands)
        assertTrue(replica("Asia/Tokyo").upload())
        assertEquals("Asia/Tokyo", graph.clock.zone().id, "with nothing waiting")
        phone.h.commands.act(own("Essay"))
        assertTrue(replica("America/New_York").upload())
        assertEquals("America/New_York", graph.clock.zone().id, "with a command")
    }

    @Test
    fun `what the server dropped stays said till it's put away`() = runBlocking {
        val one = phone("one")
        val two = phone("two")
        one.h.commands.act(own("Essay"))
        assertTrue(one.replica.upload())
        assertTrue(two.replica.upload())
        one.h.commands.act(FinishOwnTask("own:s-Essay"))
        one.h.commands.act(DeleteOwnTask("own:s-Essay"))
        assertTrue(one.replica.upload())
        two.h.commands.act(FinishOwnTask("own:s-Essay"))
        assertTrue(two.replica.upload())
        val line = two.h.stores.sync.value.dropped.single()
        assertTrue(line.startsWith("Finish own task, ") && line.endsWith(": That task had gone"), line)
        two.replica.clearDropped()
        assertEquals(emptyList(), two.h.stores.sync.value.dropped)
    }

    @Test
    fun `a fault on the server loses nothing, the phone's change waiting, none said to be dropped, till it lands once that's past`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        phone.h.commands.act(own("Maths"))
        // A store can't be written, and the command log can: given up on, it'd go on record, and the phone would let it go.
        db.transaction { c -> c.createStatement().use { it.execute("ALTER TABLE store_history RENAME TO store_history_gone") } }
        assertFalse(phone.replica.upload())
        db.transaction { c -> c.createStatement().use { it.execute("ALTER TABLE store_history_gone RENAME TO store_history") } }
        assertEquals(1, phone.waiting)
        assertEquals(emptyList(), phone.h.stores.sync.value.dropped)
        assertEquals("The server said no (500)", phone.h.stores.sync.value.lastError)
        assertEquals(setOf("Essay", "Maths"), phone.titles, "and what it did here stands")
        assertTrue(phone.replica.upload())
        assertEquals(0, phone.waiting)
        assertEquals(setOf("Essay", "Maths"), serverTitles)
        assertEquals(setOf("Essay", "Maths"), phone.titles)
        assertEquals(null, phone.h.stores.sync.value.lastError)
    }

    @Test
    fun `a task added offline stands on the phone, and reaches the server once it's back`() = runBlocking {
        val phone = phone()
        phone.wire.cut = true
        phone.h.commands.act(own("Essay"))
        assertEquals(setOf("Essay"), phone.titles)
        assertFalse(phone.replica.upload())
        assertEquals(1, phone.waiting)
        assertEquals("The server can't be reached", phone.h.stores.sync.value.lastError)
        phone.wire.cut = false
        assertTrue(phone.replica.upload())
        assertEquals(0, phone.waiting)
        assertEquals(setOf("Essay"), serverTitles)
        assertEquals(setOf("Essay"), phone.titles)
    }

    @Test
    fun `told of a revision it holds, with nothing waiting, a phone asks nothing, and told of a newer one, or with a change waiting, it exchanges`() = runBlocking {
        val one = phone("one")
        val two = phone("two")
        one.h.commands.act(own("Essay"))
        one.replica.upload()
        val held = one.h.stores.sync.value.revision
        val pulls = one.wire.pulls
        assertTrue(one.replica.told(held))
        assertEquals(pulls, one.wire.pulls, "what it said is here")
        two.h.commands.act(own("Maths"))
        two.replica.upload()
        assertTrue(one.replica.told(db.currentRevision()))
        assertEquals(setOf("Essay", "Maths"), one.titles)
        one.h.commands.act(own("Physics"))
        assertTrue(one.replica.told(held))
        assertEquals(setOf("Essay", "Maths", "Physics"), serverTitles, "what was waiting went")
    }

    @Test
    fun `a phone going by commands sends where Firebase reaches it once an exchange goes through, and once only`() = runBlocking {
        val phone = phone()
        phone.replica.registered("cMadeUpFid000000000aaa")
        phone.wire.cut = true
        assertFalse(phone.replica.upload())
        // The pull alone fails: the route for the id would take it, and isn't asked.
        phone.wire.cut = false
        phone.wire.pullFails = true
        assertFalse(phone.replica.upload())
        assertEquals(emptyList(), phone.wire.pushIds)
        phone.wire.pullFails = false
        assertTrue(phone.replica.upload())
        phone.replica.upload()
        assertEquals(listOf("cMadeUpFid000000000aaa"), phone.wire.pushIds)
    }

    @Test
    fun `what one phone does reaches the other at its next pull`() = runBlocking {
        val one = phone("one")
        val two = phone("two")
        one.h.commands.act(own("Essay"))
        one.replica.upload()
        two.replica.upload()
        assertEquals(setOf("Essay"), two.titles)
    }

    @Test
    fun `a command on a task another deleted is dropped, said, and the task is gone`() = runBlocking {
        val one = phone("one")
        val two = phone("two")
        one.h.commands.act(own("Essay"))
        one.replica.upload()
        two.replica.upload()
        two.wire.cut = true
        two.h.commands.act(FinishOwnTask("own:s-Essay"))
        one.h.commands.act(DeleteOwnTask("own:s-Essay"))
        one.replica.upload()
        two.wire.cut = false
        assertTrue(two.replica.upload())
        assertTrue(two.h.stores.sync.value.dropped.single().endsWith(": That task had gone"))
        assertEquals(emptySet(), two.titles)
        assertEquals(0, two.waiting)
    }

    @Test
    fun `an answer lost after the server applied it is applied once, the retry answered as the first`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        phone.wire.losesAnswers = 1
        assertFalse(phone.replica.upload())
        assertEquals(1, phone.waiting)
        val revision = db.currentRevision()
        assertTrue(phone.replica.upload())
        assertEquals(0, phone.waiting)
        assertEquals(revision, db.currentRevision())
        assertEquals(1, graph.stores.tasks.value.tasks.size)
    }

    @Test
    fun `a command made while a pull's on its way is still there after it, and goes next time`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        phone.wire.duringPull = { runBlocking { phone.h.commands.act(own("Maths")) } }
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), phone.titles)
        assertEquals(1, phone.waiting)
        assertEquals(setOf("Essay"), serverTitles)
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), serverTitles)
        assertEquals(0, phone.waiting)
    }

    @Test
    fun `a pull isn't taken over a command waiting, which it couldn't take out, and comes in once that's gone`() = runBlocking {
        val one = phone("one")
        val two = phone("two")
        one.h.commands.act(own("Essay"))
        one.replica.upload()
        two.replica.upload()
        one.h.commands.act(own("Maths"))
        one.replica.upload()
        val revision = two.h.stores.sync.value.revision
        // A store the pull doesn't hold, and a change that adds a row each time it's applied.
        val change = AddOwnChange("i", "words", About(taskId = "own:s-Essay"), Change(ChangeType.NotATask, taskId = "own:s-Essay"))
        two.wire.duringPull = { runBlocking { two.h.commands.act(change) } }
        assertTrue(two.replica.upload())
        assertEquals(setOf("Essay"), two.titles, "not taken yet")
        assertEquals(1, two.h.stores.instructions.value.instructions.size, "made once")
        assertEquals(revision, two.h.stores.sync.value.revision, "so it's asked for again")
        assertTrue(two.replica.upload())
        assertEquals(setOf("Essay", "Maths"), two.titles)
        assertEquals(1, two.h.stores.instructions.value.instructions.size)
    }

    /** The phone's own read of Teams, as a phone sending commands sends it: what it lists is [listed]. */
    private fun Phone.teams(vararg listed: String): Syncer {
        val teams = object : TaskSource {
            override val source = Source.Teams

            override suspend fun read(context: ReadContext) = SourceRead(listed.map { Fetched(it, it, Kind.Homework) })
        }
        return Syncer(h.stores.tasks, h.stores.settings, listOf(teams), h.clock, observing = { true }, observed = { seen -> h.commands.act(ObserveSources(seen)) })
    }

    @Test
    fun `a Teams read on a phone sending commands is merged on the server as here, and no pull takes it back`() = runBlocking {
        val phone = phone()
        phone.teams("An essay").sync()
        assertEquals(setOf("An essay"), phone.titles, "here at once, as before")
        assertTrue(phone.replica.upload())
        assertEquals(setOf("An essay"), serverTitles)
        // A pull of everything: what the phone holds is the server's copy, the read in it.
        phone.replica.pullEverything()
        assertTrue(phone.replica.upload())
        assertEquals(setOf("An essay"), phone.titles)
    }

    @Test
    fun `a task gone from Teams' list is done on the server too, and a read the same again changes nothing there`() = runBlocking {
        val phone = phone()
        phone.teams("An essay", "A poster").sync()
        phone.teams("An essay").sync()
        assertTrue(phone.replica.upload())
        val poster = graph.stores.tasks.value.tasks.single { it.title == "A poster" }
        assertFalse(poster.isOpen, "a task missing from a read is done, as the phone's merge has it")
        val before = graph.stores.tasks.value.tasks
        val again = phone.teams("An essay")
        again.sync()
        again.sync()
        assertTrue(phone.replica.upload())
        assertEquals(before, graph.stores.tasks.value.tasks)
    }

    @Test
    fun `AnkiDroid come and gone on a phone sending commands is kept on the server, from the decks as the phone read them`() = runBlocking {
        val phone = phone()
        val at = phone.h.clock.now()
        phone.h.commands.send(AnkiCame(at, AnkiReading(at, mapOf(1L to DeckCount(0, 10, 0)), entering = true)))
        assertTrue(phone.replica.upload())
        assertEquals(at, graph.stores.anki.value.ankiFrontSince)
        phone.h.commands.send(AnkiWent(at + 60_000, AnkiReading(at + 60_000, mapOf(1L to DeckCount(0, 5, 0)), entering = false)))
        assertTrue(phone.replica.upload())
        assertEquals(null, graph.stores.anki.value.ankiFrontSince)
        assertEquals(2, graph.stores.anki.value.ankiReadings.size)
    }

    @Test
    fun `the calendar as a phone read it is what the server holds`() = runBlocking {
        val phone = phone()
        val read = CalendarRead(listOf(CalendarEvent(1, "an event", 1L, 2L, allDay = false)), from = 1L, to = 2L)
        phone.h.commands.send(ObserveCalendar(read))
        assertTrue(phone.replica.upload())
        assertEquals(read, graph.calendarRead.value)
        assertEquals(listOf(read), phone.h.calendars, "kept here by nothing but the phone's own calendar")
    }

    @Test
    fun `what the phone's Teams widget saw, and a photo kept, are on the server's record too`() = runBlocking {
        val phone = phone()
        phone.h.commands.send(NoteSource(Source.Teams, "The Teams widget's sync service is off"))
        phone.h.commands.act(own("Essay"))
        phone.h.commands.send(AttachPhoto("own:s-Essay", TaskPhoto("photos/own_s-Essay.jpg", "abcd", phone.h.clock.now())))
        assertTrue(phone.replica.upload())
        assertEquals("The Teams widget's sync service is off", graph.stores.tasks.value.status(Source.Teams).note)
        assertEquals("abcd", graph.stores.tasks.value.tasks.single { it.title == "Essay" }.photo?.hash)
    }

    @Test
    fun `Read again goes after what's waiting, so the server has the task as this phone shows it`() = runBlocking {
        val phone = phone()
        // Made here and not yet sent: without what's waiting going first, the server hasn't the task.
        phone.h.commands.act(own("Essay"))
        phone.wire.routes.clear()
        assertEquals("Claude can't be asked now: try again later", phone.replica.readAgainOnServer("own:s-Essay"))
        assertEquals(listOf("commands", "read-again"), phone.wire.routes)
    }

    @Test
    fun `a task's photo reaches the box ahead of the command that keeps it, by its hash, and one that can't go holds the commands back`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 7)
        val file = File(dir, "a-phone-photo.jpg").apply { writeBytes(jpeg) }
        val photo = TaskPhoto(file.path, Photos.hashOf(jpeg), phone.h.clock.now())
        phone.h.commands.send(AttachPhoto("own:s-Essay", photo))
        phone.wire.routes.clear()
        assertTrue(phone.replica.upload())
        assertEquals(listOf("task-photos", "commands"), phone.wire.routes)
        assertTrue(File(dir, "photos/${photo.hash}.jpg").readBytes().contentEquals(jpeg), "kept on the box by its hash")
        assertEquals(photo, graph.stores.tasks.value.tasks.single { it.id == "own:s-Essay" }.photo)
        // One that can't go holds the commands back, said; the next try sends both.
        phone.wire.photosFail = true
        phone.h.commands.send(AttachPhoto("own:s-Essay", photo))
        assertFalse(phone.replica.upload())
        assertEquals(1, phone.waiting)
        assertEquals("A task's photo couldn't be sent", phone.h.stores.sync.value.lastError)
        // Another photo in its file here since: that one's no more, so it isn't sent, and the command goes.
        phone.wire.photosFail = false
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 8))
        phone.wire.routes.clear()
        assertTrue(phone.replica.upload())
        assertEquals(listOf("commands"), phone.wire.routes)
        assertEquals(0, phone.waiting)
    }

    private suspend fun onTheWebsite(id: String, action: Action) =
        assertEquals(Outcome.APPLIED, graph.applier.apply(CommandBatch(listOf(Command(id, System.currentTimeMillis(), action))), Client.WEBSITE).single().state)

    /** A message of his, [words], said on the server as one change, as one of his looks writes it there. */
    private suspend fun says(id: String, words: String) = graph.applier.alone("a test", Client.WEBSITE, Unit) {
        graph.stores.chat.update { it.copy(messages = it.messages + ChatMessage(id, Speaker.Felix, words, System.currentTimeMillis(), kind = MessageKind.Note, byApp = true)) }
    }

    @Test
    fun `what Felix says on the server is heard on the phone as it's pulled, only what's new to it`() = runBlocking {
        val phone = phone()
        assertTrue(phone.replica.upload())
        says("q-1", "A first word")
        assertTrue(phone.replica.upload())
        assertEquals(listOf("A first word"), phone.heard.last().map { it.text })
        says("q-2", "A second word")
        assertTrue(phone.replica.upload())
        assertEquals(listOf("A second word"), phone.heard.last().map { it.text }, "the first isn't new to it now")
        val heard = phone.heard.size
        assertTrue(phone.replica.upload())
        assertEquals(heard, phone.heard.size, "a pull that brings no chat hears nothing")
    }

    @Test
    fun `a change held up is let go only at your word, said, and the pull after is of everything, taking out what it did here`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        phone.wire.cut = true
        phone.h.commands.act(own("Maths"))
        assertFalse(phone.replica.upload())
        val held = phone.h.stores.outbox.value.commands.single()
        assertFalse(phone.replica.letGo("not-one-of-them"))
        assertTrue(phone.replica.letGo(held.id))
        assertEquals(0, phone.waiting)
        assertTrue(phone.h.stores.sync.value.fullPull, "the next pull's of everything")
        assertTrue(phone.h.stores.sync.value.revision > 0)
        val line = phone.h.stores.sync.value.dropped.single()
        assertTrue(line.startsWith("Save own task, ") && line.endsWith(": Let go at your word"), line)
        phone.wire.cut = false
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay"), serverTitles)
        assertEquals(setOf("Essay"), phone.titles, "what it did here went with the pull")
    }

    @Test
    fun `a backup imported on the phone is taken in on the server, after what was waiting, and comes back with the pull of everything`() = runBlocking {
        val phone = phone()
        phone.h.commands.act(own("Essay"))
        assertTrue(phone.replica.upload())
        val backup = assertNotNull(graph.backup())
        phone.h.commands.act(DeleteOwnTask("own:s-Essay"))
        assertTrue(phone.replica.upload())
        // A change still waiting goes first.
        phone.h.commands.act(own("Maths"))
        val asked = phone.replica.importOnServer(backup)
        assertTrue(assertNotNull(asked.said).startsWith("Restored"), asked.said)
        assertEquals(0, phone.waiting)
        assertEquals(setOf("Essay", "Maths"), serverTitles)
        assertTrue(phone.h.stores.sync.value.fullPull)
        assertTrue(phone.h.stores.sync.value.revision > 0)
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), phone.titles)
        // Mirroring, it's refused, and nothing's said to be restored.
        mirroring()
        assertFalse(phone.replica.importOnServer(backup).done)
    }

    @Test
    fun `the chat's Try again on a phone sending commands is the server's to make`() = runBlocking {
        val phone = phone()
        assertTrue(phone.replica.askAgainOnServer())
        assertEquals(1, phone.wire.triedAgain)
        phone.wire.cut = true
        assertFalse(phone.replica.askAgainOnServer())
    }

    @Test
    fun `an email finished on a phone sending commands is journaled the same on both, and written to Gmail by the server alone`() = runBlocking {
        val phone = phone()
        val email = TaskItem(id = "gmail:t1", source = Source.Gmail, sourceId = "t1", title = "A made-up email", dueAt = null, kind = Kind.Admin, firstSeenAt = 1, lastSeenAt = 1)
        for (stores in listOf(graph.stores, phone.h.stores)) {
            stores.tasks.update { it.copy(tasks = listOf(email)) }
            stores.settings.update { it.copy(gmailFinishes = true, hintsSeen = it.hintsSeen + GmailWrites.OK_HINT) }
        }
        assertEquals(GmailFinishes.Finish.Going, phone.h.commands.act(FinishGmail(email.id)))
        assertTrue(phone.replica.upload())
        assertEquals(phone.h.stores.gmailWrites.value.writes.map { it.id }, graph.stores.gmailWrites.value.writes.map { it.id }, "the one write, by its command's id")
        // Made the day the phone made it, so past its grace: the server writes it, and the phone has it made at its next pull.
        graph.gmailDue()
        assertEquals(listOf(GmailWriter.Change.Unstar, GmailWriter.Change.Archive), gmailStored)
        assertTrue(phone.replica.upload())
        assertEquals(GmailWrites.State.Made, GmailWrites.state(phone.h.stores.gmailWrites.value.writes, email.id))
    }

    @Test
    fun `a finish the server can't make, its email gone there meanwhile, is refused, and the phone takes the journal as it stands`() = runBlocking {
        val phone = phone()
        val email = TaskItem(id = "gmail:t1", source = Source.Gmail, sourceId = "t1", title = "A made-up email", dueAt = null, kind = Kind.Admin, firstSeenAt = 1, lastSeenAt = 1)
        // An earlier finish's receipt on both, as the journal's kept there from the phone's seeds.
        val receipt = GmailWrite("w-0", "gmail:t0", "An older made-up email", "t0", phone.h.clock.now() - 60_000, doneAt = phone.h.clock.now() - 30_000)
        for (stores in listOf(graph.stores, phone.h.stores)) {
            stores.tasks.update { it.copy(tasks = listOf(email)) }
            stores.settings.update { it.copy(gmailFinishes = true, hintsSeen = it.hintsSeen + GmailWrites.OK_HINT) }
            stores.gmailWrites.update { it.copy(writes = listOf(receipt)) }
        }
        assertTrue(phone.replica.upload())
        // Offline, it's finished here; meanwhile the server's own read finds the email gone (unstarred by hand, say).
        phone.wire.cut = true
        assertEquals(GmailFinishes.Finish.Going, phone.h.commands.act(FinishGmail(email.id)))
        graph.stores.tasks.update { it.copy(tasks = emptyList()) }
        phone.wire.cut = false
        assertTrue(phone.replica.upload())
        assertEquals(listOf(receipt), graph.stores.gmailWrites.value.writes, "nothing journaled there")
        // The journal hasn't changed there, so only a pull of everything puts the phone's right: the refusal asks for one.
        assertEquals(listOf(receipt), phone.h.stores.gmailWrites.value.writes)
    }

    /** A phone mirroring a mirroring server, as before the switch, with [title] seeded there. */
    private suspend fun mirroringWith(title: String): Phone {
        val phone = phone()
        mirroring()
        phone.h.stores.sync.update { it.copy(mode = SyncState.MIRROR) }
        phone.h.commands.act(own(title))
        assertTrue(phone.replica.upload())
        return phone
    }

    @Test
    fun `the switch saves a backup first, sends every store whole, and the phone goes over at its answer's revision, what's made after it a command`() = runBlocking {
        val phone = mirroringWith("Essay")
        var backups = 0
        assertNull(phone.replica.switchOver(backup = { backups++; true }, ran = mapOf("morning" to 5L)))
        assertEquals(1 to ServerGraph.COMMANDS, backups to graph.mode)
        val sync = phone.h.stores.sync.value
        assertEquals(SyncState.COMMANDS to null, sync.mode to sync.switching)
        assertTrue(sync.revision > 0 && sync.revision == sync.seedRevision, "at the answer's revision")
        assertEquals(sync.seedRevision, phone.wire.sinces.last(), "the pull after it of what's changed since, not of everything")
        assertEquals(setOf("Essay"), serverTitles)
        // What's made after it is a command, sent.
        phone.h.commands.act(own("Maths"))
        assertEquals(1, phone.waiting)
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), serverTitles)
        // Not again: this phone keeps in step by commands already.
        assertEquals("This phone keeps in step by commands already", phone.replica.switchOver({ true }, emptyMap()))
    }

    @Test
    fun `a switch whose answer's lost goes again the same, its answer said again, and what's made meanwhile waits for it`() = runBlocking {
        val phone = mirroringWith("Essay")
        phone.wire.losesSwitchAnswers = 1
        assertEquals("Under way: the server can't be reached, so it goes at the next sync", phone.replica.switchOver({ true }, emptyMap()))
        assertEquals(ServerGraph.COMMANDS, graph.mode, "taken there")
        assertNotNull(phone.h.stores.sync.value.switching)
        phone.h.commands.act(own("Maths"))
        assertTrue(phone.replica.upload())
        assertEquals(2, phone.wire.switches)
        assertNull(phone.h.stores.sync.value.switching)
        assertEquals(setOf("Essay", "Maths"), serverTitles)
    }

    @Test
    fun `a backup that can't be saved, or a server that can't take the switch, leaves the phone mirroring, nothing lost`() = runBlocking {
        val phone = mirroringWith("Essay")
        phone.wire.cut = true
        assertEquals("Not in step with the server yet: the server can't be reached", phone.replica.switchOver({ true }, emptyMap()))
        phone.wire.cut = false
        assertEquals("Nothing switched: a backup couldn't be saved first", phone.replica.switchOver({ false }, emptyMap()))
        assertEquals(SyncState.MIRROR to 0, phone.h.stores.sync.value.mode to phone.wire.switches)
        phone.wire.refusesSwitch = "The server can't read this app's tasks.json: deploy it first"
        assertEquals("Not switched: the server can't read this app's tasks.json: deploy it first", phone.replica.switchOver({ true }, emptyMap()))
        assertEquals(SyncState.MIRROR to null, phone.h.stores.sync.value.mode to phone.h.stores.sync.value.switching)
        assertEquals(1, phone.mirroringAgain, "its own work set going again, Gmail's writes among it")
        // Made after the refusal, mirroring: in the stores, and sent with the next seed.
        phone.h.commands.act(own("Maths"))
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), serverTitles)
    }

    @Test
    fun `a first pull that would lose a change the server never took is refused, nothing taken, till the server's copy is taken at your word`() = runBlocking {
        val phone = mirroringWith("Essay")
        // The server goes over without this phone's switch (a restore, say), and a change made here meanwhile never reaches it.
        graph.commandsForATest()
        phone.h.commands.act(own("Maths"))
        assertTrue(phone.replica.upload())
        assertTrue(phone.h.stores.sync.value.firstPull)
        assertFalse(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), phone.titles, "nothing taken")
        val why = phone.h.stores.sync.value.lastError.orEmpty()
        assertTrue(why.startsWith("A first pull would lose what's changed here in") && "tasks.json" in why, why)
        // A copy of what's here saved first, as none was at a switch this phone never made: one that can't be takes nothing.
        assertFalse(phone.replica.takeServersCopy { false })
        assertTrue(phone.h.stores.sync.value.firstPull)
        assertTrue(phone.h.stores.sync.value.lastError.orEmpty().startsWith("Not taken: a copy of what's here couldn't be saved first"))
        assertFalse(phone.replica.upload())
        assertEquals(setOf("Essay", "Maths"), phone.titles, "nothing taken")
        var copied = false
        assertTrue(phone.replica.takeServersCopy { copied = true; true })
        assertTrue(copied)
        assertTrue(phone.replica.upload())
        assertEquals(setOf("Essay"), phone.titles)
        assertFalse(phone.h.stores.sync.value.firstPull)
    }

    @Test
    fun `a first pull that would lose a change here in an archived month, a rating say, is refused as one in any store would be`() = runBlocking {
        val phone = mirroringWith("Essay")
        val month = "chat-archive-2026-10.json"
        val words = ChatArchive(listOf(ChatMessage("a", Speaker.Felix, "words", 1_792_000_000_000L)))
        phone.h.stores.chatArchive.adopt(month, words.version, JsonStore.json.encodeToString(ChatArchive.serializer(), words))
        assertTrue(phone.replica.upload())
        // The server goes over without this phone's switch, its month changed there meanwhile, and a change here never reaches it.
        graph.commandsForATest()
        val theirs = words.copy(messages = words.messages.map { it.copy(answeredAt = 7L) })
        graph.backend.keep(month, words.version, JsonStore.json.encodeToString(ChatArchive.serializer(), theirs))
        phone.h.stores.chatArchive.change("a") { it.copy(answeredAt = 5L) }
        assertTrue(phone.replica.upload())
        assertTrue(phone.h.stores.sync.value.firstPull)
        assertFalse(phone.replica.upload())
        val why = phone.h.stores.sync.value.lastError.orEmpty()
        assertTrue(month in why, why)
        val here = phone.h.stores.chatArchive.texts().single { it.name == month }.text
        assertEquals(5L, JsonStore.json.decodeFromString(ChatArchive.serializer(), here).messages.single().answeredAt, "nothing taken")
    }

    @Test
    fun `a first pull with nothing changed here is taken, the server's own changes with it, and one from a server behind this phone's last seed is refused`() = runBlocking {
        val phone = mirroringWith("Essay")
        graph.commandsForATest()
        // The server's moved on since (its own work): what's here is as last sent, so that's no change of this phone's.
        graph.stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(title = "Essay, moved on") }) }
        // Behind: its revisions below what this phone's last seed was answered at.
        phone.h.stores.sync.update { it.copy(seedRevision = 1_000_000) }
        assertTrue(phone.replica.upload())
        assertFalse(phone.replica.upload())
        assertTrue(phone.h.stores.sync.value.lastError.orEmpty().startsWith("The server is behind what this phone last sent"))
        // As it was, nothing changed here: taken, and the server's change with it. A store whose seed's answer was lost (its hash
        // here not the one on record) is no change lost either, where the server has it as it is here.
        phone.h.stores.sync.update { it.copy(seedRevision = 0, sent = it.sent + ("settings.json" to "a hash from before")) }
        // Nor is the calendar as read since: it's this phone's, which a pull never takes.
        phone.calendar = CalendarRead(listOf(CalendarEvent(1, "an event", 1L, 2L, allDay = false)))
        assertTrue(phone.replica.upload())
        assertFalse(phone.h.stores.sync.value.firstPull)
        assertEquals(setOf("Essay, moved on"), phone.titles)
    }

    @Test
    fun `the tasks' photos go to the box before the switch, as one attached while mirroring has no command to take it, and one that can't go stops it`() = runBlocking {
        val phone = mirroringWith("Essay")
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 5)
        val file = File(dir, "a-photo-from-before.jpg").apply { writeBytes(jpeg) }
        val photo = TaskPhoto(file.path, Photos.hashOf(jpeg), phone.h.clock.now())
        phone.h.stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(photo = photo) }) }
        phone.wire.photosFail = true
        assertEquals("Nothing switched: a task's photo couldn't be sent first", phone.replica.switchOver({ true }, emptyMap()))
        assertEquals(SyncState.MIRROR, phone.h.stores.sync.value.mode)
        phone.wire.photosFail = false
        assertNull(phone.replica.switchOver({ true }, emptyMap()))
        assertTrue(File(dir, "photos/${photo.hash}.jpg").readBytes().contentEquals(jpeg), "on the box by its hash")
    }

    @Test
    fun `a photo attached as the switch's photos go is sent ahead of the seed that holds it, the switch waiting for it if it can't go`() = runBlocking {
        val phone = mirroringWith("Essay")
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 6)
        val file = File(dir, "a-photo-taken-meanwhile.jpg").apply { writeBytes(jpeg) }
        val photo = TaskPhoto(file.path, Photos.hashOf(jpeg), phone.h.clock.now())
        // Attached once the photos had gone, as the backup's saved: in the seed, and no command ever takes it to the box.
        val attached: suspend () -> Boolean = {
            phone.h.stores.tasks.update { s -> s.copy(tasks = s.tasks.map { it.copy(photo = photo) }) }
            phone.wire.photosFail = true
            true
        }
        assertEquals("Under way: a task's photo couldn't be sent ahead of the seed, so the switch goes at the next sync", phone.replica.switchOver(attached, emptyMap()))
        assertEquals(0, phone.wire.switches, "the seed not sent without it")
        phone.wire.photosFail = false
        assertTrue(phone.replica.upload())
        assertNull(phone.h.stores.sync.value.switching)
        assertTrue(File(dir, "photos/${photo.hash}.jpg").readBytes().contentEquals(jpeg), "on the box ahead of the seed")
        assertEquals(photo.hash, graph.stores.tasks.value.tasks.single().photo?.hash)
    }

    @Test
    fun `after a switch whose answer was lost, a Read again sends the seed first, so no command goes ahead of it`() = runBlocking {
        val phone = mirroringWith("Essay")
        phone.wire.losesSwitchAnswers = 1
        assertEquals("Under way: the server can't be reached, so it goes at the next sync", phone.replica.switchOver({ true }, emptyMap()))
        // Made while the answer's still to come: a command, waiting, which the Read again's exchange would send.
        phone.h.commands.act(own("Maths"))
        phone.wire.routes.clear()
        assertEquals("Claude can't be asked now: try again later", phone.replica.readAgainOnServer("own:s-Maths"))
        assertEquals(listOf("switch", "commands", "read-again"), phone.wire.routes.filter { it != "task-photos" })
        assertNull(phone.h.stores.sync.value.switching)
        assertEquals(setOf("Essay", "Maths"), serverTitles)
    }

}
