package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.sync.protocol.Command
import com.thomaswcode.decrastination.sync.protocol.ResetData
import kotlinx.serialization.Serializable

/** The commands the server hasn't answered yet (`outbox.json`, this phone's alone), oldest first (docs/spec/sync.md). */
@Serializable
data class OutboxState(
    val commands: List<Command> = emptyList(),
    /** Only this reset was prepared before it was queued. Anything older must be checked by hand. */
    val preparedReset: String? = null,
    /** What the last reset came to, kept across a restart for Settings. */
    val resetResult: String? = null,
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 9,
    /** Edits that could not be applied on the server. Each draft stays on this phone until reviewed in Setup. */
    val taskDrafts: List<Command> = emptyList(),
) {
    val reset: Command? get() = commands.firstOrNull { it.action is ResetData }

    /** An explicitly released or reconciled change is no longer waiting for an acknowledgement. */
    fun without(id: String): OutboxState = copy(
        commands = commands.filterNot { it.id == id },
        preparedReset = preparedReset?.takeUnless { it == id },
        resetResult = if (id == reset?.id) "The reset left the queue at your word. Check both copies before asking again." else resetResult,
    )

    companion object {
        /** No earlier file can prove that a pending reset kept its copy. Keep its command but never run it automatically. */
        val V6 = Migration(5) { it }
    }
}
