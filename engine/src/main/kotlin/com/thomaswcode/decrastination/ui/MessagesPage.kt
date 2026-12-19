package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.data.MessagesState
import com.thomaswcode.decrastination.messages.MessagesHeld
import java.time.ZoneId
import java.util.Locale

/** What Settings and Setup say of WhatsApp (D-180): the phone's readers, and what the server holds. */
object MessagesPage {
    const val TITLE = "WhatsApp"
    const val SWITCH = "Read WhatsApp"
    const val NOTE = "Reads notifications, the open chat and the nightly backup for Needs you and Felix. Claude can read selected messages. Nothing is sent or changed in WhatsApp. " +
        "App backups omit the history. Server copies can include short quotes in Needs you. Quotes in chat can stay in backups."
    const val KEY_NOTE = "The 64 digits WhatsApp gave you when you switched on end-to-end encrypted backup (its Settings → Chats → Chat backup), with a key rather than a password. Stored encrypted on this phone, and never shown again."
    const val NOT_A_KEY = "That isn't 64 digits (0 to 9, a to f)"

    /** How old the newest backup is before it's said to have stopped: it's written each night. */
    private const val STALE_MS = 3 * 86_400_000L

    /** The nightly backup's row: what it needs, then how it was last read. */
    fun backup(state: MessagesState, hasKey: Boolean, filesAllowed: Boolean, paired: Boolean, now: Long, zone: ZoneId): SetupPage.Line {
        val seen = state.backup
        return SetupPage.Line(
            "WhatsApp's nightly backup",
            hasKey && filesAllowed && paired && state.problem == null && seen != null && now - seen.at < STALE_MS,
            when {
                !paired -> "Kept on the server: pair this phone with the website first."
                !filesAllowed -> "Needs access to all files, as it's in WhatsApp's own folder."
                !hasKey -> "Needs its 64-digit key."
                state.problem != null -> "${state.problem}."
                seen == null -> "Not read yet."
                now - seen.at >= STALE_MS -> "WhatsApp has written none since ${Format.at(seen.at, now, zone)}: see its Chat backup settings."
                seen.shrunk -> "Last night's holds far fewer messages than the server (${count(seen.count)}), so nothing was taken off the server. If that's right, Settings → Reset → WhatsApp's messages starts the server's copy again from it."
                else -> "Read up to ${Format.at(seen.newest, now, zone)}."
            },
        )
    }

    fun notifications(allowed: Boolean) = SetupPage.Line(
        "WhatsApp's notifications",
        allowed,
        if (allowed) "Messages are heard as they arrive, except a muted chat's." else "Needs access to notifications. Only WhatsApp's are read.",
    )

    fun contacts(allowed: Boolean) = SetupPage.Line(
        "Your contacts",
        allowed,
        if (allowed) "They name your chats, whose backup has only numbers." else "Needed to name your chats, whose backup has only numbers.",
    )

    /** The open chat's reader, the focus service's work. */
    fun screen(serviceOn: Boolean) = SetupPage.Line(
        "The chat open on the screen",
        serviceOn,
        if (serviceOn) "What you send is heard as you send it." else "Read by the focus service, which is off.",
    )

    /** What's held and what's been heard live, for a line under them. */
    fun held(state: MessagesState, now: Long, zone: ZoneId): String? = state.held?.let { held ->
        val heard = state.heard
        "The server holds ${what(held, now, zone)}" + if (heard.isEmpty()) "." else
            ", and ${heard.size} heard live (${heard.count { it.by == HeardBy.Notification }} by notification, ${heard.count { it.by == HeardBy.Screen }} on the screen)."
    }

    /** The website's row: what the server holds, which the phone alone fills. */
    fun server(held: MessagesHeld, now: Long, zone: ZoneId) = SetupPage.Line(
        TITLE,
        if (held.count == 0 && held.heard == 0) null else held.newest != null && now - held.newest < STALE_MS,
        if (held.count == 0 && held.heard == 0) "Nothing yet: the phone reads it (its Settings → Sources)." else
            "Read by the phone: ${what(held, now, zone)}" + if (held.heard == 0) "." else ", and ${count(held.heard)} heard live.",
    )

    private fun what(held: MessagesHeld, now: Long, zone: ZoneId) = "${count(held.count)} messages from WhatsApp's backup" + (held.newest?.let { ", the newest from ${Format.at(it, now, zone)}" } ?: "")

    private fun count(n: Int) = String.format(Locale.UK, "%,d", n)
}
