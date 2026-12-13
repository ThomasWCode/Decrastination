package com.thomaswcode.decrastination.data

/**
 * The dates found in your mail (7.10.1, D-198; docs/plan_v4/data-and-migrations.md §The shapes, release by release):
 * `NeedsState.dates`. None in a file from before, so nothing to change; the store is raised, so an older build sets a newer
 * file aside rather than read it without them. On the JSON.
 */
object MailDatesMigration {
    /** needs.json from version 2. */
    val NEEDS = Migration(2) { it }
}
