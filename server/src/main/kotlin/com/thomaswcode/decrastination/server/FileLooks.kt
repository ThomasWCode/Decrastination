package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.files.FileRead
import com.thomaswcode.decrastination.felix.Attached
import com.thomaswcode.decrastination.felix.LookUp
import com.thomaswcode.decrastination.felix.Put
import com.thomaswcode.decrastination.felix.ReachText
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sources.SourceUnavailable
import com.thomaswcode.decrastination.sources.gmail.MailReader
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Felix's looks at Files (D-191): a file read when you ask him to, its words or, for a PDF or a picture, the file itself sent with his
 * next round; and an email's attachments put in Files, read over the server's own Gmail sign-in, read-only.
 */
class FileLooks(private val files: FileStore, private val reader: MailReader) {
    /** File [look] as he's told it: its words, that it's sent with this round, or why it can't be read. */
    suspend fun look(look: LookUp.File): String = withContext(Dispatchers.IO) {
        val kept = files.kept(look.id) ?: return@withContext ReachText.fileNot(look.id, null, "it isn't in Files any more")
        if (kept.size > MAX_READ) return@withContext ReachText.fileNot(look.id, kept.name, "it's more than 20 MB")
        when (val read = FileRead.read(kept.name, kept.type, readBytes(look.id) ?: return@withContext ReachText.fileNot(look.id, kept.name, "it isn't in Files any more"))) {
            is FileRead.Read.Text -> ReachText.file(kept.name, read.text, read.cut)
            is FileRead.Read.Pdf -> ReachText.fileAttached(kept.name, pdf = true)
            is FileRead.Read.Image -> ReachText.fileAttached(kept.name, pdf = false)
            is FileRead.Read.Not -> ReachText.fileNot(look.id, kept.name, read.why)
        }
    }

    /** File [id] as his next round sends it, a PDF or a picture; null for any other, or one gone. */
    suspend fun attached(id: String): Attached? = withContext(Dispatchers.IO) {
        val kept = files.kept(id) ?: return@withContext null
        when (val read = FileRead.read(kept.name, kept.type, readBytes(id) ?: return@withContext null)) {
            is FileRead.Read.Pdf -> Attached(id, kept.name, pdf = true, read.bytes)
            is FileRead.Read.Image -> Attached(id, kept.name, pdf = false, read.bytes, read.mediaType)
            else -> null
        }
    }

    /** The conversation [look] names, its attachments put in Files, from an email: what he's told of them, and the files. */
    suspend fun put(look: LookUp.Attachments): Put = try {
        val found = reader.attachments(look.threadId) ?: return Put("The email conversation ${look.threadId} isn't in their Gmail.", emptyList())
        val put = withContext(Dispatchers.IO) { found.files.map { f -> files.put(f.name, f.type, FileStore.FROM_EMAIL, f.bytes.size.toLong(), f.bytes.inputStream()).file } }
        Put(ReachText.attachments(look.threadId, put, found.left), put)
    } catch (unavailable: SourceUnavailable) {
        Put(ReachText.failed(look, unavailable.message.orEmpty()), emptyList())
    } catch (refused: FileStore.Refused) {
        Put(ReachText.failed(look, refused.message.orEmpty()), emptyList())
    } catch (failed: IOException) {
        Log.w(Log.TAG, "An email's attachments couldn't be put in Files: ${failed::class.simpleName}")
        Put(ReachText.failed(look, "Gmail couldn't be read"), emptyList())
    }

    /** File [id]'s bytes, up to what any reading takes: one bigger than that is as good as gone here. */
    private fun readBytes(id: String): ByteArray? = files.file(id)?.takeIf { it.length() <= MAX_READ }?.readBytes()

    private companion object {
        /** The most read of a file to look at it: past a PDF's limit, it couldn't be sent anyway. */
        const val MAX_READ = FileRead.MAX_PDF
    }
}
