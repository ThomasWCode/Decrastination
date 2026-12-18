package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.BackupService
import java.time.Instant

/** The scheduled copy alone. Reset uploads share its bucket, but never acknowledge a night's backup. */
internal class NightlyWatch(
    private val db: Database,
    private val clock: WallClock,
    private val enabled: Boolean,
    private val configured: Boolean,
    /** Earlier servers also recorded accepted nightly writes in their own runtime, never a reset upload. */
    private val previous: Long? = null,
) {
    enum class Status { Disabled, Missing, Waiting, Failed, Accepted }

    val accepted: Long? get() = db.meta("nightly-accepted")?.toLongOrNull() ?: previous
    private val pending: Long? get() = db.meta("nightly-pending")?.toLongOrNull()

    val status: Status
        get() = when {
            !enabled -> Status.Disabled
            !configured -> Status.Missing
            pending != null -> Status.Failed
            accepted != null -> Status.Accepted
            else -> Status.Waiting
        }

    /** Keep the oldest missed deadline across retries and midnight. An early catch-up uses today's dated file. */
    private fun outstanding(now: Long): Long? {
        if (!enabled) return null
        pending?.let { return it }
        val zone = clock.zone()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val last = accepted
        if (last != null && last <= now && Instant.ofEpochMilli(last).atZone(zone).toLocalDate() == today) return null
        val tonight = today.atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
        if (last != null && last < today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) {
            return today.minusDays(1).atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
        }
        return tonight.takeIf { now >= it }
    }

    fun due(now: Long): Boolean = outstanding(now) != null

    /** The normal retry gets an hour before the heartbeat reports a missed window. */
    fun overdue(now: Long): Boolean = outstanding(now)?.let { now - it >= 60 * 60_000L } == true

    suspend fun send(write: suspend () -> BackupService.Nightly) {
        check(enabled) { "Nightly backups disabled" }
        val now = clock.now()
        db.setMeta("nightly-pending", (outstanding(now) ?: now).toString())
        check(configured) { "Missing B2 destination" }
        val written = write()
        check(written == BackupService.Nightly.Written) { "The nightly file wasn't written: $written" }
        db.transaction {
            db.setMeta("nightly-accepted", clock.now().toString())
            db.setMeta("nightly-pending", "")
        }
    }
}
