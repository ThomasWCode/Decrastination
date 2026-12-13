package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.AskDraft
import com.thomaswcode.decrastination.sync.protocol.DismissNeed
import com.thomaswcode.decrastination.sync.protocol.ReadSchoolMail
import com.thomaswcode.decrastination.sync.protocol.ReopenNeed
import com.thomaswcode.decrastination.ui.NeedsPage
import java.time.ZoneId
import kotlinx.serialization.Serializable

/**
 * What's waiting on you, as the website draws it at the top of Work (W-14, D-178): each open item with what its buttons send,
 * those put away lately, each with what brings it back, and how the mail and the PC stand.
 */
@Serializable
data class NeedsView(
    val items: List<NeedLine>,
    val putAway: List<NeedLine>,
    val pc: String,
    val gmail: String,
    val school: String,
    /** How WhatsApp's chats were last read for what needs you (D-183), once they have been. */
    val chats: String? = null,
    /** What asks the PC to read the school's mail now, while anything can be changed here and no read's waiting already. */
    val readSchool: Action? = null,
    val readSchoolLabel: String = NeedsPage.READ_SCHOOL,
)

/** One of them: who and what, in words, and its buttons, each with its label and what it sends; none where it can't be pressed. */
@Serializable
data class NeedLine(
    val key: String,
    val what: String,
    val subject: String,
    val line: String,
    val by: String? = null,
    val quote: String = "",
    /** What the app knows that's worth knowing as you answer a chat (D-183). */
    val know: String? = null,
    /** What's become of its draft, and the draft's own words once it's saved. */
    val draft: String? = null,
    val draftText: String = "",
    val askDraft: NeedButton? = null,
    val dismiss: NeedButton? = null,
    val reopen: NeedButton? = null,
)

@Serializable
data class NeedButton(val label: String, val action: Action)

object NeedsViews {
    /** The view at [now]; [writable]: the server applies commands, so its buttons can be pressed. */
    fun of(state: NeedsState, now: Long, zone: ZoneId, writable: Boolean): NeedsView = NeedsView(
        items = NeedRules.listed(state.needs).map { need ->
            NeedLine(
                key = need.key, what = need.what, subject = need.subject, line = NeedsPage.line(need, now), by = NeedsPage.by(need, now, zone), quote = need.quote, know = NeedsPage.know(need),
                draft = NeedsPage.draft(need, state.pc), draftText = need.draft?.text.orEmpty(),
                askDraft = NeedButton(if (need.draft == null) NeedsPage.DRAFT else NeedsPage.DRAFT_AGAIN, AskDraft(need.key)).takeIf { writable && NeedsPage.canDraft(need) },
                dismiss = NeedButton(NeedsPage.dismiss(need), DismissNeed(need.key)).takeIf { writable },
            )
        },
        putAway = NeedsPage.putAway(state, now).map { need ->
            NeedLine(key = need.key, what = need.what, subject = need.subject, line = NeedsPage.line(need, now), reopen = NeedButton(NeedsPage.BRING_BACK, ReopenNeed(need.key)).takeIf { writable })
        },
        pc = NeedsPage.pc(state.pc, now),
        gmail = NeedsPage.gmail(state.gmail, now),
        school = NeedsPage.school(state.school, state.pc, now),
        chats = NeedsPage.chats(state.chats, now),
        readSchool = ReadSchoolMail.takeIf { writable && state.school.askedAt == null },
    )
}
