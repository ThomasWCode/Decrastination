package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.net.HttpResponse
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Whether Litestream's still carrying the database off the box, read from its metrics as the heartbeat beats. */
class StreamWatchTest {
    private object Plain : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    private val dir: File = Files.createTempDirectory("stream").toFile()

    @AfterTest
    fun cleanUp() = dir.deleteRecursively().let { }

    /** Litestream's metrics, as 0.5.17 gave them on a PC, its uploads at [puts]. */
    private fun metrics(puts: Int) = """
        # HELP litestream_replica_operation_total The number of replica operations performed
        # TYPE litestream_replica_operation_total counter
        litestream_replica_operation_bytes{operation="PUT",replica_type="s3"} 3140
        litestream_replica_operation_total{operation="PUT",replica_type="s3"} $puts
        litestream_sync_count{db="/data/decrastination.db"} 35
        litestream_txid{db="/data/decrastination.db"} 7
    """.trimIndent()

    private var puts = 10
    private var down = false
    private val http = Http { _, _, _ -> if (down) throw IOException("refused") else HttpResponse(200, metrics(puts)) }
    private val minute = 60_000L

    @Test
    fun `unknown sample fields retain a stall and malformed samples restart without claiming progress`() {
        Database(":memory:").use { db ->
            db.setMeta("stream-watch", """{"since":0,"uploads":10,"future":true}""")
            assertFalse(StreamWatch(http, "metrics", db).going(16 * minute))
            db.setMeta("stream-watch", "{broken")
            val watch = StreamWatch(http, "metrics", db)
            assertTrue(watch.going(17 * minute))
            assertEquals(null, watch.progress)
            assertFalse(StreamWatch(http, "metrics", db).going(32 * minute))
            puts++
            assertTrue(watch.going(33 * minute))
            assertEquals(33 * minute, watch.progress)
        }
    }

    private fun observed(now: Long, state: String) {
        File(dir, "r2-state").writeText("$now $state\n")
    }

    @Test
    fun `uploads that go on are a stream going, and none for a quarter of an hour a stream stopped`() {
        val watch = StreamWatch(http, "http://litestream:9090/metrics")
        assertTrue(watch.going(0))
        puts++
        assertTrue(watch.going(5 * minute))
        assertTrue(watch.going(19 * minute), "fourteen minutes with none")
        assertFalse(watch.going(20 * minute), "fifteen")
        puts++
        assertTrue(watch.going(21 * minute), "and going again as they go up again")
    }

    @Test
    fun `a Litestream that can't be asked is a stream stopped once that's lasted, and one started again counts from nothing`() {
        val watch = StreamWatch(http, "http://litestream:9090/metrics")
        assertTrue(watch.going(0))
        down = true
        assertTrue(watch.going(10 * minute))
        assertFalse(watch.going(16 * minute))
        down = false
        puts = 1
        assertFalse(watch.going(17 * minute), "a lower count is a new baseline")
        puts++
        assertTrue(watch.going(18 * minute))
    }

    @Test
    fun `a stall survives server restarts, a zero counter, missing metrics and a restart with no uploads`() {
        val file = File(dir, "test.db")
        fun check(time: Long, healthy: Boolean, progress: Long?, reply: Http = http) {
            Database(file.path).use { db ->
                val watch = StreamWatch(reply, "http://litestream:9090/metrics", db)
                assertEquals(healthy, watch.going(time * minute))
                assertEquals(progress?.times(minute), watch.progress)
            }
        }
        puts = 22
        check(0, true, null)
        puts++
        check(1, true, 1)
        check(17, false, 1)
        puts = 0
        check(18, false, 1)
        check(19, false, 1, Http { _, _, _ -> HttpResponse(200, "litestream_sync_count 42") })
        check(20, false, 1)
        puts++
        check(21, true, 21)
    }

