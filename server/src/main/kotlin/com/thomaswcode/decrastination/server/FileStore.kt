package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.ports.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLConnection
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Files through the box (D-191, A-15): what your PC, an email or you put there, for the phone, the website or the PC to take. Kept in
 * the data folder's `files/`, never in the database, so Litestream never carries one to R2, nor the nightly file to B2, and no backup
 * holds one. Each is kept a week ([KEPT_MS]), or till it's deleted; past [MAX_TOTAL] in all the oldest go first. Each file is `<id>`, what
 * it is `<id>.json` beside it, written before the file's moved into place, so a file is never there without its name.
 */
class FileStore(private val dir: File, private val clock: WallClock) {
    /** A file as Files lists it: its [id], [name], [size] in bytes, [type], when it came ([at]) and from where ([from]: you, your PC, an email). */
    @Serializable
    data class Kept(val id: String, val name: String, val size: Long, val type: String, val at: Long, val from: String) {
        val file: ChatFile get() = ChatFile(id, name, size, type)
    }

    /** A file past [MAX_FILE], or one whose bytes weren't what it said they'd be. */
    class Refused(why: String) : Exception(why)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val random = SecureRandom()

    /** Every file kept, the newest first. */
    @Synchronized
    fun list(): List<Kept> = dir.listFiles { f -> f.name.endsWith(META) }.orEmpty().mapNotNull(::read).filter { File(dir, it.id).isFile }.sortedByDescending { it.at }

    /** File [id] as it's kept, while it's there. */
    @Synchronized
    fun kept(id: String): Kept? = id.takeIf(ID::matches)?.let { read(File(dir, it + META)) }?.takeIf { File(dir, it.id).isFile }

    /** File [id]'s bytes on disk, while it's there. */
    fun file(id: String): File? = kept(id)?.let { File(dir, it.id) }

    /** How many bytes are kept in all. */
    fun total(): Long = list().sumOf { it.size }

    /**
     * [input] kept as [name], of [type] where it's known (else guessed from its name), from [from]: its [length] said beforehand, and
     * held to. Past [MAX_FILE], or not that length, it's [Refused]. Kept, the oldest go while all of them are past [MAX_TOTAL].
     */
    fun put(name: String, type: String?, from: String, length: Long, input: InputStream): Kept {
        if (length < 0 || length > MAX_FILE) throw Refused("A file is $MAX_FILE_WORDS at most")
        dir.mkdirs()
        val id = newId()
        val part = File(dir, "$id.part")
        try {
            var read = 0L
            part.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    read += n
                    if (read > length) throw Refused("It's longer than it said")
                    out.write(buffer, 0, n)
                }
            }
            if (read != length) throw Refused("It's shorter than it said")
            val clean = cleanName(name)
            val kept = Kept(id, clean, length, type?.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: guess(clean), clock.now(), from)
            synchronized(this) {
                File(dir, id + META).writeText(json.encodeToString(Kept.serializer(), kept))
                Files.move(part.toPath(), File(dir, id).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            trim(keep = id)
            Log.i(Log.TAG, "Files: one kept from $from, ${length / 1024} KB")
            return kept
        } finally {
            part.delete()
        }
    }

    /** File [id] deleted, its name with it. Whether there was one. */
    @Synchronized
    fun delete(id: String): Boolean {
        if (!ID.matches(id)) return false
        val there = File(dir, id).delete()
        File(dir, id + META).delete()
        return there
    }

    /** What's been kept past [KEPT_MS] let go, and what a stop left half-written; what's past [MAX_TOTAL] too. Daily and at each start. */
    @Synchronized
    fun sweep() {
        val now = clock.now()
        dir.listFiles().orEmpty().forEach { f ->
            when {
                f.name.endsWith(".part") && now - f.lastModified() > STALE_PART_MS -> f.delete()
                f.name.endsWith(META) -> read(f)?.let { if (now - it.at > KEPT_MS || !File(dir, it.id).isFile) delete(it.id) } ?: f.delete()
                ID.matches(f.name) && !File(dir, f.name + META).isFile -> f.delete()
            }
        }
        trim(keep = null)
    }

    /** The oldest let go while all that's kept is past [MAX_TOTAL], but [keep], the one just put there. */
    @Synchronized
    private fun trim(keep: String?) {
        val all = list().sortedBy { it.at }.toMutableList()
        var total = all.sumOf { it.size }
        for (oldest in all) {
            if (total <= MAX_TOTAL) break
            if (oldest.id == keep) continue
            delete(oldest.id)
            total -= oldest.size
        }
    }

    private fun read(meta: File): Kept? = try {
        json.decodeFromString(Kept.serializer(), meta.readText())
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun newId(): String {
        val bytes = ByteArray(ID_BYTES)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** A file's id: 20 hex digits, as `LookUp.FILE_ID` reads one. */
        val ID = Regex("""[0-9a-f]{20}""")
        private const val ID_BYTES = 10
        private const val META = ".json"
        private const val BUFFER = 64 * 1024

        /** The plan's figures (Q214's, yours to change): 200 MB a file, 2 GB in all, a week each. */
        const val MAX_FILE = 200L * 1024 * 1024
        const val MAX_FILE_WORDS = "200 MB"
        const val MAX_TOTAL = 2L * 1024 * 1024 * 1024
        const val KEPT_MS = 7 * 24 * 3_600_000L

        /** A file being written that's this old was left by a stop. */
        private const val STALE_PART_MS = 6 * 3_600_000L

        /** Who a file came from. */
        const val FROM_YOU = "you"
        const val FROM_PC = "your PC"
        const val FROM_EMAIL = "an email"

        /** [name] as kept: its folders, and what a file's name can't hold on Windows, taken out; never empty. */
        fun cleanName(name: String): String = name.replace('\\', '/').substringAfterLast('/').replace(Regex("""[\u0000-\u001f<>:"|?*]"""), "_").trim().trim('.').take(200).ifEmpty { "file" }

        /** A type for [name] where none was said. */
        fun guess(name: String): String = URLConnection.guessContentTypeFromName(name) ?: when (name.substringAfterLast('.', "").lowercase()) {
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "pdf" -> "application/pdf"
            "md" -> "text/markdown"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }
}
