package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Act
import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatAction
import com.thomaswcode.decrastination.core.ChatArchive
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.Rule
import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.ChatState
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WeeklyRule
import com.thomaswcode.decrastination.core.WeeklyRules
import com.thomaswcode.decrastination.sync.protocol.AddOwnChange
import com.thomaswcode.decrastination.tasks.TasksHarness
import com.thomaswcode.decrastination.views.TaskAsk
import com.thomaswcode.decrastination.views.TaskAsks
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

/**
 * Backups and resets through the backup service (AR-07, LR-08), on phones whose stores are in temporary
 * folders: a full one, every store as the fixtures have it, and an empty one; a folder that keeps
 * a map; and what isn't the backup's own counted.
 */
class BackupServiceTest {
    private val clock = FixedClock(Fixtures.at("2026-10-18T12:00"), Fixtures.LONDON)
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)

    /** A phone: its stores in a folder of its own, every one of the fixtures' newest shape in it when [full]. */
    private inner class Phone(full: Boolean, cap: Int = Backups.MAX_BYTES) {
        val dir: File = Files.createTempDirectory("phone").toFile().also { dir ->
            if (full) Fixtures.storeShapes().last().listFiles().orEmpty().forEach { it.copyTo(File(dir, it.name)) }
        }
        val stores = Stores(dir, Reverse, clock = { clock.time })
        val folder = Folder()
        var laid = 0
        var scheduled = 0
        var cancelled = 0
        var onLay: suspend () -> Unit = {}
        val service = BackupService(
            stores, clock, folder, File(dir, "backups"), "test",
            // Unarmed, as a change made here at once.
            changeSettings = { change -> stores.replace(stores.settings, change) },
            applying = Mutex(),
            layInstructions = { laid++; onLay() },
            layTaskOverrides = { laid++ },
            schedule = { scheduled++ },
            cancelFelix = { cancelled++ },
            backupCap = cap,
            clearMessages = { stores.messages.update { MessagesState() } },
        )

        /** Every JSON store's state, by file. */
        fun states(): Map<String, Any?> = mapOf(
            "tasks.json" to stores.tasks.value, "settings.json" to stores.settings.value, "runtime.json" to stores.runtime.value, "log.json" to stores.log.value,
            "session.json" to stores.session.value, "model.json" to stores.model.value,
            "anki.json" to stores.anki.value, "learning.json" to stores.learning.value,
            "instructions.json" to stores.instructions.value, "chat.json" to stores.chat.value, "chat-archive.json" to stores.chatArchive.value, "school.json" to stores.school.value,
            "memory.json" to stores.memory.value, "felix.json" to stores.felix.value, "calendar.json" to stores.calendar.value,
            "messages.json" to stores.messages.value,
        )
    }

    private val rule = WeeklyRule("weekly-rule", "Weekly practice", 140, setAt = clock.time)
    private val week = WeeklyRules.mondayOf(clock.time, clock.zone())
    private val made = WeeklyRules.make(rule, week, clock.time, clock.zone())

    @Test
    fun `only a week generated during this import gives way to the backed up task`() = runTest {
        val saved = Phone(full = false)
        saved.stores.tasks.update { it.copy(tasks = listOf(made.copy(workedMin = 10))) }
        saved.stores.instructions.update { it.copy(instructions = listOf(
            Instruction("weekly", "practice", at = clock.time, state = InstructionStatus.Applied, changes = listOf(Change(ChangeType.Weekly, weekly = rule)), appliedAt = clock.time),
        )) }
        val backup = saved.service.exportBackup()
        val phone = Phone(full = false)
        phone.onLay = {
            phone.stores.tasks.update { state ->
                val roll = WeeklyRules.roll(state.tasks, state.weeksDeleted, listOf(rule), clock.time, clock.zone())
                state.copy(tasks = roll.tasks, weeksDeleted = roll.weeksDeleted)
            }
        }
        assertTrue(phone.service.importBackup(backup).startsWith("Restored"))
        assertEquals(10, phone.stores.tasks.value.tasks.single().workedMin)
        val newer = made.copy(title = "Changed title", detail = "New notes")
        phone.stores.tasks.update { it.copy(tasks = listOf(newer)) }
        repeat(2) {
            assertTrue(phone.service.importBackup(backup).startsWith("Restored"))
            assertEquals(newer, phone.stores.tasks.value.tasks.single())
        }
    }

    @Test
    fun `a deleted week stays gone in either direction until next week even after repeated import`() = runTest {
        for (here in listOf(true, false)) {
            val phone = Phone(full = false)
            val saved = Phone(full = false)
            (if (here) phone else saved).stores.tasks.update { it.copy(weeksDeleted = listOf(made.weekly!!)) }
            (if (here) saved else phone).stores.tasks.update { it.copy(tasks = listOf(made)) }
            val backup = saved.service.exportBackup()
            repeat(2) {
                assertTrue(phone.service.importBackup(backup).startsWith("Restored"))
                val state = phone.stores.tasks.value
                assertTrue(state.tasks.isEmpty())
                val roll = WeeklyRules.roll(state.tasks, state.weeksDeleted, listOf(rule), clock.time, clock.zone())
                assertTrue(roll.tasks.isEmpty())
            }
            val next = clock.time + 7 * 86_400_000L
            val after = WeeklyRules.roll(emptyList(), phone.stores.tasks.value.weeksDeleted, listOf(rule), next, clock.zone())
            val again = WeeklyRules.roll(after.tasks, after.weeksDeleted, listOf(rule), next, clock.zone())
            assertEquals(week.plusWeeks(1).toString(), again.tasks.single().weekly?.week)
        }
    }

    @Test
    fun `a weekly deletion conflicting with edits or work refuses import before changing anything`() = runTest {
        for (here in listOf(true, false)) for (current in listOf(made.copy(workedMin = 5), made.copy(detail = "Edited"))) {
            val phone = Phone(full = false)
            val saved = Phone(full = false)
            (if (here) phone else saved).stores.tasks.update { it.copy(weeksDeleted = listOf(made.weekly!!)) }
            (if (here) saved else phone).stores.tasks.update { it.copy(tasks = listOf(current)) }
            val before = phone.states()
            val why = phone.service.importBackup(saved.service.exportBackup())
            assertTrue("deleted week" in why, why)
            assertEquals(before, phone.states())
        }
    }

    @Test
    fun `import and reset copies keep the current Claude switch and cap in both directions`() = runTest {
        for (on in listOf(true, false)) {
            val phone = Phone(full = false)
            phone.folder.available = false
            val saved = Settings(aiEnabled = on, aiMonthlyCapUsd = if (on) null else 8)
            phone.stores.settings.update { saved }
            val text = phone.service.exportBackup()
            phone.service.reset(Reset.Calibration)
            val active = Settings(aiEnabled = !on, aiMonthlyCapUsd = if (on) 4 else null)
            phone.stores.settings.update { active }
            var preview: RestoreControls? = null
            assertTrue(phone.service.importBackup(text) { preview = it }.startsWith("Restored"))
            assertEquals(RestoreControls(SpendingControls(active), SpendingControls(saved)), preview)
            assertEquals(active.aiEnabled, phone.stores.settings.value.aiEnabled)
            assertEquals(active.aiMonthlyCapUsd, phone.stores.settings.value.aiMonthlyCapUsd)
            val offer = assertNotNull(preview)
            assertNull(offer.problem(active))
            assertNotNull(offer.problem(saved))
            assertNotNull(offer.copy(saved = SpendingControls(on, -1)).problem(active))
            assertEquals(saved, offer.saved.applyTo(active))
            preview = null
            assertTrue(phone.service.restoreResetCopy(phone.service.resetCopies().single()) { preview = it }.startsWith("Restored"))
            assertEquals(RestoreControls(SpendingControls(active), SpendingControls(saved)), preview)
            assertEquals(active.aiEnabled, phone.stores.settings.value.aiEnabled)
            assertEquals(active.aiMonthlyCapUsd, phone.stores.settings.value.aiMonthlyCapUsd)
        }
    }

    @Test
    fun `a stop after reset preparation leaves only the private copy before enqueue`() = runTest {
        val phone = Phone(full = false)
        phone.folder.available = false
        val message = ChatMessage("before", Speaker.Felix, "Before", clock.time)
        phone.stores.chat.update { it.copy(messages = listOf(message)) }
        assertEquals(BackupService.PENDING_RESET, phone.service.prepareReset(Reset.Chat))
        val again = Stores(phone.dir, Reverse)
        assertTrue(again.outbox.value.commands.isEmpty())
        assertEquals(listOf(message), again.chat.value.messages)
        assertEquals(1, phone.service.resetCopies().size)
    }

    @Test
    fun `manual dates beyond 400 days still back up and restore`() = runTest {
        for (days in listOf(400, 401)) {
            val phone = Phone(full = false)
            val source = TaskItem("teams:a", Source.Teams, "a", title = "Work", kind = Kind.Homework, firstSeenAt = clock.time, lastSeenAt = clock.time)
            val due = clock.time + days * 86_400_000L
            val asks = listOf(TaskAsk(TaskAsk.DUE, at = due), TaskAsk(TaskAsk.START, date = Instant.ofEpochMilli(due).atZone(clock.zone()).toLocalDate().toString()))
            val edits = asks.map { ask ->
                val action = TaskAsks.decide(source, ask, clock.zone()).actions.single() as AddOwnChange
                Instruction(action.id, action.text, action.about, clock.time, state = InstructionStatus.Applied, changes = listOf(action.change), quick = true)
            }
            phone.stores.instructions.update { it.copy(instructions = edits) }
            assertEquals(BackupService.Nightly.Written, phone.service.backupNow())
            val target = Phone(full = false)
            assertTrue(target.service.importBackup(phone.service.exportBackup()).startsWith("Restored"))
            assertEquals(edits.map { it.changes }, target.stores.instructions.value.instructions.map { it.changes })
            assertFalse(phone.service.reset(Reset.Instructions).startsWith(BackupService.NOTHING_RESET))
        }
    }

    @Test
    fun `timer overruns across several sessions still back up and restore before and after finishing`() = runTest {
        val mine = OwnTaskRules.create(OwnTask(title = "Project", steps = listOf(OwnStep("Work", 3600))), "one", clock.time)
        val worked = TasksHarness().use { h ->
            h.stores.tasks.update { it.copy(tasks = listOf(mine)) }
            for (minutes in listOf(1800, 1801)) {
                assertNotNull(h.focus.startTimer(mine.id, 0))
                h.clock.time += minutes * 60_000L
                assertTrue(h.focus.stopTimer())
            }
            h.stores.tasks.value.tasks.single().copy(stepsWorkedMin = 3601)
        }
        for (task in listOf(worked, worked.copy(status = Status.Done, doneAt = clock.time))) {
            val phone = Phone(full = false)
            phone.stores.tasks.update { it.copy(tasks = listOf(task)) }
            assertEquals(BackupService.Nightly.Written, phone.service.backupNow())
            val target = Phone(full = false)
            assertTrue(target.service.importBackup(phone.service.exportBackup()).startsWith("Restored"))
            val read = target.stores.tasks.value.tasks.single()
            assertEquals(3601, read.workedMin)
            assertEquals(3601, read.subSteps.single().timedMin)
            assertEquals(task.status, read.status)
            assertFalse(phone.service.reset(Reset.Chat).startsWith(BackupService.NOTHING_RESET))
        }
    }

    @Test
    fun `two resets under a frozen clock preserve separate restorable copies`() = runTest {
        val phone = Phone(full = false)
        phone.folder.available = false
        for (id in listOf("one", "two")) {
            phone.stores.chat.update { it.copy(messages = listOf(ChatMessage(id, Speaker.Felix, id, clock.time))) }
            assertFalse(phone.service.reset(Reset.Chat).startsWith(BackupService.NOTHING_RESET))
        }
        assertEquals(2, phone.service.resetCopies().size)
        assertEquals(setOf("one", "two"), phone.service.resetCopies().map { name ->
            val target = Phone(full = false)
            val text = assertNotNull(phone.service.resetCopy(name).first)
            assertTrue(target.service.importBackup(text).startsWith("Restored"))
            target.stores.chat.value.messages.single().id
        }.toSet())
    }

    @Test
    fun `the switch's copy is saved as a reset's is, listed with them, newest first, and read as Import reads it`() = runTest {
        val phone = Phone(full = true)
        val service = BackupService(
            phone.stores, clock, phone.folder, File(phone.dir, "backups"), "test",
            changeSettings = { change -> phone.stores.replace(phone.stores.settings, change) }, applying = Mutex(),
            layInstructions = {}, layTaskOverrides = {}, schedule = {}, cancelFelix = {},
            restoredFrom = "the Backup page",
            sendCopy = {},
        )
        service.reset(Reset.Calibration)
        clock.time += 60_000
        assertTrue(service.switchCopy())
        val copies = service.resetCopies()
        assertEquals(2, copies.size)
        assertTrue(copies.first().startsWith("switch-"), "the newer first: $copies")
        val (text, why) = service.resetCopy(copies.first())
        assertNull(why)
        assertNotNull(text)
    }

    @Test
    fun `where a copy's sent on, a reset keeps it here first and says where it's restored from`() = runTest {
        val phone = Phone(full = true)
        val sent = mutableListOf<String>()
        val service = BackupService(
            phone.stores, clock, phone.folder, File(phone.dir, "backups"), "test",
            changeSettings = { change -> phone.stores.replace(phone.stores.settings, change) }, applying = Mutex(),
            layInstructions = {}, layTaskOverrides = {}, schedule = {}, cancelFelix = {},
            restoredFrom = "the Backup page",
            sendCopy = { files -> sent += files.map { it.first } },
        )
        val said = service.reset(Reset.Calibration)
        assertEquals(service.resetCopies(), sent)
        assertEquals(1, sent.size)
        assertTrue(phone.folder.files.isEmpty(), "the folder's only for what can be read back")
        assertTrue("which the Backup page can restore" in said, said)
    }

    @Test
    fun `a reset's copy is read as Import reads it, or why not is said`() = runTest {
        val phone = Phone(full = true)
        val sent = mutableListOf<String>()
        val service = BackupService(
            phone.stores, clock, phone.folder, File(phone.dir, "backups"), "test",
            changeSettings = { change -> phone.stores.replace(phone.stores.settings, change) }, applying = Mutex(),
            layInstructions = {}, layTaskOverrides = {}, schedule = {}, cancelFelix = {},
            sendCopy = { files -> sent += files.map { it.first } },
        )
        service.reset(Reset.Calibration)
        val (text, why) = service.resetCopy(sent.single())
        assertNull(why)
        assertTrue(assertNotNull(text).contains("\"calibration\""))
        assertEquals(null to "That copy isn't there.", service.resetCopy("reset-none.json"))
    }

    /** What's launched on the service's scope (the calendar read again after a restore): waited for. */
    private fun settle() = runBlocking { job.children.toList().joinAll() }

    @Test
    fun `a backup written and read back into an emptier phone brings back all it keeps`() = runTest {
        val full = Phone(full = true)
        val empty = Phone(full = false)
        val said = empty.service.importBackup(full.service.exportBackup())
        settle()
        assertTrue(said.startsWith("Restored the settings"), said)
        val was = full.stores
        val now = empty.stores
        assertEquals(was.instructions.value.applied, now.instructions.value.applied)
        assertEquals(was.tasks.value.tasks.filter { it.source == Source.Own }.map { it.id }, now.tasks.value.tasks.map { it.id })
        assertEquals(was.school.value, now.school.value)
        assertEquals(was.memory.value, now.memory.value)
        // The chat but the message of yours still waiting, which would be sent with words from then, and said so.
        assertEquals(was.chat.value.messages.dropLast(1), now.chat.value.messages)
        assertTrue("1 of yours that waited for an answer left out" in said, said)
        assertEquals(was.chat.value.felix, now.chat.value.felix)
        assertEquals(was.chatArchive.value, now.chatArchive.value)
        assertEquals(was.felix.value, now.felix.value)
        assertEquals(was.learning.value.calibration, now.learning.value.calibration)
        assertEquals(was.model.value.aiUsage.spentUsd, now.model.value.aiUsage.spentUsd, 1e-9)
        // Every record, in the order a merge keeps them: each list by its time.
        assertEquals(Backups.mergeLog(ActivityLog(), was.log.value, clock.time), now.log.value)
        // The settings, but this phone's key and calendars.
        assertEquals(Backups.importedSettings(Settings(), Backups.decode(full.service.exportBackup(), full.stores.shapes)!!), now.settings.value)
        assertFalse(now.settings.value.aiKeyActive)
        assertTrue(empty.laid > 0 && empty.scheduled == 1)
        // Every store a backup keeps something of has it back; those it keeps nothing of, nothing.
        val states = empty.states()
        for (kept in now.all.filter { it.file in states }) {
            val default = Phone(full = false).states().getValue(kept.file)
            if (kept.backup != null) assertNotEquals(default, states.getValue(kept.file), "${kept.file}: the backup says it keeps ${kept.backup}") else assertEquals(default, states.getValue(kept.file), kept.file)
        }
    }

    @Test
    fun `a backup says each store's version, and reads back by them`() {
        val full = Phone(full = true)
        val backup = Backups.decode(full.service.exportBackup(), full.stores.shapes)!!
        assertEquals(full.stores.shapes.mapValues { it.value.version }, backup.versions)
        assertEquals(setOf("anki.json", "calendar.json", "chat.json", "chat-archive.json", "felix.json", "instructions.json", "learning.json", "log.json", "memory.json", "model.json", "needs.json", "outbox.json", "runtime.json", "session.json", "settings.json", "sync.json", "tasks.json"), backup.versions.filterValues { it > 1 }.keys)
    }

    @Test
    fun `a reset keeps a copy first, takes what it says, and its copy brings it back`() = runTest {
        val phone = Phone(full = true)
        val log = phone.stores.log.value
        val calibration = phone.stores.learning.value.calibration
        val said = phone.service.reset(Reset.Stats)
        val copy = phone.folder.files.keys.single { it.startsWith("reset-2026-10-18-") }
        assertTrue(said.endsWith("Documents/Decrastination/$copy."), said)
        assertEquals(ActivityLog(), phone.stores.log.value)
        assertEquals(Calibration(), phone.stores.learning.value.calibration)
        assertEquals(1, phone.service.resets.get())
        phone.service.importBackup(phone.folder.files.getValue(copy))
        settle()
        assertEquals(Backups.mergeLog(ActivityLog(), log, clock.time), phone.stores.log.value)
        assertEquals(calibration, phone.stores.learning.value.calibration)
    }

    @Test
    fun `a reset of your changes keeps every instruction in its copy, in use or not, and its copy brings each back as it was`() = runTest {
        val phone = Phone(full = true)
        val reading = Instruction("being-read", "skip the essay on Friday", at = clock.time, state = InstructionStatus.Reading)
        val unclear = Instruction("left-unclear", "the usual", at = clock.time, state = InstructionStatus.Unclear, note = "It can't be told which task")
        phone.stores.replace(phone.stores.instructions) { it.copy(instructions = it.instructions + reading + unclear) }
        val before = phone.stores.instructions.value.instructions
        assertTrue(before.any { it.state == InstructionStatus.Applied })
        phone.service.reset(Reset.Instructions)
        assertTrue(phone.stores.instructions.value.instructions.isEmpty())
        val copy = phone.folder.files.keys.single { it.startsWith("reset-") }
        val said = phone.service.importBackup(phone.folder.files.getValue(copy))
        settle()
        assertEquals(before.map { it.id }.toSet(), phone.stores.instructions.value.instructions.map { it.id }.toSet())
        assertEquals(reading, phone.stores.instructions.value.instructions.single { it.id == "being-read" })
        assertEquals(unclear, phone.stores.instructions.value.instructions.single { it.id == "left-unclear" })
        // Those of the fixtures' too: every one not in use, said.
        val notInUse = before.count { it.state != InstructionStatus.Applied }
        assertTrue(notInUse > 2 && "$notInUse not in use back as they were" in said, said)
        // The nightly backup keeps those in use alone, as before.
        assertTrue(Backups.decode(phone.service.exportBackup(), phone.stores.shapes)!!.instructions.all { it.state == InstructionStatus.Applied })
    }

    @Test
    fun `a reset whose copy would be too big to restore, even without the chat's earlier messages, takes nothing`() = runTest {
        val phone = Phone(full = true, cap = 2_000)
        val before = phone.states()
        assertEquals("Nothing was reset: a copy of it would be too big to restore.", phone.service.reset(Reset.Instructions))
        assertEquals(before, phone.states())
        assertTrue(phone.folder.files.isEmpty())
    }

    @Test
    fun `a reset whose copy Import would refuse takes nothing`() = runTest {
        val phone = Phone(full = true)
        // Read and waiting, its due date further ahead than a backup's instructions are let hold.
        val far = Instruction("far-off", "the trip's form", at = clock.time, state = InstructionStatus.Understood, changes = listOf(Change(ChangeType.DueBy, taskId = "own:far", time = clock.time + 500 * 86_400_000L)))
        phone.stores.replace(phone.stores.instructions) { it.copy(instructions = it.instructions + far) }
        val before = phone.states()
        val said = phone.service.reset(Reset.Instructions)
        assertTrue(said.startsWith("Nothing was reset: a copy of it couldn't be restored ("), said)
        assertEquals(before, phone.states())
        assertTrue(phone.folder.files.isEmpty())
    }

    @Test
    fun `the archive precedes its primary file and failed writes leave the preceding pair readable`() = runTest {
        val phone = Phone(full = true, cap = 125_400)
        val archive = ChatArchive((1..80).map { ChatMessage("a$it", Speaker.You, "x".repeat(1_000), it.toLong(), answeredAt = it.toLong()) })
        phone.stores.replace(phone.stores.chatArchive, archive)
        assertTrue(phone.service.switchCopy())
        val saved = phone.folder.files.toMap()
        val first = saved.keys.first()
        assertTrue(first.startsWith("chat-archive-"))
        assertEquals("switch-" + first.removePrefix("chat-archive-"), saved.keys.last())
        // Neither the archive destination nor the fallback folder can take a file this time.
        phone.folder.refuseArchive = true
        File(phone.dir, "backups").writeText("occupied")
        assertFalse(phone.service.switchCopy())
        assertEquals(saved, phone.folder.files)
        assertEquals(archive, phone.stores.chatArchive.value)
    }

    @Test
    fun `a reset copy made before unique suffixes stays listed and restorable`() = runTest {
        val phone = Phone(full = false)
        val file = File(File(phone.dir, "backups").apply { mkdirs() }, "reset-2026-10-18-120000.json")
        file.writeText(phone.service.exportBackup())
        assertEquals(listOf(file.name), phone.service.resetCopies())
        assertTrue(phone.service.restoreResetCopy(file.name).startsWith("Restored"))
    }

    @Test
    fun `a reset of the chat whose copy has no room for its earliest messages keeps them whole beside it`() = runTest {
        // Room for all but the archive's earliest messages: the rest of the copy fits, as it must to be read back.
        val small = Phone(full = true, cap = 125_400)
        val archive = ChatArchive((1..80).map { ChatMessage("a$it", Speaker.You, "x".repeat(1_000), it.toLong(), answeredAt = it.toLong()) })
        small.stores.replace(small.stores.chatArchive, archive)
        val said = small.service.reset(Reset.Chat)
        val kept = small.folder.files.keys.single { it.startsWith("chat-archive-") }
        assertTrue("whole in Documents/Decrastination/$kept" in said, said)
        assertEquals(archive, JsonStore.json.decodeFromString(ChatArchive.serializer(), small.folder.files.getValue(kept)))
        assertEquals(ChatArchive(), small.stores.chatArchive.value)
        // Not a reset's copy to restore from.
        assertTrue(small.service.resetCopies().none { it.startsWith("chat-archive-") })
    }

    @Test
    fun `each reset takes the copies kept of every store it clears whole, and of no other`() = runTest {
        for (area in Reset.entries) {
            val phone = Phone(full = true)
            // Each JSON store's copies: an older shape's, and one of a file that couldn't be read.
            val copies = phone.stores.all.map { it.file }.filter { it.endsWith(".json") }.associateWith { name ->
                listOf("$name.v1", "$name.unreadable-20261021-010000").map { File(phone.dir, it).apply { writeText("{}") } }
            }
            phone.service.reset(area)
            val said = phone.stores.all.filter { kept -> kept.clears.any { area == it || area == Reset.Everything } }.map { it.file }.toSet()
            for ((name, files) in copies) {
                if (name in said) assertTrue(files.none { it.exists() }, "$area: $name") else assertTrue(files.all { it.exists() }, "$area: $name")
            }
            // A memory reset clears only what the settings say about you: their copies stay, as they hold the rest.
            if (area == Reset.Memories || area == Reset.Everything) assertTrue(copies.getValue("settings.json").all { it.exists() }, "$area")
        }
    }

    @Test
    fun `a reset of the chat takes the copies its archive's months were kept as, with the months`() = runTest {
        val phone = Phone(full = true)
        phone.stores.replace(phone.stores.chatArchive, ChatArchive(listOf(ChatMessage("a1", Speaker.You, "hello", Fixtures.at("2026-08-03T10:00"), answeredAt = 1))))
        val copy = File(phone.dir, "chat-archive-2026-08.json.v4").apply { writeText("{\"messages\":[]}") }
        phone.service.reset(Reset.Chat)
        assertEquals(ChatArchive(), phone.stores.chatArchive.value)
        assertFalse(copy.exists())
    }

    @Test
    fun `restored into a chat that isn't empty, his messages it hasn't come back with your replies to them`() = runTest {
        val from = Phone(full = false)
        val nudge = ChatMessage("n1", Speaker.Felix, "Ten minutes in: starting?", 100, kind = MessageKind.Note)
        val reply = ChatMessage("r1", Speaker.You, "yes", 110, replyTo = "n1", answeredAt = 120)
        val talk = ChatMessage("t1", Speaker.You, "what's due?", 130, answeredAt = 140)
        from.stores.replace(from.stores.chat, ChatState(listOf(nudge, reply, talk)))
        val to = Phone(full = false)
        val here = ChatMessage("h1", Speaker.You, "hello", 200, answeredAt = 210)
        to.stores.replace(to.stores.chat, ChatState(listOf(here)))
        val said = to.service.importBackup(from.service.exportBackup())
        settle()
        assertEquals(listOf("n1", "r1", "h1"), to.stores.chat.value.messages.map { it.id })
        assertTrue("1 message of Felix's into the chat" in said, said)
    }

    @Test
    fun `restored into a chat that isn't empty, his messages read there are read here, and what's unread stays so`() = runTest {
        val from = Phone(full = false)
        val read = ChatMessage("n1", Speaker.Felix, "Ten minutes in: starting?", 100, kind = MessageKind.Note)
        val unread = ChatMessage("n2", Speaker.Felix, "Half an hour left.", 400, kind = MessageKind.Note)
        from.stores.replace(from.stores.chat, ChatState(listOf(read, unread), readAt = 300))
        val to = Phone(full = false)
        val here = ChatMessage("h1", Speaker.Felix, "Kept the slot: nice.", 220, kind = MessageKind.Note)
        to.stores.replace(to.stores.chat, ChatState(listOf(here), readAt = 50))
        to.service.importBackup(from.service.exportBackup())
        settle()
        val chat = to.stores.chat.value
        assertEquals(listOf("n1", "h1", "n2"), chat.messages.map { it.id })
        // Read up to just before this phone's own unread: n1 read, as it was there; h1 and n2 not.
        assertEquals(219L, chat.readAt)
    }

    @Test
    fun `what's remembered is merged once what's run out on either side is let go of, so a stale one here doesn't win`() = runTest {
        val hour = 3_600_000L
        val from = Phone(full = false)
        from.stores.replace(from.stores.memory, MemoryState(facts = listOf(Fact("cold", "better now", clock.time - hour)), rules = listOf(Rule("be blunter", clock.time - hour))))
        val to = Phone(full = false)
        to.stores.replace(to.stores.memory, MemoryState(facts = listOf(Fact("cold", "feeling rough", clock.time - 2 * hour, until = clock.time - 1)), rules = listOf(Rule("Be blunter", clock.time - 2 * hour, until = clock.time - 1))))
        to.service.importBackup(from.service.exportBackup())
        settle()
        assertEquals(listOf("better now"), to.stores.memory.value.facts.map { it.text })
        assertEquals(listOf(Rule("be blunter", clock.time - hour)), to.stores.memory.value.rules)
    }

    @Test
    fun `a fact whose task the backup's chat can still bring back is kept, into an empty phone`() = runTest {
        val hour = 3_600_000L
        val from = Phone(full = false)
        val gone = TaskItem(id = "own:gone", source = Source.Own, sourceId = "gone", title = "A task since deleted", kind = Kind.Admin, firstSeenAt = clock.time - hour, lastSeenAt = clock.time - hour)
        // Its delete's act in the chat, not undone: its Undo brings the task back.
        val act = Act("Deleted “A task since deleted”.", action = ChatAction(ChatAction.Type.Delete, gone.id), was = gone)
        from.stores.replace(from.stores.chat, ChatState(listOf(ChatMessage("f1", Speaker.Felix, "Deleted it.", clock.time - hour, acts = listOf(act)))))
        from.stores.replace(from.stores.memory, MemoryState(facts = listOf(Fact("deadline", "the essay can be late", clock.time - hour, taskId = gone.id))))
        val to = Phone(full = false)
        to.service.importBackup(from.service.exportBackup())
        settle()
        assertEquals(listOf("deadline"), to.stores.memory.value.facts.map { it.topic })
    }

    @Test
    fun `where Documents can't take the copy, it goes in the app's own files, listed and restored from there`() = runTest {
        val phone = Phone(full = true)
        phone.folder.available = false
        val memory = phone.stores.memory.value
        val said = phone.service.reset(Reset.Memories)
        val name = phone.service.resetCopies().single()
        assertTrue(said.contains("the app's own files ($name)"), said)
        assertTrue(phone.stores.memory.value.facts.isEmpty() && phone.stores.settings.value.profileLines.isEmpty())
        phone.service.restoreResetCopy(name)
        assertEquals(memory, phone.stores.memory.value)
        assertEquals("That copy isn't there.", phone.service.restoreResetCopy("reset-elsewhere.json"))
    }

    @Test
    fun `a reset of WhatsApp's messages keeps no copy of them, as WhatsApp has them, and no backup holds any`() = runTest {
        val phone = Phone(full = true)
        val heard = phone.stores.messages.value.heard.first()
        assertFalse(heard.text in phone.service.exportBackup())
        assertEquals("WhatsApp's messages: reset. WhatsApp still has them.", phone.service.reset(Reset.Messages))
        assertEquals(MessagesState(), phone.stores.messages.value)
        assertTrue(phone.folder.files.isEmpty() && phone.service.resetCopies().isEmpty())
        // With everything else, its copy without them.
        val other = Phone(full = true)
        other.service.reset(Reset.Everything)
        assertEquals(MessagesState(), other.stores.messages.value)
        assertTrue(other.folder.files.values.none { heard.text in it })
    }

    @Test
    fun `each reset takes from the stores Stores says it does, and from no other`() = runTest {
        for (area in Reset.entries) {
            val phone = Phone(full = true)
            val before = phone.states()
            phone.service.reset(area)
            val after = phone.states()
            val changed = before.keys.filter { before[it] != after[it] }.toSet()
            val said = phone.stores.all.filter { kept -> kept.resets.any { area == it || area == Reset.Everything } }.map { it.file }.toSet()
            assertEquals(said, changed, "$area")
            if (area == Reset.Chat || area == Reset.Everything) assertEquals(1, phone.cancelled)
            if (area == Reset.Instructions || area == Reset.Everything) assertTrue(phone.laid > 0)
        }
    }

    @Test
    fun `the nightly backup writes the day's file, keeps the newest fortnight and a reset's copies, and notes when`() = runTest {
        val phone = Phone(full = true)
        (1..15).forEach { phone.folder.files["decrastination-2026-09-%02d.json".format(it)] = "{}" }
        phone.folder.files["reset-2026-09-01-120000.json"] = "{}"
        assertEquals(BackupService.Nightly.Written, phone.service.backupNow())
        val nightly = phone.folder.files.keys.filter { it.startsWith("decrastination-") }
        assertEquals(BackupNames.KEEP, nightly.size)
        assertTrue("decrastination-2026-10-18.json" in nightly && "decrastination-2026-09-01.json" !in nightly && "decrastination-2026-09-02.json" !in nightly)
        assertTrue("reset-2026-09-01-120000.json" in phone.folder.files)
        assertEquals(clock.time, phone.stores.runtime.value.lastBackupAt)
        phone.folder.available = false
        assertEquals(BackupService.Nightly.NotWritten, phone.service.backupNow())
    }

    @Test
    fun `a nightly backup more than Import reads isn't written, and the older ones are kept`() = runTest {
        val phone = Phone(full = true, cap = 2_000)
        (1..15).forEach { phone.folder.files["decrastination-2026-09-%02d.json".format(it)] = "{}" }
        val before = phone.folder.files.toMap()
        val last = phone.stores.runtime.value.lastBackupAt
        assertTrue(phone.service.tooBig(phone.service.exportBackup()))
        assertEquals(BackupService.Nightly.TooBig, phone.service.backupNow())
        assertEquals(before, phone.folder.files)
        assertEquals(last, phone.stores.runtime.value.lastBackupAt)
    }

    @Test
    fun `a nightly backup Import would refuse isn't written, and the older ones are kept`() = runTest {
        val phone = Phone(full = true)
        val far = Instruction("far-off", "the trip's form", at = clock.time, state = InstructionStatus.Applied, changes = listOf(Change(ChangeType.DueBy, taskId = "own:far", time = clock.time + 500 * 86_400_000L)))
        phone.stores.replace(phone.stores.instructions) { it.copy(instructions = it.instructions + far) }
        (1..15).forEach { phone.folder.files["decrastination-2026-09-%02d.json".format(it)] = "{}" }
        val before = phone.folder.files.toMap()
        assertEquals("it holds what this app never writes (an instruction)", phone.service.unrestorable(phone.service.exportBackup()))
        assertEquals(BackupService.Nightly.Refused, phone.service.backupNow())
        assertEquals(before, phone.folder.files)
    }

    @Test
    fun `what comes while a reset's copy is saved isn't erased with what the copy holds`() = runTest {
        val phone = Phone(full = true)
        val copied = phone.stores.chat.value.messages.size
        assertTrue(copied > 0)
        val arrived = ChatMessage("during-the-copy", Speaker.Felix, "An answer landing while the copy is saved", clock.time, kind = MessageKind.Chat)
        val fact = Fact("a topic", "remembered meanwhile", clock.time)
        // The folder takes the copy as an answer, a fact and a completion land.
        val folder = object : BackupService.Folder {
            override val available = true
            override fun write(name: String, text: String): Boolean = runBlocking {
                phone.stores.replace(phone.stores.chat) { it.copy(messages = it.messages + arrived) }
                phone.stores.replace(phone.stores.memory) { it.copy(facts = it.facts + fact) }
                true
            }
            override fun names() = emptyList<String>()
            override fun delete(name: String) = true
        }
        val service = BackupService(phone.stores, clock, folder, File(phone.dir, "backups"), "test",
            changeSettings = { change -> phone.stores.replace(phone.stores.settings, change) }, applying = Mutex(),
            layInstructions = {}, layTaskOverrides = {}, schedule = {}, cancelFelix = {})
        service.reset(Reset.Everything)
        assertEquals(listOf(arrived), phone.stores.chat.value.messages)
        assertEquals(listOf(fact), phone.stores.memory.value.facts)
        assertTrue(phone.stores.chatArchive.value.messages.isEmpty() && phone.stores.log.value.completions.isEmpty())
    }

    @Test
    fun `a reset of the record keeps what came after its copy, a week's totals by its week however they changed`() {
        val copied = ActivityLog(weeks = listOf(WeekRollup("2026-10-12", finished = 2, onTime = 1)))
        val now = ActivityLog(weeks = listOf(WeekRollup("2026-10-12", finished = 3, onTime = 2), WeekRollup("2026-10-19", finished = 1, onTime = 1)))
        assertEquals(listOf("2026-10-19"), now.since(copied).weeks.map { it.week })
    }

    @Test
    fun `a restore brings back none of yours that waited for an answer, or for its Try again, and says how many it left out`() = runTest {
        val from = Phone(full = false)
        val nudge = ChatMessage("n1", Speaker.Felix, "Ten minutes in: starting?", 100, kind = MessageKind.Note)
        val first = ChatMessage("w1", Speaker.You, "move maths to tomorrow", 110, note = "Cancelled", stuck = true)
        val second = ChatMessage("w2", Speaker.You, "and remind me at six", 120, replyTo = "n1")
        from.stores.replace(from.stores.chat, ChatState(listOf(nudge, first, second)))
        val backup = from.service.exportBackup()
        // Into an empty chat: his message back, neither of yours, so nothing's sent as it opens, nor with your next words.
        val empty = Phone(full = false)
        val said = empty.service.importBackup(backup)
        settle()
        assertEquals(listOf("n1"), empty.stores.chat.value.messages.map { it.id })
        assertEquals(null, empty.stores.chat.value.unanswered)
        assertTrue("2 of yours that waited for an answer left out" in said, said)
        // Into one that isn't: his message back, not your reply to it still waiting.
        val other = Phone(full = false)
        other.stores.replace(other.stores.chat, ChatState(listOf(ChatMessage("h1", Speaker.You, "hello", 200, answeredAt = 210))))
        val told = other.service.importBackup(backup)
        settle()
        assertEquals(listOf("n1", "h1"), other.stores.chat.value.messages.map { it.id })
        assertEquals(null, other.stores.chat.value.unanswered)
        assertTrue("1 of yours that waited for an answer left out" in told, told)
    }

    /** A folder that keeps a map, by name. */
    private class Folder : BackupService.Folder {
        override var available = true
        var refuseArchive = false
        val files = LinkedHashMap<String, String>()

        override fun write(name: String, text: String): Boolean {
            if (refuseArchive && name.startsWith("chat-archive-")) return false
            files[name] = text
            return true
        }

        override fun names(): List<String> = files.keys.toList()

        override fun delete(name: String): Boolean = files.remove(name) != null
    }

    /** A cipher for the secrets that only reverses the bytes: no keystore on a PC. */
    private object Reverse : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(sealed: ByteArray) = sealed.reversedArray()
    }
}
