package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.Fixtures
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What 7.4.0 adds ([SpeaksMigration]), none of it in a file from before: each store of the shape before it reads with what it held, and nothing new in it. */
class SpeaksMigrationTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(sealed: ByteArray) = sealed
    }

    @Test
    fun `the stores of before read whole, with what they held and none of what's new`() {
        val dir = Files.createTempDirectory("speaks").toFile()
        try {
            Fixtures.file("stores/2026-12-12-7.3.0").listFiles()!!.forEach { it.copyTo(File(dir, it.name)) }
            val stores = Stores(dir, Plain)
            val chat = stores.chat.value
            assertEquals(20, chat.version)
            assertTrue(chat.messages.size > 10 && chat.felix.assessLater.isNotEmpty())
            assertTrue(chat.felix.events.isEmpty() && chat.felix.told.isEmpty() && chat.felix.found.isEmpty())
            assertTrue(chat.messages.flatMap { it.proposals }.all { it.session == null })
            assertEquals(10 to emptyList<String>(), stores.settings.value.let { it.version to it.felixLeaves })
            assertEquals(7 to emptyList<PaceWord>(), stores.log.value.let { it.version to it.paces })
            assertTrue(stores.log.value.completions.isNotEmpty())
            assertEquals(3, stores.model.value.version)
            assertTrue(stores.model.value.days.isEmpty() && stores.model.value.unusual == null && stores.model.value.calls.isNotEmpty())
            val needs = stores.needs.value
            assertEquals(2 to PlaceRead(), needs.version to needs.chats)
            assertTrue(needs.needs.size == 2 && needs.needs.none { it.task || it.know.isNotEmpty() || it.address.isNotEmpty() || it.draft?.say != null })
            assertTrue(stores.problems.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
