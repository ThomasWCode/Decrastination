package com.thomaswcode.decrastination.core

import kotlinx.serialization.Serializable

/**
 * Felix between looks (LR-03): when he said he'd check again, when he last wrote, and when something was
 * last seen done on each task (opened, studied in AnkiDroid).
 * The conversation's ([com.thomaswcode.decrastination.core.ChatState.felix]), in `chat.json`.
 */
@Serializable
data class FelixState(
    val nextCheckAt: Long? = null,
    val lastSentAt: Long? = null,
    val activity: Map<String, Long> = emptyMap(),
    /** The model's questions about tasks waiting to be put (AI-10). */
    val questions: List<FelixQuestion> = emptyList(),
    /** A message whose call didn't come back, to try again (LR-03). */
    val retry: FelixRetry? = null,
    /** Completions waiting to be asked how they went, in his evening question (LR-05). */
    val assessLater: List<AssessLater> = emptyList(),
    /** The week's check-in as he asks it (LR-02), its answers so far: null when none is being asked. */
    val checkInDraft: CheckInDraft? = null,
    /** What's come that he may speak up about (D-184), till he has or it's no longer so. */
    val events: List<FelixEvent> = emptyList(),
    /** When each thing he may speak up about was last put to him ([FelixEvent.key]): none twice in a day. */
    val told: Map<String, Long> = emptyMap(),
    /** What the PC found in the school's mail for a message of yours, till he's answered with it (D-182). */
    val found: List<SchoolFind> = emptyList(),
) {
    /** [event] waiting, in place of one waiting of the same thing (a deadline moved twice, from where it was first); the newest [MAX_EVENTS]. */
    fun withEvent(event: FelixEvent): FelixState {
        val was = events.firstOrNull { it.key == event.key }
        return copy(events = (events - listOfNotNull(was).toSet() + if (was == null) event else event.copy(was = was.was)).takeLast(MAX_EVENTS))
    }

    /** Those of [keys] put to him at [at]: off the list, and on record for a day. */
    fun toldOf(keys: Collection<String>, at: Long): FelixState =
        copy(events = events.filterNot { it.key in keys }, told = (told + keys.associateWith { at }).filterValues { it > at - TOLD_MS })

    /** [taskIds] seen done on [at]: the last day's kept. */
    fun withActivity(taskIds: Collection<String>, at: Long): FelixState =
        copy(activity = (activity + taskIds.associateWith { at }).filterValues { it > at - 24 * 3_600_000L })

    /** [question] waiting about [taskId] (AI-10) in place of the one there was, where it stood (as it was, if the same); null, none. */
    fun withQuestion(taskId: String, question: String?, at: Long): FelixState {
        val was = questions.firstOrNull { it.taskId == taskId }
        val next = question?.let { q -> was?.takeIf { it.question == q } ?: FelixQuestion(taskId, q, at) }
        return copy(questions = if (was == null) questions + listOfNotNull(next) else questions.flatMap { if (it.taskId == taskId) listOfNotNull(next) else listOf(it) }.distinct())
    }
}

/** What the PC found ([text]) in the school's mail for [words], which he asked it to search to answer your message [messageId], [question] what it said (D-182). */
@Serializable
data class SchoolFind(val messageId: String, val words: String, val question: String, val text: String, val at: Long)

/** The most things waiting for him to speak up about, and how long one he's been told of isn't put to him again (D-184). */
private const val MAX_EVENTS = 40
const val TOLD_MS = 24 * 3_600_000L

/**
 * Something that's come that he may speak up about (D-184): an item of "Needs you", by its key, or a deadline its source moved, by
 * its task's id, with when it was due before ([was]). What it says is read as he's told of it, not kept here.
 */
@Serializable
data class FelixEvent(val kind: Kind, val ref: String, val at: Long, val was: Long? = null) {
    val key: String get() = "${kind.name}:$ref"

    @Serializable
    enum class Kind { Needs, Moved }
}

/** A message whose call didn't come back (held, failed): its reason, tried again from [notBefore] (LR-03); [key], none now. */
@Serializable
data class FelixRetry(val reason: String, val key: String?, val notBefore: Long)

/** A question of the model's about [taskId]'s reading (AI-10), from [at]. */
@Serializable
data class FelixQuestion(val taskId: String, val question: String, val at: Long)

/** A finished task's "how was it?" (LR-05): what he asks about, and when it was finished. */
@Serializable
data class AssessLater(val taskId: String, val title: String, val doneAt: Long? = null)

/** The week's answers so far, and the question asked last ([step], from 0). */
@Serializable
data class CheckInDraft(val week: String, val step: Int = 0, val feel: Int = 0, val avoided: String = "", val inTheWay: String = "", val change: String = "", val energy: String = "")
