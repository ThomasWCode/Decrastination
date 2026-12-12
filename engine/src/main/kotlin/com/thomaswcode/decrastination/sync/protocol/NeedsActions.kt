package com.thomaswcode.decrastination.sync.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// What's waiting on you (D-178), as commands: the items are the server's to make, as it reads the mail, so a phone's own run of
// one changes its copy alone, and what the server sets going (a draft written, the school's mail read) reaches it as it pulls.

/** [key]'s item put away at your word: not waiting on you ([com.thomaswcode.decrastination.needs.Needs.dismiss]). */
@Serializable
@SerialName("DismissNeed")
data class DismissNeed(val key: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.needs.dismiss(key)

    override fun refused(answer: Any?) = GONE.takeIf { answer == false }

    companion object {
        /** What's said where an item changed under what was asked of it: closed, or gone. */
        const val GONE = "That's no longer waiting on you"
    }
}

/** [key]'s item, put away by hand, brought back ([com.thomaswcode.decrastination.needs.Needs.reopen]): a dismissal's Undo. */
@Serializable
@SerialName("ReopenNeed")
data class ReopenNeed(val key: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.needs.reopen(key)

    override fun refused(answer: Any?) = "That can't be brought back now".takeIf { answer == false }
}

/** A reply to [key]'s item asked for, saved as a draft where its mail is and never sent (D-179, [com.thomaswcode.decrastination.needs.Needs.askDraft]). */
@Serializable
@SerialName("AskDraft")
data class AskDraft(val key: String) : Action, Answers<Boolean> {
    override suspend fun run(owners: Owners): Boolean = owners.needs.askDraft(key)

    override fun refused(answer: Any?) = "A draft can't be written for that now".takeIf { answer == false }
}

/** The school's mail read now by the PC, outside its usual times ([com.thomaswcode.decrastination.needs.Needs.askSchoolRead]). */
@Serializable
@SerialName("ReadSchoolMail")
data object ReadSchoolMail : Action, Answers<Unit> {
    override suspend fun run(owners: Owners) = owners.needs.askSchoolRead()
}
