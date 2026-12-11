package com.thomaswcode.decrastination.data

/**
 * What needs you, and drafts (7.2.0, stage 3 of docs/plan_assistant): how you write, for a reply drafted for you (D-179), added to
 * the settings by its default, empty. `needs.json` is new, so has nothing to migrate.
 */
object NeedsMigration {
    /** settings.json from version 6: `mailVoice`, empty at first. */
    val SETTINGS = Migration(6) { it }
}
