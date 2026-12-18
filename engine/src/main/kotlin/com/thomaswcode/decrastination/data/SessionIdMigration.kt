package com.thomaswcode.decrastination.data

/** A timer can be changed only by a button that saw it. The session isn't part of a backup. */
object SessionIdMigration {
    /** A version 6 timer has no ID. [TaskTimer.sessionId] gives it a reproducible one without changing its times. */
    val SESSION = Migration(6) { it }

    /** Two new commands. Keep earlier actions and their IDs intact for the server to replay or report as stale. */
    val OUTBOX = Migration(7) { it }
}
