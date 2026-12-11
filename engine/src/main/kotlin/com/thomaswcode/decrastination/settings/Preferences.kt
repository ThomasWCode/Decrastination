package com.thomaswcode.decrastination.settings

import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.data.JsonStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The settings' owner (`settings.json`): every change applied at once, as nothing guards them now that blocking is only a
 * focus session's (A-2). Built like [com.thomaswcode.decrastination.block.Focus]: its store, nothing of Android.
 */
class Preferences(private val settings: JsonStore<Settings>) {
    /** Held while the settings change, so each change finishes before the next reads them. */
    private val changing = Mutex()

    /** The settings in force. */
    val asked: Settings get() = settings.value

    /** The settings changed as [change] says, from those in force. */
    suspend fun change(change: (Settings) -> Settings) = changing.withLock { settings.update(change) }
}
