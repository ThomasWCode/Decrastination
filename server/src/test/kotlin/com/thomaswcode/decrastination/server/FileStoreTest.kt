package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.FixedClock
import java.io.File
import java.io.IOException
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
    fun `two sweeps preserve both halves when metadata cannot be decoded`() {
        val saved = put("test.txt", "one")
        val meta = File(dir, saved.id + ".json")
        val original = meta.readText()
        meta.writeText("{")
        repeat(2) { files.sweep() }
        assertTrue(meta.exists())
        assertEquals("one", File(dir, saved.id).readText())
        assertNull(files.kept(saved.id))
        assertEquals(3L, files.total())
        meta.writeText(original)
        files.sweep()
        assertEquals(saved, files.kept(saved.id))
    }

    @Test
    fun `a transient read fault leaves the body and its metadata for retry`() {
        val saved = put("one.txt", "abc")
        var failing = true
        val retry = FileStore(dir, clock) { file -> if (failing) throw IOException("temporary") else file.readText() }
        retry.sweep()
        assertTrue(retry.contents().warning != null)
        assertEquals(3L, retry.total())
        failing = false
        assertEquals(saved, retry.kept(saved.id))
        assertNull(retry.contents().warning)
    }

    @Test
    fun `unknown lengths can block an upload but cannot evict a verified file`() {
        val saved = put("first.txt", "one")
        val others = List(11) { put("other.txt", "two") }
        val retry = FileStore(dir, clock, sizeOf = { file ->
            if (file.name != saved.id) throw IOException("unavailable")
            file.length()
        })
        assertTrue(retry.total() > FileStore.MAX_TOTAL)
        retry.sweep()
        assertFailsWith<FileStore.Refused> { retry.put("new", null, FileStore.FROM_YOU, 1, "x".byteInputStream()) }
        assertEquals(saved, files.kept(saved.id))
        assertTrue(others.all { files.kept(it.id) == it })
        assertNull(files.contents().warning)
    }

    @Test
    fun `a mismatched id cannot redirect expiry at another file`() {
        val first = put("first.txt", "one")
        clock.time += FileStore.KEPT_MS
        val second = put("second.txt", "two")
        val meta = File(dir, first.id + ".json")
        meta.writeText(meta.readText().replace(first.id, second.id))
        clock.time++
        files.sweep()
        assertNull(files.kept(first.id))
        assertEquals(second, files.kept(second.id))
        assertEquals(6L, files.total())
    }

    @Test
    fun `a week on it expires and an orphan gets a grace period`() {
        val old = put("old.txt", "old")
        clock.time += FileStore.KEPT_MS - 1_000
        val young = put("young.txt", "young")
        val orphan = File(dir, "0a1b2c3d4e5f6a7b8c9d")
        orphan.writeText("no name beside it")
        assertTrue(orphan.setLastModified(clock.now()))
        val part = File(dir, "upload.part")
        part.writeText("incomplete")
        assertTrue(part.setLastModified(clock.now() - 7 * 3_600_000L))
        clock.time += 2_000
        files.sweep()
        assertNull(files.kept(old.id))
        assertEquals(listOf(young.id), files.list().map { it.id })
        assertTrue(orphan.exists())
        assertFalse(part.exists())
        clock.time += FileStore.KEPT_MS
        files.sweep()
        assertFalse(orphan.exists())
    }
}
