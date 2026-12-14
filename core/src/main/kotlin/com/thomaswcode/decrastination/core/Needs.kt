package com.thomaswcode.decrastination.core

import java.time.LocalDate
import kotlinx.serialization.Serializable

/** Where something can wait on you (D-178): each place is read its own way, and its conversations keyed apart. */
@Serializable
enum class Place(val label: String) {
    Gmail("Gmail"),

    /** The school's mail, which only the PC reads, through the browser it's signed in to (D-177). */
    School("School mail"),

    /** WhatsApp's chats, as the phone reads them (D-180): one's listed only for more than a reply's own sake (D-183). */
    WhatsApp("WhatsApp"),
}

/**
 * Something waiting on you (D-178): one for each conversation, by its [key], so the same email is never listed twice, and
 * never beside a task made from it. [what] they want and the [quote] of their words that asks it are a reading's; [by] the
 * day it's wanted by where the conversation gives one (`YYYY-MM-DD`), else empty. [version] says which of the conversation's
 * messages it was made from. Closed, it's kept a while ([NeedRules.KEEP_CLOSED_MS]), so one put away by hand can be put back.
 */
@Serializable
data class Need(
    val key: String,
    val place: Place,
    val who: String,
    val subject: String,
    val what: String,
    val by: String = "",
    val quote: String = "",
    /** When their newest message came. */
    val receivedAt: Long,
    val version: String,
    val madeAt: Long,
    val closed: Closed? = null,
    val closedAt: Long? = null,
    val draft: NeedDraft? = null,
    /** The sender's address, where it's known: one Felix is to leave alone can be named by it (D-184). */
    val address: String = "",
    /** A chat's (D-183): it asks for more than a reply, so your reply doesn't close it. */
    val task: Boolean = false,
    /** A chat's or a Gmail conversation's (D-183, D-197): what's worth knowing as you answer (what the calendar has that day). */
    val know: String = "",
) {
    val open: Boolean get() = closed == null

    /**
     * Why one is closed: your reply seen, the conversation out of the inbox, your word, a task made of it, its mail too old to be
     * read, or a later message of theirs that wants nothing of you.
     */
    @Serializable
    enum class Closed { Replied, Archived, Dismissed, Task, Aged, Settled }
}

/**
 * A reply drafted for a [Need] at your asking (D-179): asked for, then saved where its mail is, as a draft, with its [text]; or
 * not, and [why]. Never sent. [say] is what you told Felix it's to say, where you asked for it through him (D-182, empty where you
 * left that to it): what came of it is then said in the chat.
 */
@Serializable
data class NeedDraft(val state: State, val at: Long, val text: String = "", val why: String = "", val say: String? = null) {
    @Serializable
    enum class State { Asked, Saved, Failed }
}

/** Whether the PC's worker is there (D-177), and since when: it changes as the worker comes and goes, never each minute. */
@Serializable
data class PcSeen(val there: Boolean = false, val since: Long = 0)

/**
 * A conversation as a read of its place finds it: whose turn it is, where it is, and, only for one that may be waiting on you,
 * what it says ([text]) and whether its sender is a machine ([automated]; null where its headers weren't fetched).
 */
data class MailThread(
    val key: String,
    val place: Place,
    /** Which messages it holds now: its newest's id. A new message makes a new one. */
    val version: String,
    val who: String,
    val address: String?,
    val subject: String,
    /** When its newest message came. */
    val receivedAt: Long,
    /** Its newest message is yours: your reply, seen in the sent mail. */
    val newestMine: Boolean,
    val inInbox: Boolean,
    val starred: Boolean,
    val automated: Boolean? = null,
    val text: String? = null,
    /**
     * Whether its mail holds a draft in it, of any age; null where the read doesn't say: the school's mail, a conversation made
     * again from a job, and one not listed as the read began, as only those are asked.
     */
    val draft: Boolean? = null,
    /** Whether it holds the draft made here for it, told from any other by that draft's own `Message-ID`; null where the read doesn't say, as [draft] is. */
    val ownDraft: Boolean? = null,
)

