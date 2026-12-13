package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.ui.Format
import java.time.ZoneId
import kotlinx.serialization.Serializable

/**
 * Files on the box (D-191), as the phone's Files screen and the website's page show them: the newest first, each with where it came
 * from and when it goes, and how much is kept of what's allowed.
 */
@Serializable
data class FilesView(val files: List<FileRow>, val used: String, val about: String)

/** One file: its name and size, where it came from and when ([came]), when it goes ([goes]), and where it's downloaded from. */
@Serializable
data class FileRow(val id: String, val name: String, val size: String, val bytes: Long, val type: String, val from: String, val came: String, val goes: String, val url: String)

object FilesViews {
    /** A file as the server keeps it, for the view: its id, name, size, type, when it came and from where. */
    data class Kept(val id: String, val name: String, val size: Long, val type: String, val at: Long, val from: String)

    /** [kept] at [now], each going [keptMs] after it came; [total] of [max] bytes used. */
    fun of(kept: List<Kept>, total: Long, max: Long, maxFile: Long, keptMs: Long, now: Long, zone: ZoneId): FilesView = FilesView(
        kept.sortedByDescending { it.at }.map { f ->
            FileRow(f.id, f.name, Format.bytes(f.size), f.size, f.type, f.from, Format.at(f.at, now, zone), "kept till " + Format.at(f.at + keptMs, now, zone), ChatViews.FILES + f.id)
        },
        used = "${Format.bytes(total)} of ${Format.bytes(max)} used",
        about = "Files from your PC, your emails and you, kept a week each, or till you delete them. ${Format.bytes(maxFile)} a file at most; past ${Format.bytes(max)} in all, the oldest go first. They're never in a backup.",
    )
}
