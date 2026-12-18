package com.thomaswcode.decrastination.files

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.views.FilesView
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Files on the box (D-191), from the phone: what's there, a file sent from the phone, one saved to its Downloads, one deleted. A file
 * goes both ways streamed, never held whole, as one can be 200 MB.
 */
class BoxFiles(private val context: Context, private val graph: AppGraph) {
    /** A file saved: where it went, to open it from, and how it's said. */
    data class Saved(val uri: Uri?, val said: String, val type: String = "application/octet-stream")

    /** What's in Files, or why it couldn't be had. */
    suspend fun list(): Pair<FilesView?, String?> = withContext(Dispatchers.IO) {
        try {
            val connection = open("/api/files", "GET") ?: return@withContext null to UNPAIRED
            connection.use { c ->
                if (c.responseCode != 200) return@withContext null to problem(c)
                JSON.decodeFromString(FilesView.serializer(), c.inputStream.bufferedReader().readText()) to null
            }
        } catch (failed: IOException) {
            Log.w(AppGraph.TAG, "Files couldn't be had: ${failed::class.simpleName}")
            null to UNREACHED
        }
    }

    /** [uri], a file you picked, sent to Files: the file as a message names it, or why it wasn't sent. */
    suspend fun upload(uri: Uri): Pair<ChatFile?, String?> = withContext(Dispatchers.IO) {
        uploads.withPermit {
            try {
                send(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Log.w(AppGraph.TAG, "A file couldn't be sent to Files: ${failed::class.simpleName}")
                null to "It couldn't be read or sent. Check access and try again."
            }
        }
    }

    private fun send(uri: Uri): Pair<ChatFile?, String?> {
        val resolver = context.contentResolver
        var name = "file"
        var size = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        val type = resolver.getType(uri) ?: "application/octet-stream"
        // One whose size isn't said is copied first, as the server's told its length before it's sent.
        val copy = if (size < 0) File.createTempFile("upload", null, context.cacheDir) else null
        try {
            if (copy != null) {
                size = resolver.openInputStream(uri)?.use { input -> copy.outputStream().use { SavedFiles.copy(input, it, MAX_FILE) } }
                    ?: return null to "It couldn't be read."
            }
            if (size > MAX_FILE) return null to "It's over 200 MB, the most Files keeps."
            val input: InputStream = copy?.inputStream() ?: resolver.openInputStream(uri) ?: return null to "It couldn't be read."
            return input.use { data ->
                val connection = open("/api/files?name=" + query(name), "POST") ?: return null to UNPAIRED
                connection.use { c ->
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", type)
                    c.setFixedLengthStreamingMode(size)
                    c.outputStream.use { data.copyTo(it) }
                    if (c.responseCode != 200) return null to problem(c)
                    JSON.decodeFromString(ChatFile.serializer(), c.inputStream.bufferedReader().readText()) to null
                }
            }
        } finally {
            copy?.delete()
        }
    }

    /** File [id], named [name], saved to the phone's Downloads; deleted from Files where [thenDelete], once it's all saved here and not before. */
    suspend fun download(id: String, name: String, bytes: Long, thenDelete: Boolean): Saved = withContext(Dispatchers.IO) {
        val connection = try {
            open("/api/files/$id", "GET")
        } catch (failed: IOException) {
            return@withContext Saved(null, UNREACHED)
        } ?: return@withContext Saved(null, UNPAIRED)
        val saved = try {
            connection.use { c ->
                if (c.responseCode != 200) return@withContext Saved(null, problem(c))
                val type = c.contentType?.substringBefore(';')?.trim() ?: "application/octet-stream"
                if (bytes !in 0..MAX_FILE) throw IOException("Invalid file size")
                c.inputStream.use { save(name, type, it, bytes) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Log.w(AppGraph.TAG, "A file couldn't be saved from Files: ${failed::class.simpleName}")
            return@withContext Saved(null, "It couldn't be saved: try again.")
        }
        if (!thenDelete || saved.uri == null) return@withContext saved
        delete(id)?.let { why -> saved.copy(said = "${saved.said} It's still in Files: ${why.replaceFirstChar { it.lowercase() }}") } ?: saved.copy(said = "${saved.said} Deleted from Files.")
    }

    /** File [id] deleted from Files: null where it went (or was gone already), else why not. */
    suspend fun delete(id: String): String? = withContext(Dispatchers.IO) {
        try {
            val connection = open("/api/files/$id", "DELETE") ?: return@withContext UNPAIRED
            connection.use { c -> if (c.responseCode == 204 || c.responseCode == 404) null else problem(c) }
        } catch (failed: IOException) {
            UNREACHED
        }
    }

    /** [input] saved as [name] in Downloads: through MediaStore, pending till it's whole, so a download cut short leaves nothing there. */
    private fun save(name: String, type: String, input: InputStream, bytes: Long): Saved {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Older Android: the app's own Downloads, which needs no permission.
            val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return Saved(null, "There's nowhere to save it.")
            val file = SavedFiles.download(folder, name, input, bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
            return Saved(uri, "Saved in the app's Downloads as ${file.name}.", type)
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, type)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return Saved(null, "There's nowhere to save it.")
        try {
            SavedFiles.publish(input, bytes,
                write = { resolver.openOutputStream(uri) },
                publish = { resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) },
                read = { resolver.openInputStream(uri) },
            )
        } catch (failed: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw failed
        }
        return Saved(uri, "Saved in Downloads.", type)
    }

    private fun open(path: String, method: String): HttpURLConnection? {
        val token = graph.stores.secrets[Secret.DeviceToken] ?: return null
        val c = URL(graph.stores.sync.value.server + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 20_000
        c.readTimeout = 600_000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty(Protocol.HEADER, Protocol.VERSION.toString())
        return c
    }

    private fun problem(c: HttpURLConnection): String {
        val said = runCatching { c.errorStream?.bufferedReader()?.readText() }.getOrNull()
            ?.let { body -> runCatching { JSON.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull() }
        return when (c.responseCode) {
            401 -> "The server doesn't know this phone: pair it again."
            404 -> "It isn't in Files any more."
            409 -> "The server needs a newer app: install the latest."
            503 -> "The box is asleep: wake it in Settings, Switches."
            else -> said?.let { "$it." } ?: "The server said no (${c.responseCode})."
        }
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
        block(this)
    } finally {
        disconnect()
    }

    private fun query(text: String): String = URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")

    companion object {
        /** Chat and Files share the staging space, even when several documents are picked together. */
        private val uploads = Semaphore(2)

        /** The most a file Files keeps can be, as the server holds to it. */
        const val MAX_FILE = 200L * 1024 * 1024

        private const val UNPAIRED = "Pair this phone with the website first: Files are the box's."
        private const val UNREACHED = "The server can't be reached: try again later."

        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
