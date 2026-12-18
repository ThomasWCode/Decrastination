package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.ChatArchive
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.sync.StoreText
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The chat's archive (D-96): the messages moved out of its live window, a month a file
 * (`chat-archive-<yyyy-MM>.json`, by each message's own time in UTC), each a [ChatArchive], oldest
 * first. A month's file is read only when it's wanted ([JsonStore] read lazily), so the archive's
 * size costs nothing at a start: the window's next move reads only the month it moves into, scrolling
 * back the newest months as far as it goes, a reply to an old message the months back to it, and a
 * backup, a restore, a reset and the export all of them. As a whole it's still `chat-archive.json`
 * ([NAME]): one [ChatArchive] in a backup, in the shape it had.
 */
class ChatArchiveStore(private val backend: StoreBackend, private val clock: () -> Long = System::currentTimeMillis) {
    /** Kept in [dir], as every store on the phone is. */
    constructor(dir: File, clock: () -> Long = System::currentTimeMillis) : this(FileBackend(dir), clock)

    /** What it is as a whole, in a backup and among the stores' shapes. */
    val name: String = NAME

    /** Its shape now: [ChatArchive]'s. */
    val version: Int = ChatArchive().version

    private val months = ConcurrentHashMap<String, JsonStore<ChatArchive>>()

    /** Held while it's written: a month's move, a question answered, all of it replaced. */
    private val writing = Mutex()

    /**
     * Held while months are read, and while a month is let go: a month's first read can write its file again in
     * this build's shape ([JsonStore]), so a clear in the middle of that read would see the month come back.
     */
    private val reading = Any()

    private val _changes = MutableStateFlow(0L)

    /** Raised at each write, so what's shown of it is read again. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** What to do with a month's file found unreadable as it's read, past the start: put on record as the start's are. */
    @Volatile
    var onProblem: ((JsonStore.Unreadable) -> Unit)? = null

    /** Its months' files, oldest first, by their names: none read. */
    private fun files(): List<String> = backend.names().filter { MONTH_FILE.matches(it) }
        .sortedWith(compareBy({ yearOf(it) }, { it.substringAfterLast('-') }))

    /** The year in month [file]'s name: by number, so a year past 9999 (written with its sign) comes after the rest. */
    private fun yearOf(file: String): Long = file.removePrefix("chat-archive-").substringBeforeLast('-').removePrefix("+").toLong()

    private fun month(file: String): JsonStore<ChatArchive> = months.computeIfAbsent(file) {
        JsonStore(backend, file, ChatArchive.serializer(), ::ChatArchive, clock = clock, migrations = MIGRATIONS, lazily = true).also { store -> store.onProblem = { onProblem?.invoke(it) } }
    }

    /**
     * Whether it holds any message: whether it has a month's file, none read. A month emptied has its file
     * let go ([update], [clear]), so one there holds messages, or did and couldn't be read: shown, and said. On the server a
     * month emptied stays as an empty row, so this says only that it's held one.
     */
    val holdsAny: Boolean get() = files().isNotEmpty()

    /** All of it, oldest first: every month read. */
    val value: ChatArchive get() = synchronized(reading) { ChatArchive(files().flatMap { month(it).value.messages }) }

    /** Its newest [n] messages, oldest first: the months read back from the newest as far as they take. */
    fun recent(n: Int): List<ChatMessage> = synchronized(reading) {
        val got = ArrayDeque<List<ChatMessage>>()
        var count = 0
        for (file in files().asReversed()) {
            if (count >= n) break
            val messages = month(file).value.messages
            got.addFirst(messages)
            count += messages.size
        }
        got.flatten().takeLast(n)
    }

    /** Message [id]: the months read back from the newest till it's found. */
    fun find(id: String): ChatMessage? = synchronized(reading) {
        for (file in files().asReversed()) month(file).value.messages.firstOrNull { it.id == id }?.let { return it }
        null
    }

    /** How many of its newest messages are to be shown for [id] to be the oldest of them ([recent]); null where it isn't there. */
    fun back(id: String): Int? = synchronized(reading) {
        var after = 0
        for (file in files().asReversed()) {
            val messages = month(file).value.messages
            val at = messages.indexOfFirst { it.id == id }
            if (at >= 0) return after + messages.size - at
            after += messages.size
        }
        null
    }

    /**
     * [moved] added, each to its month's file; any there already (a move cut short, D-96) not again, but
     * as it's moved now, the window's copy being the newer (a question of his answered there since). Only
     * their months are read.
     */
    suspend fun add(moved: List<ChatMessage>): Unit = writing.withLock {
        if (moved.isEmpty()) return@withLock
        withContext(Dispatchers.IO) { addNow(moved) }
    }

    private suspend fun addNow(moved: List<ChatMessage>) {
        for ((file, messages) in moved.groupBy(::fileOf)) {
            month(file).update { a ->
                val there = a.messages.mapTo(HashSet()) { it.id }
                val byId = messages.associateBy { it.id }
                a.copy(messages = a.messages.map { byId[it.id] ?: it } + messages.filter { it.id !in there })
            }
        }
        _changes.update { it + 1 }
    }

    /** Message [id] marked answered at [at], where it's there and waiting: the months read back from the newest till it's found. */
    suspend fun answered(id: String, at: Long): Unit = writing.withLock {
        withContext(Dispatchers.IO) {
            for (file in files().asReversed()) {
                val store = month(file)
                if (store.value.messages.none { it.id == id }) continue
                if (store.value.messages.any { it.id == id && it.answeredAt == null }) {
                    store.update { a -> a.copy(messages = a.messages.map { if (it.id == id && it.answeredAt == null) it.copy(answeredAt = at) else it }) }
                    _changes.update { it + 1 }
                }
                break
            }
        }
    }

    /** Message [id] as [change] makes it, where it's there (your rating of it, D-120): the months read back from the newest till it's found. */
    suspend fun change(id: String, change: (ChatMessage) -> ChatMessage): Unit = writing.withLock {
        withContext(Dispatchers.IO) {
            for (file in files().asReversed()) {
                val store = month(file)
                if (store.value.messages.none { it.id == id }) continue
                val was = store.value.messages.first { it.id == id }
                if (change(was) != was) {
                    store.update { a -> a.copy(messages = a.messages.map { if (it.id == id) change(it) else it }) }
                    _changes.update { it + 1 }
                }
                break
            }
        }
    }

    /** Message [id] waiting for its answer again, where it's there and marked answered ([answered]'s undoing): found as it is. */
    suspend fun unanswered(id: String): Unit = writing.withLock {
        withContext(Dispatchers.IO) {
            for (file in files().asReversed()) {
                val store = month(file)
                if (store.value.messages.none { it.id == id }) continue
                if (store.value.messages.any { it.id == id && it.answeredAt != null }) {
                    store.update { a -> a.copy(messages = a.messages.map { if (it.id == id) it.copy(answeredAt = null) else it }) }
                    _changes.update { it + 1 }
                }
                break
            }
        }
    }

    /**
     * All of it let go (*Clear the chat*, a reset): every month's file deleted, none read, and the copies kept of
     * it with them ([isCopy]: its months' older shapes, and its files that couldn't be read), so what's cleared
     * isn't kept in one (D-94). Not while a month's being read, whose first read may write it again: after.
     */
    suspend fun clear(): Unit = writing.withLock {
        withContext(Dispatchers.IO) {
            synchronized(reading) {
                // What's held of each month read goes with its file, so none of it can be written back.
                months.clear()
                files().forEach(::letGo)
                backend.letGoOfCopies { it == NAME || MONTH_FILE.matches(it) }
            }
        }
        _changes.update { it + 1 }
    }

    /**
     * All of it made what [transform] makes of it (a restore, a reset, *Clear the chat*): written back a
     * month a file, and a month left with nothing its file let go.
     */
    suspend fun update(transform: (ChatArchive) -> ChatArchive): ChatArchive = writing.withLock { withContext(Dispatchers.IO) { updateNow(transform) } }

    private suspend fun updateNow(transform: (ChatArchive) -> ChatArchive): ChatArchive {
        val was = value
        val next = transform(was)
        if (next.messages == was.messages) return next
        val byMonth = next.messages.groupBy(::fileOf)
        for (file in (files() + byMonth.keys).toSortedSet()) {
            val messages = byMonth[file].orEmpty()
            month(file).update { it.copy(messages = messages) }
            if (messages.isEmpty()) synchronized(reading) {
                months.remove(file)
                letGo(file)
            }
        }
        _changes.update { it + 1 }
        return next
    }

    /** What's held of the months read let go, as their rows have been written from elsewhere: each read again when it's wanted. */
    fun forget() {
        synchronized(reading) { months.clear() }
        _changes.update { it + 1 }
    }

    /**
     * [file], a month, taken whole from the server's copy. One with nothing in it is a chat cleared elsewhere, the server keeping
     * the month only to say so: it's let go here with its copies, as a month cleared here is, so none offers *Earlier messages*.
     */
    suspend fun adopt(file: String, version: Int, text: String): Unit = writing.withLock {
        val store = synchronized(reading) { month(file) }
        store.adopt(version, text)
        if (store.value.messages.isEmpty() && store.problem == null) {
            withContext(Dispatchers.IO) {
                synchronized(reading) {
                    months.remove(file)
                    letGo(file)
                    backend.letGoOfCopies { it == file }
                }
            }
        }
        _changes.update { it + 1 }
    }

    /** Each month as its store holds it, oldest first: every month read. */
    fun texts(): List<StoreText> = synchronized(reading) { files().map { StoreText(it, version, month(it).text()) } }

    /** Its months' files that couldn't be read whole, of those read so far. */
    val problems: List<JsonStore.Unreadable> get() = months.values.mapNotNull { it.problem }

    /** What was kept of each month's file that didn't read whole written over it, now its problem's on record. */
    suspend fun keepRecovered(): Unit = writing.withLock {
        for ((file, store) in months.entries.toList()) {
            // Nothing of it could be kept, its copy made and the nothing written: let go, as an emptied month
            // is, so no empty month offers *Earlier messages*. Not where its read failed (the file may be
            // good) or its copy did (it's all there is of it): there nothing's written, and it stays.
            val wrote = store.keepRecovered()
            if (wrote && store.problem?.copy != null && store.value.messages.isEmpty()) {
                withContext(Dispatchers.IO) {
                    synchronized(reading) {
                        months.remove(file)
                        letGo(file)
                    }
                }
            }
        }
    }

    /**
     * Month [file] let go: deleted, or, where that fails, written empty, so what was cleared can't come
     * back (it then shows nothing, and goes at the next clear). With [reading] held.
     */
    private fun letGo(file: String) = backend.delete(file, JsonStore.json.encodeToString(ChatArchive.serializer(), ChatArchive()))

    companion object {
        /** The archive as a whole: in a backup, and the one file 4.0.0 to 4.0.3 kept it in. */
        const val NAME = "chat-archive.json"

        /** What brings a month of an older shape to this one: the tasks its acts keep, in their second shape (4.0.13). */
        val MIGRATIONS: List<Migration> = listOf(TasksMigration.ARCHIVE, FelixStore.ARCHIVE, FelixStore.ARCHIVE_PIECES, MemoryMigration.ARCHIVE, StepOrderMigration.ARCHIVE, OnlyMigration.ARCHIVE, OutsideMigration.ARCHIVE, MoodMigration.ARCHIVE, SpeechMigration.ARCHIVE, StepActionMigration.ARCHIVE, WeeklyMigration.ARCHIVE, ChatPhotoMigration.ARCHIVE, NoPlanMigration.ARCHIVE, NoMoodMigration.ARCHIVE, DeadlinesMigration.ARCHIVE, SpeaksMigration.ARCHIVE, PcMigration.ARCHIVE, NoQuietMigration.ARCHIVE, LessonMigration.ARCHIVE, TaskEditMigration.ARCHIVE)

        /** A month's file, as [fileOf] names it: a year past 9999 written with its sign and more digits. */
        private val MONTH_FILE = Regex("""chat-archive-\+?\d{4,}-\d{2}\.json""")

        private val MONTH = DateTimeFormatter.ofPattern("yyyy-MM", Locale.UK)

        /**
         * Whether [file] is the copy a month's file, or the archive's one file from before the split ([NAME]), was kept
         * as when it was brought from an older shape (`<name>.v<n>`, [JsonStore]): let go a week on, as every store's is
         * ([Stores.letGoOfOldShapes]), or with the months by a clear (D-94).
         */
        fun isOldShape(file: String): Boolean = file.substringAfterLast(".v").toIntOrNull() != null &&
            file.substringBeforeLast(".v").let { it == NAME || MONTH_FILE.matches(it) }

        /** Whether [file] is a month's file of the archive, as [fileOf] names it. */
        fun isMonth(file: String): Boolean = MONTH_FILE.matches(file)

        /** A copy kept of the archive: an older shape's ([isOldShape]), or one of a file of it that couldn't be read (`.unreadable-<when>`, [JsonStore]). */
        fun isCopy(file: String): Boolean = isOldShape(file) || file.substringBefore(".unreadable-").let { it != file && (it == NAME || MONTH_FILE.matches(it)) }

        /** The file of [message]'s month, by its time in UTC: the same on any phone, in any zone. */
        fun fileOf(message: ChatMessage): String = "chat-archive-${Instant.ofEpochMilli(message.at).atOffset(ZoneOffset.UTC).format(MONTH)}.json"

        /**
         * The one file 4.0.0 to 4.0.3 kept the archive in split into its months (4.0.4), brought to this
         * build's shape first as its months are ([MIGRATIONS]): each month written, and only then the file
         * let go, so a stop between splits it again, each message once.
         * One that can't be read is left for [Stores] to read as any store's file: set aside and said, what
         * can be kept of it split.
         */
        val SPLIT = Move { dir ->
            val whole = File(dir, NAME)
            if (!whole.isFile) return@Move emptyList()
            val archive = runCatching {
                (JsonStore.json.parseToJsonElement(whole.readText()) as? JsonObject)?.let { Migration.upgrade(it, ChatArchive().version, MIGRATIONS) }
                    ?.let { JsonStore.json.decodeFromJsonElement(ChatArchive.serializer(), it) }
            }.getOrNull() ?: return@Move emptyList()
            runBlocking { ChatArchiveStore(dir).add(archive.messages) }
            whole.delete()
            emptyList()
        }
    }
}
