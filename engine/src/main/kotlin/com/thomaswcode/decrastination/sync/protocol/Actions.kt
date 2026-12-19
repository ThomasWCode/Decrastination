package com.thomaswcode.decrastination.sync.protocol

import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.ChatPhoto
import com.thomaswcode.decrastination.core.Given
import com.thomaswcode.decrastination.core.HalfDay
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.MemoryEdit
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Rule
import com.thomaswcode.decrastination.core.SettingsLimits
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.data.Reset
import com.thomaswcode.decrastination.felix.Conversation
import com.thomaswcode.decrastination.learn.CheckIn
import com.thomaswcode.decrastination.settings.SettingsChanges
import com.thomaswcode.decrastination.tasks.TaskEdit
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Why an action about [taskId] can't go ahead: the task's gone. */
private fun Owners.gone(taskId: String?): String? = if (taskId != null && tasks.value.tasks.none { it.id == taskId }) "That task had gone" else null

// Your own tasks.

/** [base] is the original task's fingerprint. Positions are retained for compatibility and checked against stable ids. */
@Serializable
@SerialName("SaveOwnTask")
data class SaveOwnTask(val sourceId: String, val task: OwnTask, val fromForm: Boolean = false, val wasIndexes: List<Int?> = emptyList(), val base: String? = null) : Action, Answers<Boolean> {
    private fun draft() = task.copy(steps = task.steps.mapIndexed { i, step -> step.copy(wasIndex = wasIndexes.getOrNull(i)) }, fromForm = fromForm)

    override suspend fun run(owners: Owners): Boolean = owners.ownTasks.checked(sourceId, draft(), base) != null

    override fun stale(owners: Owners): String? {
        val current = owners.tasks.value.tasks.firstOrNull { it.id == TaskItem.id(Source.Own, sourceId) }
        return OwnTaskRules.problem(task) ?: TaskEdit.conflict(current, base, draft())
    }

    override fun beforeQueue(owners: Owners): Boolean? = false.takeIf { stale(owners) != null }

    override fun refused(answer: Any?) = TaskEdit.CHANGED.takeIf { answer == false }

    companion object {
        /** [task] as the form left it, what's only in memory carried with it. */
        fun of(sourceId: String, task: OwnTask, base: String? = null) = SaveOwnTask(sourceId, task, task.fromForm, task.steps.map { it.wasIndex }, base)
    }
}

@Serializable
@SerialName("FinishOwnTask")
data class FinishOwnTask(val taskId: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.ownTasks.finishOwnTask(taskId)

    override fun stale(owners: Owners) = owners.gone(taskId)
}

@Serializable
@SerialName("ReopenOwnTask")
data class ReopenOwnTask(val taskId: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.ownTasks.reopenOwnTask(taskId)

    override fun stale(owners: Owners) = owners.gone(taskId)
}

@Serializable
@SerialName("DeleteOwnTask")
data class DeleteOwnTask(val taskId: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.ownTasks.deleteOwnTask(taskId)

    override fun stale(owners: Owners) = owners.gone(taskId)
}

// Instructions, and the changes of yours they hold.

@Serializable
@SerialName("AddOwnChange")
data class AddOwnChange(val id: String, val text: String, val about: About, val change: Change) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.addOwnChange(id, text, about, change)

    override fun stale(owners: Owners) = owners.gone(about.taskId) ?: when (change.type) {
        ChangeType.DueBy, ChangeType.StartFrom -> "That needs a date".takeUnless { InstructionRules.quickDate(change.time) }
        else -> null
    }
}

@Serializable
@SerialName("TakeBackQuick")
data class TakeBackQuick(val taskId: String, val kind: ChangeType) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.takeBackQuick(taskId, kind)
}

@Serializable
@SerialName("ApplyInstruction")
data class ApplyInstruction(val id: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.instructions.applyInstruction(id)

    override fun refused(answer: Any?) = "It couldn't be applied".takeIf { answer == false }
}

