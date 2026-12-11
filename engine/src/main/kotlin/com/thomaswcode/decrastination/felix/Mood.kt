package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.ChatMessage

/**
 * How Felix may feel about the work (D-119): the levels a message of his is written at, kept on it (Q103), and how he's
 * told one. With no slots, the app's rule gives none but neutral (stage 1 of docs/plan_assistant): what makes him feel
 * comes back with what he says unasked, in stage 5. Pure.
 */
object Mood {
    /** How he feels, the warmest first. */
    enum class Level { Proud, Pleased, Neutral, Firm, Strong }

    /** A [level], and what it rests on in words ([because]): beside the level in the scenarios' report, never told him (D-120). */
    data class Feeling(val level: Level, val because: List<String> = emptyList())

    val NEUTRAL = Feeling(Level.Neutral)

    /** What's kept on his message for [feeling] ([ChatMessage.mood]): its level's name, empty for neutral or a silence. */
    fun kept(feeling: Feeling, text: String): String = if (feeling.level == Level.Neutral || text.isBlank()) "" else feeling.level.name

    /**
     * The line he's told for [feeling], none at neutral, in a person's words and with nothing of what it rests on, which
     * his story of the day carries (D-120): "How you feel, at most: properly fed up", "How you feel, at most: really pleased".
     */
    fun line(feeling: Feeling): String? = words(feeling.level).takeIf { it.isNotEmpty() }?.let { "How you feel, at most: $it" }

    /** [level] as a person would say it, as his prompts name the levels (D-120): empty for neutral. */
    fun words(level: Level): String = when (level) {
        Level.Proud -> "really pleased"
        Level.Pleased -> "pleased"
        Level.Neutral -> ""
        Level.Firm -> "not impressed"
        Level.Strong -> "properly fed up"
    }
}