    @Test
    fun `a failed stop alerts after the normal delay, even over a restart, until the host confirms it`() {
        val db = Database(File(dir, "test.db").path)
        val switches = Switches(db, dir)
        switches.r2(false)
        fun check(now: Long): Boolean = StreamWatch(http, "http://litestream:9090/metrics", db)
            .going(now, switches.r2, switches.observed(now))
        observed(0, "on")
        val words = switches.status(0, switches.r2, null)
        assertTrue("Requested off" in words && "running" in words)
        assertTrue(check(0))
        observed(3 * minute, "on")
        assertFalse(check(3 * minute))
        observed(4 * minute, "unknown")
        assertFalse(check(4 * minute))
        observed(5 * minute, "off")
        assertTrue(check(5 * minute))
        assertEquals(null, switches.observed(8 * minute))
        assertTrue(check(8 * minute))
        assertFalse(check(11 * minute))
        observed(12 * minute, "off")
        assertTrue(check(12 * minute))
        switches.r2(true)
        assertTrue(check(12 * minute))
        observed(15 * minute, "off")
        assertFalse(check(15 * minute))
        observed(16 * minute, "on")
        assertTrue(check(16 * minute))
        db.close()
    }

    @Test
    fun `metrics with no uploads in them are no uploads`() {
        val watch = StreamWatch(Http { _, _, _ -> HttpResponse(200, "litestream_sync_count{db=\"/data/decrastination.db\"} 35") }, "http://litestream:9090/metrics")
        assertTrue(watch.going(0))
        assertFalse(watch.going(15 * minute))
    }

    @Test
    fun `with nothing to watch the stream's taken as going`() {
        assertTrue(StreamWatch(http, null).going(Long.MAX_VALUE))
    }

    @Test
    fun `the heartbeat says it failed while the stream's stopped, so the check's owner hears of it, and beats again as it goes`() {
        val db = Database(File(dir, "test.db").path)
        val beats = mutableListOf<String>()
        val graph = ServerGraph(db, dir, Plain, "test", heartbeatUrl = "https://beat.example/made-up", http = Http { url, _, _ ->
            if (url.startsWith("https://beat.example")) beats += url
            HttpResponse(200, metrics(puts))
        }, streamMetrics = "http://litestream:9090/metrics")
        observed(0, "on")
        graph.heartbeat(0)
        observed(16 * minute, "on")
        graph.heartbeat(16 * minute)
        puts++
        graph.heartbeat(17 * minute)
        assertEquals(listOf("https://beat.example/made-up", "https://beat.example/made-up/fail", "https://beat.example/made-up"), beats)
        runBlocking { graph.stopForATest() }
        db.close()
    }

    @Test
    fun `with R2 switched off its copy isn't missed, and switched on again Litestream's given its while to start (D-189)`() {
        val db = Database(File(dir, "test.db").path)
        val beats = mutableListOf<String>()
        val graph = ServerGraph(db, dir, Plain, "test", heartbeatUrl = "https://beat.example/made-up", http = Http { url, _, _ ->
            if (url.startsWith("https://beat.example")) beats += url
            HttpResponse(200, metrics(puts))
        }, streamMetrics = "http://litestream:9090/metrics")
        observed(0, "on")
        graph.heartbeat(0)
        graph.switches.r2(false)
        assertTrue(File(dir, Switches.R2_OFF).exists(), "the file the host reads")
        observed(minute, "off")
        graph.heartbeat(minute)
        observed(60 * minute, "off")
        graph.heartbeat(60 * minute)
        graph.switches.r2(true)
        assertFalse(File(dir, Switches.R2_OFF).exists())
        observed(61 * minute, "on")
        graph.heartbeat(61 * minute)
        observed(77 * minute, "on")
        graph.heartbeat(77 * minute)
        val ok = "https://beat.example/made-up"
        assertEquals(listOf(ok, ok, ok, ok, "$ok/fail"), beats)
        runBlocking { graph.stopForATest() }
        db.close()
    }
}
