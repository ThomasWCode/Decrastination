package com.thomaswcode.decrastination.data

/**
 * When the Teams sync put off was offered (D-169; docs/plan_v4/data-and-migrations.md §The shapes, release by
 * release, 6.15.1). On the JSON.
 */
object TeamsDelayMigration {
    /** runtime.json from version 5: not known for one put off in a file from before, which comes as it would have. Nothing to change. */
    val RUNTIME = Migration(5) { it }
}
