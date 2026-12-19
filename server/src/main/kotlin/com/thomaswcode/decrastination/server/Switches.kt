package com.thomaswcode.decrastination.server

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * Two of the switches (D-189, Q210), the box's own: its sleep and R2. Claude's is Settings' (`aiEnabled`). Asleep, the box does
 * its heartbeat and allows switch access, sign-out and stop acknowledgements (Q211). Sleep is in meta, so a restart finds it
 * asleep. Only the host can stop Litestream. Its own timer reads the request and reports the observed state.
 */
class Switches(private val db: Database, dataDir: File) {
    private val r2Off = File(dataDir, R2_OFF)
    private val r2State = File(dataDir, "r2-state")

    /** Whether the box is asleep (Q211). */
    private val sleeping = MutableStateFlow(db.meta(ASLEEP) == ON)
    val asleep: Boolean get() = sleeping.value

    suspend fun awaitWake() { sleeping.first { !it } }

    suspend fun awaitSleep() { sleeping.first { it } }

    /** Whether Litestream's to carry the database to R2: on unless switched off. */
    val r2: Boolean get() = !r2Off.exists()

    /** Publish the switch only once its queue timing and the switch itself have committed together. */
    fun sleep(asleep: Boolean, updateQueue: () -> Unit = {}) {
        db.transaction {
            updateQueue()
            db.setMeta(ASLEEP, if (asleep) ON else OFF)
        }
        sleeping.value = asleep
    }

    /** Request the change, surfacing a failed write or deletion to the caller. */
    fun r2(on: Boolean) {
        if (on) Files.deleteIfExists(r2Off.toPath()) else r2Off.writeText("R2 switched off (D-189).\n")
    }

    /** Last fresh reading from the host. A missing or stale report can't confirm that uploads stopped. */
    fun observed(now: Long): Boolean? {
        val fields = try {
            r2State.readText().trim().split(' ')
        } catch (_: IOException) {
            return null
        }
        val stamp = fields.first().toLongOrNull() ?: return null
        if (fields.size != 2 || now - stamp !in 0 until OBSERVATION_MS) return null
        return when (fields.last()) {
            "on" -> true
            "off" -> false
            else -> null
        }
    }

    fun status(now: Long, requested: Boolean, progress: Long?): String {
        val state = when (observed(now)) {
            true -> "Litestream was running at the last check."
            false -> "Litestream was stopped at the last check."
            null -> "No recent reading from the host."
        }
        val uploads = if (progress == null) "No upload confirmed yet." else "Last confirmed upload ${maxOf(0, now - progress) / 60_000} min ago."
        return "Requested ${if (requested) "on" else "off"}. $state $uploads"
    }

    companion object {
        /** The meta row the box's sleep is kept in. */
        const val ASLEEP = "asleep"

        /** The host checks every minute. Allow a missed turn and a Docker restart. */
        const val OBSERVATION_MS = 3 * 60_000L

        /** The file in the data folder that says R2 is switched off. */
        const val R2_OFF = "r2-off"

        private const val ON = "1"
        private const val OFF = "0"
    }
}
