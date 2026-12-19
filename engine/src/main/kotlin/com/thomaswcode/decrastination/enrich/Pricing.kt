package com.thomaswcode.decrastination.enrich

import com.anthropic.models.messages.Message

/** List prices in US dollars per million tokens: Opus 5.5, and the older Opus a fallback may run on. */
object Pricing {
    /** [cacheWrite] a write to the cache kept five minutes, [cacheWriteHour] to the one kept an hour, as every system prompt is (AC-01). */
    data class Rates(val input: Double, val output: Double, val cacheRead: Double, val cacheWrite: Double, val cacheWriteHour: Double)

    private val OPUS_5_5 = Rates(input = 4.0, output = 20.0, cacheRead = 0.20, cacheWrite = 5.0, cacheWriteHour = 8.0)
    private val OLDER_OPUS = Rates(input = 5.0, output = 25.0, cacheRead = 0.50, cacheWrite = 6.25, cacheWriteHour = 10.0)

    /** A token is at least a byte, and a character at most three bytes of UTF-8 (a four-byte one is two characters). */
    private const val TOKENS_PER_CHAR = 3

    /**
     * The instructions and the schema, as long as any call's are. A photo check's pictures were counted here while it took three;
     * from 6.4.0 a call's pictures are counted against its text instead ([PICTURE_CHARS]).
     */
    private const val PROMPT_TOKENS = 11_000

    /** A picture at its dearest shape, a square no bigger than 1 568 pixels a side, as one from the gallery or a browser can be: about 3 300 tokens. */
    const val PICTURE_TOKENS = 3_300

    /** The characters of text a picture's tokens would be: a call's pictures take that much from the text it may send ([MAX_INPUT_CHARS]). */
    const val PICTURE_CHARS = PICTURE_TOKENS / TOKENS_PER_CHAR

    /**
     * The most text any call sends, every call's cut to it: room for an email's [ReadingPrompts.MAX_TEXT]
     * characters and its lines, an instruction's open tasks and fortnight of events, a week's record.
     */
    const val MAX_INPUT_CHARS = 40_000

    /** Reserve half the input for a PDF. Page content and rendering cannot be priced from its compressed bytes. */
    const val PDF_CHARS = MAX_INPUT_CHARS / 2

    /**
     * The amount reserved for one call at the dearer rates, using the longest text
     * ([MAX_INPUT_CHARS], and the profile sent with it, [Profile.MAX_BLOCK_CHARS], at
     * [TOKENS_PER_CHAR] tokens each), [PROMPT_TOKENS] more as written to the hour's cache (dearer than
     * sent as input), and all of [ClaudeEnricher.MAX_TOKENS] out. $1.35 is an estimate. Media tokens,
     * tool usage and future pricing can make the actual charge higher.
     */
    val WORST_CALL_USD: Double =
        ((MAX_INPUT_CHARS.toLong() + Profile.MAX_BLOCK_CHARS) * TOKENS_PER_CHAR * OLDER_OPUS.input + PROMPT_TOKENS * OLDER_OPUS.cacheWriteHour + ClaudeEnricher.MAX_TOKENS * OLDER_OPUS.output) / 1_000_000.0

    fun rates(model: String): Rates = if (model.startsWith(ClaudeEnricher.MODEL)) OPUS_5_5 else OLDER_OPUS

    /**
     * A web search's price: $10 a thousand, beside the tokens its results add (about 11 000
     * for one). A look's worst case is within [WORST_CALL_USD]'s: its input is a few
     * lines, so the tokens it allows leave room for [ResearchPrompts.MAX_SEARCHES] searches' results.
     */
    const val WEB_SEARCH_USD = 0.01

    /** [cacheWrite] tokens written to the cache kept five minutes, [cacheWriteHour] to the one kept an hour. */
    fun costUsd(model: String, input: Long, output: Long, cacheRead: Long = 0, cacheWrite: Long = 0, cacheWriteHour: Long = 0, searches: Long = 0): Double {
        val r = rates(model)
        return (input * r.input + output * r.output + cacheRead * r.cacheRead + cacheWrite * r.cacheWrite + cacheWriteHour * r.cacheWriteHour) / 1_000_000.0 + searches * WEB_SEARCH_USD
    }

    /**
     * [message]'s cost by its usage. Its writes to the cache by how long each is kept, as the answer
     * breaks them down: what it doesn't say went to the five minutes' cache is the hour's, at the
     * dearer rate, as every system prompt is marked for the hour (`ModelCalls.systemBlocks`).
     */
    fun costUsd(message: Message): Double {
        val usage = message.usage()
        val written = usage.cacheCreationInputTokens().orElse(0L)
        val fiveMinutes = usage.cacheCreation().flatMap { it._ephemeral5mInputTokens().asKnown() }.orElse(0L).coerceIn(0L, written)
        return costUsd(
            model = message.model().asString(),
            input = usage.inputTokens(),
            output = usage.outputTokens(),
            cacheRead = usage.cacheReadInputTokens().orElse(0L),
            cacheWrite = fiveMinutes,
            cacheWriteHour = written - fiveMinutes,
            searches = usage.serverToolUse().map { it.webSearchRequests() }.orElse(0L),
        )
    }
}
