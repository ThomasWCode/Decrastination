package com.thomaswcode.decrastination.enrich

import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Change
import com.thomaswcode.decrastination.core.ChangeType
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.OwnStep
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.WeeklyRule
import com.thomaswcode.decrastination.core.WeeklyRules
import com.thomaswcode.decrastination.core.newStepId
import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.learn.EventJudge
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The string, if it's filled in: an unused field is empty, as the answers' schemas have no nullable fields. */
internal fun String?.filled(): String? = this?.takeIf { it.isNotBlank() }

/** Claude's reading of an instruction, checked: changes the app can make, or why there are none. */
object InstructionAnswers {

    sealed interface Reading {
        /** For your reply to Felix's question ([com.thomaswcode.decrastination.core.Instruction.answer]): whether it answers it; true for any other. */
        val answers: Boolean

        data class Changes(val changes: List<Change>, override val answers: Boolean = true) : Reading

        /** Nothing to apply: what Claude found unclear, or why its answer couldn't be used. */
        data class Unclear(val why: String, override val answers: Boolean = true) : Reading
    }

    @Serializable
    private data class Answer(val understood: Boolean, val question: String? = null, val changes: List<Given> = emptyList(), val answersQuestion: Boolean = true)

    /** One change as Claude gives it, before it's checked ([change]). */
    @Serializable
    internal data class Given(
        val type: String,
        val taskId: String? = null,
        val afterTaskId: String? = null,
        val eventKey: String? = null,
        val eventTime: String? = null,
        val minutes: Int? = null,
        val date: String? = null,
        val endDate: String? = null,
        val time: String? = null,
        val endTime: String? = null,
        val title: String = "",
        val steps: List<GivenStep> = emptyList(),
        /** The chat's only ([ChatPrompts]): a Minutes total that's the app's estimate at the student's pace. */
        val paced: Boolean = false,
        /** The chat's only (G8): a DueBy at this class's next lesson, its date and time the app's to set. */
        val lesson: String = "",
    ) {
        /** As given, but an empty string or a minutes of -1 is none: the schema has no nullable fields ([InstructionPrompts.CHANGE_FIELDS]). */
        fun normalised(): Given = copy(
            taskId = taskId.filled(), afterTaskId = afterTaskId.filled(), eventKey = eventKey.filled(), eventTime = eventTime.filled(),
            minutes = minutes?.takeIf { it >= 0 }, date = date.filled(), endDate = endDate.filled(),
            time = time.filled(), endTime = endTime.filled(),
        )
    }

    /** A step of a [ChangeType.Steps] change, its dates empty for none. */
    @Serializable
    internal data class GivenStep(val title: String = "", val minutes: Int = 0, val startDate: String = "", val dueDate: String = "", val where: String = "anywhere", val anyOrder: Boolean = false)

    private val json = Json { ignoreUnknownKeys = true }

    /** More changes than this is a misreading, not an instruction. */
    const val MAX_CHANGES = 40
    private const val DAY_MS = 24 * 3_600_000L

    /**
     * [text] as Claude's reading, checked against what there is: the [tasks] it names must be
     * listed, the [events] too, and every date and time must read and be plausible. One change that
     * can't be made and none are: you're told why, and can write it again.
     */
    fun parse(text: String, tasks: List<TaskItem>, events: List<CalendarEvent>, about: About, now: Long, zone: ZoneId, rules: List<WeeklyRule> = emptyList()): Reading {
        val answer = runCatching { json.decodeFromString(Answer.serializer(), text) }.getOrNull()
            ?: return Reading.Unclear("Claude's answer couldn't be read")
        if (!answer.understood || answer.changes.isEmpty()) {
            return Reading.Unclear(answer.question?.trim()?.takeIf { it.isNotEmpty() }?.take(300) ?: "Claude couldn't turn it into a change the app can make", answer.answersQuestion)
        }
        if (answer.changes.size > MAX_CHANGES) return Reading.Unclear("Claude read it as ${answer.changes.size} changes, more than the $MAX_CHANGES the app takes", answer.answersQuestion)
        val byId = tasks.associateBy { it.id }
        // The event it's about counts even if it's past the fortnight read.
        val titles = events.associate { EventJudge.key(it) to it.title } + listOfNotNull(about.eventKey?.let { it to (about.eventTitle ?: it) })
        val given = answer.changes.map(Given::normalised)
        // A task's steps checked against the deadline this same reading gives it (F-06).
        val due = projected(given, byId, now, zone)
        // Its new weekly rules counted as they come, so one reading can't go past the most there can be.
        val soFar = rules.toMutableList()
        val changes = given.map { g ->
            val against = if (g.type == ChangeType.Steps.name) due else byId
            change(g, against, titles, now, zone, soFar)?.also { counted(soFar, it) } ?: return Reading.Unclear("Claude's reading couldn't be used: ${problem(g, against, titles)}", answer.answersQuestion)
        }
        stepsProblem(changes, byId)?.let { return Reading.Unclear("Claude's reading couldn't be used: $it", answer.answersQuestion) }
        // Tasks waiting on each other in a circle within this one reading: none could ever be started.
        if (InstructionRules.makesCircle(changes, emptyList())) return Reading.Unclear("Claude's reading would have tasks wait for each other in a circle", answer.answersQuestion)
        return Reading.Changes(changes, answer.answersQuestion)
    }

