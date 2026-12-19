package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.data.Reset

/** What Backup and Reset say: the website's as well as the phone's. */
object BackupPage {
    const val BACK_UP = "Save this file somewhere private. It contains your Felix chat, as much of its archive as fits, memories, notes, reminders, personal tasks, settings, instructions in use, school calendar, log, learning, Claude spending and Gmail receipts. No passwords, keys, WhatsApp history or file contents."
    const val RESTORE = "Import keeps your current Claude switch and monthly cap. If the backup differs, you can review and restore both separately."
    const val RESET = "Resetting WhatsApp messages saves no copy. Other resets keep a copy without WhatsApp history. Restore it from Backup, using Import for a file in Documents. Switch off WhatsApp reading in Settings → Sources first to stop messages returning."
    const val TOO_BIG = "That file is too big to be a backup."

    /** What's to know of a backup as things stand: [leftOut] of the chat's earliest messages, and whether Import could read one. */
    fun fit(leftOut: Int, tooBig: Boolean, refused: String?): String? = when {
        tooBig -> "All the app keeps is more than Import reads (8 MB), even without the chat's earlier messages, so the nightly backup isn't written: one couldn't be restored. The last two weeks' are kept as they are."
        refused != null -> "Import would refuse a backup of what the app keeps now ($refused), so the nightly backup isn't written: one couldn't be restored. The last two weeks' are kept as they are."
        leftOut > 0 -> "The chat's $leftOut earliest messages are left out of the backup, as with them it would be more than Import reads (8 MB). They're still in the chat."
        else -> null
    }

    /** A name keeps its capital: "Reset WhatsApp's messages?". */
    fun resetTitle(what: Reset) = "Reset ${if (what == Reset.Messages) what.title else what.title.replaceFirstChar(Char::lowercase)}?"

    /** What's asked before [what] is reset, with your changes in use, [applied], where they'd go. */
    fun resetAsks(what: Reset, applied: List<Instruction>): String {
        val changes = if (what == Reset.Instructions || what == Reset.Everything) applied.map { it.text.take(80) } else emptyList()
        return "This goes: ${what.takes}." + (if (changes.isNotEmpty()) " Your changes: " + changes.joinToString("; ") { "“$it”" } + "." else "") + when (what) {
            Reset.Messages -> " No recovery copy is saved. WhatsApp keeps the originals."
            Reset.Everything -> " The recovery copy excludes WhatsApp history. Switch off WhatsApp reading in Settings → Sources first to stop messages returning."
            else -> " A recovery copy is saved without WhatsApp history."
        }
    }
}
