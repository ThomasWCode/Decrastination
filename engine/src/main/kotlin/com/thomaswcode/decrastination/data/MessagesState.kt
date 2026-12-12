package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.KnownChat
import com.thomaswcode.decrastination.messages.BackupFile
import com.thomaswcode.decrastination.messages.MessagesHeld
import kotlinx.serialization.Serializable

/**
 * What this phone keeps of WhatsApp (docs/spec/messages.md, D-180), `messages.json`: whether it's read at all; what its live readers
 * have heard that no backup has yet; the chats as the last backup named them; and that backup, so it's read once. The messages
 * themselves are the server's (D-181). This phone's alone, so never sent as a store; in no backup, as WhatsApp's own gives it back
 * (Q203). [com.thomaswcode.decrastination.messages.Messages] alone writes it.
 */
@Serializable
data class MessagesState(
    val reading: Boolean = true,
    val heard: List<HeardMessage> = emptyList(),
    /** The messages heard that a backup has stood for, by id, the latest of them: one WhatsApp says again, its chat still unread, isn't heard afresh. */
    val covered: List<String> = emptyList(),
    val chats: List<KnownChat> = emptyList(),
    val backup: BackupSeen? = null,
    /** What the server last said it holds. */
    val held: MessagesHeld? = null,
    /** What went wrong at the last try, in words, or null. */
    val problem: String? = null,
    /** The server's copy still to be cleared, at your word here (a reset): done before anything else is sent, read or not. */
    val clearing: Boolean = false,
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 1,
)

/**
 * A backup read and taken by the server: its [files], its [newest] message's time, how many messages it held, when the last of its files was written
 * ([at]), the server's digest once it had taken it ([mark]: another since, and the server's lost something), and whether it held so many
 * fewer than the server that nothing was taken away ([shrunk]).
 */
@Serializable
data class BackupSeen(val files: List<BackupFile>, val newest: Long, val count: Int, val at: Long, val mark: String, val shrunk: Boolean = false)
