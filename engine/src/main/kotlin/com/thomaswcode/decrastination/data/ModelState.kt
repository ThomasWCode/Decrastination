package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.DaySpend
import com.thomaswcode.decrastination.enrich.AiUsage
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.Serializable

/** What calling Claude keeps (the gateway's): the month's cost, the last calls, what was refused or warned of. Kept in `model.json`. */
@Serializable
data class ModelState(
    /** What the model has cost this month. */
    val aiUsage: AiUsage = AiUsage(),
    /** The model's last calls (AC-07), oldest first: [CallRecord.MAX] of them. */
    val calls: List<CallRecord> = emptyList(),
    /** Tasks whose call the API wouldn't take as asked (AC-04), with the input it refused: sent again once that changes. */
    val enrichFailed: Map<String, String> = emptyMap(),
    /**
     * Dropped-plan warnings shown: each task's id, and the content (its enrichment's input hash) of
     * the plan it was about. One not here (laid while notifications couldn't show it) is shown once
     * they can; a later plan dropped for changed content is another warning.
     */
    val droppedAlerted: Map<String, String> = emptyMap(),
    /** What each of the last days' calls came to ([SpendWatch]). */
    val days: List<DaySpend> = emptyList(),
    /** The last unusual day's spend, as it was said (D-188): once a day at most. */
    val unusual: SpendAlert? = null,
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 3,
)

/** A [day] (`YYYY-MM-DD`) whose spend on Claude looked wrong, and what was said of it (D-188). */
@Serializable
data class SpendAlert(val day: String, val says: String)

/**
 * One model call as it went (AC-07), or a job the PC's worker ran in place of one (D-177, [PC_JOB]): when, its job and what it was about, how hard it thought, its
 * tokens (in, out, and read from the cache), how long it took, why it stopped, how it went (used,
 * repaired, salvaged, dropped:<why>, refused, failed:<why>, empty), and what it cost.
 */
@Serializable
data class CallRecord(
    val at: Long,
    val job: String,
    val title: String? = null,
    val effort: String,
    val inTokens: Long = 0,
    val outTokens: Long = 0,
    val cacheRead: Long = 0,
    val latencyMs: Long = 0,
    val stop: String? = null,
    val outcome: String,
    val costUsd: Double = 0.0,
) {
    /** All of it as the record's row shows it opened, to copy. */
    fun details(zone: ZoneId): String = buildString {
        append(Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime().withNano(0).toString().replace('T', ' '))
        append(" · ").append(job)
        title?.let { append(" · “").append(it).append('”') }
        // A job the PC ran made no call: no effort, tokens or cost to say.
        if (effort == ON_PC) {
            append('\n').append("Run on the PC, under Claude Code · ").append("%.0f s".format(Locale.UK, latencyMs / 1000.0))
            append('\n').append(outcome).append(" · no call to the API")
            return@buildString
        }
        append('\n').append("Effort ").append(effort).append(" · ").append(inTokens).append(" in")
        if (cacheRead > 0) append(" (").append(cacheRead).append(" from the cache)")
        append(", ").append(outTokens).append(" out · ").append("%.1f s".format(Locale.UK, latencyMs / 1000.0))
        stop?.let { append(" · ").append(it) }
        append('\n').append(outcome).append(" · ").append("$%.4f".format(Locale.UK, costUsd))
    }

    companion object {
        /** The most kept: the last hundred. */
        const val MAX = 100

        /** What a job the PC's worker ran is recorded as (D-177): its [job], and its [effort], as it had none of Claude's API. */
        const val PC_JOB = "PC"
        const val ON_PC = "on the PC"
    }
}

/** These calls and [call], by when each began (one comes back after another sent since), as many as are kept. */
fun List<CallRecord>.plusCall(call: CallRecord): List<CallRecord> = (this + call).sortedBy { it.at }.takeLast(CallRecord.MAX)