@Serializable
@SerialName("DeleteInstruction")
data class DeleteInstruction(val id: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.deleteInstruction(id)
}

@Serializable
@SerialName("RereadInstruction")
data class RereadInstruction(val id: String, val text: String) : Action, Answers<String?> {
    override suspend fun run(owners: Owners) = owners.instructions.rereadInstruction(id, text)

    override fun refused(answer: Any?) = answer as? String
}

@Serializable
@SerialName("NotSame")
data class NotSame(val a: String, val b: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.notSame(a, b)
}

/** Your answer to a timetable read with no lessons, held back while the last one is kept ([com.thomaswcode.decrastination.sync.Syncer.answerTimetable]). */
@Serializable
@SerialName("AnswerTimetable")
data class AnswerTimetable(val keep: Boolean) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.sources.answerTimetable(keep)
}

// School's days.

@Serializable
@SerialName("AddNoSchool")
data class AddNoSchool(val entry: NoSchool) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.addSchoolDays(entry)
}

@Serializable
@SerialName("AddHalfDay")
data class AddHalfDay(val entry: HalfDay) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.addSchoolDays(entry)
}

@Serializable
@SerialName("DeleteNoSchool")
data class DeleteNoSchool(val entry: NoSchool) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.deleteSchoolDays(entry)
}

@Serializable
@SerialName("DeleteHalfDay")
data class DeleteHalfDay(val entry: HalfDay) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.instructions.deleteSchoolDays(entry)
}

// Steps and the timer.

@Serializable
@SerialName("TickBlock")
data class TickBlock(val taskId: String, val index: Int, val title: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.focus.tickBlock(taskId, index, title)

    override fun stale(owners: Owners) = owners.gone(taskId)

    override fun refused(answer: Any?) = "That step has changed".takeIf { answer == false }
}

// Earlier buttons didn't identify the session. Keep these commands readable and report the lost intent in Setup.
@Serializable
@SerialName("StartTimer")
data class StartTimer(val taskId: String, val stepIndex: Int? = null) : Action, Answers<TaskTimer?> {
    override suspend fun run(owners: Owners): TaskTimer? = null

    override fun stale(owners: Owners) = "An earlier Start couldn't identify the session. Check the timer and start it again if needed."
}

@Serializable
@SerialName("StopTimer")
data object StopTimer : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = false

    override fun stale(owners: Owners) = "An earlier Stop couldn't identify the session. Check the timer and stop it again if needed."
}

/** Start only in place of the shown session, or while none is running if [expected] is null. */
@Serializable
@SerialName("StartSession")
data class StartSession(val taskId: String, val stepIndex: Int?, val expected: String?, val stepKey: String?) : Action, Answers<TaskTimer?> {
    override suspend fun run(owners: Owners): TaskTimer? {
        if (stepIndex != null && stepKey == null) return null
        return owners.focus.startTimer(taskId, stepIndex, expected = expected, stepKey = stepKey)
    }

    override fun stale(owners: Owners) = owners.gone(taskId) ?: SESSION_CHANGED.takeIf { owners.focus.blocking()?.sessionId != expected }

    override fun refused(answer: Any?) = SESSION_CHANGED.takeIf { answer == null }
}

/** Stop only the shown session, even after a restart on the same task at the same clock time. */
@Serializable
@SerialName("StopSession")
data class StopSession(val sessionId: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.focus.stopTimer(expected = sessionId)

    override fun stale(owners: Owners) = SESSION_CHANGED.takeIf { owners.focus.blocking()?.sessionId != sessionId }

    override fun refused(answer: Any?) = SESSION_CHANGED.takeIf { answer == false }
}

const val SESSION_CHANGED = "The timer, task or step has changed. Check it before trying again."

@Serializable
@SerialName("NoteActivity")
data class NoteActivity(val taskIds: List<String>) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.looks.noteActivity(taskIds)
}

// The chat.

/**
 * [id] is the client's, so a message sent twice is one. Its [photos] by their hashes alone, each file sent ahead of it (6.8.0); its
 * [files] as Files named them, each put there ahead of it (D-191).
 */
