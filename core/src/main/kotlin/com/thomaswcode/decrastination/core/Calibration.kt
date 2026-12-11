package com.thomaswcode.decrastination.core

import kotlinx.serialization.Serializable

/**
 * What the app has learned about how long things take you (docs/spec/learning.md): the pace, stretching
 * the app's own estimates.
 */
@Serializable
data class Calibration(
    /** `actual / estimate` per kind and class, keyed `Kind|class` (or `Kind|` for the whole kind). */
    val multipliers: Map<String, Double> = emptyMap(),
    /** How many timed pieces each multiplier's key has had (IMP-P2-016), a class's below the bar included: what Stats says it rests on. */
    val timed: Map<String, Int> = emptyMap(),
    /**
     * Learned since 1.8.0, with [timed] kept and its rule for a class's own multiplier: false for one
     * from before, made again under it ([com.thomaswcode.decrastination.learn.Calibrator.upgraded]).
     * Kept, not read from an empty [timed]: a review from your answers alone has none either.
     */
    val counted: Boolean = false,
    /** Seconds a card, per AnkiDroid deck (DX-11), learned from time in AnkiDroid: the deck tasks' minutes go by it. */
    val ankiSecondsPerCard: Map<Long, Double> = emptyMap(),
    /** How many stretches in AnkiDroid each of [ankiSecondsPerCard] rests on. */
    val ankiStretches: Map<Long, Int> = emptyMap(),
    /**
     * Kinds and classes (`Kind|class`) you've had forgotten (LR-06), each with when: their work
     * finished before then teaches nothing, so they start afresh, from the kind's figure.
     */
    val forgotten: Map<String, Long> = emptyMap(),
    /** Learned only from what came after this (LR-08's reset of the calibration): null, from all of the log. */
    val learnFrom: Long? = null,
) {
    fun multiplier(kind: Kind, className: String?): Double =
        multipliers["${kind.name}|${className.orEmpty()}"] ?: multipliers["${kind.name}|"] ?: 1.0

    /**
     * What [task]'s estimate is multiplied by: what's been learned of the app's estimates for its
     * kind and class; your own minutes ([TaskItem.yourMinutes]), and steps you or Felix gave
     * ([TaskItem.yourSteps], D-35), as they are, as you meant them: the pace is for the
     * app's own estimates, and Felix is told it, to allow for it when he sets times.
     */
    fun multiplierFor(task: TaskItem): Double = if (task.yourMinutes || task.yourSteps) 1.0 else multiplier(task.kind, task.className)

    /** What each of [task]'s steps' minutes is multiplied by: [multiplierFor], with its steps scaled to your minutes. */
    fun stepMultiplierFor(task: TaskItem): Double = multiplierFor(task) * task.stepScale

    companion object {
        fun key(kind: Kind, className: String?): String = "${kind.name}|${className.orEmpty()}"
    }
}
