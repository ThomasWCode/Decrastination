package com.thomaswcode.decrastination.server

import java.io.File

/**
 * Two of the switches (D-189, Q210), the box's own: its sleep and R2. Claude's is Settings' (`aiEnabled`). Asleep, the box does
 * nothing but its heartbeat and refuses all but the switches (Q211); it's kept in the database's meta, so a restart finds it
 * asleep. R2's is a file in the data folder, as only the host can stop Litestream: the box's update script reads it each run
 * and keeps Litestream stopped while it's there (deploy/decrastination-update.sh).
 */
class Switches(private val db: Database, dataDir: File) {
    private val r2Off = File(dataDir, R2_OFF)

    /** Whether the box is asleep (Q211). */
    @Volatile
    var asleep: Boolean = db.meta(ASLEEP) == ON
        private set

    /** Whether Litestream's to carry the database to R2: on unless switched off. */
    val r2: Boolean get() = !r2Off.exists()

    /** The box put to sleep, or woken. */
    fun sleep(asleep: Boolean) {
        db.setMeta(ASLEEP, if (asleep) ON else OFF)
        this.asleep = asleep
    }

    /** R2 switched on or off: Litestream started or stopped at the update script's next run, within its three minutes. */
    fun r2(on: Boolean) {
        if (on) r2Off.delete() else r2Off.writeText("R2 switched off (D-189): the update script keeps Litestream stopped while this file is here.\n")
    }

    companion object {
        /** The meta row the box's sleep is kept in. */
        const val ASLEEP = "asleep"

        /** The file in the data folder that says R2 is switched off: the update script's to read. */
        const val R2_OFF = "r2-off"

        private const val ON = "1"
        private const val OFF = "0"
    }
}
