package com.thomaswcode.decrastination.data

/**
 * Work done in its lesson (7.9.0, D-196; docs/plan_v4/data-and-migrations.md §The shapes, release by release): a step read as
 * done in a lesson (`SubStep.inLesson`), your word over it (`Mine.inLesson`), and the two changes that give it (`InLesson`,
 * `Homework`). None of them in a file from before, so nothing to change; every store that holds a task or a change is raised,
 * so an older build sets a newer file aside rather than read it without them. On the JSON.
 */
object LessonMigration {
    /** tasks.json from version 7. */
    val TASKS = Migration(7) { it }

    /** instructions.json from version 8. */
    val INSTRUCTIONS = Migration(8) { it }

    /** chat.json from version 20: a card's task and its changes. */
    val CHAT = Migration(20) { it }

    /** A month of the chat's archive from version 19, as [CHAT]. */
    val ARCHIVE = Migration(19) { it }

    /** outbox.json from version 4: a change still to send. */
    val OUTBOX = Migration(4) { it }
}
