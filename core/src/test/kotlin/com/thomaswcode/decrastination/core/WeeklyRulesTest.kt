package com.thomaswcode.decrastination.core

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Weekly work (D-124): the rules in force, each week's task, and what's closed, kept and made as the weeks turn. */
class WeeklyRulesTest {

    @Test
    fun `only the Monday roll closes the earlier weekly task and makes its successor once`() {
        val original = roll().tasks.single().copy(workedMin = 17)
        val sunday = Fixtures.at("2026-11-01T23:59")
        val before = roll(listOf(original), now = sunday)
        assertEquals(original, before.tasks.single())
        val boundary = Fixtures.at("2026-11-02T00:00")
        val after = roll(before.tasks, before.weeksDeleted, now = boundary)
        val ended = after.tasks.single { it.id == original.id }
        assertEquals(Status.Missed, ended.status)
        assertEquals(sunday, ended.doneAt)
        assertEquals(17, ended.workedMin)
        val next = after.tasks.single { it.isOpen }
        assertEquals(nextWeek.toString(), next.weekly?.week)
        assertEquals(180, next.sourceEffortMin)
        assertEquals(after, roll(after.tasks, after.weeksDeleted, now = boundary))
    }

    private val friday = Fixtures.at("2026-10-30T12:00")
    private val thisWeek = LocalDate.parse("2026-10-26")
    private val nextWeek = LocalDate.parse("2026-11-02")
    private val guitar = WeeklyRule("g", "Guitar practice", 180, where = "home", subject = "Music", setAt = friday)

    private fun rule(minutes: Int = 180, setAt: Long = Fixtures.at("2026-10-01T12:00")) = WeeklyRule("g", "Guitar practice", minutes, setAt = setAt)

    private fun applied(vararg changes: Change) = changes.mapIndexed { i, c -> Instruction("i$i", "", at = i.toLong(), state = InstructionStatus.Applied, changes = listOf(c), appliedAt = i.toLong()) }

    private fun roll(tasks: List<TaskItem> = emptyList(), deleted: List<WeeklyMark> = emptyList(), rules: List<WeeklyRule> = listOf(guitar), now: Long = friday) = WeeklyRules.roll(tasks, deleted, rules, now, LONDON)

    @Test
    fun `a rule changed later replaces it, and one ended is gone`() {
        val four = guitar.copy(minutes = 240)
        val other = WeeklyRule("r", "Reading", 60)
        assertEquals(listOf(four, other), WeeklyRules.inForce(applied(Change(ChangeType.Weekly, weekly = guitar), Change(ChangeType.Weekly, weekly = other), Change(ChangeType.Weekly, weekly = four))))
        assertEquals(listOf(other), WeeklyRules.inForce(applied(Change(ChangeType.Weekly, weekly = guitar), Change(ChangeType.Weekly, weekly = other), Change(ChangeType.WeeklyEnd, weekly = guitar))))
    }

    @Test
    fun `the week it's set in takes a share of the days left, and a later week the whole, made on its Monday`() {
        val tasks = roll().tasks
        assertEquals(listOf(thisWeek.toString()), tasks.map { it.weekly?.week })
        // Friday, Saturday and Sunday of three hours: 77 minutes, to the nearest five.
        assertEquals(listOf(75), tasks.map { it.sourceEffortMin })
        assertEquals(listOf(25, 180), listOf(WeeklyRules.share(180, 1), WeeklyRules.share(180, 7)))
        val monday = roll(tasks, now = Fixtures.at("2026-11-02T00:10")).tasks.filter { it.isOpen }
        assertEquals(listOf(nextWeek.toString() to 180), monday.map { it.weekly?.week to it.sourceEffortMin })
        // One task of the week's total, no steps: nothing places it.
        assertTrue(monday.single().subSteps.isEmpty())
    }

    @Test
    fun `a weekly task is your own, for home as the rule says, with a soft deadline`() {
        val task = roll().tasks.first()
        assertEquals(Source.Own, task.source)
        assertEquals(Kind.Revision, task.kind)
        assertEquals("Music", task.className)
        assertEquals("home", task.extra[OwnTaskRules.EXTRA_WHERE])
        assertEquals(Fixtures.at("2026-11-01T23:59"), task.dueAt)
        assertNull(task.realDeadline)
        assertFalse(task.hardDeadline)
        assertFalse(task.hardAt(Fixtures.at("2026-11-01T23:00")))
    }

