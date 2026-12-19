package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.data.TaskTimer

/** Only the running timer may read a browser or remember what its hidden address bar last showed. */
internal class BrowserChecks(private val running: () -> TaskTimer?) {
    private var session: TaskTimer? = null
    val lastSite = mutableMapOf<String, Focus.Target.Site?>()
    val pipSite = mutableMapOf<String, Focus.Target.Site?>()
    val lookedFor = mutableSetOf<String>()
    val broughtForward = mutableSetOf<String>()

    fun clear() {
        session = null
        lastSite.clear()
        pipSite.clear()
        lookedFor.clear()
        broughtForward.clear()
    }

    fun active(): Boolean {
        val timer = running()
        if (timer?.startedAt != session?.startedAt || timer?.taskId != session?.taskId) {
            clear()
            session = timer
        }
        return timer != null
    }

    fun address(read: () -> String?): String? = if (active()) read() else null
}