@Serializable
@SerialName("SendMessage")
data class SendMessage(val text: String, val about: About = About(), val id: String, val replyTo: String? = null, val takeItsSubject: Boolean = true, val photos: List<ChatPhoto> = emptyList(), val files: List<ChatFile> = emptyList()) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.conversation.ask(text, about, id, replyTo, takeItsSubject, photos, files)
}

/** Your answer to what a job on your PC asks (D-190): [allow] it or not. Kept only while it still waits. */
@Serializable
@SerialName("AnswerPcAsk")
data class AnswerPcAsk(val id: String, val allow: Boolean) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.conversation.answerPcAsk(id, allow)
    override fun refused(answer: Any?) = "That request is no longer waiting".takeIf { answer == false }
}

@Serializable
@SerialName("ReplyFromNotification")
data class ReplyFromNotification(val text: String, val id: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.conversation.replyFromNotification(text, id)
}

/** [id] the message the page showed: one sent since isn't the one taken back. */
@Serializable
@SerialName("WithdrawQuestion")
data class WithdrawQuestion(val id: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.withdrawQuestion(id)
}

@Serializable
@SerialName("CancelAnswer")
data object CancelAnswer : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.cancelAnswer()
}

@Serializable
@SerialName("MarkAnswered")
data class MarkAnswered(val ids: List<String>) : Action, Answers<Conversation.Marked> {
    override suspend fun run(owners: Owners): Conversation.Marked = owners.conversation.markAnswered(ids)

    override fun undoing(answer: Any?): Action? = (answer as? Conversation.Marked)?.takeIf { it.ids.isNotEmpty() }?.let { UnmarkAnswered(it) }
}

@Serializable
@SerialName("UnmarkAnswered")
data class UnmarkAnswered(val marked: Conversation.Marked) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.unmarkAnswered(marked)
}

@Serializable
@SerialName("RateMessage")
data class RateMessage(val id: String, val up: Boolean?, val feedback: String, val preferred: String = "") : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.rate(id, up, feedback, preferred)
}

@Serializable
@SerialName("ReadChat")
data class ReadChat(val now: Long) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.read(now)
}

@Serializable
@SerialName("ClearChat")
data object ClearChat : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.clearChat()
}

@Serializable
@SerialName("ApplyProposal")
data class ApplyProposal(val messageId: String, val proposalId: String, val edited: OwnTask? = null) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.applyProposal(messageId, proposalId, edited)
}

@Serializable
@SerialName("UndoProposal")
data class UndoProposal(val messageId: String, val proposalId: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.undoProposal(messageId, proposalId)
}

@Serializable
@SerialName("DiscardProposal")
data class DiscardProposal(val messageId: String, val proposalId: String, val discarded: Boolean = true) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.discardProposal(messageId, proposalId, discarded)
}

@Serializable
@SerialName("UndoAct")
data class UndoAct(val messageId: String, val index: Int) : Action, Answers<String?> {
    override suspend fun run(owners: Owners): String? = owners.conversation.undoAct(messageId, index)

    override fun refused(answer: Any?) = answer as? String
}

@Serializable
@SerialName("UndoMemory")
data class UndoMemory(val messageId: String, val index: Int) : Action, Answers<String?> {
    override suspend fun run(owners: Owners): String? = owners.conversation.undoMemory(messageId, index)

    override fun refused(answer: Any?) = answer as? String
}

@Serializable
@SerialName("EndCheckInFlow")
data object EndCheckInFlow : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.endCheckInFlow()
}

// What Felix keeps.

@Serializable
@SerialName("Remember")
data class Remember(val given: List<Given>) : Action, Answers<List<MemoryEdit>> {
    override suspend fun run(owners: Owners): List<MemoryEdit> = owners.conversation.remember(given)

    override fun said(answer: Any?) = edits(answer).joinToString("\n") { it.line }.ifEmpty { null }

