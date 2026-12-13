package com.thomaswcode.decrastination.data

/**
 * Felix's tools, what he speaks up about, and the pace from your word (7.4.0, stage 5 of docs/plan_assistant). What's added starts
 * empty by its default: messages of three new kinds, a session offered on a card, what's waiting for him to speak up about and what
 * he's been told of (D-184, D-185); who he leaves alone, in the settings; what you said of your pace, in the log (D-186); a chat's
 * items and how the chats were last read (D-183), and what a draft's to say (D-182); and what each day's calls cost (D-188). Each
 * store's version is raised, so an older build sets a newer file aside rather than misread it.
 */
object SpeaksMigration {
    /** chat.json from version 17. */
    val CHAT = Migration(17) { it }

    /** A month of the chat's archive from version 16, as [CHAT]. */
    val ARCHIVE = Migration(16) { it }

    /** settings.json from version 7. */
    val SETTINGS = Migration(7) { it }

    /** log.json from version 6. */
    val LOG = Migration(6) { it }

    /** needs.json from version 1. */
    val NEEDS = Migration(1) { it }

    /** model.json from version 2. */
    val MODEL = Migration(2) { it }
}
