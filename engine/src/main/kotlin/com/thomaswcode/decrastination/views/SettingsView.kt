package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.core.HalfDay
import com.thomaswcode.decrastination.core.Lessons
import com.thomaswcode.decrastination.core.Memories
import com.thomaswcode.decrastination.core.MemoryState
import com.thomaswcode.decrastination.core.NoSchool
import com.thomaswcode.decrastination.core.SchoolCalendar
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.SettingsLimits
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.enrich.AiUsage
import com.thomaswcode.decrastination.enrich.ModelEffort
import com.thomaswcode.decrastination.settings.SettingsChanges
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.DeleteFact
import com.thomaswcode.decrastination.sync.protocol.DeleteHalfDay
import com.thomaswcode.decrastination.sync.protocol.DeleteNoSchool
import com.thomaswcode.decrastination.sync.protocol.DeleteRule
import com.thomaswcode.decrastination.ui.Format
import com.thomaswcode.decrastination.ui.NeedsPage
import com.thomaswcode.decrastination.ui.SetupPage
import com.thomaswcode.decrastination.ui.SwitchesPage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Settings as the website draws them (W-14), the pages that are shared state: each field with what it takes, so the page draws
 * inputs and sends what changed, and no limit is written twice.
 */
@Serializable
data class SettingsView(
    val pages: List<SettingsPage>,
    val school: List<ListLine>,
    val rules: List<ListLine>,
    val facts: List<ListLine>,
    val factsRoom: String? = null,
    val maxRule: Int = Memories.MAX_TEXT,
    val credentials: List<CredentialGroup>,
    /** Whether anything can be changed here: the server applies commands. */
    val canChange: Boolean,
    /** How hard Claude thinks, by job, and its calls, newest first. */
    val efforts: List<String> = emptyList(),
    val effortNote: String = SetupPage.EFFORT_NOTE,
    val calls: List<CallLine> = emptyList(),
    /** What's in the phone's Settings and not here. */
    val phoneOnly: List<String> = PHONE_ONLY,
    /** A browser told with its tab closed (W-9): there once the server's applying commands with the box's keys set. */
    val push: PushView? = null,
    /** The storage and its allowances, as the server last read them (6.10.0); none till it has. */
    val storage: StorageView? = null,
)

/** What's needed to ask to be told in a browser: the box's public [key], and what can be asked for. */
@Serializable
data class PushView(val key: String, val channels: List<PushChannel> = CHANNELS) {
    companion object {
        const val FELIX = "felix"
        const val TIMER = "timer"
        val CHANNELS = listOf(PushChannel(FELIX, "Felix's messages"), PushChannel(TIMER, "When a timer ends"))
    }
}

@Serializable
data class PushChannel(val key: String, val label: String)

/** A call to Claude, a line of it, and all of it to open. */
@Serializable
data class CallLine(val at: Long, val line: String, val details: String)

/** The phone's Settings that are its own: they're about the phone, so they stay there. */
private val PHONE_ONLY = listOf("Blocking", "Calendar", "This phone's pairing", "The last crash")

@Serializable
data class SettingsPage(val key: String, val title: String, val says: String, val fields: List<SettingField>, val note: String? = null)

/** A setting: which, its words, what kind of input it takes, what it holds, and its range. */
@Serializable
data class SettingField(
    val name: String,
    val label: String,
    val kind: String,
    val value: JsonElement,
    val min: Int? = null,
    val max: Int? = null,
    /** The class codes a [CLASSES] field asks about. */
    val codes: List<String> = emptyList(),
    /** A [LINES] field's two independent limits, applied after trimming and dropping blank lines. */
    val maxLines: Int? = null,
    val maxLineLength: Int? = null,
) {
    companion object {
        const val NUMBER = "number"
        const val OPTIONAL_NUMBER = "optionalNumber"
        const val TIME = "time"
        const val SWITCH = "switch"
        const val TEXT = "text"
        const val OPTIONAL_TEXT = "optionalText"
        const val LINES = "lines"

        /** Words of many lines, kept as one text: how you write. */
        const val LONG_TEXT = "longText"
        const val CLASSES = "classes"
    }
}

