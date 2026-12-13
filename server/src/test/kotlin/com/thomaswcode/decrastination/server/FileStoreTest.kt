package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.FixedClock
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Files on the box (D-191): kept whole under an id with its name beside it, held to the length it said, and let go after a week. */
class FileStoreTest {
    private val dir: File = Files.createTempDirectory("files").toFile()
    private val clock = FixedClock(1_000_000L)
    private val files = FileStore(dir, clock)

    @AfterTest
    fun close() {
        dir.deleteRecursively()
    }

    private fun put(name: String, text: String, from: String = FileStore.FROM_YOU, type: String? = null) =
        files.put(name, type, from, text.length.toLong(), text.byteInputStream())

    @Test
    fun `a file is kept under its id with its name and type, listed the newest first, and deleted`() {
        val first = put("notes.txt", "hello")
        clock.time += 1_000
        val second = put("C:\\Users\\someone\\Desktop\\lab: final?.docx", "words", FileStore.FROM_PC)
        assertTrue(FileStore.ID.matches(first.id))
        assertEquals("text/plain", first.type)
        assertEquals("lab_ final_.docx", second.name)
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", second.type)
        assertEquals(listOf(second.id, first.id), files.list().map { it.id })
        assertEquals(10, files.total())
        assertEquals("hello", files.file(first.id)!!.readText())
        assertTrue(files.delete(first.id))
        assertFalse(files.delete(first.id))
        assertNull(files.kept(first.id))
        assertNull(files.kept("../$second"), "an id is only ever one")
    }

    @Test
    fun `one past the most, or not the length it said, is refused and nothing's left of it`() {
        assertFailsWith<FileStore.Refused> { files.put("big.bin", null, FileStore.FROM_YOU, FileStore.MAX_FILE + 1, "x".byteInputStream()) }
        assertFailsWith<FileStore.Refused> { files.put("short.txt", null, FileStore.FROM_YOU, 10, "abc".byteInputStream()) }
        assertFailsWith<FileStore.Refused> { files.put("long.txt", null, FileStore.FROM_YOU, 2, "abc".byteInputStream()) }
        assertTrue(files.list().isEmpty())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a week on it's let go, and what lost its name or its bytes with it`() {
        val old = put("old.txt", "old")
        clock.time += FileStore.KEPT_MS - 1_000
        val young = put("young.txt", "young")
        File(dir, "0a1b2c3d4e5f6a7b8c9d").writeText("no name beside it")
        clock.time += 2_000
        files.sweep()
        assertNull(files.kept(old.id))
        assertEquals(listOf(young.id), files.list().map { it.id })
        assertFalse(File(dir, "0a1b2c3d4e5f6a7b8c9d").exists())
    }
}
