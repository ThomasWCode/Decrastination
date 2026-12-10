package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.By
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Enrichment
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Note
import com.thomaswcode.decrastination.core.NoteScope
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.SubStep
import com.thomaswcode.decrastination.core.TaskItem
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a task's sheet says of its notes, its instructions and its next step (UI-09). */
class TaskSheetModelTest {

    private fun task(id: String, minutes: Int) = TaskItem(
        id = "teams:$id", source = Source.Teams, sourceId = id, title = id, dueAt = Fixtures.at("2026-10-12T23:59"), kind = Kind.Homework,
        sourceEffortMin = minutes, firstSeenAt = Fixtures.at("2026-10-12T08:00"), lastSeenAt = Fixtures.at("2026-10-12T08:00"),
    )

    @Test
    fun `a task's notes are listed, its own then the standing ones it matches, each with who wrote it and when, none deleted`() {
        val now = Fixtures.at("2026-10-12T18:00")
        val sheet = task("sheet", 30).copy(className = "12X/Ph1")
        val notes = listOf(
            Note("n2", "on sheets, not in the book", Fixtures.at("2026-10-10T17:00"), By.You, scope = NoteScope(subject = "Physics")),
            Note("n1", "show the working", Fixtures.at("2026-10-12T17:00"), By.Felix, taskId = sheet.id),
            Note("n3", "deleted", Fixtures.at("2026-10-12T17:00"), By.You, taskId = sheet.id, deletedAt = now),
            Note("n4", "another task's", Fixtures.at("2026-10-12T17:00"), By.You, taskId = "teams:other"),
        )
        assertEquals(
            listOf(TaskSheetModel.Noted("n1", "Fe, today 17:00: show the working"), TaskSheetModel.Noted("n2", "Note for every Physics task: on sheets, not in the book (yours, Sat 10 Oct 17:00)", "every Physics task")),
            TaskSheetModel.notes(sheet, notes, mapOf("12X/Ph1" to "Physics"), "Fe", now, LONDON),
        )
    }

    @Test
    fun `the instructions on a task are those about it or changing it, the newest first`() {
        fun applied(id: String, text: String, about: String?, changes: List<Change> = emptyList(), at: Long) =
            Instruction(id, text, About(taskId = about), at = at, state = InstructionStatus.Applied, changes = changes, appliedAt = at)
        val all = listOf(
            applied("1", "It's due Friday", "teams:a", at = 1),
            applied("2", "Do b after a", "teams:b", listOf(Change(ChangeType.After, taskId = "teams:a", afterTaskId = "teams:b")), at = 2),
            applied("3", "Nothing on Sunday", null, at = 3),
        )
        assertEquals(listOf("Do b after a", "It's due Friday"), TaskSheetModel.instructions(all, "teams:a"))
        assertEquals(listOf("Do b after a"), TaskSheetModel.instructions(all, "teams:b"))
    }

    @Test
    fun `a task's next step on its sheet is its first still to do, its reading's suggestion only where it has no steps`() {
        val read = task("a", 40).let { it.copy(enrichment = Enrichment(inputHash = Enrichments.inputHash(it), by = "test", at = it.firstSeenAt, nextStep = "Read the four questions")) }
        // Its steps ticked as they're done: the first not ticked, whatever its reading said; none once all are.
        val stepped = read.copy(subSteps = listOf(SubStep("Read the four questions", 15, done = true), SubStep("Research", 25)))
        assertEquals("Research", TaskSheetModel.nextStep(stepped))
        assertNull(TaskSheetModel.nextStep(stepped.copy(subSteps = stepped.subSteps.map { it.copy(done = true) })))
        // With none, its reading's suggestion, as it was read.
        assertEquals("Read the four questions", TaskSheetModel.nextStep(read))
        assertNull(TaskSheetModel.nextStep(task("b", 40)))
        // Finished (handed in with its steps not ticked here, or done as its source says): none.
        assertNull(TaskSheetModel.nextStep(stepped.copy(status = Status.Done)))
        assertNull(TaskSheetModel.nextStep(read.copy(status = Status.Done)))
    }
}
