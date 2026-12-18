package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.tasks.TasksHarness
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Names older releases wrote that must still survive a read and a later save (D-94, D-171). */
class LegacyContractsTest {
    private val dir = Files.createTempDirectory("legacy-contracts").toFile()

    private object Reverse : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(sealed: ByteArray) = sealed.reversedArray()
    }

    @AfterTest
    fun close() {
        dir.deleteRecursively()
    }

    @Test
    fun `updating an unrelated secret keeps the old encrypted entry under the same name`() = runBlocking {
        val file = File(dir, "secrets.bin")
        file.writeBytes(Reverse.encrypt("""{"TotpSecret":"legacy-placeholder"}""".encodeToByteArray()))
        SecretStore(file, Reverse).put(Secret.DeviceToken, "fake-pairing")
        val again = SecretStore(file, Reverse)
        assertEquals("legacy-placeholder", again[Secret.TotpSecret])
        assertEquals("fake-pairing", again[Secret.DeviceToken])
    }

    @Test
    fun `the old pairing marker survives a sync update and stays local`() = runBlocking {
        for (marker in listOf("none", "f".repeat(64))) {
            File(dir, "sync.json").writeText("""{"version":5,"parentCodeSent":"$marker"}""")
            val stores = Stores(dir, Reverse)
            assertFalse(stores.sync.name in Stores.MIRRORED)
            stores.sync.update { it.copy(lastError = "offline") }
            val again = Stores(dir, Reverse).sync.value
            assertEquals("offline", again.lastError)
            assertEquals(marker, again.parentCodeSent)
        }
    }

    @Test
    fun `retired actions do not strand the next command from the same old outbox`() = runBlocking {
        val retired = listOf("ParentCodeSet", "UseParentCode", "ApplyChangeNow", "CancelChange", "SpendFreeTime", "RecordProtection")
        val old = retired.joinToString(",") { """{"id":"old-$it","at":5,"action":{"type":"$it"}}""" }
        val live = """{"id":"keep","at":6,"action":{"type":"SaveOwnTask","sourceId":"example","task":{"title":"Example task"}}}"""
        val finish = """{"id":"finish","at":7,"action":{"type":"FinishOwnTask","taskId":"own:other"}}"""
        File(dir, "outbox.json").writeText("""{"version":1,"commands":[$old,$live,$finish]}""")
        val commands = Stores(dir, Reverse).outbox.value.commands
        assertEquals(listOf("keep", "finish"), commands.map { it.id })
        assertEquals(commands, Stores(dir, Reverse).outbox.value.commands)
        TasksHarness().use { side ->
            // An edit without its original task needs review. It must not prevent the next action replaying at its own time.
            assertEquals(false, side.commands.apply(commands.first()))
            assertTrue(side.stores.tasks.value.tasks.isEmpty())
            assertTrue(side.ownTasks.saveOwnTask("other", OwnTask("Other task")))
            side.commands.apply(commands.last())
            assertEquals(7L, side.stores.tasks.value.tasks.single().doneAt)
        }
    }

    @Test
    fun `an earlier Reply call and debug job name stay readable without advertising a separate job`() {
        File(dir, "model.json").writeText("""{"version":2,"calls":[{"at":123,"job":"Reply","effort":"high","outcome":"used"}]}""")
        val call = Stores(dir, Reverse).model.value.calls.single()
        assertEquals(call, Stores(dir, Reverse).model.value.calls.single())
        assertTrue("Reply" in call.details(ZoneId.of("UTC")))
        val job = ModelEffort.Job.entries.single { it.name.equals(call.job, ignoreCase = true) }
        assertEquals(ModelEffort.Job.Reply, job)
        assertEquals(Duration.ofMinutes(3), ModelEffort.timeout(job))
        val listed = ModelEffort.table().flatMap { it.second.split(", ") }
        assertTrue("the chat" in listed && "drafts of replies" in listed)
        assertFalse("replies" in listed || "Reply" in listed)
    }
}
