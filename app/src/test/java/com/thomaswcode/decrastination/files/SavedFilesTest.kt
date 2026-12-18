package com.thomaswcode.decrastination.files

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SavedFilesTest {
    @Test
    fun `an interrupted or repeated download never replaces the first`() {
        val dir = Files.createTempDirectory("downloads").toFile()
        try {
            val first = SavedFiles.download(dir, "task.pdf", "one".byteInputStream(), 3)
            assertFailsWith<IOException> { SavedFiles.download(dir, "task.pdf", "tw".byteInputStream(), 3) }
            assertEquals(listOf(first), dir.listFiles()!!.toList())
            val next = SavedFiles.download(dir, "../task.pdf", "two".byteInputStream(), 3)
            assertEquals("task (1).pdf", next.name)
            assertEquals("one", first.readText())
            assertEquals("two", next.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `only a complete published and readable file allows deletion`() {
        fun save(rows: Int, returned: String?, sent: String = "one") {
            SavedFiles.publish(sent.byteInputStream(), 3, { ByteArrayOutputStream() }, { rows }, { returned?.byteInputStream() })
        }
        save(1, "one")
        for (rows in listOf(0, 2)) assertFailsWith<IOException> { save(rows, "one") }
        for (returned in listOf(null, "on", "two", "one!")) assertFailsWith<IOException> { save(1, returned) }
        assertFailsWith<IOException> { save(1, "one", "one!") }
    }

    @Test
    fun `a stream with no size stops one byte past the limit`() {
        val input = ByteArray(80).inputStream()
        val output = ByteArrayOutputStream()
        assertEquals(11L, SavedFiles.copy(input, output, 10))
        assertEquals(69, input.available())
        assertEquals(0, output.size())
        assertEquals(10L, SavedFiles.copy(ByteArray(10).inputStream(), output, 10))
        assertEquals(10, output.size())
    }
}
