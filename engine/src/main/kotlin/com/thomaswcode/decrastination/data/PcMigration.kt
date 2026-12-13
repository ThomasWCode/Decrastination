package com.thomaswcode.decrastination.data

/**
 * Felix on your PC, and files through the box (7.6.0, stage 5b of docs/plan_assistant; D-190, D-191). What's added starts empty by its
 * default: messages of two new kinds, what a job on your PC asks of you and what it did, and the files a message carries. The chat's
 * version, and its archive's, are raised, so an older build sets a newer file aside rather than misread it.
 */
object PcMigration {
    /** chat.json from version 18. */
    val CHAT = Migration(18) { it }

    /** A month of the chat's archive from version 17, as [CHAT]. */
    val ARCHIVE = Migration(17) { it }
}
