package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.OwnTaskRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The form's steps as its rows have them (UI-15). */
class OwnTaskFormTest {
    private val draft = Fixtures.at("2026-11-08T23:59")
    private val task = OwnTask(
        title = "Personal statement", kind = Kind.Admin, minutes = 480,
        steps = listOf(OwnStep("First draft", 240, dueAt = draft, id = "a1"), OwnStep("Ask for a reference", 240, id = "b2", anyOrder = true)),
    )

    @Test
    fun `a blank event duration ignores the default or typed estimate and hidden steps`() {
        val work = OwnTask("Event", startFrom = draft)
        val event = work.copy(kind = Kind.Event, dueAt = draft)
        assertEquals("", eventDuration(work))
        for (hours in listOf("0", "2")) {
            val saved = event.withFormTimes(hours, "40", listOf(StepRow("", "30")), eventDuration(work))!!
            assertEquals(0, saved.minutes)
            assertEquals(emptyList(), saved.steps)
            assertNull(saved.startFrom)
            val kept = OwnTaskRules.create(saved, "event", draft)
            assertNull(kept.extra[OwnTaskRules.EXTRA_LENGTH])
            assertEquals("", eventDuration(OwnTaskRules.draftOf(kept)))
        }
        assertEquals(160, work.withFormTimes("2", "40", emptyList(), "90")!!.minutes)
    }

    @Test
    fun `an event keeps its own duration through edits until cleared`() {
        val event = OwnTask("Rehearsal", kind = Kind.Event, dueAt = draft, minutes = 0)
        val saved = event.withFormTimes("0", "40", emptyList(), "90")!!
        val kept = OwnTaskRules.create(saved, "event", draft)
        val edit = OwnTaskRules.draftOf(kept).copy(title = "Long rehearsal")
        assertEquals("90", eventDuration(edit))
        val renamed = edit.withFormTimes("0", "40", emptyList(), eventDuration(edit))!!
        assertEquals("90", OwnTaskRules.edited(kept, renamed).extra[OwnTaskRules.EXTRA_LENGTH])
        val cleared = edit.withFormTimes("0", "40", emptyList(), "")!!
        assertNull(OwnTaskRules.edited(kept, cleared).extra[OwnTaskRules.EXTRA_LENGTH])
        for (invalid in listOf("0", "-1", "1.5", "3601", "12345678901")) {
            assertNull(edit.withFormTimes("0", "40", emptyList(), invalid))
        }
    }

    @Test
    fun `a task Felix proposed keeps its steps' own dates and marks through the form`() {
        val steps = stepsOf(rowsOf(task, editing = false), task)
        assertEquals(listOf(null to draft, null to null), steps.map { it.from to it.dueAt })
        assertEquals(listOf(false, true), steps.map { it.anyOrder })
        // Not one of yours yet: no ids, each made as it's added.
        assertEquals(listOf("", ""), steps.map { it.id })
    }

    @Test
    fun `a task of yours edited keeps its steps' ids, dates and marks, and a step added has none`() {
        val steps = stepsOf(rowsOf(task, editing = true) + StepRow("Proofread", "30"), task)
        assertEquals(listOf("a1", "b2", ""), steps.map { it.id })
        assertEquals(listOf(draft, null, null), steps.map { it.dueAt })
        assertEquals(listOf(false, true, false), steps.map { it.anyOrder })
    }

    @Test
    fun `a row keeps its mark through a new title or a move, and its chip sets or clears it (D-109)`() {
        val rows = rowsOf(task, editing = true)
        assertEquals(listOf(false, true), changedRow(rows, 1, rows[1].copy(title = "Ask for two references")).map { it.anyOrder })
        assertEquals(listOf("Ask for a reference" to true, "First draft" to false), movedRow(rows, 1, -1).map { it.title to it.anyOrder })
        // Saved, the first step has none: it has no steps before it, and its row shows no chip to clear it.
        assertEquals(listOf(false, false), stepsOf(movedRow(rows, 1, -1), task).map { it.anyOrder })
        assertEquals(listOf(false), stepsOf(rows.drop(1), task).map { it.anyOrder })
        // Its chip: cleared, then set again.
        val cleared = changedRow(rows, 1, rows[1].copy(anyOrder = false))
        assertEquals(listOf(false, false), cleared.map { it.anyOrder })
        assertEquals(listOf(false, true), changedRow(cleared, 1, cleared[1].copy(anyOrder = true)).map { it.anyOrder })
    }
}
