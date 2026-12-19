package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.ports.Log
import java.io.IOException

/** [folder], each file it takes noted by its size in bytes ([noted], 6.10.0): B2's key can't list what the bucket holds. */
class NotedFolder(private val folder: BackupService.Folder, private val noted: (Long) -> Unit) : BackupService.Folder by folder {
    override fun write(name: String, text: String): Boolean {
        if (!folder.write(name, text)) return false
        try {
            noted(text.toByteArray().size.toLong())
        } catch (failed: IOException) {
            // A local accounting failure doesn't undo a successful upload.
            Log.w(Log.TAG, "B2 accepted a file but storage totals are incomplete: ${failed::class.simpleName}")
        }
        return true
    }
}