/** A row of what's saved at once, and what deletes it. */
@Serializable
data class ListLine(val line: String, val delete: Action? = null)

/** Sign-ins for one source. */
@Serializable
data class CredentialGroup(val title: String, val fields: List<CredentialField>)

/** One credential: its name to the server, its words, and whether the server holds one. Never what it is. */
@Serializable
data class CredentialField(val name: String, val label: String, val secret: Boolean, val held: Boolean)

/** Who Felix never speaks up about unasked (D-184), as Settings asks it. */
const val LEAVES = "Who he doesn't message you about unasked, a name or address a line: they stay on your list"

object SettingsViews {
    private val SCHOOL_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /** The pages at [now], as [asked] says. [held] names the credentials the server has. */
    fun of(
        asked: Settings,
        tasks: TaskState,
        school: SchoolCalendar,
        memory: MemoryState,
        usage: AiUsage,
        held: Set<String>,
        now: Long,
        zone: ZoneId,
        writable: Boolean,
        calls: List<CallRecord> = emptyList(),
        pushKey: String? = null,
    ): SettingsView {
        val values = SettingsChanges.values(asked)
        fun field(name: String, label: String, kind: String, min: Int? = null, max: Int? = null, codes: List<String> = emptyList()) =
            SettingField(name, label, kind, values.getValue(name), min, max, codes = codes)
        fun number(name: String, label: String, range: IntRange) = field(name, label, SettingField.NUMBER, range.first, range.last)
        fun lines(name: String, label: String, count: Int, length: Int) =
            SettingField(name, label, SettingField.LINES, values.getValue(name), maxLines = count, maxLineLength = length)
        val pages = listOf(
            SettingsPage(
                "about", "About you", "Your year, your subjects, and what Claude should know",
                listOf(
                    number("yearGroupStart", "The September you went into Year 12", SettingsLimits.YEAR_GROUP_START),
                    number("ankiTextbook", "Current German textbook", SettingsLimits.TEXTBOOK),
                    lines("profileLines", "What you'd have Claude know, a line each", SettingsLimits.MAX_PROFILE_LINES, SettingsLimits.MAX_PROFILE_LINE),
                    field("classMap", "Each class: its subject, or the Power Planner class it is, so its lessons go with it", SettingField.CLASSES, max = SettingsLimits.MAX_NAME, codes = classCodes(asked, tasks)),
                    field("mailVoice", "${NeedsPage.VOICE}. ${NeedsPage.VOICE_NOTE}", SettingField.LONG_TEXT, max = SettingsLimits.MAX_VOICE),
                ),
                "Sent to Claude with every call, with your school days and what's remembered.",
            ),
            SettingsPage("school", "School", "Days with no school, and half-days", emptyList()),
            SettingsPage(
                "felix", "Felix", "His name, when he asks, and what he remembers",
                listOf(
                    field("felixName", "His name", SettingField.TEXT, max = SettingsLimits.MAX_NAME),
                    field("felixLine", "Who he is", SettingField.TEXT, max = SettingsLimits.MAX_FELIX_LINE),
                    number("felixDefaultCheckMin", "He checks again after, if he doesn't say (minutes)", SettingsLimits.FELIX_CHECK_MIN),
                    field("felixSearches", "He searches the web when a message needs it (about 5¢ a search)", SettingField.SWITCH),
                    lines("felixLeaves", LEAVES, SettingsLimits.MAX_LEAVES, SettingsLimits.MAX_LEAVE),
                ),
            ),
            SettingsPage(
                "claude", "Claude", "Its cap, and this month's cost",
                listOf(
                    field("aiMonthlyCapUsd", "Monthly cap ($, blank for none)", SettingField.OPTIONAL_NUMBER, SettingsLimits.CAP_USD.first, SettingsLimits.CAP_USD.last),
                ),
                "This month: $%.2f in %d calls.".format(Locale.UK, usage.spentUsd, usage.calls),
            ),
            SettingsPage(
                "sources", "Sources", "Teams, Power Planner, AnkiDroid and Gmail",
                listOf(
                    field("gmailFinishes", "When you finish a starred email's work here, unstar and archive it in Gmail", SettingField.SWITCH),
                    field("teamsAutoSync", "Sync Teams automatically", SettingField.SWITCH),
                    field("teamsFirstUnlockMin", "First unlock after", SettingField.TIME),
                    number("teamsSyncEveryMin", "Then every (minutes)", SettingsLimits.TEAMS_EVERY_MIN),
                ),
            ),
            SettingsPage("storage", "Storage", "What the box, R2 and B2 hold, beside their free allowances", emptyList()),
            // Claude, the box and R2 switched on or off (D-189): the server's own, read and changed apart from these.
            SettingsPage("switches", SwitchesPage.TITLE, SwitchesPage.SAYS, emptyList()),
            SettingsPage(
                "notifications", "Notifications", "The morning briefing and Sunday's check-in",
                listOf(
                    field("briefingWeekdayMin", "Morning briefing, school days", SettingField.TIME),
                    field("briefingWeekendMin", "Morning briefing, weekends and days off", SettingField.TIME),
                    field("checkInMin", "Sunday check-in", SettingField.TIME),
                ),
            ),
        )
        return SettingsView(
            pages = pages,
            school = school.noSchool.map { entry -> ListLine(schoolLine(entry), DeleteNoSchool(entry).takeIf { writable }) } +
                school.halfDays.map { entry -> ListLine(schoolLine(entry), DeleteHalfDay(entry).takeIf { writable }) },
            rules = memory.rules.map { rule -> ListLine(rule.text + (Memories.held(rule.until, null, { null }, zone)?.let { " ($it)" } ?: ""), DeleteRule(rule).takeIf { writable }) },
            facts = memory.facts.asReversed().map { fact ->
                val titles = tasks.tasks.associate { it.id to it.title }
                ListLine("${fact.topic}: ${fact.text}" + (Memories.held(fact.until, fact.taskId, titles::get, zone)?.let { " ($it)" } ?: ""), DeleteFact(fact).takeIf { writable })
            },
            factsRoom = memory.facts.takeIf { it.isNotEmpty() }?.let { "${Memories.chars(it) * 100 / Memories.FACT_BUDGET_CHARS}% of the room for facts used." },
            efforts = ModelEffort.table().map { (effort, jobs) -> "$effort: $jobs" },
            calls = calls.asReversed().map { CallLine(it.at, SetupPage.callLine(it, zone), it.details(zone)) },
            push = pushKey?.takeIf { writable }?.let { PushView(it) },
            credentials = CREDENTIALS.map { (title, fields) -> CredentialGroup(title, fields.map { (name, label, secret) -> CredentialField(name, label, secret, name in held) }) },
            canChange = writable,
        )
    }

