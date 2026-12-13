package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.Fixtures
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What 7.6.0 adds ([PcMigration]), none of it in a file from before: the chat and its archive read with what they held, and no files, asks or steps. */
class PcMigrationTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(sealed: ByteArray) = sealed
    }

    @Test
    fun `the chat of before reads whole, with what it held and none of what's new`() {
        val dir = Files.createTempDirectory("pc").toFile()
        try {
            Fixtures.file("stores/2026-12-13-7.4.0").listFiles()!!.forEach { it.copyTo(File(dir, it.name)) }
            val stores = Stores(dir, Plain)
            val chat = stores.chat.value
            assertEquals(19, chat.version)
            assertEquals(31, chat.messages.size)
            assertTrue(chat.messages.all { it.files.isEmpty() && it.ask == null && it.steps.isEmpty() })
            val archived = stores.chatArchive.value.messages
            assertTrue(archived.isNotEmpty() && archived.all { it.files.isEmpty() && it.ask == null && it.steps.isEmpty() })
            assertTrue(stores.problems.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
