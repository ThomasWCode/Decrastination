package com.thomaswcode.decrastination.sync.protocol

import com.thomaswcode.decrastination.block.AnkiWatch
import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.Replay
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.OutboxState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.felix.Conversation
import com.thomaswcode.decrastination.felix.Looks
import com.thomaswcode.decrastination.learn.Learning
import com.thomaswcode.decrastination.needs.Needs
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.settings.Preferences
import com.thomaswcode.decrastination.settings.SettingsChanges
import com.thomaswcode.decrastination.sync.GmailFinishes
import com.thomaswcode.decrastination.sync.Syncer
import com.thomaswcode.decrastination.tasks.Instructions
import com.thomaswcode.decrastination.tasks.OwnTasks
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * A change of the state: an owner's operation with its arguments ([Action]), its id made by the client and its moment
 * when it was done (docs/spec/sync.md). The id says a repeat from a retry; the moment is what the owners read while
 * it's applied, so a command that arrives late says when it happened.
 */
@Serializable
data class Command(val id: String, val at: Long, val action: Action)

/** A client's commands, in the order it made them. */
@Serializable
data class CommandBatch(val commands: List<Command>)

/** The command's outcome ([APPLIED], [REFUSED] or [DROPPED]), any reason and the resulting revision. */
@Serializable
data class Outcome(
    val id: String,
    val state: String,
    val why: String? = null,
    val revision: Long = 0,
    /** What takes it back, where that needs what only its owner knows ([Action.undoing]): a client can't make it itself. */
    val undo: Action? = null,
    /** What's said of it, where its owner's words are the answer ([Action.said]), which went through or not. */
    val said: String? = null,
    /** On a retry, only what's left of the original time for Undo. */
    val undoForMs: Long? = null,
) {
    companion object {
        const val APPLIED = "applied"
        const val DROPPED = "dropped"

        /** It ran and came to nothing, by what its owner answered ([Action.refused]): what it did stands, so it isn't a change lost. */
        const val REFUSED = "refused"
    }
}

/**
 * What a screen asks of an owner, as data. Each is one owner's operation, its class beside its call ([run]), so the phone
 * and the server apply it through the same code. An action's arguments hold nothing of the device's.
 */
@Serializable
sealed interface Action {
    suspend fun run(owners: Owners): Any?

    /** Why this can't be applied to the state as it now is, or null: what it's about has gone since it was made (docs/spec/sync.md §Stale commands). */
    fun stale(owners: Owners): String? = null

    /** Why the owner refused it, by the [answer] it gave, or null. Any changes the owner did make stand. */
    fun refused(answer: Any?): String? = null

    /** What takes this back, by the [answer] its owner gave, or null: for a client that hears only the [Outcome]. */
    fun undoing(answer: Any?): Action? = null

    /** What's said of this, where the [answer] its owner gave is words, or null: for a client that hears only the [Outcome]. */
    fun said(answer: Any?): String? = null
}

/** An action's answer, typed, for the screen that asked it. */
interface Answers<out R> {
    suspend fun run(owners: Owners): R

    /** A local refusal that must never be queued, checked under the same gate as an upload's snapshot. */
    fun beforeQueue(owners: Owners): R? = null

    /** A reset on a phone sending commands saves its copy before entering the queue. Only the server applies it. */
    suspend fun prepare(owners: Owners): R = run(owners)
}

/** The owners an action can reach: a graph's own. */
interface Owners {
    val tasks: JsonStore<TaskState>
    val ownTasks: OwnTasks
    val instructions: Instructions
    val focus: Focus
    val conversation: Conversation
    val looks: Looks
    val preferences: Preferences
    val learning: Learning
    val backups: BackupService

    /** What merges a source's read into the tasks, the phone's read as the server's own ([ObserveSources]). */
    val sources: Syncer

    /** Time in AnkiDroid as work, as the phone saw it ([AnkiCame], [AnkiWent]). */
    val ankiWatch: AnkiWatch

