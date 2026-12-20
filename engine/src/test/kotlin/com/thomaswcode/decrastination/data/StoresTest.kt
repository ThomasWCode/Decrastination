package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.PpClass
import com.thomaswcode.decrastination.core.PpSchedule
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Timetable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encoding.Encoder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStoreException
import java.time.Instant
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoresTest {
    private val dir: File = Files.createTempDirectory("stores").toFile()

    @Test
    fun `an older zero revision in commands mode stops for reconciliation, and a first pull still checks its seed`() {
        val file = File(dir, "sync.json")
        file.writeText("""{"mode":"commands","revision":0,"version":6}""")
        repeat(2) {
            val state = Stores(dir, Reverse).sync.value
            assertEquals(7, state.version)
            assertTrue(state.reconcile)
        }
        file.writeText("""{"mode":"commands","revision":0,"firstPull":true,"seedRevision":20,"version":6}""")
        val first = Stores(dir, Reverse).sync.value
        assertFalse(first.reconcile)
        assertEquals(20L, first.minimum)
        file.writeText("""{"mode":"commands","revision":100,"version":6}""")
        val known = Stores(dir, Reverse).sync.value
        assertFalse(known.reconcile)
        assertEquals(100L, known.minimum)
    }

    @Test
    fun `a reset queued by an earlier build is unproven after migration and after a restart`() {
        val file = File(dir, "outbox.json")
        file.writeText("""{"version":5,"commands":[{"id":"old","at":123,"action":{"type":"ResetData","what":"Calibration"}}]}""")
        repeat(2) {
            val state = Stores(dir, Reverse).outbox.value
            assertEquals(OutboxState().version, state.version)
            assertEquals("old", state.reset?.id)
            assertNull(state.preparedReset)
        }
    }

    @Test
    fun `unreadable records offer recovery for current data without retired protection or slots`() {
        fun line(name: String) = JsonStore.Unreadable(name, "kept", false, 1).says
        for (name in listOf("settings.json", "secrets.bin", "session.json", "calendar.json", "calendar-read.json", "messages.json")) {
            assertFalse(listOf("armed", "authenticator", "slots", "answers about").any { it in line(name) }, name)
            assertTrue("kept" in line(name))
        }
        assertTrue("timer" in line("session.json"))
        assertTrue("pair" in line("secrets.bin"))
    }

    @Test
    fun `a store saves and loads its state`() = runTest {
        val file = File(dir, "settings.json")
        JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS)).update { it.copy(ankiTextbook = 2) }
        assertEquals(2, JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS)).value.ankiTextbook)
        assertFalse(File(dir, "settings.json.tmp").exists())
    }

    @Test
    fun `an update cancelled while its file is replaced still changes the state, so the next one keeps what reached the file`() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pause = AtomicBoolean(false)
        val plain = Settings.serializer()
        // The write paused while it's encoding, and its caller cancelled meanwhile.
        val paused = object : KSerializer<Settings> by plain {
            override fun serialize(encoder: Encoder, value: Settings) {
                if (pause.compareAndSet(true, false)) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
                plain.serialize(encoder, value)
            }
        }
        val file = File(dir, "settings.json")
        val store = JsonStore(file, paused, ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS))
        pause.set(true)
        val saving = launch(Dispatchers.Default) { store.update { it.copy(felixName = "A saved name") } }
        check(entered.await(10, TimeUnit.SECONDS))
        saving.cancel()
        release.countDown()
        saving.join()
        assertEquals("A saved name", store.value.felixName)
        store.update { it.copy(felixDefaultCheckMin = 45) }
        assertEquals("A saved name", JsonStore.json.decodeFromString(plain, file.readText()).felixName)
    }

    @Test
    fun `a store's copies are let go, deleted or, where that fails, emptied, and another file is left`() = runTest {
        val store = JsonStore(File(dir, "felix.json"), FelixStore.serializer(), ::FelixStore, migrations = listOf(MoodMigration.FELIX, SpeechMigration.FELIX, NoPlanMigration.FELIX, NoMoodMigration.FELIX))
        val copies = listOf("felix.json.v1", "felix.json.unreadable-20261021-010000").map { File(dir, it).apply { writeText("{\"notes\":[]}") } }
        val others = listOf("felix.json.tmp", "tasks.json.v2").map { File(dir, it).apply { writeText("{}") } }
        // The folder closed to deletes, where the system allows it (not Windows, where a folder's read-only mark doesn't): each copy emptied instead.
        dir.setWritable(false)
        try {
            store.letGoOfCopies()
        } finally {
            dir.setWritable(true)
        }
        assertTrue(copies.all { !it.exists() || it.length() == 0L })
        assertTrue(others.all { it.exists() && it.length() > 0 })
        store.letGoOfCopies()
        assertTrue(copies.none { it.exists() })
    }

    @Test
    fun `the tasks keep the timetable they were last read with`() = runTest {
        val file = File(dir, "tasks.json")
        val timetable = Timetable("2026-08-24T00:00:00", listOf(PpClass("c", "Study Period", listOf(PpSchedule("2026-09-05T08:50:00", "2026-09-05T09:45:00", dayOfWeek = 2)))))
        JsonStore(file, TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS)).update { it.copy(timetable = timetable) }
        assertEquals(timetable, JsonStore(file, TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS)).value.timetable)
    }

    @Test
    fun `an unreadable file is set aside and the state starts afresh`() = runTest {
        val file = File(dir, "tasks.json").apply { writeText("{not json") }
        val store = JsonStore(file, TaskState.serializer(), ::TaskState, clock = { AT }, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS))
        assertEquals(TaskState(), store.value)
        val problem = store.problem!!
        assertEquals("tasks.json.unreadable-20261011-083000", problem.copy)
        assertEquals("{not json", File(dir, problem.copy!!).readText())
        assertFalse(problem.kept)
        // Not replaced till it's on record: a start cut short before then finds it again, with the same copy.
        assertEquals(problem.copy, JsonStore(file, TaskState.serializer(), ::TaskState, clock = { AT + 1000 }, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS)).problem?.copy)
        // On record: what it started from is the file now, and the next start reads it, with nothing to say.
        store.keepRecovered()
        assertNull(JsonStore(file, TaskState.serializer(), ::TaskState, clock = { AT + 2000 }, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS)).problem)
        assertEquals(1, dir.listFiles { f -> f.name.startsWith("tasks.json.unreadable-") }!!.size)
        // A file that reads is no problem.
        assertNull(JsonStore(File(dir, "other.json").apply { writeText("{}") }, TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS)).problem)
    }

    @Test
    fun `of a file that doesn't read whole, each field that reads on its own is kept`() = runTest {
        // An app update that can no longer read one field (here, a list that isn't one) loses only it:
        // Teams' syncs stay off, the textbook stays 3.
        val file = File(dir, "settings.json").apply { writeText("""{"teamsAutoSync": false, "ankiTextbook": 3, "blockedApps": "not a list"}""") }
        val store = JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS), clock = { AT })
        assertFalse(store.value.teamsAutoSync)
        assertEquals(3, store.value.ankiTextbook)
        assertEquals(Settings().blockedApps, store.value.blockedApps)
        assertTrue(store.problem!!.kept)
        // Kept, and written back once on record: still so at the next start, and nothing more to say.
        store.keepRecovered()
        val again = JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS), clock = { AT + 1000 })
        assertFalse(again.value.teamsAutoSync)
        assertNull(again.problem)
    }

    @Test
    fun `a file that can't be read at all starts from what's safer, where that's given`() {
        val file = File(dir, "settings.json").apply { writeText("garbage") }
        val store = JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS), unreadable = { Settings(teamsAutoSync = false) }, clock = { AT })
        assertFalse(store.value.teamsAutoSync)
        // A file that's simply not there yet is the default, as ever.
        assertFalse(JsonStore(File(dir, "new.json"), Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS), unreadable = { Settings(teamsAutoSync = false) }).value.teamsAutoSync.not())
    }

    @Test
    fun `a second unreadable file doesn't overwrite the first, and only the newest few are kept`() {
        val file = File(dir, "log.json")
        for (i in 0 until 5) {
            file.writeText("bad $i")
            JsonStore(file, ActivityLog.serializer(), ::ActivityLog, clock = { AT + i * 1000L }, migrations = listOf(ChatMigration.LOG, MemoryMigration.LOG, CreditMigration.LOG, NoPlanMigration.LOG, DeadlinesMigration.LOG, SpeaksMigration.LOG, NoReviewMigration.LOG))
        }
        val copies = dir.listFiles { f -> f.name.startsWith("log.json.unreadable-") }.orEmpty().map { it.name }.sorted()
        assertEquals(JsonStore.COPIES_KEPT, copies.size)
        assertEquals("bad 4", File(dir, copies.last()).readText())
    }

    @Test
    fun `a copy just made is kept, whatever the clock said of the others`() {
        val file = File(dir, "log.json").apply { writeText("bad now") }
        // Three from a clock that was ahead: by name, each newer than this one.
        listOf("20270101-000000", "20270102-000000", "20270103-000000").forEach { File(dir, "log.json.unreadable-$it").writeText("bad then") }
        val store = JsonStore(file, ActivityLog.serializer(), ::ActivityLog, clock = { AT }, migrations = listOf(ChatMigration.LOG, MemoryMigration.LOG, CreditMigration.LOG, NoPlanMigration.LOG, DeadlinesMigration.LOG, SpeaksMigration.LOG, NoReviewMigration.LOG))
        assertEquals("bad now", File(dir, store.problem!!.copy!!).readText())
        assertEquals(JsonStore.COPIES_KEPT, dir.listFiles { f -> f.name.startsWith("log.json.unreadable-") }!!.size)
    }

    @Test
    fun `unknown keys from another version are ignored`() {
        val file = File(dir, "settings.json").apply { writeText("""{"ankiTextbook": 3, "fromTheFuture": true}""") }
        assertEquals(3, JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS)).value.ankiTextbook)
    }

    @Test
    fun `the state and log a build with focus sessions wrote load whole, their sessions let go`() {
        // As 2.0.0 wrote them (AR-09): a session under way, one ending, and the sessions' history.
        val runtime = File(dir, "runtime.json").apply {
            writeText(
                """{"credit": {"day": "2026-10-15", "earnedMs": 600000}, "overrideUntil": 5,
                   "session": {"taskId": "teams:t", "label": "t", "step": null, "minutes": 30, "startedAt": 1},
                   "finishing": [{"session": {"taskId": "teams:t", "label": "t", "step": null, "minutes": 30, "startedAt": 1}, "workedMin": 30, "completed": true, "endedAt": 2}]}""",
            )
        }
        // Read as at a start, through the moves: the credit and the override, gone since, let go.
        val stores = Stores(dir, Reverse)
        assertNull(stores.runtime.problem)
        assertNull(stores.session.problem)
        assertNull(stores.session.value.timer)
        assertFalse(File(dir, "protection.json").exists())
        val log = File(dir, "log.json").apply {
            writeText(
                """{"sessions": [{"taskId": "teams:t", "kind": "Homework", "label": "t", "plannedMin": 30, "workedMin": 30, "startedAt": 1, "endedAt": 2, "completed": true}],
                   "blocks": [{"at": 3, "target": "com.google.android.youtube", "reason": "Session"}]}""",
            )
        }
        val history = JsonStore(log, ActivityLog.serializer(), ::ActivityLog, migrations = listOf(ChatMigration.LOG, MemoryMigration.LOG, CreditMigration.LOG, NoPlanMigration.LOG, DeadlinesMigration.LOG, SpeaksMigration.LOG, NoReviewMigration.LOG))
        assertNull(history.problem)
        assertTrue(history.value.completions.isEmpty())
        // 2.0.0's sessions aren't 7.1.0's record of them (D-175).
        assertTrue(history.value.sessions.isEmpty())
    }

    /** Stands in for the Keystore: reverses the bytes, so the file is at least not the plain JSON. */
    @Test
    fun `every store Stores makes says what a backup keeps of it and which resets change it`() {
        val stores = Stores(dir, Reverse)
        // Each JsonStore and the secrets, by their files: none made and left out of the declarations.
        val made = Stores::class.java.declaredFields.mapNotNull { field ->
            field.isAccessible = true
            when (val store = field.get(stores)) {
                is JsonStore<*> -> store.name
                is SecretStore -> "secrets.bin"
                is ChatArchiveStore -> store.name
                else -> null
            }
        }.toSet()
        assertEquals(made, stores.all.map { it.file }.toSet())
        assertEquals(stores.all.size, stores.all.map { it.file }.toSet().size)
        // Every JSON store's shape is known to a backup, at the version its state says, each with a migration from every one before.
        assertEquals(made - "secrets.bin", stores.shapes.keys)
        assertEquals(mapOf("anki.json" to 2, "calendar.json" to 5, "chat.json" to 23, "chat-archive.json" to 21, "felix.json" to 5, "instructions.json" to 9, "learning.json" to 2, "log.json" to 8, "memory.json" to 2, "model.json" to 3, "needs.json" to 3, "outbox.json" to 9, "runtime.json" to 6, "session.json" to 7, "settings.json" to 11, "sync.json" to 7, "tasks.json" to 9), stores.shapes.filterValues { it.version > 1 }.mapValues { it.value.version })
        assertTrue(stores.shapes.values.all { Migration.complete(it.version, it.migrations) })
        // And each is said in words when it can't be read, not by its file's name.
        for (file in made) assertTrue(!JsonStore.Unreadable(file, null, kept = false, at = 0).says.startsWith(file), file)
    }

    @Test
    fun `an earlier session and waiting timer actions survive migration and a second load`() {
        val old = """{"version":6,"timer":{"taskId":"own:t","stepIndex":null,"step":null,"label":"Work","minutes":25,"startedAt":42,"told":true}}"""
        File(dir, "session.json").writeText(old)
        File(dir, "outbox.json").writeText(
            """{"version":7,"commands":[{"id":"start","at":42,"action":{"type":"StartTimer","taskId":"own:t"}},{"id":"stop","at":55,"action":{"type":"StopTimer"}}]}""",
        )
        val first = Stores(dir, Reverse)
        val timer = requireNotNull(first.session.value.timer)
        assertTrue(timer.running && timer.told && timer.sessionId.startsWith("legacy-"))
        assertEquals(42L, timer.startedAt)
        assertEquals(7, first.session.value.version)
        val waiting = first.outbox.value
        assertEquals(OutboxState().version, waiting.version)
        assertEquals(listOf("start", "stop"), waiting.commands.map { it.id })
        val again = Stores(dir, Reverse)
        assertEquals(first.session.value, again.session.value)
        assertEquals(waiting, again.outbox.value)
    }

    @Test
    fun `two tasks said not to be the same work are kept once a pair, the newest so many`() {
        val said = TaskState().withNotSame("teams:a", "gmail:b").withNotSame("gmail:b", "teams:a")
        assertEquals(1, said.notSame.size)
        val many = (1..TaskState.MAX_NOT_SAME + 5).fold(said) { s, n -> s.withNotSame("own:$n", "teams:a") }
        assertEquals(TaskState.MAX_NOT_SAME, many.notSame.size)
        assertFalse(said.notSame.single() in many.notSame)
    }

    @Test
    fun `a file found unreadable is said with its copy only while the copy's there, which a reset takes`() = runTest {
        File(dir, "memory.json").writeText("{not json")
        val stores = Stores(dir, Reverse)
        val found = stores.problems.single()
        assertTrue("kept as ${found.copy}" in found.says(stores::holds))
        stores.letGoOfCopies(Reset.Memories)
        assertFalse(stores.holds(found.copy!!))
        assertEquals(found.copy(copy = null).says, found.says(stores::holds))
        assertFalse("kept as" in found.says(stores::holds))
    }

    private object Reverse : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(sealed: ByteArray) = sealed.reversedArray()
    }

    @Test
    fun `a replace refused for a moment is tried again, and one refused every time says so`() {
        val file = File(dir, "moved.json").apply { writeText("before") }
        var refusals = 2
        JsonStore.moveOver(File(dir, "moved.json.tmp").apply { writeText("after") }, file) { from, to ->
            if (refusals-- > 0) throw AccessDeniedException(to.toString())
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING)
        }
        assertEquals("after", file.readText())
        assertFalse(File(dir, "moved.json.tmp").exists())
        // Refused every time: the last refusal thrown, after more than one try, the file as it was.
        var tries = 0
        assertFailsWith<AccessDeniedException> {
            JsonStore.moveOver(File(dir, "moved.json.tmp").apply { writeText("later") }, file) { _, to ->
                tries++
                throw AccessDeniedException(to.toString())
            }
        }
        assertTrue(tries > 1)
        assertEquals("after", file.readText())
    }

    @Test
    fun `the moves between stores are the chat's, the tasks' and the runtime's split, and a backup's parts are moved too`() {
        // A move runs on the stores' files at start; a backup from before it holds the fields where they were.
        // Backups.upgraded makes the chat's move on a backup's parts (ChatMigrationTest restores one from
        // before it), and the tasks' (its instructions marked Felix's from the chat it carries: the steps it
        // ties together are a source's task's, which a backup doesn't hold; TasksMigrationTest); the runtime's
        // split moves a backup's parts by where Backups.PARTS puts them (RuntimeSplitTest); another move
        // must be taught to it as well, and this test changed with it (D-94). The archive's split into months
        // (4.0.4) moves no field: a backup holds the archive whole, as before. Nor does 4.13.0's: a backup held no
        // pairs before they moved.
        assertEquals(listOf(ChatMigration.MOVE, ChatArchiveStore.SPLIT, TasksMigration.MOVE, RuntimeSplit.MOVE, NotSameMigration.MOVE), Stores.MOVES, "A new move between stores: apply it to a backup's parts in Backups.upgraded too")
    }

    @Test
    fun `secrets are kept encrypted, and blank removes one`() = runTest {
        val file = File(dir, "secrets.bin")
        val store = SecretStore(file, Reverse)
        store.put(mapOf(Secret.GmailAddress to "me@example.com", Secret.GmailAppPassword to "abcd efgh"))
        assertFalse("abcd efgh" in file.readText())
        val again = SecretStore(file, Reverse)
        assertEquals("abcd efgh", again[Secret.GmailAppPassword])
        assertEquals(setOf(Secret.GmailAddress, Secret.GmailAppPassword), again.present.value)
        again.put(Secret.GmailAppPassword, " ")
        assertNull(SecretStore(file, Reverse)[Secret.GmailAppPassword])
    }

    @Test
    fun `secrets that can't be decrypted read as none`() {
        val file = File(dir, "secrets.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val broken = object : SecretCipher {
            override fun encrypt(plain: ByteArray) = plain
            override fun decrypt(sealed: ByteArray): ByteArray = throw AEADBadTagException()
        }
        val store = SecretStore(file, broken, { AT }, retryWaitMs = 0)
        assertTrue(store.present.value.isEmpty())
        // Told apart from none saved, and a copy set aside before a save can overwrite it.
        assertEquals("secrets.bin.unreadable-20261011-083000", store.problem!!.copy)
        assertTrue(File(dir, "secrets.bin.unreadable-20261011-083000").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        // Left where it is, for a keystore that comes back; found again at the next start, with the
        // same copy, not another.
        assertTrue(file.exists())
        val again = SecretStore(file, broken, { AT + 1000 }, retryWaitMs = 0).problem!!
        assertEquals(store.problem!!.copy, again.copy)
        assertEquals(1, dir.listFiles { f -> f.name.startsWith("secrets.bin.unreadable-") }!!.size)
        // Said till it's on record, once, and not after you've seen it.
        val listed = RuntimeState().withUnreadable(listOf(store.problem!!)).withUnreadable(listOf(again))
        assertEquals(1, listed.unreadable.size)
        val seen = listed.seenUnreadable(listed.unreadable.single())
        assertTrue(seen.withUnreadable(listOf(again)).unreadable.isEmpty())
        assertNull(SecretStore(File(dir, "none.bin"), broken).problem)
    }

    @Test
    fun `a keystore that fails for a moment loses nothing`() = runTest {
        val file = File(dir, "secrets.bin")
        SecretStore(file, Reverse).put(Secret.GmailAppPassword, "abcd efgh")
        // Fails once, then works: read on the second try, nothing set aside, nothing said.
        var calls = 0
        val flaky = object : SecretCipher {
            override fun encrypt(plain: ByteArray) = Reverse.encrypt(plain)
            override fun decrypt(sealed: ByteArray): ByteArray = if (calls++ == 0) throw KeyStoreException("busy") else Reverse.decrypt(sealed)
        }
        val store = SecretStore(file, flaky, retryWaitMs = 0)
        assertEquals("abcd efgh", store[Secret.GmailAppPassword])
        assertNull(store.problem)
        // Failing at every try that start, then back: the file was left, so the next start reads it all.
        val down = object : SecretCipher {
            override fun encrypt(plain: ByteArray) = Reverse.encrypt(plain)
            override fun decrypt(sealed: ByteArray): ByteArray = throw KeyStoreException("down")
        }
        assertTrue(SecretStore(file, down, retryWaitMs = 0).present.value.isEmpty())
        assertEquals("abcd efgh", SecretStore(file, Reverse)[Secret.GmailAppPassword])
    }

    @Test
    fun `a file that can't be read at all, rather than decoded, isn't written over`() {
        // A directory where the file should be: reading it fails, as an I/O error would.
        val file = File(dir, "runtime.json").apply { mkdirs() }
        val store = JsonStore(file, Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS), clock = { AT })
        assertEquals(Settings(), store.value)
        assertTrue(file.isDirectory)
    }

    private companion object {
        /** 11 Oct 2026, 08:30 UTC. */
        val AT = Instant.parse("2026-10-11T08:30:00Z").toEpochMilli()
    }
}