    private fun day(text: String) = runCatching { LocalDate.parse(text).format(SCHOOL_DAY) }.getOrDefault(text)

    private fun schoolLine(entry: NoSchool): String {
        val days = if (entry.from == entry.to) day(entry.from) else "${day(entry.from)} to ${day(entry.to)}"
        return "No school, $days" + entry.label.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    }

    private fun schoolLine(entry: HalfDay) = "Half-day, ${day(entry.date)}: ends %02d:%02d".format(Locale.UK, entry.endsAtMin / 60, entry.endsAtMin % 60)

    /** Each class code the tasks give, those named already, and the timetable's classes but its study period, as the phone's page lists them. */
    private fun classCodes(asked: Settings, tasks: TaskState): List<String> =
        (asked.classMap.keys + tasks.tasks.mapNotNull { it.className?.trim()?.takeIf(String::isNotEmpty) } +
            tasks.timetable?.classes.orEmpty().map { it.name.trim() }.filter { it.isNotEmpty() && !it.equals(Lessons.FREE_PERIOD, ignoreCase = true) })
            .distinct().sorted().take(SettingsLimits.MAX_CLASSES)

    /** The sources' sign-ins the website can give (W-19): their names as the server's `Secret`s. */
    private val CREDENTIALS = listOf(
        "Power Planner login" to listOf(Triple("PowerPlannerUsername", "Username", false), Triple("PowerPlannerPassword", "Password", true)),
        "Gmail" to listOf(Triple("GmailAddress", "Address", false), Triple("GmailAppPassword", "App password", true)),
    )
}
