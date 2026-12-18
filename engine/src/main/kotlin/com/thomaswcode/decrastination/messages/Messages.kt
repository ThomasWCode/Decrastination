package com.thomaswcode.decrastination.messages

import com.thomaswcode.decrastination.core.HeardBy
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.HeardRules
import com.thomaswcode.decrastination.core.ScreenChat
import com.thomaswcode.decrastination.core.ScreenRules
import com.thomaswcode.decrastination.core.WallClock
import com.thomaswcode.decrastination.core.WhatsAppDays
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.core.WhatsAppMessage
import com.thomaswcode.decrastination.data.BackupSeen
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.MessagesState
import com.thomaswcode.decrastination.ports.Log
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A notification of WhatsApp's, as its listener reads it: the [tag] that says which chat, the chat's name, and the messages it lists. */
data class NoticeSeen(val tag: String?, val title: String, val group: Boolean, val lines: List<Line>) {
    /** A message in it: none of [sender] for one you sent from the notification. */
    data class Line(val sender: String?, val text: String, val at: Long)
}

/**
 * WhatsApp on this phone (docs/spec/messages.md, D-180): what its notifications and its screen say, kept as they come and sent to the
 * server; and its nightly backup, read here, as only this phone has it and its key, and sent a day at a time where the server's copy
 * of the day differs. A backup taken in stands for everything heard before it. `messages.json` is this class's alone to write.
 * Built like Focus: its store, the clock, its ports.
 */
