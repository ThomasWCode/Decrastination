package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.core.Calibration
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.data.ActivityLog
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.PaceWord
import java.util.Locale
import kotlin.math.abs

/**
 * What the app learns of your pace (docs/spec/learning.md): from your answers to "how was it?", worked out afresh
 * from the activity log each time, so there's no hidden state to drift: replaying the same log gives the same
 * calibration. Every value is bounded. Minutes worked teach nothing: the timer's are your word you're on it, not a
 * measure (D-112, A-13 of docs/plan_assistant).
 */
object Calibrator {
    const val MIN_MULTIPLIER = 0.5
    const val MAX_MULTIPLIER = 3.0

    /**
     * Timed pieces a class needs before its own multiplier is used (IMP-P2-016, D-70): until
     * then its kind's, so one long evening can't set a new class's figure.
     */
    const val MIN_CLASS_TIMED = 3

    /** A self-assessment nudges the multiplier by this much. */
    private const val NUDGE = 0.10

    const val HARDER = "harder"
    const val AS_EXPECTED = "as expected"
    const val EASIER = "easier"

    /** The calibration the log teaches, and what changed from [previous], in words. */
    data class Learned(val calibration: Calibration, val changes: List<String>)

    /** Of [paces], what you've said of your pace (D-186), those [calibration] hasn't been told to forget, as [remembered]. */
    fun rememberedPaces(paces: List<PaceWord>, calibration: Calibration): List<PaceWord> = paces.filterNot { p ->
        calibration.learnFrom?.let { p.at < it } == true || calibration.forgotten[Calibration.key(p.kind, p.className)]?.let { p.at < it } == true
    }

    /** Of [completions], those [calibration] hasn't been told to forget (LR-06): a kind or class's from before it was. */
    fun remembered(completions: List<CompletionRecord>, calibration: Calibration): List<CompletionRecord> =
        completions.filterNot { r ->
            calibration.learnFrom?.let { r.doneAt < it } == true || calibration.forgotten[Calibration.key(r.kind, r.className)]?.let { r.doneAt < it } == true
        }

    fun learn(whole: ActivityLog, previous: Calibration): Learned {
        // What came before a reset of the calibration (LR-08) teaches nothing.
        val completions = remembered(whole.completions, previous)
        val next = Calibration(
            multipliers = multipliers(completions, rememberedPaces(whole.paces, previous)),
            // No piece is timed now (IMP-P2-016's count): minutes worked teach nothing.
            timed = emptyMap(),
            counted = true,
            // Learned as AnkiDroid is used (DX-11), not from the log: kept as it stands.
            ankiSecondsPerCard = previous.ankiSecondsPerCard,
            ankiStretches = previous.ankiStretches,
            forgotten = previous.forgotten,
            learnFrom = previous.learnFrom,
        )
        return Learned(next, describe(previous, next))
    }

    /**
     * Effort multipliers per kind and class (and per kind, for classes not yet seen): each "harder" and "easier" a nudge.
     * A class's own is kept only once it has [MIN_CLASS_TIMED] timed pieces (D-70), which none is now; its kind's, which
     * learns from every piece, stands for it. But what you said of a class's work ([paces], D-186) gives it a figure of its own at
     * once, from its kind's as that then stood, which your answers about that class move from there.
     */
    fun multipliers(completions: List<CompletionRecord>, paces: List<PaceWord> = emptyList()): Map<String, Double> = learnedMultipliers(completions, paces)

    /**
     * A calibration from before 1.8.0, which counted no timed pieces: its multipliers made again from
     * [completions] as the next review would make them, so a class's own needs its [MIN_CLASS_TIMED]
     * timed pieces from now, and Stats can say what each rests on. Its margins and boxes stand. Null
     * for one that isn't ([Calibration.counted]), or has no multipliers to make again.
     */
    fun upgraded(calibration: Calibration, completions: List<CompletionRecord>): Calibration? {
        if (calibration.counted || calibration.multipliers.isEmpty()) return null
        val kept = remembered(completions, calibration)
        return calibration.copy(multipliers = multipliers(kept), timed = emptyMap(), counted = true)
    }


    private fun learnedMultipliers(completions: List<CompletionRecord>, paces: List<PaceWord>): Map<String, Double> {
        val result = HashMap<String, Double>()
        /** A figure moved [times], from where it stands: its own, else its kind's, else the estimate itself. */
        fun move(key: String, times: Double) {
            val from = result[key] ?: result[key.substringBefore('|') + "|"] ?: 1.0
            result[key] = (from * times).coerceIn(MIN_MULTIPLIER, MAX_MULTIPLIER)
        }
        val answers = completions.mapNotNull { record ->
            // Planned by your own minutes: a multiplier corrects the app's estimates, not yours, which it isn't laid over.
            if (record.estimateMin <= 0 || record.yourEstimate) return@mapNotNull null
            val times = when (record.assessment) {
                HARDER -> 1 + NUDGE
                EASIER -> 1 - NUDGE
                else -> return@mapNotNull null
            }
            record.doneAt to {
                // A class's own only once what you said has given it one (D-186); the kind's always.
                Calibration.key(record.kind, record.className).takeIf { record.className != null && it in result }?.let { move(it, times) }
                move(Calibration.key(record.kind, null), times)
            }
        }
        val said = paces.map { p -> p.at to { move(Calibration.key(p.kind, p.className), p.times) } }
        (answers + said).sortedBy { it.first }.forEach { it.second() }
        return result
    }

    /** "Longer" or "shorter" than the app thinks with no figure, as how many times (Q180): as *harder* and *easier* go. */
    const val LONGER = 1 + NUDGE
    const val SHORTER = 1 - NUDGE

    private fun describe(previous: Calibration, next: Calibration): List<String> = buildList {
        // Every key either has, so one whose last completion aged out of the log is said to be back
        // to what it falls back on (the kind's, or the estimate itself).
        for (key in (previous.multipliers.keys + next.multipliers.keys).toSortedSet()) {
            val before = previous.multipliers[key] ?: fallback(previous, key)
            val after = next.multipliers[key] ?: fallback(next, key)
            if (abs(after - before) >= 0.05) add("${label(key)} takes ×%.2f its estimate (was ×%.2f)".format(Locale.UK, after, before))
        }
    }

    /** What [key] uses with no value of its own: a class its kind's, a kind the estimate itself. */
    private fun fallback(calibration: Calibration, key: String): Double {
        val kind = key.substringBefore('|')
        return if (key.substringAfter('|').isEmpty()) 1.0 else calibration.multipliers["$kind|"] ?: 1.0
    }

    private fun label(key: String): String {
        val (kind, className) = key.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        return if (className.isEmpty()) "$kind, any class" else "$kind in $className"
    }

}
