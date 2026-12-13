package com.thomaswcode.decrastination.core

import kotlin.math.abs

/**
 * A WhatsApp chat as it now stands (D-183): its [key] in "Needs you", its [name], when their newest message and yours came ([theirs],
 * [mine]), and whether WhatsApp told you of theirs: when it last posted a notification of the chat's ([notified]) and when a message
 * of theirs was last seen with the chat open ([shown]), 0 for never.
 */
data class ChatNow(val key: String, val name: String, val theirs: Long, val mine: Long, val notified: Long = 0, val shown: Long = 0) {
    val newest: Long get() = maxOf(theirs, mine)
}

/**
 * Which chats are read for something that needs you, and what closes an item of one (D-183). A chat's own unread mark and
 * notification say it wants a reply, so one's listed only where it asks for more than that, or the app knows something that helps
 * you answer. Pure.
 */
object ChatNeeds {
    /** A chat's read once nothing's been said in it for this long: by then it's been left, not just not seen yet. */
    const val QUIET_MS = 3 * 3_600_000L

    /** A message older than this is no longer waiting on anything. */
    const val WINDOW_MS = 3 * 24 * 3_600_000L

    /** An item of a chat with nothing said in it for this long is let go. */
    const val AGED_MS = 21 * 24 * 3_600_000L

    /** A chat read with it open counts as one WhatsApp tells you of where it's posted a notification within this long: else it may be muted. */
    private const val TOLD_MS = 14 * 24 * 3_600_000L

    /** A chat's key for WhatsApp's own [id] of it, already hashed: it can be a number, and a key names no one. */
    fun key(hash: String): String = NeedRules.key(Place.WhatsApp, hash)

    /** Whether WhatsApp told you of [chat]'s newest message of theirs: a muted or archived chat posts no notification, so is never read. */
    fun told(chat: ChatNow, now: Long): Boolean =
        chat.notified >= chat.theirs - HeardRules.MARGIN_MS || (chat.shown >= chat.theirs - HeardRules.MARGIN_MS && chat.notified >= now - TOLD_MS)

    /**
     * Whether [chat] is worth its text being read: WhatsApp told you of it, nothing's been said for [QUIET_MS], it isn't older than
     * [WINDOW_MS], theirs is the newest message, and it hasn't been judged as it stands ([judged], its version). One listed for more
     * than a reply ([need]) is read again whoever wrote last, as "booked it" settles what "ok" doesn't.
     */
    fun candidate(chat: ChatNow, judged: String?, need: Need?, now: Long): Boolean {
        val task = need?.open == true && need.task
        if (chat.theirs == 0L || chat.newest > now - QUIET_MS || chat.newest < now - WINDOW_MS) return false
        if (!told(chat, now) && !task) return false
        if (chat.mine > chat.theirs && !task) return false
        return !same(judged, chat.newest)
    }

    /**
     * Whether [version], what a chat was judged at, is its newest message's time [newest]: within a few minutes, as a backup's row
     * takes the place of one heard live with its own time of it ([HeardRules.MARGIN_MS]), and that isn't a new message.
     */
    fun same(version: String?, newest: Long): Boolean = version?.toLongOrNull()?.let { abs(it - newest) <= HeardRules.MARGIN_MS || it > newest } == true

    /** [needs] as [chats], every chat with something said lately, leave them: one closed by your reply, unless it asks for more than one; one let go with nothing said for [AGED_MS], or its chat gone. */
    fun settled(needs: List<Need>, chats: List<ChatNow>, now: Long): List<Need> {
        val byKey = chats.associateBy { it.key }
        return needs.map { need ->
            if (!need.open || need.place != Place.WhatsApp) return@map need
            val chat = byKey[need.key]
            val closed = when {
                chat == null || chat.newest < now - AGED_MS -> Need.Closed.Aged
                !need.task && chat.mine > need.receivedAt -> Need.Closed.Replied
                else -> null
            }
            if (closed == null) need else need.copy(closed = closed, closedAt = now)
        }
    }
}
