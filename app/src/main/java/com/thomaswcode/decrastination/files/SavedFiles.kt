package com.thomaswcode.decrastination.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest

/** A download or backup isn't safely there until the bytes the destination returns match what was sent. */
internal object SavedFiles {
    /** Read at most one byte past [limit] even when the source doesn't say how big it is. */
    fun copy(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total <= limit) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total + 1).toInt())
            if (count == -1) break
            total += count
            if (total <= limit) output.write(buffer, 0, count)
        }
        return total
    }

    /** The caller owns the source and removes the new row if any step fails. */
    fun publish(input: InputStream, size: Long, write: () -> OutputStream?, publish: () -> Int, read: () -> InputStream?) {
        val sent = MessageDigest.getInstance("SHA-256")
        val written = write()?.use { copy(DigestInputStream(input, sent), it, size) }
        if (written != size || publish() != 1) throw IOException("Incomplete file")
        val saved = MessageDigest.getInstance("SHA-256")
        val count = read()?.use { source ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (total <= size) {
                val n = source.read(buffer)
                if (n == -1) break
                saved.update(buffer, 0, n)
                total += n
            }
            total
        }
        if (count != size || !sent.digest().contentEquals(saved.digest())) throw IOException("Could not verify file")
    }

    /** A same-folder move without REPLACE_EXISTING keeps every previous download intact. */
    @Synchronized
    fun download(folder: File, name: String, input: InputStream, size: Long): File {
        val leaf = name.substringAfterLast('/').substringAfterLast('\\').trim('.').ifBlank { "file" }
        val part = File.createTempFile("download-", ".part", folder)
        try {
            publish(input, size, { part.outputStream() }, { 1 }, { part.inputStream() })
            val suffix = leaf.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            var number = 0
            while (true) {
                val candidate = if (number == 0) leaf else "${leaf.removeSuffix(suffix)} ($number)$suffix"
                val file = File(folder, candidate)
                if (file == part) {
                    number++
                    continue
                }
                try {
                    Files.move(part.toPath(), file.toPath())
                    return file
                } catch (_: FileAlreadyExistsException) {
                    number++
                }
            }
        } finally {
            part.delete()
        }
    }
}