    // A line with no change explains a refusal. In a mixed batch, say what happened to each item.
    override fun refused(answer: Any?): String? = said(answer)?.takeIf {
        edits(answer).none { it.factBefore != null || it.factAfter != null || it.ruleBefore != null || it.ruleAfter != null }
    }

    private fun edits(answer: Any?) = (answer as? List<*>)?.filterIsInstance<MemoryEdit>().orEmpty()
}

@Serializable
@SerialName("DeleteRule")
data class DeleteRule(val rule: Rule) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.deleteRule(rule)
}

@Serializable
@SerialName("DeleteFact")
data class DeleteFact(val fact: Fact) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.deleteFact(fact)
}

@Serializable
@SerialName("AddNote")
data class AddNote(val taskId: String, val text: String) : Action, Answers<String?> {
    override suspend fun run(owners: Owners): String? = owners.conversation.addNote(taskId, text)

    override fun stale(owners: Owners) = owners.gone(taskId)

    override fun refused(answer: Any?) = answer as? String
}

@Serializable
@SerialName("DeleteNote")
data class DeleteNote(val id: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.conversation.deleteNote(id)
}

// Settings.

/**
 * The fields a change touched and their new values ([SettingsChanges.changed]): a change made elsewhere to any other stands.
 * What's been asked is held to what the Settings screen takes, as a client can send anything; a value out of range that's already
 * there doesn't stop another being changed.
 */
@Serializable
@SerialName("ChangeSettings")
data class ChangeSettings(val fields: Map<String, JsonElement>) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) {
        owners.preferences.change { latest -> SettingsChanges.laidOver(latest, fields) }
    }

    override fun stale(owners: Owners): String? {
        if (VERSION in fields) return "That can't be changed"
        val asked = owners.preferences.asked
        val laid = try {
            SettingsChanges.laidOver(asked, fields)
        } catch (_: IllegalArgumentException) {
            return "That isn't a value it can have"
        }
        return (SettingsLimits.problems(laid) - SettingsLimits.problems(asked).toSet()).firstOrNull()?.let { "That's out of range: $it" }
    }

    private companion object {
        /** The settings' shape, raised by a migration, never by a change. */
        const val VERSION = "version"
    }
}

// The week's check-in and its record.

@Serializable
@SerialName("RecordCheckIn")
data class RecordCheckIn(val checkIn: CheckIn, val now: Long) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.learning.recordCheckIn(checkIn, now)

    // As a backup holds them: one that isn't would stop every backup after it.
    override fun stale(owners: Owners) = when {
        checkIn.feel !in 1..5 -> "How the week felt is from 1 to 5"
        runCatching { LocalDate.parse(checkIn.weekOf) }.isFailure -> "That isn't a week"
        else -> null
    }

    override fun refused(answer: Any?) = "That week's check-in is done".takeIf { answer == false }
}

@Serializable
@SerialName("ForgetCalibration")
data class ForgetCalibration(val key: String) : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.learning.forgetCalibration(key)

    override fun stale(owners: Owners) = "That's nothing it's learned now".takeUnless { owners.learning.canForget(key) }
}

/** [what] reset (LR-08), a copy of everything saved first. What it came to is said either way, and one that couldn't be is refused: nothing went. */
@Serializable
@SerialName("ResetData")
data class ResetData(val what: Reset) : Action, Answers<String> {
    override suspend fun run(owners: Owners): String = owners.backups.reset(what)

    override suspend fun prepare(owners: Owners): String = owners.backups.prepareReset(what)

    override fun refused(answer: Any?) = (answer as? String)?.takeIf { it.startsWith(BackupService.NOTHING_RESET) }

    override fun said(answer: Any?) = answer as? String
}

@Serializable
@SerialName("UndoTidy")
data class UndoTidy(val reviewAt: Long) : Action, Answers<String> {
    override suspend fun run(owners: Owners): String = owners.learning.undoTidy(reviewAt)

    override fun said(answer: Any?) = answer as? String
}
