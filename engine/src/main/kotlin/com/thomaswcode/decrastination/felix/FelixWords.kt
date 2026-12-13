package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.learn.Stats
import java.util.Locale

/**
 * The lines the app says in Felix's name with no call made (docs/spec/felix-inputs.md §In his name, but not his words: a message
 * of his `byApp`), in one place, in his register (docs/spec/felix.md §Who he is, D-57), so the app's
 * words in his bubble don't jar against his own. Pure.
 */
object FelixWords {
    /** The Sunday check-in's five questions (LR-02), one a message, as the form asks them. */
    val CHECK_IN = listOf(
        "ok so, 1 to 5, how was the week?",
        "what did you put off, and why?",
        "what got in the way?",
        "what would you do differently next week?",
        "when did you have the most energy?",
    )

    /** Before the first question again, when its answer wasn't a number from 1 to 5. */
    const val CHECK_IN_AGAIN = "need a number for that one. "

    /** After the check-in's last answer. */
    const val CHECK_IN_THANKS = "nice, the week's review is next."


    /** How [title], finished, went (LR-05), asked with Claude off: the three answers its replies. */
    fun howItWent(title: String): String = "done: $title. how'd it go?"

    /** A calendar event the plan can't judge, [title] on [day] (Q7): how much of it it takes, its three answers the replies. The event's name as your calendar has it. */
    fun eventQuestion(title: String, day: String): String = "$title, ${day.lowercase()}: how much of your day does that take?"

    /** The morning's list when he has no words for it (LR-04): the day's [title], then its [lines]. */
    fun morningList(title: String, lines: List<String>): String = (listOf(title) + lines).joinToString("\n")

    /** A reminder of yours, [words] as you set them, where he has no words of his own for it: never nothing. */
    fun reminder(words: String): String = "reminder: $words"

    /** After a reminder that comes late (the phone off through it), the [time] it was for. */
    fun late(time: String): String = "(late: it was for $time)"

    /** A reminder of yours, [words], let go before it came, as its task, [title], [why]. */
    fun letGo(words: String, title: String, why: String): String = "your reminder “$words” is off: “$title” $why."

    /** A reminder of yours, [words], let go and back, as its task, [title], [why]. */
    fun back(words: String, title: String, why: String): String = "your reminder “$words” is back on: “$title” $why."

    /** His line under an answer that asked [source] to read (G2): no Undo, as a read takes nothing back. */
    fun reading(source: String): String = "Asked $source to read"

    /** What a `sync` act names for the school's mail (D-177): no source of tasks, so not one of `Source`'s names. */
    const val SCHOOL_MAIL = "SchoolMail"

    /** The school's mail's, with the PC there: it reads it now. */
    const val SCHOOL_READING = "Asked the PC to read the school's mail"

    /** The school's mail's, with the PC away: a not-made line's, after its start. */
    const val SCHOOL_WAITS = "reading the school's mail now: the PC isn't on, so it's read as soon as it is."

    /** Teams's, with the chat on screen (D-11): its widget asked to sync it, as a tap on its refresh asks it. */
    const val TEAMS_SYNCING = "Asked Teams to read, the Teams widget syncing it now"

    /** Teams's, asked of the phone by the server (D-142): its widget's sync started there only with the chat on its screen. */
    const val TEAMS_ON_PHONE = "Asked the phone to read Teams, the Teams widget syncing it too if the chat's on its screen"

    /** [source]'s, asked of the phone by the server, where no phone could be reached: a not-made line's, after its start. */
    fun notAsked(source: String): String = "asking the phone to read $source: it couldn't be reached, so it reads it at its own sync."

    /** Teams's where its widget's sync wasn't started, [why]: what the widget has. */
    fun readingWidget(why: String): String = "Asked Teams to read what the Teams widget has: $why"

    /** [source]'s read of [title], as it changed (G2): "Teams says “Forces worksheet” is handed in." */
    fun read(source: String, title: String, what: String): String = "$source says “$title” $what."

    /** *Help me start* on a task's sheet (D-185), and the message about it that it sends him. */
    const val HELP = "Help me start"
    const val HELP_ASK = "Help me start this"

    /** A focus session's card (D-185): its heading, and its step, where it's on one. */
    const val SESSION = "Focus session"

    fun sessionStep(title: String): String = "Step: $title"

    /** His line under an answer that had the PC asked to search the school's mail for [words] (D-182), with it [there] or not. */
    fun searchingSchool(words: String, there: Boolean): String =
        if (there) "Asked the PC to search your school email for “$words”: he answers when it's back" else "Your school email is searched for “$words” as soon as the PC is on: he answers then"