/**
 * What a reading made of a conversation: whether they're waiting on you, and for what; of a chat, whether for more than a reply
 * ([task]), and what's worth knowing as you answer ([know]).
 */
data class Judged(
    val key: String, val version: String, val waiting: Boolean, val what: String = "", val by: String = "", val quote: String = "", val task: Boolean = false, val know: String = "",
    /** A date in it you might act on though nobody's waiting on you (D-198): what it is ([dated]) and its day ([on], YYYY-MM-DD). */
    val dated: String = "",
    val on: String = "",
)

/**
 * A date found in your mail that you might act on, though nobody's waiting on you for it (D-198): a closing date, a deadline,
 * an event. What it is ([what], a reading's words), its day ([on], YYYY-MM-DD), whose conversation it was found in (with
 * their [address], by which Felix may be told to leave them, D-184) and when: shown to the morning's look round until its day
 * has gone by, or its conversation's a task, answered or out of the inbox.
 */
@Serializable
data class MailDate(val key: String, val who: String, val subject: String, val what: String, val on: String, val foundAt: Long, val address: String = "")

/** The rules of what's waiting on you (D-178). Pure, for the tests. */
object NeedRules {
    /** How long a closed one is kept: while it can be put back, and so the record shows what became of it. */
    const val KEEP_CLOSED_MS = 30 * 24 * 3_600_000L

    /** The most kept open: far more than there are. */
    const val MAX_OPEN = 100
    const val MAX_WHAT = 160
    const val MAX_QUOTE = 300
    const val MAX_KNOW = 200

    /** The most kept of the dates found in the mail, and of each one's words. */
    const val MAX_DATES = 30
    const val MAX_DATED = 200
    const val MAX_NAME = 120
    const val MAX_DRAFT = 6_000

    /** Why no draft's made for a conversation that holds one already (D-179), as an item says it: after "The draft wasn't made: ". */
    const val DRAFT_THERE = "there's a draft in this conversation already, and Gmail shows only one: send or delete it, then try again"

    /** A key's start for each place: `gmail:` and Gmail's thread id, `school:` and a hash of who and what about. */
    fun key(place: Place, id: String): String = "${place.name.lowercase()}:$id"

    /**
     * Whether [thread] may be waiting on you, so is worth its text being read: someone else wrote last, it's in the inbox, it isn't
     * a task already (starred, or the task [taskKeys] names), and it hasn't been judged as it now is ([judged], key to version).
     */
    fun candidate(thread: MailThread, judged: Map<String, String>, taskKeys: Set<String>): Boolean =
        !thread.newestMine && thread.inInbox && !thread.starred && thread.key !in taskKeys && judged[thread.key] != thread.version

    /**
     * [needs] after a read of [place] found [threads], every conversation it reads: an open one closed where your reply is its
     * newest message, it's left the inbox, it's a task now ([taskKeys]), or the read no longer reaches it: Gmail's, as its mail is
     * older than is read; the school's, as only its inbox is read, so it's been moved out of it.
     */
    fun settled(needs: List<Need>, place: Place, threads: List<MailThread>, taskKeys: Set<String>, now: Long): List<Need> {
        val byKey = threads.associateBy { it.key }
        return needs.map { need ->
            if (!need.open || need.place != place) return@map need
            val thread = byKey[need.key]
            val closed = when {
                need.key in taskKeys || thread?.starred == true -> Need.Closed.Task
                thread == null -> if (place == Place.School) Need.Closed.Archived else Need.Closed.Aged
                thread.newestMine -> Need.Closed.Replied
                !thread.inInbox -> Need.Closed.Archived
                else -> null
            }
            if (closed == null) need else need.copy(closed = closed, closedAt = now)
        }
    }

