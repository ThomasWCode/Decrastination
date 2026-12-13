package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.core.PcSeen
import com.thomaswcode.decrastination.core.Place
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.data.PlaceRead
import java.time.LocalDate
import java.time.ZoneId

/** What's waiting on you (D-178), in words: Work's on the phone, and the website's, which the server sends it. */
object NeedsPage {
    const val TITLE = "Needs you"
    const val NOTHING = "Nothing in your mail or messages is waiting on you"
    const val DRAFT = "Draft a reply"
    const val DRAFT_AGAIN = "Try the draft again"
    const val NOT_WAITING = "Not waiting on me"

    /** The same on a chat's item that asks for more than a reply (D-183). */
    const val DONE_WITH = "Done with it"
    const val BRING_BACK = "Bring back"
    const val PUT_AWAY = "Put away"
    const val READ_SCHOOL = "Read school mail now"

    /** The setting a reply's draft is written by (D-179), and what's said under it. */
    const val VOICE = "How you write emails"
    const val VOICE_NOTE = "A reply drafted for you is written by this. A draft is saved in your mail for you to edit: nothing is ever sent."

    /** How long one put away by hand is offered back. */
    const val BRING_BACK_MS = 7 * 24 * 3_600_000L

    /** What its put-away button says. */
    fun dismiss(need: Need): String = if (need.task) DONE_WITH else NOT_WAITING

    /** What the app knows that's worth knowing as you answer, or null. */
    fun know(need: Need): String? = need.know.takeIf { it.isNotBlank() }?.let { "Worth knowing: $it" }

    /** Where it is, who it's from and when their last message came. */
    fun line(need: Need, now: Long): String = "${need.place.label} · ${need.who} · ${Format.ago(need.receivedAt, now)}"

    /** The day it's wanted by, where its conversation gave one: "Wanted by Fri 18 Dec", "Wanted by today". */
    fun by(need: Need, now: Long, zone: ZoneId): String? =
        need.by.takeIf(NeedRules::isDay)?.let { "Wanted by ${Format.day(LocalDate.parse(it), now, zone)}" }

    /** What's become of its draft (D-179), or null where none's been asked for. */
    fun draft(need: Need, pc: PcSeen): String? = when (need.draft?.state) {
        null -> null
        NeedDraft.State.Asked -> when {
            need.place == Place.Gmail -> "Writing a draft…"
            pc.there -> "The PC is writing a draft in Outlook…"
            else -> "The draft waits for the PC to be on: only it reaches the school's mail"
        }
        NeedDraft.State.Saved -> if (need.place == Place.Gmail) "Draft saved in Gmail, in the conversation: yours to edit and send" else "Draft saved in Outlook, in the conversation: yours to edit and send"
        NeedDraft.State.Failed -> "The draft wasn't made: ${need.draft?.why.orEmpty().ifEmpty { "it can be tried again" }}"
    }

    /** Whether a draft can be asked for now: of an open one with none on its way or saved, in the mail (WhatsApp keeps none). */
    fun canDraft(need: Need): Boolean = need.open && need.place != Place.WhatsApp && need.draft?.state != NeedDraft.State.Asked && need.draft?.state != NeedDraft.State.Saved

    /** Those put away by hand lately, the newest first: each can be brought back. */
    fun putAway(state: NeedsState, now: Long): List<Need> =
        state.needs.filter { it.closed == Need.Closed.Dismissed && (it.closedAt ?: 0) > now - BRING_BACK_MS }.sortedByDescending { it.closedAt }

    /** Whether the PC's worker is there (D-177): heavy work runs on it while it is, and only it reaches the school's mail. */
    fun pc(pc: PcSeen, now: Long): String = when {
        pc.there -> "The PC is on"
        pc.since == 0L -> "The PC hasn't been heard from"
        else -> "The PC is off, last on ${Format.ago(pc.since, now)}"
    }

    /** How Gmail's inbox was last read for what's waiting on you. */
    fun gmail(read: PlaceRead, now: Long): String = read.note ?: read.readAt?.let { "Gmail's inbox read ${Format.ago(it, now)}" } ?: "Gmail's inbox not read yet"

    /** How WhatsApp's chats were last read for what needs you, or null before the first. */
    fun chats(read: PlaceRead, now: Long): String? = read.note ?: read.readAt?.let { "WhatsApp's chats read ${Format.ago(it, now)}" }

    /** How the school's mail was last read: by the PC alone, so a read asked for waits for it. */
    fun school(read: PlaceRead, pc: PcSeen, now: Long): String {
        val last = read.readAt?.let { "read ${Format.ago(it, now)}" } ?: "not read yet"
        return when {
            read.askedAt != null && pc.there -> "School mail: the PC is reading it now ($last)"
            read.askedAt != null -> "School mail: it's read as soon as the PC is on ($last)"
            read.note != null -> "${read.note} ($last)"
            else -> "School mail $last"
        }
    }
}