    /** The PC's search of the school's mail for [words] not made, [why]. */
    fun schoolNotSearched(words: String, why: String): String = "couldn't search your school email for “$words”: $why."

    /** His line under an answer that has an email drafted (D-182). */
    fun drafting(ask: DraftAsk, who: String?): String = when {
        ask.replyTo != null -> "Writing a draft of your reply" + who?.let { " to $it" }.orEmpty()
        else -> "Writing a draft of an email to ${ask.to}"
    } + ": it's said here when it's saved"

    /** His line under an answer that's asked your PC for a job (D-190), with the PC [there] or not, and asked [today]. */
    fun pcAsked(brief: String, there: Boolean): String =
        "Asked your PC: “${brief.trim().lineSequence().first().take(PC_BRIEF)}”" + if (there) "" else ". It's off, so it runs once it's on"

    /** What a job on your PC asks of you (D-190), in the app's words, over its card. */
    fun pcAsk(ask: PcAsk): String = when {
        ask.kind == PcAsk.Kind.Run -> "the job you asked your pc for before today hasn't run yet. still want it done?"
        ask.keys -> "your pc wants to run this, and it'd read your keys. ok?"
        ask.tool == "Bash" || ask.tool == "PowerShell" -> "your pc wants to run this. ok?"
        else -> "your pc wants to do this. ok?"
    }

    /** A job on your PC let go after waiting two days for it (D-190). */
    fun pcDropped(brief: String): String = "dropped the job for your pc, “${brief.trim().lineSequence().first().take(PC_BRIEF)}”: it wasn't on for two days. ask again if you still want it."

    /** A job on your PC you said not to run after all. */
    const val PC_NOT_RUN = "ok, dropped it."

    /** A job on your PC that didn't finish, [why]. */
    fun pcFailed(why: String): String = "the job on your pc didn't finish: ${why.trim().trimEnd('.')}."

    /** A job on your PC cut off as Claude was switched off (D-189). */
    const val PC_CUT = "stopped the job on your pc, as claude was switched off. ask again once it's back on if you still want it."

    /** What a job on your PC said where it gave no words of its own. */
    const val PC_DONE = "done on your pc."

    /** The most of a brief said in a line. */
    private const val PC_BRIEF = 120

    /** A draft saved (D-182), its words under it: yours to send. */
    fun drafted(place: Place, to: String?, reply: Boolean, text: String): String =
        "draft's saved in ${if (place == Place.School) "outlook" else "gmail"}${if (reply) ", in the conversation" else ""}${to?.let { " ($it)" }.orEmpty()}. yours to check and send:\n\n$text"

    /** A draft not made, [why]. */
    fun notDrafted(to: String?, why: String): String = "that draft${to?.let { " to $it" }.orEmpty()} didn't get made: $why."

    /** What you said of your pace kept (D-186): the kind and class's, and what it comes to, with the [times] you said where it had been moved already. */
    fun pace(kind: String, className: String?, times: Double, multiplier: Double): String {
        val before = if (Stats.times(times) == Stats.times(multiplier)) "" else "${Stats.times(times)} what it was, "
        return "Your pace for ${kind.lowercase()}${className?.let { " in $it" }.orEmpty()}: $before${Stats.times(multiplier)} the app's own estimates now"
    }

    /** A reminder's replies (D-100): it's done, or it comes again in 15 minutes or an hour, each with no call; taken whatever their case. */
    const val REMINDER_DONE = "done"
    const val REMINDER_SNOOZE = "snooze 15 min"
    const val REMINDER_SNOOZE_HOUR = "snooze 1 h"
    val REMINDER_REPLIES = listOf(REMINDER_DONE, REMINDER_SNOOZE, REMINDER_SNOOZE_HOUR)

    /**
     * How work went (LR-05), as his chips say it, each beside the answer the app keeps (`Assessment.ANSWERS`'
     * words, which a reply from before, or typed, may still be): taken in either form, whatever the case ([chip]).
     */
    private val HOW_IT_WENT = listOf("harder" to "Harder", "about right" to "As expected", "easier" to "Easier")

    /** How work went's chips, in his register. */
    val HOW_IT_WENT_REPLIES: List<String> = HOW_IT_WENT.map { it.first }

    /** [words] as the answer the app keeps where they're one of his chips' ("about right" is "As expected"), else as they are. */
    fun chip(words: String): String = words.trim().let { said -> HOW_IT_WENT.firstOrNull { it.first.equals(said, ignoreCase = true) }?.second ?: said }

    /** A calendar event's question's chips (Q7), in his register: the answers `CalendarTime.answers` keeps, taken whatever their case. */
    fun eventReplies(answers: List<String>): List<String> = answers.map { it.lowercase() }
}
