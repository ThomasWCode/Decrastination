package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.net.Http
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Whether Litestream is still carrying the database off the box (docs/spec/hosting.md §What runs on it), read from its own metrics as
 * the heartbeat beats. The server writes each minute, the heartbeat's own mark among it, so a stream that's going uploads at least
 * that often: none gone up for [STOPPED_MS] is a stream stopped, whether its key's been taken away, it's stuck, or it's down and
 * can't be asked. Litestream 0.5.17, tried on a PC on 3 Nov 2026: with its bucket taken away, its count of uploads stood still and
 * no count of errors came, while the database went on changing.
 */
class StreamWatch(private val http: Http, private val metrics: String?, private val db: Database? = null) {
    /** A restart of either service mustn't hide a stall. Only an increase proves progress. */
    @Serializable
    private data class Sample(
        val since: Long,
        val uploads: Long? = null,
        val progress: Long? = null,
        val paused: Long? = null,
        val mismatch: Long? = null,
    )

    @Volatile
    private var last = db?.meta(SAMPLE)?.let {
        // A damaged metrics sample is no evidence of progress. Start the observation window again.
        try {
            samples.decodeFromString(Sample.serializer(), it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    val progress: Long? get() = last?.progress

    /** A stopped stream is expected only when requested and observed off. */
    fun going(now: Long, requested: Boolean = true, observed: Boolean? = true): Boolean {
        val url = metrics ?: return true
        val before = last ?: Sample(now)
        val mismatch = if (observed == requested) null else before.mismatch ?: now
        var next = before.copy(mismatch = mismatch)
        if (requested) {
            // Give a healthy stream time to start after a pause. An existing failure still needs a proven upload.
            before.paused?.let { paused ->
                next = next.copy(since = if (paused - before.since < STOPPED_MS) now else before.since, paused = null)
            }
            uploaded(url)?.let { read ->
                next = next.copy(uploads = read)
                if (before.uploads != null && read > before.uploads) next = next.copy(since = now, progress = now)
            }
        } else {
            next = next.copy(paused = before.paused ?: now, uploads = null)
        }
        if (next != last) {
            db?.setMeta(SAMPLE, Json.encodeToString(Sample.serializer(), next))
            last = next
        }
        return (mismatch == null || now - mismatch < Switches.OBSERVATION_MS) && (!requested || now - next.since < STOPPED_MS)
    }

    /** The uploads Litestream says it's made, or null where it can't be asked or has made none. */
    private fun uploaded(url: String): Long? = try {
        val answer = http.get(url, emptyMap())
        val counts = if (answer.ok) UPLOADS.findAll(answer.body).map { it.groupValues[1].toDouble().toLong() }.toList() else emptyList()
        counts.takeIf { it.isNotEmpty() }?.sum()
    } catch (failed: IOException) {
        null
    }

    companion object {
        private const val SAMPLE = "stream-watch"
        private val samples = Json { ignoreUnknownKeys = true }

        /** How long no upload is taken as the stream stopped: well past a minute's writes and Litestream's own pace. */
        const val STOPPED_MS = 15 * 60_000L

        /** Its count of uploads, as Prometheus' text gives it. */
        private val UPLOADS = Regex("""(?m)^litestream_replica_operation_total\{[^}]*operation="PUT"[^}]*\} ([0-9.eE+]+)\s*$""")
    }
}