    /**
     * [needs] with what's said of a draft taken off where the mail no longer bears it out: one saved that its conversation no
     * longer holds (deleted there; one sent closes the item), whatever other draft is there ([MailThread.ownDraft]); and a
     * refusal for a draft there already ([DRAFT_THERE]) once the conversation holds none ([MailThread.draft]). So the item can
     * be asked for a draft again. Only by a read that began after it was said ([since]), as one begun before can't have seen
     * it, and only where the read says.
     */
    fun draftsGone(needs: List<Need>, place: Place, threads: List<MailThread>, since: Long): List<Need> {
        val byKey = threads.associateBy { it.key }
        return needs.map { need ->
            val draft = need.draft
            val thread = byKey[need.key]
            if (!need.open || need.place != place || thread == null || draft == null || draft.at >= since) return@map need
            val gone = when (draft.state) {
                NeedDraft.State.Saved -> thread.ownDraft == false
                NeedDraft.State.Failed -> draft.why == DRAFT_THERE && thread.draft == false
                NeedDraft.State.Asked -> false
            }
            if (gone) need.copy(draft = null) else need
        }
    }

    /**
     * [needs] with what a reading [judged] of [threads]: one waiting on you made, in place of any there was of its conversation,
     * its draft kept where it's of the same messages; one that isn't, closed if it was open (a later message settled it).
     */
    fun judged(needs: List<Need>, threads: List<MailThread>, judged: List<Judged>, now: Long): List<Need> {
        val byKey = threads.associateBy { it.key }
        var out = needs
        for (one in judged) {
            val thread = byKey[one.key]?.takeIf { it.version == one.version } ?: continue
            val before = out.firstOrNull { it.key == one.key }
            out = out.filterNot { it.key == one.key }
            if (one.waiting && one.what.isNotBlank()) {
                out = out + Need(
                    key = one.key, place = thread.place, who = thread.who.take(MAX_NAME), subject = thread.subject.take(MAX_NAME),
                    what = one.what.trim().take(MAX_WHAT), by = one.by.takeIf(::isDay).orEmpty(), quote = one.quote.trim().take(MAX_QUOTE),
                    receivedAt = thread.receivedAt, version = one.version, madeAt = before?.madeAt ?: now,
                    draft = before?.draft?.takeIf { before.version == one.version }, address = thread.address.orEmpty().take(MAX_NAME), task = one.task, know = one.know.trim().take(MAX_KNOW),
                )
            } else if (before != null) {
                out = out + if (before.open) before.copy(closed = Need.Closed.Settled, closedAt = now) else before
            }
        }
        return pruned(out, now)
    }

    /** [needs] without those closed longer ago than they're kept, the open ones oldest first within [MAX_OPEN]. */
    fun pruned(needs: List<Need>, now: Long): List<Need> {
        val kept = needs.filter { it.open || (it.closedAt ?: 0) > now - KEEP_CLOSED_MS }
        val open = kept.filter { it.open }.sortedBy { it.receivedAt }.takeLast(MAX_OPEN).mapTo(HashSet()) { it.key }
        return kept.filter { !it.open || it.key in open }
    }

    /** The open ones as they're listed: those with a day to be done by first, the soonest first; then the newest. */
    fun listed(needs: List<Need>): List<Need> =
        needs.filter { it.open }.sortedWith(compareBy<Need> { it.by.isEmpty() }.thenBy { it.by }.thenByDescending { it.receivedAt })

    /**
     * Whether [need]'s sender, or its chat, is one Felix is to leave alone ([leaves], D-184): named whole by one of them, by its
     * address, or by words all in its name ("Miss Hart" of "Miss J Hart").
     */
    fun left(need: Need, leaves: List<String>): Boolean = left(need.who, need.address, leaves)

    /** Whether the sender called [who], writing from [address], is one of [leaves]: as an item's is, so a date found in their mail is left too (D-198). */
    fun left(who: String, address: String, leaves: List<String>): Boolean {
        fun words(s: String) = s.lowercase().split(WORDS).filter { it.isNotEmpty() }
        val name = words(who)
        return leaves.any { leave ->
            val named = words(leave)
            leave.isNotBlank() && (leave.trim().equals(address, ignoreCase = true) || leave.trim().equals(who.trim(), ignoreCase = true) || (named.isNotEmpty() && name.containsAll(named)))
        }
    }