    /**
     * [g] as a change the app can make, checked against the [tasks] and [events] there are, and a weekly rule against the
     * [rules] in force; null if it can't be.
     */
    internal fun change(g: Given, tasks: Map<String, TaskItem>, events: Map<String, String>, now: Long, zone: ZoneId, rules: List<WeeklyRule> = emptyList()): Change? {
        val type = ChangeType.entries.firstOrNull { it.name == g.type } ?: return null
        val task = g.taskId?.takeIf { it in tasks }
        return when (type) {
            ChangeType.NotATask -> task?.let { Change(type, taskId = it) }
            ChangeType.StartFrom -> task?.let { id -> at(g.date, g.time, LocalTime.MIDNIGHT, zone)?.takeIf { plausible(it, now) }?.let { Change(type, taskId = id, time = it) } }
            ChangeType.DueBy -> task?.let { id -> at(g.date, g.time, LocalTime.of(23, 59), zone)?.takeIf { plausible(it, now) }?.let { Change(type, taskId = id, time = it) } }
            // At least a minute for each of its steps, as yours are shared out over them.
            // A paced total keeps the app's estimate it came from, and the task's content, as they are now.
            ChangeType.Minutes -> task?.let { id ->
                val t = tasks.getValue(id)
                g.minutes?.takeIf { it in OwnTaskRules.minutesFor(t) }?.let {
                    Change(type, taskId = id, minutes = it, pacedFrom = t.appEffortMin.takeIf { g.paced }, pacedHash = Enrichments.inputHash(t).takeIf { g.paced })
                }
            }
            ChangeType.After -> task?.let { id -> g.afterTaskId?.takeIf { it in tasks && it != id }?.let { Change(type, taskId = id, afterTaskId = it) } }
            ChangeType.EventTime -> g.eventKey?.takeIf { it in events }?.let { key ->
                val answer = when (g.eventTime) {
                    "free" -> "free"
                    "busy" -> "busy"
                    "hours" -> g.minutes?.takeIf { it in 1..24 * 60 }?.let { "load:$it" }
                    else -> null
                } ?: return null
                Change(type, eventKey = key, eventTitle = events[key], eventAnswer = answer)
            }
            // A stretch of dates, not a weekday: the school calendar holds dates (PL-16).
            ChangeType.NoSchool -> {
                val first = day(g.date, now) ?: return null
                val last = g.endDate?.let { day(it, now) ?: return null } ?: first
                if (last < first) return null
                Change(type, date = first, endDate = last)
            }
            ChangeType.HalfDay -> {
                val date = day(g.date, now) ?: return null
                val end = minute(g.endTime) ?: return null
                Change(type, date = date, endMin = end)
            }
            // The same work as another listed task (DX-15), which is kept.
            ChangeType.SameAs -> task?.let { id -> g.afterTaskId?.takeIf { it in tasks && it != id }?.let { Change(type, taskId = id, afterTaskId = it) } }
            // A task's name in the app: not one derived from Anki's counts, whose name is their count.
            ChangeType.Rename -> task?.takeIf { !tasks.getValue(it).derived }?.let { id -> g.title.trim().takeIf { it.isNotEmpty() }?.let { Change(type, taskId = id, title = it.take(OwnTaskRules.MAX_TITLE)) } }
            // Any task's steps but Anki's, which are its cards, each with
            // its minutes and its dates readable (AI-19).
            ChangeType.Steps -> task?.takeIf { !tasks.getValue(it).derived && tasks.getValue(it).source != Source.Anki }?.let { id ->
                // A step's dates: readable, in range, its start not after its end, and neither after the task's day.
                val dueDay = tasks.getValue(id).dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                fun dayOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
                val steps = g.steps.takeIf { it.isNotEmpty() && it.size <= OwnTaskRules.MAX_STEPS }?.map { s ->
                    if (s.title.isBlank() || s.minutes < 1) return null
                    val from = s.startDate.takeIf { it.isNotBlank() }?.let { at(it, null, LocalTime.MIDNIGHT, zone)?.takeIf { t -> plausible(t, now) } ?: return null }
                    val due = s.dueDate.takeIf { it.isNotBlank() }?.let { at(it, null, LocalTime.of(23, 59), zone)?.takeIf { t -> plausible(t, now) } ?: return null }
                    if (from != null && due != null && from > due) return null
                    if (dueDay != null && listOfNotNull(from, due).any { dayOf(it) > dueDay }) return null
                    OwnStep(
                        title = s.title.trim().take(OwnTaskRules.MAX_TITLE),
                        minutes = s.minutes,
                        from = from,
                        dueAt = due,
                        where = s.where.takeIf { it == "home" || it == "anywhere" },
                        anyOrder = s.anyOrder,
                    )
                } ?: return null
                Change(type, taskId = id, steps = steps)
            }
            // Work every week (D-124), a new rule or a listed one changed; and a listed one ended.
            ChangeType.Weekly -> weeklyRule(g, rules, now)?.let { Change(type, weekly = it) }
            ChangeType.WeeklyEnd -> rules.firstOrNull { it.id == g.afterTaskId }?.let { Change(type, weekly = it) }
        }
    }

