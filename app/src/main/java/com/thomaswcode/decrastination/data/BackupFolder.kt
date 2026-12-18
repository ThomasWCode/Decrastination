package com.thomaswcode.decrastination.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import com.thomaswcode.decrastination.files.SavedFiles

/**
 * The phone's `Documents/Decrastination` folder (LR-08, AR-07), through MediaStore: no folder to pick,
 * no permission, nothing to set. The app sees the files it made there without one, and they outlast
 * a clear of its data. Android 10 on ([available]); below it nothing is written there.
 */
object BackupFolder {
    /** Where, on the phone's shared storage. */
    const val PATH = "Documents/Decrastination/"

    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.Q)
    val available: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /**
     * [name] there with [text]. A repeat of the nightly backup leaves the old copy until the new one is verified.
     * A reset's or a switch's copy must have a name of its own.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun write(resolver: ContentResolver, name: String, text: String): Boolean = runCatching { put(resolver, name, text) }.getOrDefault(false)

    @RequiresApi(Build.VERSION_CODES.Q)
    @Synchronized
    private fun put(resolver: ContentResolver, name: String, text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val there = list(resolver).firstOrNull { it.first == name }?.second
        if (there != null && !name.startsWith("decrastination-")) return false
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection(), values) ?: return false
        try {
            SavedFiles.publish(bytes.inputStream(), bytes.size.toLong(),
                write = { resolver.openOutputStream(uri, "w") },
                publish = { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) },
                read = { resolver.openInputStream(uri) },
            )
        } catch (failed: Exception) {
            delete(resolver, uri)
            return false
        }
        // MediaStore gives a second copy a numbered name. Keep the verified bytes even if renaming fails.
        if (there != null) {
            if (there == uri || !delete(resolver, there)) return false
            val rename = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
            if (resolver.update(uri, rename, null, null) != 1) return false
        }
        return list(resolver).any { it.first == name && it.second == uri }
    }

    /** The files the app made there, oldest first: each one's name and where it is. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun list(resolver: ContentResolver): List<Pair<String, Uri>> = runCatching {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        resolver.query(collection(), projection, "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(PATH), "${MediaStore.MediaColumns.DATE_ADDED} ASC")?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(1) to ContentUris.withAppendedId(collection(), c.getLong(0))) }
        }.orEmpty()
    }.getOrDefault(emptyList())

    /** [uri], one of the app's there, deleted. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun delete(resolver: ContentResolver, uri: Uri): Boolean = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun collection(): Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
}

/** [BackupFolder] through the phone's MediaStore, as the backup service writes it. */
class AndroidBackupFolder(private val resolver: ContentResolver) : BackupService.Folder {
    override val available: Boolean get() = BackupFolder.available

    // Each checks it's Android 10 or later itself, as the folder's calls need.
    override fun write(name: String, text: String): Boolean = BackupFolder.available && BackupFolder.write(resolver, name, text)

    override fun names(): List<String> = if (BackupFolder.available) BackupFolder.list(resolver).map { it.first } else emptyList()

    override fun delete(name: String): Boolean = BackupFolder.available && BackupFolder.list(resolver).filter { it.first == name }.all { BackupFolder.delete(resolver, it.second) }
}
