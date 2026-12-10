package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.learn.AnkiReading
import kotlinx.serialization.Serializable

/** What the Anki watch keeps as AnkiDroid is used (NF-03). Kept in `anki.json`. */
@Serializable
data class AnkiState(
    /** The decks' counts read as AnkiDroid came and went (NF-03): the last [com.thomaswcode.decrastination.learn.AnkiProgress.KEEP]. */
    val ankiReadings: List<AnkiReading> = emptyList(),
    /** Since when AnkiDroid has been in front, read coming in; null when it isn't. */
    val ankiFrontSince: Long? = null,
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 2,
)