    @Test
    fun `changing a weekly task keeps its deadline soft`() {
        val task = roll().tasks.first()
        val edited = OwnTaskRules.edited(task, OwnTaskRules.draftOf(task).copy(minutes = 90))
        assertEquals(90, edited.sourceEffortMin)
        assertEquals(task.dueAt, edited.dueAt)
        assertNull(edited.realDeadline)
    }

    @Test
    fun `a week's task is one task however often it's rolled`() {
        val first = roll()
        assertEquals(first, roll(first.tasks, first.weeksDeleted))
    }

    @Test
    fun `a week you've deleted stays gone, when its rule ends and comes back too`() {
        val first = roll().tasks.single()
        val deleted = listOf(first.weekly!!)
        assertEquals(emptyList(), roll(emptyList(), deleted).tasks)
        val ended = roll(emptyList(), deleted, rules = emptyList())
        assertEquals(deleted, ended.weeksDeleted)
        assertEquals(emptyList(), roll(ended.tasks, ended.weeksDeleted).tasks)
    }

    @Test
    fun `a deleted week gone by is let go`() {
        val first = roll()
        val rolled = roll(first.tasks, listOf(first.tasks.first().weekly!!), now = Fixtures.at("2026-11-02T09:00"))
        assertEquals(emptyList(), rolled.weeksDeleted)
    }

    @Test
    fun `a week that's over closes as missed with its minutes kept, and the next is made`() {
        val first = roll()
        val worked = first.tasks.map { if (it.weekly?.week == thisWeek.toString()) it.copy(workedMin = 60) else it }
        val rolled = roll(worked, first.weeksDeleted, now = Fixtures.at("2026-11-02T00:10"))
        val closed = rolled.tasks.first { it.weekly?.week == thisWeek.toString() }
        assertEquals(Status.Missed, closed.status)
        assertEquals(60, closed.workedMin)
        assertEquals(Fixtures.at("2026-11-01T23:59"), closed.doneAt)
        assertEquals(listOf("2026-11-02"), rolled.tasks.filter { it.isOpen }.map { it.weekly?.week })
    }

    @Test
    fun `no week's made for the weeks the phone was off`() {
        val first = roll()
        val rolled = roll(first.tasks, first.weeksDeleted, now = Fixtures.at("2026-11-18T09:00"))
        assertEquals(listOf("2026-11-16"), rolled.tasks.filter { it.isOpen }.map { it.weekly?.week })
    }

    @Test
    fun `a rule ended closes a week worked on and lets the rest go`() {
        val first = roll()
        val worked = first.tasks.map { if (it.weekly?.week == thisWeek.toString()) it.copy(workedMin = 30) else it }
        val rolled = roll(worked, first.weeksDeleted, rules = emptyList())
        assertEquals(listOf(Status.Missed), rolled.tasks.map { it.status })
    }

    @Test
    fun `a rule brought back opens its week again`() {
        val first = roll()
        val worked = first.tasks.map { if (it.weekly?.week == thisWeek.toString()) it.copy(workedMin = 30) else it }
        val ended = roll(worked, first.weeksDeleted, rules = emptyList())
        val back = roll(ended.tasks, ended.weeksDeleted)
        assertEquals(listOf(Status.Open), back.tasks.map { it.status })
        assertEquals(30, back.tasks.first().workedMin)
        assertNull(back.tasks.first().doneAt)
    }

    @Test
    fun `a rule changed leaves the week under way, and next week's is made from it`() {
        val first = roll()
        val changed = listOf(guitar.copy(minutes = 240, setAt = friday + 1))
        assertEquals(listOf(75), roll(first.tasks, first.weeksDeleted, rules = changed).tasks.map { it.sourceEffortMin })
        val monday = roll(first.tasks, first.weeksDeleted, rules = changed, now = Fixtures.at("2026-11-02T09:00"))
        assertEquals(listOf(240), monday.tasks.filter { it.isOpen }.map { it.sourceEffortMin })
    }

    @Test
    fun `a week you say is all done counts as all of it`() {
        val task = roll().tasks.first()
        assertEquals(75, WeeklyRules.doneMin(task.copy(status = Status.Done, doneAt = friday)))
        assertEquals(90, WeeklyRules.doneMin(task.copy(status = Status.Done, doneAt = friday, workedMin = 90)))
        assertEquals(0, WeeklyRules.doneMin(task.copy(status = Status.Missed)))
    }

    @Test
    fun `done minutes count time kept and steps ticked once each`() {
        val task = roll().tasks.first().copy(workedMin = 40, subSteps = listOf(SubStep("a", 45, done = true, timedMin = 40), SubStep("b", 30, done = true, byHand = true), SubStep("c", 45)))
        assertEquals(75, WeeklyRules.doneMin(task))
    }

}