    val photos: Photos

    /**
     * Emails finished in Gmail, their journal and its Undos ([FinishGmail]): journaled on both sides, written to Gmail where the sign-in
     * and the writes are, the phone's while mirroring, the server's once the phone sends commands.
     */
    val gmail: GmailFinishes

    /** What's waiting on you ([DismissNeed], [AskDraft]): the server's to make, a phone's copy changed by its own run of a command. */
    val needs: Needs

    /** The calendar as the phone last read it ([ObserveCalendar]): kept where Felix is told of it from, the server; nothing on the phone, whose it is. */
    suspend fun calendarSeen(read: CalendarRead)
}

/**
 * Where a screen's change goes (D-140): each is made a [Command] and applied through its owner, inside a [Replay] of it.
 * No screen calls an owner's change itself (`ArchitectureTest`).
 */
class Commands(
    private val owners: Owners,
    private val clock: WallClock,
    /** Where a command waits for the server's answer, once the two keep in step by commands. */
    private val outbox: JsonStore<OutboxState>? = null,
    private val queuing: () -> Boolean = { false },
    /** A command here threw part-way: what it left may be in a store the server's run of it won't change, as a stopped process's may. */
    private val unfinished: suspend () -> Unit = {},
) {
    /** Held while a command's recorded and applied, and while a pull replaces the stores: neither sees the other half-way. */
    private val gate = Mutex()

    /** Held across a change to the settings: [changeSettings]. */
    private val changingSettings = Mutex()

    /** What's waiting in the outbox, to be sent, read with no command let in. */
    suspend fun sending(): List<Command> = gate.withLock { outbox?.value?.commands.orEmpty() }

    suspend fun <R, A> act(action: A): R where A : Action, A : Answers<R> = made(action, { action.beforeQueue(owners) }) { prepare ->
        if (prepare) action.prepare(owners) else action.run(owners)
    }

    /**
     * [action], what it answers left aside: one decided on elsewhere, whichever it is. One made while another's being applied (an
     * event to ask about, found by a read the other set off) is made as that closes, as a command of its own: the gate it would
     * wait for is that one's.
     */
    suspend fun send(action: Action) {
        coroutineContext[Applying]?.let { applying ->
            applying.after += action
            return
        }
        when (action) {
            is ResetData -> act(action)
            is SaveOwnTask -> act(action)
            else -> made(action) { action.run(owners) }
        }
    }

    private suspend fun <R> made(action: Action, beforeQueue: () -> R? = { null }, run: suspend (prepare: Boolean) -> R): R {
        val command = Command(Ids.next(), clock.now(), action)
        if (outbox == null || !queuing()) {
            // Counted while it runs, as it takes no gate: the switch waits for none to be under way ([switching]). Counted before the
            // switch's drain's looked at, so none slips in between the two: begun as one drains, it waits for it, then is made as
            // things are after it, queued perhaps. One made inside another made so is part of that one, and goes on.
            running.incrementAndGet()
            val drain = draining?.takeIf { coroutineContext[Unqueued] == null }
            if (drain != null) {
                running.decrementAndGet()
                drain.await()
                return made(action, beforeQueue, run)
            }
            try {
                return withContext(Unqueued()) { replaying(command) { run(false) } }
            } finally {
                running.decrementAndGet()
            }
        }
        check(coroutineContext[Applying] == null) { "${action::class.simpleName} made inside another command, whose gate it would wait for" }
        val after = Applying()
        try {
            return gate.withLock {
                // A deliberate return to mirroring may have held this gate while the command waited.
                if (!queuing()) return@withLock withContext(Unqueued()) { replaying(command) { run(false) } }
                // A restart between enqueue and local refusal must not turn a stale form into a server edit.
                beforeQueue()?.let { return@withLock it }
                if (action is ResetData) return@withLock withContext(NonCancellable) {
                    val result = run(true)
                    if (action.refused(result) == null) {
                        outbox.update { it.copy(commands = it.commands + command, preparedReset = command.id, resetResult = null) }
                    }
                    result
                }
                // On the disk first, so it's sent whatever stops this process: the server's copy then brings what it made (`Replica`).
                outbox.update { it.copy(commands = it.commands + command) }
                try {
                    val result = withContext(after) { replaying(command) { run(false) } }
                    // The owner checks again in its write. A task can have changed since the first check.
                    if (action is SaveOwnTask && result == false) withContext(NonCancellable) { outbox.update { it.without(command.id) } }
                    result
                } catch (failed: Throwable) {
                    withContext(NonCancellable) { unfinished() }
                    throw failed
                }
            }
        } finally {
            // What it set off to make, made, whatever came of it: what a read found is found all the same.
            // Each on its own, so one that fails neither takes this one's place nor stops those after it.
            withContext(NonCancellable) {
                after.after.forEach { made ->
                    runCatching { send(made) }.onFailure { Log.w(Log.TAG, "Making ${made::class.simpleName} once another closed failed: ${it::class.simpleName}") }
                }
            }
        }
    }

    /** A command being applied here, and what's to be made once it closes ([send]). */
    private class Applying : AbstractCoroutineContextElement(Applying) {
        val after = mutableListOf<Action>()

        companion object Key : CoroutineContext.Key<Applying>
    }

    /** [command], made elsewhere, applied here as it was there. */
    suspend fun apply(command: Command): Any? = replaying(command) { command.action.run(owners) }

    /**
     * [replace] with no command let in, and only with none waiting; whether it ran. What's waiting is already in the stores, and
     * a pull that doesn't touch a store it changed couldn't take it out, so applying it again on top would make it twice: it
     * goes first, at the next upload, and the pull after it lands on an empty outbox.
     */
    suspend fun replacing(replace: suspend () -> Unit): Boolean = gate.withLock {
        if (outbox?.value?.commands?.isNotEmpty() == true) return@withLock false
        replace()
        true
    }

    /** The commands under way that took no gate, made while this phone mirrored: a switch waits for them ([switching]). */
    private val running = AtomicInteger()

    /** While a switch lets those under way unqueued finish: none begins unqueued meanwhile, each waiting for this ([made]). */
    @Volatile
    private var draining: CompletableDeferred<Unit>? = null

    /** A command being made unqueued, as mirroring makes them: one made inside it is part of it, and goes on through a drain. */
    private class Unqueued : AbstractCoroutineContextElement(Unqueued) {
        companion object Key : CoroutineContext.Key<Unqueued>
    }

    /**
     * The switch (D-141), [over] and then [read] with no command half made. Under the gate, none begins unqueued, as mirroring makes
     * them, while those already under way finish, as nothing they make waits for the gate yet; then [over] goes over to commands, so
     * each command from then waits for the gate and is queued; then [read] reads the stores whole, so the seed holds every change made
     * before it and none after. Those that waited are made once it's done, as things are then.
     */
    suspend fun <T> switching(over: suspend () -> Unit, read: suspend () -> T): T = gate.withLock {
        val drain = CompletableDeferred<Unit>()
        draining = drain
        try {
            while (running.get() > 0) delay(10)
            over()
            read()
        } finally {
            draining = null
            drain.complete(Unit)
        }
    }

    /** [block] reading [command]'s moment, and drawing its ids from its own. */
    private suspend fun <T> replaying(command: Command, block: suspend () -> T): T =
        withContext(Replay.current.asContextElement(Replay(command.at, command.id))) { block() }

    /**
     * Settings as [change] leaves what's been asked for, as a change of those fields alone. Read and applied as one, as [change]
     * may build on what's there, a list added to: another read between the two would lose this one's addition or that one's.
     */
    suspend fun changeSettings(change: (Settings) -> Settings) = changingSettings.withLock {
        val asked = owners.preferences.asked
        act(ChangeSettings(SettingsChanges.changed(asked, change(asked))))
    }
}
