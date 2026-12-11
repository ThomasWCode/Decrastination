package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.core.ChatAction
import com.thomaswcode.decrastination.core.ChatActs
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.ChatState
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.TaskPhoto
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.enrich.Called
import com.thomaswcode.decrastination.enrich.ModelCalls
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.ModelHold
import com.thomaswcode.decrastination.enrich.PhotoTaskReader
import com.thomaswcode.decrastination.enrich.PhotoTasks
import com.thomaswcode.decrastination.enrich.Profile
import com.thomaswcode.decrastination.ports.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Photos (docs/plan_v4/architecture.md §The rules): a photo of a task's work
 * kept with it and read with it (AI-23, [attachPhoto]); a photo of homework read into tasks of your own
 * (NF-01, [readPhotoOf]); a chat's photos kept while their messages need them; and the photos no task holds
 * let go ([sweepPhotos]). Built like [Focus]: its stores, the clock, the gateway, its folder and small callbacks.
 */
class Photos(
    private val tasks: JsonStore<TaskState>,
    private val settings: JsonStore<Settings>,
    /** The chat, read for a deleted task its Undo can still bring back, photo and all. */
    private val chat: JsonStore<ChatState>,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    private val gateway: ModelGateway,
    /** Where tasks' photos are kept (AI-23): the app's own files, one a task. */
    private val photos: File,
    /** A photo as the JPEG the model's sent, the right way up and no bigger than it reads; null where it can't be made. */
    private val shrink: (File) -> ByteArray?,
    /** Who the student is, as each call sends it (AI-05). */
    private val profile: () -> Profile.Block,
    /** A photo kept with its task ([keep]), or, once the two keep in step by commands, sent as one, its file this phone's. */
    private val keeping: (suspend (taskId: String, photo: TaskPhoto) -> Unit)? = null,
    /**
     * A photo of homework read by the server, once the two keep in step by commands, as Claude's the server's to ask then (D-142):
     * what it read, or why not; null while this phone asks Claude itself.
     */
    private val readByServer: suspend (ByteArray) -> Pair<PhotoTasks.Reading?, String?>? = { null },
    /** Where a task's photo is kept: its own file here, or, on the server, its copy in [photos] by its hash (D-148). */
    private val fileOf: (TaskPhoto) -> File = { File(it.path) },
    /** [taskId] read again with its photo, where it's one the model reads ([com.thomaswcode.decrastination.enrich.Readings.enrichNow]). */
    private val read: suspend (taskId: String) -> Unit,
) {
    /**
     * [jpeg], a photo of [taskId]'s work (AI-23), kept with it (in place of one before) and read
     * with it: its reading redone now, where it's one the model reads.
     */
    suspend fun attachPhoto(taskId: String, jpeg: ByteArray) {
        val file = File(photos, taskId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".jpg")
        withContext(Dispatchers.IO) {
            photos.mkdirs()
            file.writeBytes(jpeg)
        }
        val photo = TaskPhoto(file.path, hashOf(jpeg), clock.now())
        val send = keeping
        if (send != null) send(taskId, photo) else keep(taskId, photo)
        scope.launch { runCatching { read(taskId) }.onFailure { Log.w(Log.TAG, "Reading a task with its photo failed", it) } }
    }

    /** [photo] kept with [taskId], in place of one before ([com.thomaswcode.decrastination.sync.protocol.AttachPhoto]); none, the one it had taken back. */
    suspend fun keep(taskId: String, photo: TaskPhoto?) {
        tasks.update { s -> s.copy(tasks = s.tasks.map { if (it.id == taskId) it.copy(photo = photo) else it }) }
    }

    /** [jpeg] read into tasks of your own to check (NF-01): the reading, or why there's none. */
    suspend fun readPhotoTasks(jpeg: ByteArray): Pair<PhotoTasks.Reading?, String?> {
        readByServer(jpeg)?.let { return it }
        val reader = gateway.client(ModelEffort.Job.PhotoToTask)?.let { PhotoTaskReader(it, profile = profile()) } ?: return null to "Claude is off: add it with New task."
        val now = clock.now()
        return when (val called = gateway.call(interactive = true, record = ModelCalls.OnRecord(ModelEffort.Job.PhotoToTask, "a photo of homework") { r: PhotoTaskReader.Result -> r.usage to ModelCalls.outcome(r.refused, r.reading == null) }, cost = { r: PhotoTaskReader.Result -> r.costUsd to r.refused }) { reader.read(jpeg, now, clock.zone()) }) {
            is Called.Held -> null to "Claude can't be asked now: add it with New task."
            is Called.Failed -> null to "The photo couldn't be read (${called.error.message ?: "no connection"})."
            is Called.Answered -> called.value.reading?.let { it to null } ?: (null to if (called.value.refused) "Claude declined to read it." else "Claude couldn't read the photo: try a clearer one.")
        }
    }

    /**
     * A photo of homework read into tasks (NF-01): held here, not by a screen, so turning the phone or
     * leaving Work while the paid call runs loses nothing. [busy] while it's read; then what it read,
     * with the photo for the tasks made from it, or why not.
     */
    class PhotoReading(val busy: Boolean, val reading: PhotoTasks.Reading? = null, val jpeg: ByteArray? = null, val why: String? = null)

    /** The photo of homework being read, or read and not yet seen through (NF-01). */
    val photoReading = MutableStateFlow<PhotoReading?>(null)

    /** [file], a photo of homework just taken, read into tasks in the app's scope (NF-01), [photoReading] saying how it goes; the file let go. */
    fun readPhotoOf(file: File) {
        if (photoReading.value?.busy == true) return
        photoReading.value = PhotoReading(busy = true)
        scope.launch {
            val done = runCatching {
                val jpeg = withContext(Dispatchers.IO) { shrink(file) }
                if (jpeg == null) {
                    PhotoReading(busy = false, why = "Couldn't read the photo.")
                } else {
                    val (got, why) = readPhotoTasks(jpeg)
                    PhotoReading(busy = false, reading = got, jpeg = jpeg.takeIf { got != null }, why = why)
                }
            }.getOrElse { PhotoReading(busy = false, why = "The photo couldn't be read (${it.message ?: "no connection"}).") }
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            photoReading.value = done
        }
    }

    /** Where a photo sent with a message of yours is kept (6.8.0), by its hash; a name no photo has where the hash isn't one's shape. */
    fun chatPhotoFile(hash: String): File = File(photos, "chat-${hash.takeIf(HASH::matches) ?: "-"}.jpg")

    /** A chat photo's bytes, while its file's here. */
    fun chatPhoto(hash: String): ByteArray? = runCatching { chatPhotoFile(hash).takeIf { it.isFile }?.readBytes() }.getOrNull()

    /**
     * [jpeg], a photo for a message of yours, kept by its [hash] (6.8.0), written whole under a name of its own first, so a call
     * never sends half of one: whether it was, not where the hash isn't the photo's.
     */
    fun keepChatPhoto(hash: String, jpeg: ByteArray): Boolean {
        if (hashOf(jpeg) != hash) return false
        photos.mkdirs()
        val part = File.createTempFile("chat", ".part", photos)
        try {
            part.writeBytes(jpeg)
            Files.move(part.toPath(), chatPhotoFile(hash).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            part.delete()
        }
        return true
    }

    /**
     * [jpeg], the chat photo [hash], kept as [taskId]'s photo of the work (AI-23) at Felix's word (6.8.0): a copy of its own, so the
     * chat's letting go of it takes nothing from the task, and the task read again with it. Where it's kept is as a task's photo is
     * here, by its hash on the server; on the phone by the task and the hash, so the photo it replaces is still there for its Undo.
     */
    suspend fun keepFromChat(taskId: String, hash: String, jpeg: ByteArray): TaskPhoto {
        val photo = TaskPhoto(File(photos, taskId.replace(Regex("[^A-Za-z0-9._-]"), "_") + "-$hash.jpg").path, hash, clock.now())
        withContext(Dispatchers.IO) {
            photos.mkdirs()
            fileOf(photo).writeBytes(jpeg)
        }
        keep(taskId, photo)
        scope.launch { runCatching { read(taskId) }.onFailure { Log.w(Log.TAG, "Reading a task with its photo failed", it) } }
        return photo
    }

    /** The chat photos a sweep saw named, so one whose message has gone since (taken back, the chat cleared) goes at once (6.8.0). */
    private val chatNamed = HashSet<String>()

    /**
     * The photos no task holds any more let go (AI-23): a task done and gone takes its photo with it. On the server, none kept since
     * [keptBefore] goes, as a phone's photo comes ahead of the command that keeps it, which may come later (D-148). A chat photo's
     * file is held while its message needs it ([ChatPhoto.live]), and goes once it doesn't, at once (6.8.0).
     */
    fun sweepPhotos(keptBefore: Long = Long.MAX_VALUE) {
        // A task the chat deleted keeps its photo while its Undo can bring it back: no other act's, nor one made again since.
        val messages = chat.value.messages
        val undoable = messages.flatMap { m ->
            m.acts.filter { it.action?.type in UNDOES_PHOTO && ChatActs.canUndo(it, tasks.value.tasks, settings.value, messages) }
                .mapNotNull { it.was?.photo }
        }
        // By name, as where a photo's kept is the phone's path here and its hash on the server.
        // A chat photo's while its message needs it (6.8.0); one named by none now that was at the last sweep goes at once, not after the
        // grace a file nothing's named yet is given.
        val now = clock.now()
        val named = messages.flatMap { m -> m.photos.map { it.hash } }.toSet()
        val live = messages.flatMap { m -> m.photos.filter { it.live(m, now) }.map { it.hash } }.toSet()
        val done = synchronized(chatNamed) {
            ((named - live) + (chatNamed - named)).also {
                chatNamed.clear()
                chatNamed += named
            }
        }.mapTo(HashSet()) { chatPhotoFile(it).name }
        val held = (tasks.value.tasks.mapNotNull { it.photo } + undoable).mapTo(HashSet()) { fileOf(it).name } + live.map { chatPhotoFile(it).name }
        photos.listFiles()?.filter { it.name !in held && (it.lastModified() < keptBefore || it.name in done) }?.forEach { it.delete() }
    }

    companion object {
        /**
         * What of [messages]' photos a sweep goes by (6.8.0): each, and whether its message is answered. A sweep's set off as it changes:
         * a photo sent, answered, taken back, or the chat cleared; a kept one's fortnight is the daily sweep's.
         */
        fun chatPhotos(messages: List<ChatMessage>): List<String> = messages.flatMap { m -> m.photos.map { "${it.hash}:${it.kept}:${m.answeredAt != null}" } }

        /** The chat's actions whose Undo puts back a task's photo as it was: its photo's file is held while it can. */
        private val UNDOES_PHOTO = setOf(ChatAction.Type.Delete, ChatAction.Type.KeepPhoto)

        /** The longest side a photo is sent to Claude at, shrunk to it first: the most it reads, so any more is sent for nothing. */
        const val MAX_SIDE = 1568

        /** A task's photo's fingerprint ([TaskPhoto.hash]): SHA-256's first 8 bytes, in hex, the name the server keeps its copy by. */
        fun hashOf(jpeg: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(jpeg).take(8).joinToString("") { "%02x".format(it) }

        /** A [hashOf]'s shape: nothing else names a file on the server. */
        val HASH = Regex("[0-9a-f]{16}")
    }
}
