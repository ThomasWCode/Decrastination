package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.ChatArchive
import com.thomaswcode.decrastination.data.CalendarRead
import com.thomaswcode.decrastination.data.ChatArchiveStore
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.sync.SeedBatch
import com.thomaswcode.decrastination.sync.StoreText
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.io.File
import kotlin.system.exitProcess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The only entry point for a restored database (docs/spec/hosting.md). Run as a class of its own, so an image from before
 * the recovery command fails to launch rather than starting its ordinary server. No jobs, pushes or worker on this path.
 */
internal object Recovery {
    const val FLAG = ".recovering"
    const val PHASE = "recovery"
    const val SWITCHED = "switched"
    private const val PREPARED = "prepared"

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val dir = File(System.getenv("DATA_DIR") ?: "/data")
            val file = File(dir, "decrastination.db")
            check(File(dir, FLAG).isFile && file.length() > 0)
            val cipher = MasterKeyCipher(System.getenv("MASTER_KEY"))
            Database(file.path).use { db ->
                checkCopy(db, dir, cipher)
                when (args.first()) {
                    "prepare" -> prepare(db)
                    "confirm-clear" -> confirmClear(db, args.drop(1).single())
                    "reconcile", "verify" -> {
                        check(db.meta(PHASE) in setOf(PREPARED, SWITCHED))
                        val graph = ServerGraph(db, dir, cipher, System.getenv("APP_VERSION") ?: "dev", recovering = true)
                        if (args.single() == "verify") {
                            verify(graph)
                        } else {
                            embeddedServer(Netty, port = 8080, host = "0.0.0.0") { recoveryApi(graph) }.start(wait = true)
                        }
                    }
                    else -> error("Unknown recovery step")
                }
            }
        } catch (failed: Exception) {
            // An exception's message can include private input. Keep the database isolated on any failure.
            System.err.println("Recovery stopped (${failed::class.simpleName}). Check the snapshot, original key, switch and outstanding PC jobs.")
            exitProcess(1)
        }
    }

    /** A well-formed key alone proves nothing. Authenticate the sealed credentials before making the server's graph. */
    internal fun checkCopy(db: Database, dir: File, cipher: MasterKeyCipher) {
        db.read { c ->
            c.createStatement().use { statement ->
                statement.executeQuery("PRAGMA integrity_check").use { rows ->
                    check(rows.next() && rows.getString(1) == "ok" && !rows.next())
                }
            }
        }
        val sealed = checkNotNull(db.credentials("secrets.bin"))
        cipher.decrypt(sealed).fill(0)
        val file = File(dir, "secrets.bin")
        check(!file.exists() || file.readBytes().contentEquals(sealed))
    }

    /** No old switch answer may make a phone think the restored copy has already taken its final seed. */
    internal fun prepare(db: Database) {
        db.transaction { c ->
            check(db.meta("mode") in setOf(null, "mirror", ServerGraph.COMMANDS))
            db.setMeta("mode", "mirror")
            db.setMeta(PHASE, PREPARED)
            c.createStatement().use { it.executeUpdate("DELETE FROM meta WHERE key = 'switch'") }
        }
    }

    /** A phone deletes a cleared month. The server keeps a row with an empty list, possibly written by an older version. */
    private fun emptyMonth(text: String?): Boolean {
        val row = text?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return false
        return row["messages"] == JsonArray(emptyList()) && row.keys.all { it == "messages" || it == "version" }
    }

    /** A missing month can come back as an empty one on the phone's next seed. No proof of a clear in either case. */
    internal fun safeMonth(store: StoreText, backend: SqliteBackend): Boolean {
        if (!ChatArchiveStore.isMonth(store.name)) return true
        val old = backend.read(store.name) ?: return true
        if (emptyMonth(old)) return true
        val month = runCatching { JsonStore.json.decodeFromString(ChatArchive.serializer(), store.text) }.getOrNull()
        return !month?.messages.isNullOrEmpty()
    }

    internal fun whole(seed: SeedBatch, backend: SqliteBackend): Boolean {
        val stores = seed.stores.associateBy { it.name }
        return stores.size == seed.stores.size && stores.keys.containsAll(Stores.MIRRORED) && CalendarRead.NAME in stores &&
            backend.names().filter { ChatArchiveStore.isMonth(it) }.all { name ->
                stores[name]?.let { safeMonth(it, backend) } ?: emptyMonth(backend.read(name))
            }
    }

    /** Only by hand, one verified clear at a time, on the isolated working copy. */
    internal fun confirmClear(db: Database, file: String) {
        check(db.meta(PHASE) == PREPARED && db.meta("mode") == "mirror" && ChatArchiveStore.isMonth(file))
        val backend = SqliteBackend(db)
        check(backend.holds(file))
        db.transaction {
            val month = ChatArchive()
            backend.keep(file, month.version, JsonStore.json.encodeToString(ChatArchive.serializer(), month), "recovery")
            backend.letGoOfCopies { it == file }
        }
    }

    /** A switch during this recovery, its revision and every hash unchanged. An old PC instruction could have run since the snapshot. */
    internal fun verify(graph: ServerGraph) {
        val db = graph.db
        check(graph.recovering && graph.mode == ServerGraph.COMMANDS && db.meta(PHASE) == SWITCHED)
        val switched = Json.decodeFromString(SwitchRecord.serializer(), checkNotNull(db.meta("switch")))
        check(switched.answer.revision == db.currentRevision() && switched.answer.holds == graph.backend.hashes())
        graph.stores.chatArchive.texts()
        check(graph.stores.problems.isEmpty() && graph.calendarRead.problem == null)
        db.read { c ->
            c.prepareStatement("SELECT 1 FROM work WHERE kind = ? AND state NOT IN (?, ?) LIMIT 1").use { q ->
                q.setString(1, PcWork.PC)
                q.setString(2, WorkQueue.DONE)
                q.setString(3, WorkQueue.FAILED)
                q.executeQuery().use { check(!it.next()) }
            }
        }
    }
}
