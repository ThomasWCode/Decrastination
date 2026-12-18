package com.thomaswcode.decrastination.felix

import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.learn.Stats
import java.util.Locale

/**
 * The lines the app says in Felix's name with no call made (docs/spec/felix-inputs.md §In his name, but not his words: a message
 * of his `byApp`), in one place, in his register (docs/spec/felix.md §Who he is, D-195), so the app's
 * words in his bubble don't jar against his own. Pure.
 */
object FelixWords {
    /** The Sunday check-in's five questions (LR-02), one a message, as the form asks them. */
    val CHECK_IN = listOf(
        "From 1 to 5, how was the week?",
        "What did you put off, and why?",
        "What got in the way?",
        "What would you do differently next week?",
        "When did you have the most energy?",
    )

    /** Before the first question again, when its answer wasn't a number from 1 to 5. */
    const val CHECK_IN_AGAIN = "I need a number for that one. "

    /** After the check-in's last answer. */
    const val CHECK_IN_THANKS = "Thanks. The week's review is next."


    /** How [title], finished, went (LR-05), asked with Claude off: the three answers its replies. */
    fun howItWent(title: String): String = "Done: $title. How did it go?"

    /** The morning's list when he has no words for it (LR-04): the day's [title], then its [lines]. */
    fun morningList(title: String, lines: List<String>): String = (listOf(title) + lines).joinToString("\n")

    /** A reminder of yours, [words] as you set them, where he has no words of his own for it: never nothing. */
    fun reminder(words: String): String = "Reminder: $words"

    /** After a reminder that comes late (the phone off through it), the [time] it was for. */
    fun late(time: String): String = "(Late: it was for $time.)"

    /** A reminder of yours, [words], let go before it came, as its task, [title], [why]. */
    fun letGo(words: String, title: String, why: String): String = "Your reminder “$words” is off: “$title” $why."

    /** A reminder of yours, [words], let go and back, as its task, [title], [why]. */
    fun back(words: String, title: String, why: String): String = "Your reminder “$words” is back on: “$title” $why."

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

    /**
     * A task read as done in its lesson (D-196), [day] as a near day is said ("tomorrow", "Thu", "Mon 4 Jan"): said once, so a
     * reading that's wrong can be put right, its reply your word that it's homework.
     */
    fun lessonWork(title: String, day: String): String =
        "I've read “$title” as work for the lesson ${if (day == "today" || day == "tomorrow") day else "on $day"}, so it isn't listed as homework before then."

    const val LESSON_HOMEWORK = "It's homework"

    /** *Help me start* on a task's sheet (D-185), and the message about it that it sends him. */
    const val HELP = "Help me start"
    const val HELP_ASK = "Help me start this"

    /** A focus session's card (D-185): its heading, and its step, where it's on one. */
    const val SESSION = "Focus session"

    fun sessionStep(title: String): String = "Step: $title"

    /** His line under an answer that had the PC asked to search the school's mail for [words] (D-182), with it [there] or not. */
    fun searchingSchool(words: String, there: Boolean): String =
        if (there) "Asked the PC to search your school email for “$words”: he answers when it's back" else "Your school email is searched for “$words” as soon as the PC is on: he answers then"

    /** The PC's search of the school's mail for [words] made, and no answer from it, [why]. */
    fun schoolNotAnswered(words: String, why: String): String = "Your school email was searched for “$words”, but $why. Ask me again."

    /** The PC's search of the school's mail for [words] not made, [why]. */
    fun schoolNotSearched(words: String, why: String): String = "Your school email couldn't be searched for “$words”: $why."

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
        ask.kind == PcAsk.Kind.Run -> "The job you asked your PC for before today hasn't run yet. Do you still want it done?"
        ask.keys -> "Your PC wants to run this, and it would read your keys. Is that OK?"
        ask.tool == "Bash" || ask.tool == "PowerShell" -> "Your PC wants to run this. Is that OK?"
        else -> "Your PC wants to do this. Is that OK?"
    }

    /** A job on your PC let go after waiting two days for it (D-190). */
    fun pcDropped(brief: String): String = "The job for your PC, “${brief.trim().lineSequence().first().take(PC_BRIEF)}”, has been dropped: it wasn't on for two days. Ask again if you still want it."

    /** A job on your PC that didn't finish, [why]. */
    fun pcFailed(why: String): String = "The job on your PC didn't finish: ${why.trim().trimEnd('.')}."

    /** A job on your PC cut off as Claude was switched off (D-189). */
    const val PC_CUT = "Your PC confirmed the job has stopped. It won't run again. Some changes may already have happened and the step history may be incomplete."

    /** What a job on your PC said where it gave no words of its own. */
    const val PC_DONE = "Done on your PC."
    const val PC_SHORT_HISTORY = "The step history was shortened.\n\n"
    const val PC_UNCERTAIN_HISTORY = "The step history may be incomplete.\n\n"

    /** The most of a brief said in a line. */
    private const val PC_BRIEF = 120

    /** A draft saved (D-182), its words under it: yours to send. */
    fun drafted(place: Place, to: String?, reply: Boolean, text: String): String =
        "The draft's saved in ${if (place == Place.School) "Outlook" else "Gmail"}${if (reply) ", in the conversation" else ""}${to?.let { " ($it)" }.orEmpty()}. It's yours to check and send:\n\n$text"

    /** A draft not made, [why]. */
    fun notDrafted(to: String?, why: String): String = "That draft${to?.let { " to $it" }.orEmpty()} didn't get made: $why."

    /** What you said of your pace kept (D-186): the kind and class's, and what it comes to, with the [times] you said where it had been moved already. */
    fun pace(kind: String, className: String?, times: Double, multiplier: Double): String {
        val before = if (Stats.times(times) == Stats.times(multiplier)) "" else "${Stats.times(times)} what it was, "
        return "Your pace for ${kind.lowercase()}${className?.let { " in $it" }.orEmpty()}: $before${Stats.times(multiplier)} the app's own estimates now"
    }

    /** A reminder's replies (D-100): it's done, or it comes again in 15 minutes or an hour, each with no call; taken whatever their case. */
    const val REMINDER_DONE = "Done"
    const val REMINDER_SNOOZE = "Snooze 15 min"
    const val REMINDER_SNOOZE_HOUR = "Snooze 1 h"
    val REMINDER_REPLIES = listOf(REMINDER_DONE, REMINDER_SNOOZE, REMINDER_SNOOZE_HOUR)

    /**
     * How work went (LR-05), as his chips say it, each beside the answer the app keeps (`Assessment.ANSWERS`'
     * words, which a reply from before, or typed, may still be): taken in either form, whatever the case ([chip]).
     */
    private val HOW_IT_WENT = listOf("Harder" to "Harder", "About right" to "As expected", "Easier" to "Easier")

    /** How work went's chips, in his register. */
    val HOW_IT_WENT_REPLIES: List<String> = HOW_IT_WENT.map { it.first }

    /** [words] as the answer the app keeps where they're one of his chips' ("about right" is "As expected"), else as they are. */
    fun chip(words: String): String = words.trim().let { said -> HOW_IT_WENT.firstOrNull { it.first.equals(said, ignoreCase = true) }?.second ?: said }
}
