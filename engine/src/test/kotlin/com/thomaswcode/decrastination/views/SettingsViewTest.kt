package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.HalfDay
import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.Rule
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.SettingsLimits
import com.thomaswcode.decrastination.settings.SettingsChanges
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.enrich.AiUsage
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.sync.protocol.UndoTidy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

/** Settings as the website gets them (W-14): each field with what it takes, so the page holds no limit of its own. */
class SettingsViewTest {

    private fun view(
        settings: Settings = Settings(),
        school: SchoolCalendar = SchoolCalendar(),
        memory: MemoryState = MemoryState(),
        held: Set<String> = emptySet(),
        writable: Boolean = true,
        tidyAt: Long? = null,
    ) = SettingsViews.of(settings, TaskState(), school, memory, AiUsage(), held, LONDON, writable, tidyAt = tidyAt)

    @Test
    fun `memory Undo belongs to writable settings and no Sunday questionnaire is offered`() {
        assertEquals(UndoTidy(123L), view(tidyAt = 123L).undoTidy)
        assertNull(view(writable = false, tidyAt = 123L).undoTidy)
        assertNull(view().undoTidy)
        assertFalse(view().pages.flatMap { it.fields }.any { it.name == "checkInMin" })
    }

    private fun SettingsView.field(name: String) = pages.flatMap { it.fields }.single { it.name == name }

    @Test
    fun `ordinary text settings always carry a string`() {
        val fields = view().pages.flatMap { it.fields }
        assertFalse(fields.any { it.kind == "optionalText" })
        val text = fields.filter { it.kind == SettingField.TEXT }
        assertTrue(text.isNotEmpty())
        assertTrue(text.all { (it.value as? JsonPrimitive)?.isString == true })
    }

    @Test
    fun `a browser's offered telling only with the box's key, and not while mirroring`() {
        fun push(key: String?, writable: Boolean) = SettingsViews.of(Settings(), TaskState(), SchoolCalendar(), MemoryState(), AiUsage(), emptySet(), LONDON, writable, pushKey = key).push
        assertEquals(PushView("made-up"), push("made-up", writable = true))
        assertEquals(listOf("felix", "timer"), PushView.CHANNELS.map { it.key })
        assertNull(push("made-up", writable = false))
        assertNull(push(null, writable = true))
    }

    @Test
    fun `what's the phone's alone is said, and Claude's calls are shown newest first`() {
        assertEquals(listOf("Blocking", "Calendar", "This phone's pairing", "The last crash"), view().phoneOnly)
        assertEquals(ModelEffort.table().size, view().efforts.size)
        assertTrue(view().efforts.first().startsWith(ModelEffort.table().first().first + ": "), view().efforts.first())
        val calls = listOf(CallRecord(1L, "older", effort = "high", outcome = "ok"), CallRecord(2L, "newer", effort = "high", outcome = "ok"))
        val shown = SettingsViews.of(Settings(), TaskState(), SchoolCalendar(), MemoryState(), AiUsage(), emptySet(), LONDON, true, calls).calls
        assertEquals(listOf(2L, 1L), shown.map { it.at })
        assertEquals(calls.last().details(LONDON), shown.first().details)
        assertTrue("newer" in shown.first().line, shown.first().line)
    }

    @Test
    fun `the pages are the phone's that are shared state, and leave out what's the phone's own`() {
        assertEquals(listOf("about", "school", "felix", "claude", "sources", "storage", "switches", "notifications"), view().pages.map { it.key })
        val names = view().pages.flatMap { it.fields }.map { it.name }
        for (phones in listOf("blockedApps", "blockedSites", "calendarWriteId", "aiKeyActive", "version")) assertFalse(phones in names, phones)
    }

    @Test
    fun `every field is a setting, one a change can reach`() {
        val settings = SettingsChanges.values(Settings())
        for (field in view().pages.flatMap { it.fields }) assertTrue(field.name in settings, field.name)
    }

    @Test
    fun `a number says its range, as the phone's page holds it`() {
        val check = view().field("felixDefaultCheckMin")
        assertEquals(SettingField.NUMBER, check.kind)
        assertEquals(SettingsLimits.FELIX_CHECK_MIN.first, check.min)
        assertEquals(SettingsLimits.FELIX_CHECK_MIN.last, check.max)
        assertEquals(JsonPrimitive(Settings().felixDefaultCheckMin), check.value)
    }

    @Test
    fun `a list gives its line count and the length of each line separately`() {
        val sheet = view()
        val profile = sheet.field("profileLines")
        assertEquals(SettingField.LINES, profile.kind)
        assertEquals(SettingsLimits.MAX_PROFILE_LINES, profile.maxLines)
        assertEquals(SettingsLimits.MAX_PROFILE_LINE, profile.maxLineLength)
        val leaves = sheet.field("felixLeaves")
        assertEquals(SettingField.LINES, leaves.kind)
        assertEquals(SettingsLimits.MAX_LEAVES, leaves.maxLines)
        assertEquals(SettingsLimits.MAX_LEAVE, leaves.maxLineLength)
        assertNull(sheet.field("mailVoice").maxLines)
        assertEquals(SettingsLimits.MAX_VOICE, sheet.field("mailVoice").max)
    }

    @Test
    fun `school's days are said as the phone says them`() {
        val school = SchoolCalendar(noSchool = listOf(NoSchool("2026-10-26", "2026-10-30", "half term")), halfDays = listOf(HalfDay("2026-11-02", 750)))
        assertEquals(listOf("No school, Mon 26 Oct to Fri 30 Oct · half term", "Half-day, Mon 2 Nov: ends 12:30"), view(school = school).school.map { it.line })
    }

    @Test
    fun `what Felix remembers can be deleted, the newest fact first`() {
        val memory = MemoryState(facts = listOf(Fact("sport", "football on Tuesdays", 1), Fact("travel", "away in June", 2)), rules = listOf(Rule("no messages before eight", 1)))
        val sheet = view(memory = memory)
        assertEquals(listOf("no messages before eight"), sheet.rules.map { it.line })
        assertEquals(listOf("travel: away in June", "sport: football on Tuesdays"), sheet.facts.map { it.line })
        assertTrue((sheet.rules + sheet.facts).all { it.delete != null })
        assertTrue(assertNotNull(sheet.factsRoom).endsWith("of the room for facts used."))
    }

    @Test
    fun `credentials say whether they're held, and never what they are`() {
        val groups = view(held = setOf("GmailAddress")).credentials
        assertEquals(listOf("Power Planner login", "Gmail"), groups.map { it.title })
        val gmail = groups.last().fields
        assertEquals(listOf(true, false), gmail.map { it.held })
        assertEquals(listOf(false, true), gmail.map { it.secret })
    }

    @Test
    fun `in mirror mode it's all there to read, and there's nothing to press`() {
        val memory = MemoryState(rules = listOf(Rule("a rule", 1)))
        val sheet = view(school = SchoolCalendar(halfDays = listOf(HalfDay("2026-11-02", 750))), memory = memory, writable = false)
        assertFalse(sheet.canChange)
        assertNull(sheet.school.single().delete)
        assertNull(sheet.rules.single().delete)
    }
}
