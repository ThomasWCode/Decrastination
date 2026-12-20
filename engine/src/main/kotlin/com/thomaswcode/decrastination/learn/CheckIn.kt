package com.thomaswcode.decrastination.learn

import kotlinx.serialization.Serializable

/** A completed Sunday check-in saved before D-203. */
@Serializable
data class CheckIn(
    /** The Monday of the week it's about. */
    val weekOf: String,
    val at: Long,
    /** How the week felt, 1 (badly) to 5 (well). */
    val feel: Int,
    val avoided: String,
    val inTheWay: String,
    val change: String,
    val energy: String,
)
