package com.thomaswcode.decrastination.enrich

import com.anthropic.models.messages.OutputConfig
import com.thomaswcode.decrastination.core.Enrichments
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * How hard the model thinks (AC-02): high for every job, the readings the lists are made from, the
 * answers someone waits for, the mail's reading and a reply's draft (D-178, D-179). A job's own level
 * can still be set from a PC for testing ([overrides]).
 */
object ModelEffort {
    /** Reply remains a name in old call records and the ai-effort command. No current caller submits that job. */
    enum class Job { Email, Assignment, Effort, Instruction, PhotoToTask, Chat, Reply, Felix, Tidy, Research, Mail, Draft, LookRound }

    /**
     * How long a call waits for its answer, by job: the tidy, which thinks longest, five minutes; Felix's
     * messages two, and the look round before his morning, which waits for it; the rest three. The three
     * readings are one reader's ([ClaudeEnricher]), so theirs are alike.
     */
    private val TIMEOUT_MIN = mapOf(
        Job.Email to 3L, Job.Assignment to 3L, Job.Effort to 3L, Job.Instruction to 3L, Job.PhotoToTask to 3L,
        Job.Chat to 3L, Job.Reply to 3L, Job.Felix to 2L, Job.Tidy to 5L, Job.Research to 3L, Job.Mail to 3L, Job.Draft to 3L,
        Job.LookRound to 2L,
    )

    fun timeout(job: Job): Duration = Duration.ofMinutes(TIMEOUT_MIN.getValue(job))

    /** Set from a PC for testing (`ai-effort`), till the app restarts: never kept. */
    val overrides: MutableMap<Job, OutputConfig.Effort> = ConcurrentHashMap()

    fun of(job: Job): OutputConfig.Effort = overrides[job] ?: OutputConfig.Effort.HIGH

    private val SAYS = mapOf(
        Job.Email to "emails", Job.Assignment to "assignments", Job.Effort to "estimates", Job.Instruction to "instructions",
        Job.PhotoToTask to "photos made tasks",
        Job.Chat to "the chat", Job.Felix to "Felix",
        Job.Tidy to "the tidy of what's remembered", Job.Research to "Felix's web searches",
        Job.Mail to "what's waiting on you in the mail", Job.Draft to "drafts of replies",
        Job.LookRound to "the morning's look round",
    )

    /** The jobs by how hard it thinks on each, in words (Settings → Claude, UI-18): "High" and those, then "Medium". */
    fun table(): List<Pair<String, String>> = Job.entries.filterNot { it == Job.Reply }.groupBy { of(it) }.map { (effort, jobs) ->
        val name = when (effort) {
            OutputConfig.Effort.HIGH -> "High"
            OutputConfig.Effort.MEDIUM -> "Medium"
            OutputConfig.Effort.LOW -> "Low"
            else -> effort.toString()
        }
        name to jobs.joinToString(", ") { SAYS[it] ?: it.name }
    }

    /** An enrichment's job as one of these. */
    fun jobOf(job: Enrichments.Job): Job = when (job) {
        Enrichments.Job.Email -> Job.Email
        Enrichments.Job.Assignment -> Job.Assignment
        Enrichments.Job.Effort -> Job.Effort
    }

    /** An enrichment's job's effort. */
    fun of(job: Enrichments.Job): OutputConfig.Effort = of(jobOf(job))
}
