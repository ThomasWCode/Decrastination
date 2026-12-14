package com.thomaswcode.decrastination.needs

import com.thomaswcode.decrastination.core.ChatNeeds
import com.thomaswcode.decrastination.core.ChatNow
import com.thomaswcode.decrastination.core.Judged
import com.thomaswcode.decrastination.core.MailThread
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.PcSeen
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.data.PlaceRead
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow

/**
 * What's waiting on you (docs/spec/needs.md, D-178): `needs.json`, which this alone writes. A read of a place settles what's
 * open (your reply seen, the conversation archived, a task made of it) and says which conversations are worth a reading; a
 * reading's answer makes the items; and your word puts one away, brings it back, or asks for a reply's draft (D-179). The
 * reads, the readings and the drafts are made where the mail's sign-ins and the queue are, the server ([Ports]): a phone's
 * own run of a command changes its copy alone, and takes the rest as it pulls. Built like Focus: its store, the clock, its ports.
 */
class Needs(
    private val needs: JsonStore<NeedsState>,
    private val clock: WallClock,
    private val ports: Ports = Ports.None,
    /** The items a read or a reading has just opened (D-184): what Felix may speak up about. */
    private val opened: suspend (List<Need>) -> Unit = {},
) {
    /** What the server sets going for it; nothing on a phone. */
    interface Ports {
        /** A reply to [need] drafted, on its own time: [Needs.drafted] or [Needs.draftFailed] says what came of it. */
        fun draft(need: Need)

        /** The school's mail read now, by the PC, as soon as it's there. */
        fun readSchool()

        object None : Ports {
            override fun draft(need: Need) = Unit

            override fun readSchool() = Unit
        }
    }

    val state: StateFlow<NeedsState> get() = needs.state

    /**
     * [key]'s put away at your word: not waiting on you. Whether there was an open one. A draft still being written for it is
     * no longer asked for, so brought back it can be asked for afresh; one saved or failed stays to read.
     */
    suspend fun dismiss(key: String): Boolean =
        changed(key, { it.open }) { it.copy(closed = Need.Closed.Dismissed, closedAt = clock.now(), draft = it.draft?.takeIf { draft -> draft.state != NeedDraft.State.Asked }) }

    /** [key]'s brought back, where it was put away by hand. Whether it was. */
    suspend fun reopen(key: String): Boolean = changed(key, { it.closed == Need.Closed.Dismissed }) { it.copy(closed = null, closedAt = null) }

    /**
     * A reply to [key]'s asked for (D-179): written and saved as a draft where its mail is, never sent. Whether it was asked: not
     * of one that's closed, nor while one's being written or is saved already, nor of a chat's, which holds no drafts. [say], what
     * it's to say, where it's asked for through Felix (D-182).
     */
    suspend fun askDraft(key: String, say: String? = null): Boolean {
        val asked = changed(key, { it.open && it.place != Place.WhatsApp && it.draft?.state != NeedDraft.State.Asked && it.draft?.state != NeedDraft.State.Saved }) { it.copy(draft = NeedDraft(NeedDraft.State.Asked, clock.now(), say = say)) }
        if (asked) needs.value.needs.firstOrNull { it.key == key }?.let(ports::draft)
        return asked
    }

    /** The school's mail asked to be read now, outside its usual times: it waits for the PC, since when is kept. */
    suspend fun askSchoolRead() {
        val now = clock.now()
        needs.update { if (it.school.askedAt != null) it else it.copy(school = it.school.copy(askedAt = now)) }
        ports.readSchool()
    }

    /**
     * A read of [place] found [threads], every conversation it reaches: what's open is settled by them ([NeedRules.settled]), a
     * machine's mail is judged here, as nobody's waiting on a reply to one, and the conversations still to be read by Claude
     * are given back, those whose text the read fetched. A machine's message in a conversation that's listed is one of those: it
     * may have settled what was asked, or changed nothing. Nothing's written where nothing changed, but the read's time once an hour.
     * A draft the mail no longer holds is taken off its item ([NeedRules.draftsGone]), by a read begun at [since]: one that
     * doesn't say when it began takes none off, as it can't be known what it could have seen.
     */
    suspend fun observed(place: Place, threads: List<MailThread>, taskKeys: Set<String>, since: Long = Long.MIN_VALUE): List<MailThread> {
        val now = clock.now()
        val toJudge = mutableListOf<MailThread>()
        needs.update { state ->
            toJudge.clear()
            val settled = NeedRules.draftsGone(NeedRules.settled(state.needs, place, threads, taskKeys, now), place, threads, since)
            var judged = keptJudged(state.judged, place, threads)
            val listed = settled.filter { it.open }.mapTo(HashSet()) { it.key }
            for (thread in threads) {
                if (!NeedRules.candidate(thread, judged, taskKeys)) continue
                if (thread.automated == true && thread.key !in listed) judged = judged + (thread.key to thread.version) else if (thread.text != null) toJudge += thread
            }
            val read = state.read(place)
            // A date found in a conversation that's a task now, that you've answered or that's left the inbox is let go (D-198).
            val dates = if (place == Place.Gmail) NeedRules.datesStanding(state.dates, threads, taskKeys) else state.dates
            if (settled == state.needs && judged == state.judged && dates === state.dates && read.note == null && (read.readAt ?: 0) > now - READ_AT_EVERY_MS) return@update state
            state.with(place, read.copy(readAt = now, note = null)).copy(needs = NeedRules.pruned(settled, now), judged = judged, dates = dates)
        }
        return toJudge
    }

    /** What a reading [judged] of [threads], kept: an item for each that's waiting on you, the dates it found (D-198), and each one judged as it now is. */
    suspend fun judged(threads: List<MailThread>, judged: List<Judged>) {
        val now = clock.now()
        val versions = threads.associate { it.key to it.version }
        val good = judged.filter { versions[it.key] == it.version }
        if (good.isEmpty()) return
        val today = Instant.ofEpochMilli(now).atZone(clock.zone()).toLocalDate()
        telling {
            needs.update { state ->
                state.copy(needs = NeedRules.judged(state.needs, threads, good, now), judged = state.judged + good.map { it.key to it.version }, dates = NeedRules.dated(state.dates, threads, good, today, now))
            }
        }
    }

    /** [change] made, and the items it opened said ([opened]). */
    private suspend fun telling(change: suspend () -> Unit) {
        val before = needs.value.needs
        change()
        NeedRules.opened(before, needs.value.needs).takeIf { it.isNotEmpty() }?.let { opened(it) }
    }

    /**
     * WhatsApp's chats as they now stand (D-183), every one with something said lately: what's open is settled by them
     * ([ChatNeeds.settled]), and those worth their text being read are given back ([ChatNeeds.candidate]). Nothing's written where
     * nothing changed, but the read's time once an hour.
     */
    suspend fun chatsSeen(chats: List<ChatNow>): List<ChatNow> {
        val now = clock.now()
        needs.update { state ->
            val settled = ChatNeeds.settled(state.needs, chats, now)
            val judged = keptJudged(state.judged, Place.WhatsApp, chats.mapTo(HashSet()) { it.key })
            if (settled == state.needs && judged == state.judged && state.chats.note == null && (state.chats.readAt ?: 0) > now - READ_AT_EVERY_MS) return@update state
            state.copy(needs = NeedRules.pruned(settled, now), judged = judged, chats = PlaceRead(readAt = now))
        }
        val state = needs.value
        return chats.filter { chat -> ChatNeeds.candidate(chat, state.judged[chat.key], state.needs.firstOrNull { it.key == chat.key }, now) }
    }

    /**
     * A reading of [threads] that was given up: each is kept as judged as it now is, so it isn't asked of again till a new message
     * comes, and what's listed stays as it is, as nothing was learned of it.
     */
    suspend fun unjudged(threads: List<MailThread>) {
        if (threads.isEmpty()) return
        needs.update { state -> state.copy(judged = state.judged + threads.map { it.key to it.version }) }
    }

    /**
     * The school's mail as the PC read it: [threads] its inbox's conversations, each judged as it was read ([judged]). What's open
     * is settled by them, and only a conversation not judged as it now is makes or changes an item, so one put away by hand stays
     * put away. A read asked for is no longer waiting.
     */
    suspend fun schoolRead(threads: List<MailThread>, judged: List<Judged>) {
        val now = clock.now()
        telling {
            needs.update { state ->
                val settled = NeedRules.settled(state.needs, Place.School, threads, emptySet(), now)
                val kept = keptJudged(state.judged, Place.School, threads)
                val versions = threads.associate { it.key to it.version }
                val fresh = judged.filter { versions[it.key] == it.version && kept[it.key] != it.version }
                // The dates it found (D-198): of those read afresh, and of one judged already that's opened this time and gives a day not
                // kept for it (a notice past the read's five before, or judged before dates were read); one judged already and
                // answered with none keeps its own. One whose conversation has left the inbox goes.
                val today = Instant.ofEpochMilli(now).atZone(clock.zone())
                val standing = NeedRules.schoolDatesStanding(state.dates, threads, state.judged, RECEIVED.format(today.minusDays(NeedRules.SCHOOL_GONE_DAYS)))
                val has = standing.associate { it.key to it.on }
                val again = judged.filter { versions[it.key] == it.version && kept[it.key] == it.version && it.dated.isNotBlank() && NeedRules.isDay(it.on) && has[it.key] != it.on }
                val dates = NeedRules.dated(standing, threads, fresh + again, today.toLocalDate(), now)
                state.copy(needs = NeedRules.judged(settled, threads, fresh, now), judged = kept + fresh.map { it.key to it.version }, school = PlaceRead(readAt = now), dates = dates)
            }
        }
    }

    /** A read of [place] that failed, [note] why, in words for you: what's listed stays as it is. A read asked for is no longer waiting. */
    suspend fun readFailed(place: Place, note: String) {
        needs.update { state -> state.read(place).let { if (it.note == note && it.askedAt == null) state else state.with(place, it.copy(note = note, askedAt = null)) } }
    }

    /** [key]'s draft written and saved where its mail is: its [text] kept with it, to read here. */
    suspend fun drafted(key: String, text: String) {
        changed(key, { it.draft?.state == NeedDraft.State.Asked }) { it.copy(draft = NeedDraft(NeedDraft.State.Saved, clock.now(), text.take(NeedRules.MAX_DRAFT), say = it.draft?.say)) }
    }

    /** [key]'s draft not made, [why]: it can be asked for again. */
    suspend fun draftFailed(key: String, why: String) {
        changed(key, { it.draft?.state == NeedDraft.State.Asked }) { it.copy(draft = NeedDraft(NeedDraft.State.Failed, clock.now(), why = why.take(NeedRules.MAX_WHAT), say = it.draft?.say)) }
    }

    /** Whether the PC's worker is [there]: kept as it changes, never each minute. */
    suspend fun pc(there: Boolean) {
        if (needs.value.pc.there == there) return
        val now = clock.now()
        needs.update { if (it.pc.there == there) it else it.copy(pc = PcSeen(there, now)) }
    }

    /** [judged] without [place]'s conversations a read no longer reaches: one that comes back is read afresh. */
    private fun keptJudged(judged: Map<String, String>, place: Place, threads: List<MailThread>): Map<String, String> = keptJudged(judged, place, threads.mapTo(HashSet()) { it.key })

    private fun keptJudged(judged: Map<String, String>, place: Place, here: Set<String>): Map<String, String> {
        val prefix = NeedRules.key(place, "")
        return judged.filter { (key, _) -> !key.startsWith(prefix) || key in here }
    }

    /** [key]'s item made [change] of, where it's there and [allowed]: whether it was. */
    private suspend fun changed(key: String, allowed: (Need) -> Boolean, change: (Need) -> Need): Boolean {
        var made = false
        needs.update { state ->
            made = state.needs.any { it.key == key && allowed(it) }
            if (!made) state else state.copy(needs = state.needs.map { if (it.key == key && allowed(it)) change(it) else it })
        }
        return made
    }

    private fun NeedsState.read(place: Place): PlaceRead = when (place) {
        Place.Gmail -> gmail
        Place.School -> school
        Place.WhatsApp -> chats
    }

    private fun NeedsState.with(place: Place, read: PlaceRead): NeedsState = when (place) {
        Place.Gmail -> copy(gmail = read)
        Place.School -> copy(school = read)
        Place.WhatsApp -> copy(chats = read)
    }

    private companion object {
        /** A school conversation's last message's time as its version starts with it (`NeedsAnswers.school`). */
        val RECEIVED: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.UK)

        /** How often a read that changes nothing still moves its time on: enough to show the mail's being read. */
        const val READ_AT_EVERY_MS = 3_600_000L
    }
}