    /** [change] counted among the [rules] so far, where it's a weekly rule, replacing the one of that id. */
    internal fun counted(rules: MutableList<WeeklyRule>, change: Change) {
        if (change.type != ChangeType.Weekly) return
        val rule = change.weekly ?: return
        rules.removeAll { it.id == rule.id }
        rules += rule
    }

    /**
     * [g], a Weekly change, as a rule: its [Given.title] and [Given.minutes] the week's whole, and in its [Given.eventKey] what
     * else was said, as kind:value joined by semicolons (`where`, `subject`). With [Given.afterTaskId] it changes that listed
     * rule, keeping all it doesn't say. Null if it can't be kept.
     */
    private fun weeklyRule(g: Given, rules: List<WeeklyRule>, now: Long): WeeklyRule? {
        val old = g.afterTaskId?.let { id -> rules.firstOrNull { it.id == id } ?: return null }
        if (old == null && rules.size >= WeeklyRules.MAX_RULES) return null
        val said = g.eventKey.orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }.associate { part ->
            part.substringBefore(':').trim().lowercase() to part.substringAfter(':', "").trim()
        }
        if (said.keys.any { it !in setOf("where", "subject") }) return null
        val title = g.title.trim().take(WeeklyRules.MAX_TITLE).ifEmpty { old?.title ?: return null }
        val minutes = (g.minutes ?: old?.minutes)?.takeIf { it in WeeklyRules.MINUTES } ?: return null
        val where = said["where"]?.takeIf { it == "home" || it == "anywhere" } ?: if ("where" in said) return null else old?.where ?: "anywhere"
        val subject = said["subject"]?.take(OwnTaskRules.MAX_CLASS)?.takeIf { it.isNotEmpty() } ?: old?.subject
        return WeeklyRule(old?.id ?: newStepId(), title, minutes, where, subject, setAt = now)
    }

    /**
     * [tasks] with the due dates [given] sets them (the last for a task, where one reads), so a task's steps are checked
     * against the deadline the same answer gives it: one it extends lets a step be dated inside the extension, and one it
     * shortens refuses a step past it (F-06), as applying the two one after the other would.
     */
    internal fun projected(given: List<Given>, tasks: Map<String, TaskItem>, now: Long, zone: ZoneId): Map<String, TaskItem> =
        given.filter { it.type == ChangeType.DueBy.name }.fold(tasks) { map, g ->
            val due = change(g, map, emptyMap(), now, zone) ?: return@fold map
            val id = due.taskId ?: return@fold map
            map + (id to map.getValue(id).copy(dueAt = due.time))
        }

    /**
     * Why a split among [changes] can't be taken (AI-19): its steps don't add up to its task's
     * minutes, and no Minutes change among them gives that new total. Null when each can.
     */
    internal fun stepsProblem(changes: List<Change>, tasks: Map<String, TaskItem>): String? {
        for (c in changes.filter { it.type == ChangeType.Steps }) {
            val task = tasks[c.taskId] ?: continue
            val sum = c.steps.orEmpty().sumOf { it.minutes }
            // Your own task's minutes as the form has them; a source's task's, the estimate in force.
            val total = if (task.source == Source.Own) {
                OwnTaskRules.draftOf(task).let { draft -> if (draft.steps.isEmpty()) draft.minutes else draft.steps.sumOf { it.minutes } }
            } else {
                task.effortMin
            }
            if (sum == total || changes.any { it.type == ChangeType.Minutes && it.taskId == c.taskId && it.minutes == sum }) continue
            return "the steps for “${task.title.take(60)}” add up to $sum minutes, not its $total, and nothing says its total changes"
        }
        return null
    }

    /** Why [g] couldn't be used, in words. */
    internal fun problem(g: Given, tasks: Map<String, TaskItem>, events: Map<String, String>): String = when {
        g.type == "Weekly" -> "a weekly rule needs a name, its week's minutes (5 minutes to 60 hours) and anything else said that reads, and any it changes listed, with at most ${WeeklyRules.MAX_RULES} of them"
        g.type == "WeeklyEnd" -> "it names a weekly rule that isn't listed"
        ChangeType.entries.none { it.name == g.type } -> "a change of a kind the app doesn't make"
        g.type in setOf("NotATask", "StartFrom", "DueBy", "Minutes", "After", "Steps", "SameAs", "Rename") && g.taskId !in tasks -> "it names a task that isn't listed"
        g.type == "SameAs" -> "the task it's the same as isn't listed"
        g.type in setOf("Steps", "Rename") && tasks[g.taskId]?.let { it.derived || (g.type == "Steps" && it.source == Source.Anki) } == true -> "an Anki task's steps and name come from its cards"
        g.type == "Rename" -> "the new name is missing"
        g.type == "Steps" -> "a step has no name or minutes, or a date that doesn't read, is out of range or falls after the task's"
        g.type == "After" -> "it waits on a task that isn't listed"
        g.type == "EventTime" && g.eventKey !in events -> "it names an event that isn't in the calendar"
        else -> "a date, time or number in it is out of range"
    }

    /** A day's date (YYYY-MM-DD) as [text] gives it, or null where it doesn't read. */
    private fun day(text: String?, now: Long): String? {
        val date = text?.let { runCatching { LocalDate.parse(it.trim().take(10)) }.getOrNull() } ?: return null
        // A day long past, or more than a year off, is a misreading.
        val today = LocalDate.ofEpochDay(now / DAY_MS)
        if (date < today.minusDays(1) || date > today.plusDays(400)) return null
        return date.toString()
    }

    private fun minute(text: String?): Int? = text?.trim()?.let { runCatching { LocalTime.parse(it.take(5)) }.getOrNull() }?.let { it.hour * 60 + it.minute }

    private fun at(date: String?, time: String?, otherwise: LocalTime, zone: ZoneId): Long? {
        val day = date?.let { runCatching { LocalDate.parse(it.trim().take(10)) }.getOrNull() } ?: return null
        val clock = time?.let { t -> runCatching { LocalTime.parse(t.trim().take(5)) }.getOrNull() ?: return null } ?: otherwise
        return day.atTime(clock).atZone(zone).toInstant().toEpochMilli()
    }

    /** Within a month before now and a year and a bit after. */
    private fun plausible(time: Long, now: Long): Boolean = time in (now - 31 * DAY_MS)..(now + 400 * DAY_MS)
}
