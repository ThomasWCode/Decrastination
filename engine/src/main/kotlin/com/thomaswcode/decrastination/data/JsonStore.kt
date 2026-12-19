package com.thomaswcode.decrastination.data

import java.io.File
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * One piece of the app's state, kept as JSON by a [StoreBackend] (a file on the phone) and exposed as a
 * [StateFlow], the way the Teams widget keeps its own (its `AssignmentStore`).
 *
 * Everything that reads or changes it (the sync, the focus service, the widget, the screens)
 * runs in the app's one process and shares one instance. [update] serialises changes; each is
 * written to a temp file that is then renamed over the real one, so a crash mid-write can't leave
 * a half-written file. A file that can't be read whole (IMP-P1-003) keeps what it can: each of its
 * fields that reads on its own (a field an app update can no longer read loses only itself), the
 * rest from [unreadable]; the file as it was is set aside as `<name>.unreadable-<when>`, the last
 * few of those kept, and [problem] says so. One bad write never stops the app.
 *
 * Its state has a version ([version], its own default's), and a file of an older one is brought to it
 * by [migrations] as it loads, on its JSON, before it's decoded (docs/plan_v4/data-and-migrations.md §Versions and migrations):
 * written again in the new shape, the file it came from kept beside it as `<name>.v<from>` for
 * [Stores.letGoOfOldShapes]. A file of a newer version, which this build can't read, is set aside as one
 * that can't be.
 *
 * Read as it's made, unless [lazily]: then when it's first wanted.
 */
class JsonStore<T>(
    private val backend: StoreBackend,
    /** Its name there: `tasks.json`. */
    val name: String,
    private val serializer: KSerializer<T>,
    private val default: () -> T,
    /** Tidies a state as loaded: drops what has expired, fixes what a crash left half done. */
    private val onLoad: (T) -> T = { it },
    /** What every state written keeps true, whoever changes it: each task step given its id ([TaskState.withStepIds]). */
    private val onWrite: (T) -> T = { it },
    /** What a file that can't be read starts from, under what can be kept of it: [default], unless it's safer otherwise. */
    private val unreadable: () -> T = default,
    private val clock: () -> Long = System::currentTimeMillis,
    /** What brings a file of each older version to [version], one version a step. */
    val migrations: List<Migration> = emptyList(),
    /**
     * Read when it's first wanted ([state], [value], [update]), not as it's made: for a file that can grow
     * large and is seldom looked at (a month of the chat's archive, D-96). A problem found then goes to [onProblem].
     */
    private val lazily: Boolean = false,
) {
    /** Kept in [file], as every store on the phone is. */
    constructor(
        file: File,
        serializer: KSerializer<T>,
        default: () -> T,
        onLoad: (T) -> T = { it },
        onWrite: (T) -> T = { it },
        unreadable: () -> T = default,
        clock: () -> Long = System::currentTimeMillis,
        migrations: List<Migration> = emptyList(),
        lazily: Boolean = false,
    ) : this(requireNotNull(file.absoluteFile.parentFile) { "A store needs a parent directory" }.let(::FileBackend), file.name, serializer, default, onLoad, onWrite, unreadable, clock, migrations, lazily)

    /** The state's version now: its default's (1 for a state that keeps none). */
    val version: Int = (json.encodeToJsonElement(serializer, default()) as? JsonObject)?.let(Migration::versionOf) ?: 1

    init {
        require(Migration.complete(version, migrations)) { "$name: migrations from 1 to $version, each once, not ${migrations.map { it.from }}" }
    }

    private val mutex = Mutex()

    /** Why the file couldn't be read whole at start, and where it was set aside; null if it could. */
    var problem: Unreadable? = null
        private set

    /**
     * What was kept of a file that didn't read whole is still to replace it ([keepRecovered]). Before
     * the state below, as loading it sets this.
     */
    private var unsaved = false

    /**
     * Where it's read [lazily], what to do with a problem found reading it, past the start's that
     * [Stores.problems] puts on record: the same.
     */
    @Volatile
    var onProblem: ((Unreadable) -> Unit)? = null

    private val loaded = lazy { MutableStateFlow(load()) }
    private val _state: MutableStateFlow<T> get() = loaded.value

    init {
        if (!lazily) loaded.value
    }

    val state: StateFlow<T> by lazy { _state.asStateFlow() }

    val value: T get() = _state.value

    /** Its state as its file holds it. */
    fun text(): String = json.encodeToString(serializer, value)

    /** Whether its file has been read: as it was made, unless [lazily]. */
    internal val isLoaded: Boolean get() = loaded.isInitialized()

    /**
     * Applies [transform] and saves the result, if it changed anything. Returns the new state. The write and
     * the state's change are one section a cancel can't split: a caller cancelled while the file is replaced
     * would otherwise leave the file new and the state old, and the next update would write over what reached
     * the file. A write that fails changes neither.
     */
    suspend fun update(transform: (T) -> T): T = mutex.withLock {
        val next = onWrite(transform(_state.value))
        if (next != _state.value) {
            withContext(NonCancellable + Dispatchers.IO) {
                backend.write(name, version, json.encodeToString(serializer, next)) { base -> remade(base, transform) }
                _state.value = next
                unsaved = false
            }
        }
        next
    }

    /** What [transform] makes of [base], this store's text, as a write's made afresh on what's there. Null where that can't be read: what reads it says so. */
    private fun remade(base: String?, transform: (T) -> T): String? {
        val state = if (base == null) default() else parsed(base) ?: return null
        return json.encodeToString(serializer, onWrite(transform(state)))
    }

    private fun parsed(text: String): T? {
        val tree = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val upgraded = runCatching { Migration.upgrade(tree, version, migrations) }.getOrNull() ?: return null
        return runCatching { json.decodeFromJsonElement(serializer, upgraded) }.getOrNull()?.let(onLoad)
    }

    /**
     * The state read again from its backend, where something else has written it: a client's whole store
     * mirrored into the server's. As at a start: its migrations run on what's there, what can't be read set aside.
     */
    suspend fun reload(): T = mutex.withLock {
        val read = load()
        _state.value = read
        read
    }

    /**
     * [text], at [version], taken as this store whole: the server's copy, as a pull brings it. As at a start: its migrations run
     * on it. Nothing's been decided by the time it's here: the caller's seen that it's a version this build can read.
     */
    suspend fun adopt(version: Int, text: String): T = mutex.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            backend.write(name, version, text)
            val read = load()
            _state.value = read
            unsaved = false
            read
        }
    }

    /**
     * The copies kept beside its file let go: an older shape's (`<name>.v<n>`) and those of a file that couldn't be
     * read (`<name>.unreadable-<when>`), so what *Clear the chat* or a reset takes isn't kept in one (D-94). Each is
     * deleted, or, where that fails, emptied, as the archive's months are, so what's cleared can't come back from it.
     */
    suspend fun letGoOfCopies(): Unit = withContext(Dispatchers.IO) {
        backend.letGoOfCopies { it == name }
    }

    /**
     * Writes what was kept of a file that didn't read whole over it, now that its [problem] is on
     * record: read again at the next start, it would be found unreadable again, and said again,
     * however often you'd seen it. Till then it's left as it was, so a start cut short first finds
     * it, and says it, again. True where it's written now: the file was read, and its copy made.
     */
    suspend fun keepRecovered(): Boolean = mutex.withLock {
        val wrote = unsaved && withContext(Dispatchers.IO) { runCatching { write(_state.value) } }.isSuccess
        if (wrote) unsaved = false
        wrote
    }

    private fun load(): T {
        val text = runCatching { backend.read(name) ?: return default() }.getOrNull()
        val tree = text?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        // An older shape brought to this one first; null where it's newer, a step is missing, or one fails
        // on what the file holds (it's then set aside, as any file that can't be read, not a crash at every start).
        val from = tree?.let(Migration::versionOf)
        val upgraded = tree?.let { runCatching { Migration.upgrade(it, version, migrations) }.getOrNull() }
        val loaded = upgraded?.let { runCatching { json.decodeFromJsonElement(serializer, it) }.getOrNull() }
        if (loaded != null) {
            if (from != null && from < version) keepOldShape(from, loaded)
            return onLoad(loaded)
        }
        // Set aside under its own name, so a second time can't overwrite the first; not again where
        // it's there already as it is (a start cut short before it was said).
        val aside = backend.alreadyAside(name) ?: backend.setAside(name, clock())
        // What can be kept: of the shape it was brought to, or, newer than this build, of itself.
        val salvaged = (upgraded ?: tree)?.let(::salvage)
        problem = Unreadable(name, aside, kept = salvaged != null, at = clock())
        // What was kept replaces it once it's safe beside it, and said ([keepRecovered]). Only where it
        // was read and couldn't be decoded, which would happen again: not where reading it failed
        // (that can pass, and the file is then still good), nor where the copy failed (then the bad
        // file is all there is of it).
        unsaved = text != null && aside != null
        if (lazily) problem?.let { found -> onProblem?.invoke(found) }
        return onLoad(salvaged ?: unreadable())
    }

    /**
     * [loaded], brought from version [from], written over the file in its new shape; the file as it
     * was kept first as `<name>.v<from>`, dated now, for [Stores.letGoOfOldShapes]. A write that fails
     * leaves the file as it was: the next update writes the new shape, and it's brought again till then.
     */
    private fun keepOldShape(from: Int, loaded: T) {
        runCatching {
            backend.keepShape(name, from, clock())
            write(loaded)
        }
    }

    /**
     * What can be kept of [found], JSON that doesn't read whole: each top-level field that reads
     * over [unreadable]'s, in turn, but its version: what's kept is in this build's shape, so it says
     * this build's, or a newer file's would be found newer again at every start. Null when it keeps nothing.
     */
    private fun salvage(found: JsonObject): T? {
        val base = json.encodeToJsonElement(serializer, unreadable()).jsonObject
        var kept = base
        for ((field, value) in found) {
            if (field == Migration.VERSION) continue
            val tried = JsonObject(kept + (field to value))
            if (runCatching { json.decodeFromJsonElement(serializer, tried) }.isSuccess) kept = tried
        }
        return if (kept == base) null else json.decodeFromJsonElement(serializer, kept)
    }

    private fun write(value: T) = backend.write(name, version, json.encodeToString(serializer, value))

    /** A file that couldn't be read whole: its name, its copy's (null if even that failed), and whether some of it was kept. */
    @Serializable
    data class Unreadable(val file: String, val copy: String?, val kept: Boolean, val at: Long) {
        /** What it means, in words, for Setup. */
        val says: String
            get() {
                val what = when (file) {
                    "secrets.bin" -> return "The saved credentials could not be read. Check the phone's sign-ins and keys in Settings. If pairing was lost, check both copies and pending changes before you pair again." + copied
                    "settings.json" -> "Settings"
                    "tasks.json" -> "The task list"
                    "runtime.json" -> "The app's running state (held notifications, the daily jobs' runs, the Teams sync)"
                    "session.json" -> "The work timer"
                    "protection.json" -> "The old protection file (protection.json)"
                    "device.json" -> "The old device file (device.json)"
                    "model.json" -> "Claude's month and its recent calls"
                    "anki.json" -> "What the app read of AnkiDroid"
                    "learning.json" -> "What the app has learned of your pace"
                    "log.json" -> "The activity log"
                    "instructions.json" -> "Your instructions"
                    "chat.json" -> "The chat"
                    "chat-archive.json" -> "The chat's earlier messages"
                    "school.json" -> "Your school calendar (days off and half-days)"
                    "memory.json" -> "What Felix remembers"
                    "felix.json" -> "Felix's notes and reminders"
                    "calendar.json" -> "The record of events the app wrote to your calendar"
                    "calendar-read.json" -> "What the phone last sent of your calendar"
                    "gmail-writes.json" -> "The record of what the app has written to Gmail for emails finished here"
                    "needs.json" -> "What's waiting on you in your mail"
                    "messages.json" -> "What's been heard from WhatsApp since its last backup"
                    "sync.json" -> "What the app keeps of its pairing with the website"
                    "outbox.json" -> "Changes on their way to the website"
                    else -> if (file.startsWith("chat-archive-")) "The chat's earlier messages from ${file.removePrefix("chat-archive-").removeSuffix(".json")}" else file
                }
                val how = if (kept) "couldn't be read whole: what could be was kept, the rest is back to its defaults" else "couldn't be read: it started afresh"
                val next = when (file) {
                    "settings.json" -> ". Check Settings and the Claude switch and cap before resuming work."
                    "session.json" -> ". Check the timer on your task before starting it again."
                    "calendar.json" -> ". Check the calendar for duplicates before writing events again."
                    "messages.json" -> ". Check the WhatsApp reading switch in Settings → Sources."
                    else -> ""
                }
                return "$what $how$next$copied"
            }

        private val copied: String get() = copy?.let { " (the file as it was is kept as $it)" } ?: ""

        /**
         * As [says], its copy named only while [there] finds it: a clear or a reset takes the copies of what it
         * clears (D-94), and a file set aside again keeps only its newest few ([COPIES_KEPT]).
         */
        fun says(there: (String) -> Boolean): String = if (copy == null || there(copy)) says else copy(copy = null).says
    }

    companion object {
        private const val MOVE_TRIES = 5
        private const val MOVE_WAIT_MS = 20L

        /**
         * [tmp] renamed over [file], atomically where the filesystem can, so a crash can't leave half
         * a file: the stores' writes and the secrets' ([SecretStore]). Windows (the JVM tests on a PC)
         * can refuse the replace for a moment while something else has the file open (a virus scanner
         * reading what was just written): a few tries more. [move] is the rename, given in a test.
         */
        internal fun moveOver(tmp: File, file: File, move: (Path, Path) -> Unit = ::replace) {
            var tries = 0
            while (true) {
                try {
                    move(tmp.toPath(), file.toPath())
                    return
                } catch (refused: AccessDeniedException) {
                    if (++tries >= MOVE_TRIES) throw refused
                    Thread.sleep(MOVE_WAIT_MS * tries)
                }
            }
        }

        /** [from] over [to], atomically where the filesystem can. */
        private fun replace(from: Path, to: Path) {
            try {
                Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(from, to, StandardCopyOption.REPLACE_EXISTING)
            }
        }

        /** Copies set aside of each file: the newest so many. */
        const val COPIES_KEPT = 3

        /** Whether [name] is a copy kept beside store file [store]: an older shape's (`.v<n>`), or one of it that couldn't be read (`.unreadable-<when>`). */
        fun isCopy(store: String, name: String): Boolean =
            name.startsWith("$store.unreadable-") || name.startsWith("$store.v") && name.removePrefix("$store.v").toIntOrNull() != null

        /** A copy set aside of [file] that holds just what it holds now, if there's one: it's been kept, and said, already. */
        fun alreadyAside(file: File): File? {
            val dir = file.absoluteFile.parentFile ?: return null
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
            return dir.listFiles { f -> f.name.startsWith("${file.name}.unreadable-") }.orEmpty()
                .firstOrNull { copy -> runCatching { copy.readBytes().contentEquals(bytes) }.getOrDefault(false) }
        }

        /**
         * [file] copied to `<name>.unreadable-<when>` beside it, keeping the newest [COPIES_KEPT] of
         * them. Returns the copy, or null if it couldn't be made.
         */
        fun setAside(file: File, now: Long): File? {
            val dir = file.absoluteFile.parentFile ?: return null
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneOffset.UTC))
            var copy = File(dir, "${file.name}.unreadable-$stamp")
            var n = 1
            while (copy.exists()) copy = File(dir, "${file.name}.unreadable-$stamp-${n++}")
            if (runCatching { file.copyTo(copy) }.isFailure) return null
            // This one always kept, and the newest of the others: by name, which a clock set back
            // would put this one behind.
            dir.listFiles { f -> f.name.startsWith("${file.name}.unreadable-") && f.name != copy.name }.orEmpty()
                .sortedByDescending { it.name }.drop(COPIES_KEPT - 1).forEach { it.delete() }
            return copy
        }

        /** Unknown keys are ignored and defaults written, so a newer or older file still loads. */
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
        }
    }
}
