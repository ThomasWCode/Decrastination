package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.SettingsLimits
import kotlinx.serialization.Serializable

/** The two settings restored only with a separate decision (D-200). A null cap explicitly means no cap. */
@Serializable
data class SpendingControls(val claude: Boolean, val capUsd: Int?) {
    constructor(settings: Settings) : this(settings.aiEnabled, settings.aiMonthlyCapUsd)

    fun applyTo(settings: Settings) = settings.copy(aiEnabled = claude, aiMonthlyCapUsd = capUsd)

    fun describe() = "Claude " + (if (claude) "on" else "off") + (capUsd?.let { ", monthly cap USD $it" } ?: ", no monthly cap")
}

/** The preview also guards against applying an old choice over newer settings. */
@Serializable
data class RestoreControls(val current: SpendingControls, val saved: SpendingControls) {
    fun problem(settings: Settings): String? = when {
        current != SpendingControls(settings) -> "The controls changed since the preview. Check them in Settings."
        saved.capUsd != null && saved.capUsd !in SettingsLimits.CAP_USD -> "That spending cap is out of range."
        else -> null
    }
}

/** An import's result and, when the spending controls differ, a separate offer to restore them. */
@Serializable
data class ImportResult(val done: Boolean, val said: String?, val controls: RestoreControls? = null)
