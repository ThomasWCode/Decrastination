package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether the chat's actions can still be undone. */
class ChatActsTest {
    private val now = Fixtures.at("2026-10-16T20:00")
    private val settings = Settings()

    private fun essay() = OwnTaskRules.create(OwnTask(title = "Essay", steps = listOf(OwnStep("Plan", 20), OwnStep("Write", 40))), "e", now)

    private fun finished() = essay().let { t -> t.copy(subSteps = t.subSteps.map { it.copy(done = true) }, status = Status.Done, doneAt = now) }

    @Test
    fun `a task opened again is undone only while it's as opening it left it`() {
        val done = finished()
        val act = Act("Open again: Essay", ChatAction(ChatAction.Type.Reopen, done.id), was = done)
        val reopened = OwnTaskRules.reopened(done)
        assertTrue(ChatActs.canUndo(act, listOf(reopened), settings, emptyList()))
        // Worked on since, or finished another way: it stands.
        assertFalse(ChatActs.canUndo(act, listOf(reopened.copy(workedMin = 10)), settings, emptyList()))
        assertFalse(ChatActs.canUndo(act, listOf(done), settings, emptyList()))
    }

    @Test
    fun `a task deleted is brought back only while no card that had added it is made again`() {
        val task = essay()
        val act = Act("Deleted: Essay", ChatAction(ChatAction.Type.Delete, task.id), was = task, cards = listOf("m|c"))
        val card = Proposal("c", task = OwnTaskRules.draftOf(task), instant = true)
        val messages = listOf(ChatMessage("m", Speaker.Felix, "Added it.", now, proposals = listOf(card)))
        assertTrue(ChatActs.canUndo(act, emptyList(), settings, messages))
        // Redo made it anew: bringing the old one back would make two.
        val redone = listOf(messages[0].copy(proposals = listOf(card.copy(state = ProposalState.Applied, made = "own:new"))))
        assertFalse(ChatActs.canUndo(act, emptyList(), settings, redone))
        // Back already.
        assertFalse(ChatActs.canUndo(act, listOf(task), settings, messages))
        // What it holds (its notes, its facts) all the while it stands: the card made again can be undone itself,
        // which brings this Undo back.
        val acted = ChatMessage("d", Speaker.Felix, "Deleted it.", now, acts = listOf(act))
        assertTrue(task.id in ChatActs.held(messages + acted))
        assertTrue(task.id in ChatActs.held(redone + acted))
    }

    @Test
    fun `a move's Undo looks for moves after its own message, though an earlier one reads the same`() {
        val r = Reminder("r", "call gran", 1, By.Felix, due = Due(DueKind.At, now + 7_200_000))
        val there = Act("Moved: “call gran” to 19:00", ChatAction(ChatAction.Type.MoveReminder, "", value = "r"), reminder = r.copy(due = Due(DueKind.At, now + 3_600_000)))
        val back = there.copy(line = "Moved: “call gran” to 18:00", reminder = r)
        val messages = listOf(
            ChatMessage("m1", Speaker.Felix, "Moved.", 1, acts = listOf(there)),
            ChatMessage("m2", Speaker.Felix, "Back.", 2, acts = listOf(back)),
            ChatMessage("m3", Speaker.Felix, "Moved again.", 3, acts = listOf(there)),
        )
        assertTrue(ChatActs.canUndo(there, emptyList(), settings, messages, reminders = listOf(r), messageId = "m3"))
        assertFalse(ChatActs.canUndo(there, emptyList(), settings, messages, reminders = listOf(r), messageId = "m1"))
    }

