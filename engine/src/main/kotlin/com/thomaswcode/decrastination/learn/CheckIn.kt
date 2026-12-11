package com.thomaswcode.decrastination.learn

import kotlinx.serialization.Serializable

/** The Sunday check-in (docs/spec/learning.md): five questions, a scale or a line each. */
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