class Messages(
    private val messages: JsonStore<MessagesState>,
    private val clock: WallClock,
    private val wire: MessagesWire,
    private val ports: Ports,
) {
    /** What the phone has for it: WhatsApp's folder, the key, and work that outlives what asked. */
    interface Ports {
        /** The files in WhatsApp's backup folder, or null where the app isn't allowed to look. */
        fun files(): List<BackupFile>?

        fun read(file: BackupFile): ByteArray

        /** The backup's 64-digit key, if it's been given. */
        fun key(): String?

        val reader: BackupReader

        /** What's been heard sent within the minute. */
        fun sendSoon()
    }

    val state: StateFlow<MessagesState> get() = messages.state

    // In memory only. A reset can leave the switch on, or disable and enable can run before a listener wakes up.
    private val controls = Mutex()
    private val reads = MutableStateFlow(if (messages.value.reading) Any() else null)
    val readSession = reads.asStateFlow()
    val activeRead: Any? get() = reads.value

    private suspend fun changeReading(change: (MessagesState) -> MessagesState) = controls.withLock {
        reads.value = null
        try {
            messages.update(change)
        } finally {
            if (messages.value.reading) reads.value = Any()
        }
    }

    /** One read or send at a time. */
    private val one = Mutex()

    /** WhatsApp read, or not: off, none of the three reads, and nothing of it stays here; what the server holds stays till it's reset. */
    suspend fun read(on: Boolean) {
        changeReading {
            if (on) it.copy(reading = true, problem = null) else MessagesState(reading = false, clearing = it.clearing)
        }
    }

    /** A notification of WhatsApp's: its messages heard. */
    suspend fun heard(notice: NoticeSeen, session: Any? = activeRead) {
        val state = messages.value
        if (!state.reading || session == null || session !== reads.value) return
        val now = clock.now()
        val title = HeardRules.name(COUNTED.replace(notice.title, ""))
        val known = HeardRules.chatOf(state.chats, notice.tag, title)
        if (known?.left == true) return
        val chat = known?.chat ?: (HeardRules.BY_NAME + title)
        val group = known?.group ?: notice.group
        keep(
            notice.lines.filter { it.text.isNotBlank() }.map { line ->
                val mine = line.sender == null
                val sender = if (mine || !group) "" else HeardRules.name(line.sender.orEmpty())
                val at = line.at / 1000 * 1000
                val text = line.text.trim()
                HeardMessage(HeardRules.id(chat, mine, sender, at, WhatsAppKind.Text, text), chat, known?.name ?: title, group, mine, sender, at, now, text = text, by = HeardBy.Notification)
            },
            now,
            session,
        )
    }

    /** A chat open on the screen: what's new of what it shows heard, as far as its day can be known ([ScreenRules]). */
    suspend fun heard(screen: ScreenChat, session: Any? = activeRead) {
        val state = messages.value
        if (!state.reading || session == null || session !== reads.value) return
        val now = clock.now()
        val known = HeardRules.chatOf(state.chats, null, HeardRules.name(screen.name))
        // What a backup holds isn't heard again as you scroll back through it.
        val covered = state.backup?.takeUnless { it.shrunk }?.newest
        keep(ScreenRules.heard(screen, known, state.heard, now, clock.zone(), since = covered?.minus(HeardRules.MARGIN_MS) ?: 0), now, session)
    }

    private suspend fun keep(heard: List<HeardMessage>, now: Long, session: Any) {
        if (heard.isEmpty()) return
        val before = messages.value.heard
        // One the last backup stood for isn't heard again: WhatsApp posts a chat's unread messages afresh with each new one.
        // Whether it's read is looked at again as it's kept: switched off since it was heard, it isn't.
        val after = messages.update { state ->
            if (state.reading && session === reads.value) state.copy(heard = HeardRules.added(state.heard, heard.filter { it.id !in state.covered }, now)) else state
        }.heard
        if (after != before) ports.sendSoon()
    }

    /**
     * The server's copy cleared first, where a reset here asked for it. Then what's been heard sent, and the backup read where there's a new one, or where the server's lost what it held (cleared, or a box
     * made afresh). Cheap with nothing new: a question of a few bytes and a look at the folder. With [again], the backup read
     * whatever's known of it. Never throws: what went wrong is in the state, and it's tried at the next.
     */
    suspend fun step(again: Boolean = false) = one.withLock {
        withContext(Dispatchers.IO) { ports.reader.tidy() }
        if (!messages.value.let { it.reading || it.clearing }) return@withLock
        // What no backup came for, let go in its time, whether or not anything new is heard.
        messages.update { state -> state.copy(heard = HeardRules.kept(state.heard, clock.now())) }
        if (!wire.paired) return@withLock
        val problem = withContext(Dispatchers.IO) {
            try {
                if (messages.value.clearing) {
                    wire.clear()
                    messages.update { it.copy(clearing = false) }
                }
                if (messages.value.reading) readBackup(sendHeard(wire.held()), again) else null
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (refused: MessagesWire.Refused) {
                refused.why
            } catch (failed: IOException) {
                Log.w(Log.TAG, "Sending WhatsApp's messages failed: ${failed::class.simpleName}")
                "The server can't be reached"
            } catch (unreadable: BackupUnreadable) {
                unreadable.message
            } catch (failed: RuntimeException) {
                // The kind alone: its message could hold a word of somebody's.
                Log.w(Log.TAG, "Reading WhatsApp's backup failed: ${failed::class.simpleName} at ${failed.stackTrace.firstOrNull { it.className.startsWith("com.thomaswcode") }}")
                "WhatsApp's backup couldn't be read"
            }
        }
        messages.update { if (it.reading) it.copy(problem = problem) else it }
    }

    /** What the server hasn't had of what's been heard, sent: all of it again where it holds less than it took. */
    private suspend fun sendHeard(held: MessagesHeld): MessagesHeld {
        val state = messages.value
        val lost = held.heard < state.heard.count { it.sent }
        var last = held
        for (batch in state.heard.filter { lost || !it.sent }.inParts(HEARD_AT_ONCE) { MessagesWire.room(it.id, it.chat, it.chatName, it.sender, it.text) }) {
            // Switched off part-way, at your word: no more is sent.
            if (!messages.value.reading) return last
            last = wire.heard(batch)
            val sent = batch.mapTo(HashSet()) { it.id }
            messages.update { s -> s.copy(heard = s.heard.map { if (it.id in sent) it.copy(sent = true) else it }) }
        }
        messages.update { if (it.reading) it.copy(held = last) else it }
        return last
    }

    /** The newest backup read and sent, where there's one to: why it couldn't be, or null. */
    private suspend fun readBackup(held: MessagesHeld, again: Boolean): String? {
        if (!messages.value.reading) return null
        val key = ports.key() ?: return null
        val folder = ports.files() ?: return null
        if (folder.none { it.name.endsWith(".crypt15") }) return "WhatsApp's folder has no end-to-end encrypted backup in it"
        val files = BackupReader.current(folder, clock.now())
        val seen = messages.value.backup
        if (seen != null && files.isNotEmpty() && seen.files.firstOrNull() == files.first() && seen.files.any { prior -> files.none { it.name == prior.name } }) {
            return "A night's changes are missing from WhatsApp's backup. It will be tried again."
        }
        if (files.isEmpty() || (!again && files == seen?.files && held.mark == seen.mark)) return null
        val backup = ports.reader.read(files, ports::read, key)
        if (backup.messages.isEmpty()) return "WhatsApp's backup holds no messages"
        if (backup.missing != 0) return "WhatsApp's backup has an inconsistent message count. It will be tried again."
        val days = backup.messages.groupBy { WhatsAppDays.of(it.at) }
        val plan = WhatsAppDays.plan(days.map { (day, of) -> WhatsAppDays.mark(day, of) }, wire.days())
        for (part in parts(plan.send, days)) {
            // Switched off part-way, at your word: no more is sent.
            if (!messages.value.reading) return null
            wire.send(MessageBatch(part), merge = plan.shrunk)
        }
        if (!messages.value.reading) return null
        val through = if (plan.shrunk) null else BackupThrough(backup.newest, backup.at)
        val last = wire.send(MessageBatch(names = MessageNames(backup.chats, backup.people), through = through), merge = plan.shrunk)
        messages.update { s ->
            if (!s.reading) return@update s
            val (covered, left) = s.heard.map { HeardRules.placed(it, backup.chats) }.distinctBy { it.id }.partition {
                through != null && HeardRules.covered(it.at, it.heardAt, through.newest, through.at)
            }
            s.copy(
                heard = left,
                // What an earlier backup stood for this one does too: a chat can stay unread over several.
                covered = (s.covered + covered.map { it.id }).distinct().takeLast(HeardRules.MAX_KEPT),
                chats = if (plan.shrunk) (backup.known + s.chats).distinctBy { it.chat } else backup.known,
                backup = BackupSeen(files, backup.newest, backup.messages.size, backup.at, last.mark, plan.shrunk),
                held = last,
            )
        }
        Log.i(Log.TAG, "WhatsApp's backup read: ${backup.messages.size} messages, ${plan.send.size} days sent${if (plan.shrunk) ", nothing taken away" else ""}; the server holds ${last.count}")
        return null
    }

    /**
     * The [days] to send, in parts of so many messages and so many bytes. A day goes in one, as it's taken whole; one too long for that
     * goes over several, each after the first adding to it. Stopped between them, its digest isn't the backup's, so it's sent again.
     */
    private fun parts(days: List<Long>, of: Map<Long, List<WhatsAppMessage>>): List<List<MessageDay>> {
        val parts = mutableListOf(mutableListOf<MessageDay>())
        var size = 0
        var room = 0L
        for (day in days) {
            val pieces = of[day].orEmpty().inParts(Int.MAX_VALUE, ::room).ifEmpty { listOf(emptyList()) }
            pieces.forEachIndexed { at, messages ->
                val needs = messages.sumOf(::room)
                if (size > 0 && (size + messages.size > MESSAGES_AT_ONCE || room + needs > MessagesWire.ROOM)) {
                    parts += mutableListOf<MessageDay>()
                    size = 0
                    room = 0
                }
                parts.last() += MessageDay(day, messages, more = at > 0)
                size += messages.size
                room += needs
            }
        }
        return parts.filter { it.isNotEmpty() }
    }

    private fun room(message: WhatsAppMessage): Long = MessagesWire.room(message.chat, message.id, message.sender, message.text)

    /** In parts of [most] at most, each inside what's sent at once by what each [needs]. */
    private fun <T> List<T>.inParts(most: Int, needs: (T) -> Long): List<List<T>> {
        val parts = mutableListOf<MutableList<T>>()
        var room = 0L
        for (one in this) {
            val of = needs(one)
            if (parts.isEmpty() || parts.last().size == most || room + of > MessagesWire.ROOM) {
                parts += mutableListOf<T>()
                room = 0
            }
            parts.last() += one
            room += of
        }
        return parts
    }

    /**
     * Everything of WhatsApp's let go (a reset): here at once, what's been heard and what the last backup named, and on the server at the
     * next [step], within the minute where it can be reached. Used while mirroring. Whether it's read stays as you set it.
     */
    suspend fun clear() {
        changeReading { MessagesState(reading = it.reading, clearing = true) }
        ports.sendSoon()
    }

    /** A reset the server has already applied. Keep what was heard after the request. Never ask the server to clear twice. */
    suspend fun resetByServer(at: Long) = one.withLock {
        changeReading { state -> MessagesState(reading = state.reading, heard = state.heard.filter { it.heardAt > at }) }
        ports.sendSoon()
    }

    private companion object {
        /** "A group (3 messages)": WhatsApp's count after a chat's name. */
        val COUNTED = Regex("""\s*\(\d+ (?:new )?messages?\)$""")

        const val MESSAGES_AT_ONCE = 2_000
        const val HEARD_AT_ONCE = 500
    }
}