    @Test
    fun `a cancel or a note's delete is undone only while there's room for what it brings back`() {
        val r = Reminder("r", "call gran", 1, By.Felix, due = Due(DueKind.At, now + 3_600_000), cancelledAt = now)
        val cancel = Act("Cancelled", ChatAction(ChatAction.Type.CancelReminder, "", value = "r"))
        val others = (1..Reminders.MAX_PENDING).map { r.copy(id = "p$it", cancelledAt = null) }
        assertTrue(ChatActs.canUndo(cancel, emptyList(), settings, emptyList(), reminders = listOf(r) + others.drop(1)))
        assertFalse(ChatActs.canUndo(cancel, emptyList(), settings, emptyList(), reminders = listOf(r) + others))
        // Brought back, it'd never come (its task finished since): not offered.
        val onTask = r.copy(id = "rt", taskId = "own:e", due = Due(DueKind.BeforeDue, minutesBefore = 60))
        val cancelOn = Act("Cancelled", ChatAction(ChatAction.Type.CancelReminder, "", value = "rt"))
        val due = now + 24 * 3_600_000L
        assertTrue(ChatActs.canUndo(cancelOn, listOf(essay().copy(dueAt = due)), settings, emptyList(), reminders = listOf(onTask), now = now))
        assertFalse(ChatActs.canUndo(cancelOn, listOf(finished().copy(dueAt = due)), settings, emptyList(), reminders = listOf(onTask), now = now))
        val n = Note("n", "words", 1, By.Felix, taskId = "own:e", deletedAt = now)
        val delete = Act("Note deleted", ChatAction(ChatAction.Type.DeleteNote, "own:e", value = "n"))
        val full = (1..Notes.PER_TASK).map { n.copy(id = "n$it", deletedAt = null) }
        assertTrue(ChatActs.canUndo(delete, emptyList(), settings, emptyList(), notes = listOf(n) + full.drop(1)))
        assertFalse(ChatActs.canUndo(delete, emptyList(), settings, emptyList(), notes = listOf(n) + full))
    }

    @Test
    fun `a tick's Undo is for its own tick, one by hand while still so, and none for one that kept a slot`() {
        val open = essay().let { t -> t.copy(subSteps = t.subSteps.mapIndexed { i, s -> if (i == 1) s.copy(done = true, byHand = true) else s }) }
        val byHand = Act("Ticked: Write, of Essay", ChatAction(ChatAction.Type.TickStep, open.id, 1), after = ChatActs.TICKED_BY_HAND)
        assertTrue(ChatActs.canUndo(byHand, listOf(open), settings, emptyList()))
        // Kept in its slot since (no longer by hand): another's to take back.
        val kept = open.copy(subSteps = open.subSteps.mapIndexed { i, s -> if (i == 1) s.copy(byHand = false, timedMin = 40) else s })
        assertFalse(ChatActs.canUndo(byHand, listOf(kept), settings, emptyList()))
        // One that kept its slot, before 7.0.0: there's no record now to take back.
        assertFalse(ChatActs.canUndo(byHand.copy(after = "1000"), listOf(kept), settings, emptyList()))
    }

    @Test
    fun `a tick that finished one of yours can be undone, and a setting while it's as it was set`() {
        val tick = Act("Ticked: Write, of Essay", ChatAction(ChatAction.Type.TickStep, "own:e", 1))
        assertTrue(ChatActs.canUndo(tick, listOf(finished()), settings, emptyList()))
        // One done by its tick (NF-06), given steps by the chat, too.
        val feedback = finished().copy(id = "teams:fb", source = Source.Teams, extra = mapOf(TaskItem.EXTRA_TICK_DONE to "true"))
        assertTrue(ChatActs.canUndo(tick.copy(action = ChatAction(ChatAction.Type.TickStep, feedback.id, 1)), listOf(feedback), settings, emptyList()))
        assertFalse(ChatActs.canUndo(tick.copy(action = ChatAction(ChatAction.Type.TickStep, "teams:hw", 1)), listOf(feedback.copy(id = "teams:hw", extra = emptyMap())), settings, emptyList()))
        val check = Act("Felix checks again after (minutes): 20 → 40", ChatAction(ChatAction.Type.Setting, "", setting = "felixDefaultCheckMin", value = "40"), before = "20", after = "40")
        assertTrue(ChatActs.canUndo(check, emptyList(), settings.copy(felixDefaultCheckMin = 40), emptyList()))
        assertFalse(ChatActs.canUndo(check, emptyList(), settings.copy(felixDefaultCheckMin = 45), emptyList()))
        assertFalse(ChatActs.canUndo(check.copy(undone = true), emptyList(), settings.copy(felixDefaultCheckMin = 40), emptyList()))
    }
}