    private val WORDS = Regex("""[^\p{L}\p{N}]+""")

    /**
     * The items that came open from [before] to [after]: new, or open again for a message of theirs since. Not one brought back by
     * hand, nor one open already.
     */
    fun opened(before: List<Need>, after: List<Need>): List<Need> {
        val were = before.associateBy { it.key }
        return after.filter { need -> need.open && were[need.key].let { it == null || (!it.open && it.version != need.version) } }
    }

    private val DAY = Regex("""\d{4}-\d{2}-\d{2}""")

    /** Whether [text] is a day as a reading writes one. */
    fun isDay(text: String): Boolean = DAY.matches(text) && runCatching { LocalDate.parse(text) }.isSuccess

    /**
     * [dates] without those whose conversation a read of [threads] shows is a task now (starred, or the task [taskKeys] names),
     * has your reply as its newest message, or has left the inbox: it's on your list, you've answered them, or you've put it
     * away, so it's no news (your word, 13 Dec 2026). One the read no longer reaches (its mail older than is read) stays till its day.
     */
    fun datesStanding(dates: List<MailDate>, threads: List<MailThread>, taskKeys: Set<String>): List<MailDate> {
        if (dates.isEmpty()) return dates
        val dealt = threads.filter { it.starred || it.newestMine || !it.inInbox }.mapTo(HashSet()) { it.key }
        return dates.filterNot { it.key in taskKeys || it.key in dealt }.let { if (it.size == dates.size) dates else it }
    }

    /** How far back, in days, a conversation's absence from a read of the school's inbox means it's gone: two short of the three weeks the read lists, as where it stops isn't exact. */
    const val SCHOOL_GONE_DAYS = 19L

    private val RECEIVED = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}""")

    /**
     * [dates] without the school's whose conversation a read of its inbox, [threads], no longer holds though it would still list
     * it: it's been moved out or deleted, so it's no news. One the read no longer reaches stays till its day, as Gmail's does:
     * its last message, as [judged] had it at the read before (the version's start, `yyyy-MM-dd HH:mm`), is from before
     * [reach], or nothing says when it was.
     */
    fun schoolDatesStanding(dates: List<MailDate>, threads: List<MailThread>, judged: Map<String, String>, reach: String): List<MailDate> {
        val here = threads.mapTo(HashSet()) { it.key }
        val school = key(Place.School, "")
        return dates.filterNot { date ->
            val received = judged[date.key]?.substringBefore('|').orEmpty()
            date.key.startsWith(school) && date.key !in here && RECEIVED.matches(received) && received >= reach
        }
    }

    /**
     * [dates] with those a reading [judged] of [threads] found (D-198): one a conversation, its newest reading's (none, where
     * that found none); kept from [today] on, the soonest [MAX_DATES].
     */
    fun dated(dates: List<MailDate>, threads: List<MailThread>, judged: List<Judged>, today: LocalDate, now: Long): List<MailDate> {
        val byKey = threads.associateBy { it.key }
        val read = judged.filter { byKey[it.key]?.version == it.version }
        val found = read.mapNotNull { one ->
            val thread = byKey.getValue(one.key)
            val what = one.dated.trim().replace(Regex("""\s+"""), " ").take(MAX_DATED)
            if (what.isEmpty() || !isDay(one.on)) null else MailDate(one.key, thread.who.take(MAX_NAME), thread.subject.take(MAX_NAME), what, one.on, now, thread.address.orEmpty().take(MAX_NAME))
        }
        val keys = read.mapTo(HashSet()) { it.key }
        return (dates.filterNot { it.key in keys } + found).filter { isDay(it.on) && !LocalDate.parse(it.on).isBefore(today) }.sortedWith(compareBy<MailDate> { it.on }.thenBy { it.foundAt }).take(MAX_DATES)
    }
}
