package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.data.BackupService
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The nightly file's signature, against the worked example AWS publishes for Signature Version 4. */
class NightlyBackupTest {
    @Test
    fun `a missed night retries when configured again and only an accepted upload advances the schedule`() = runBlocking {
        val clock = FixedClock(Instant.parse("2001-01-02T03:00:00Z").toEpochMilli(), ZoneOffset.UTC)
        val hour = 3_600_000L
        Database(":memory:").use { db ->
            val previous = NightlyWatch(db, clock, enabled = true, configured = true, previous = clock.time)
            assertFalse(previous.due(clock.time + hour))
            assertEquals(NightlyWatch.Status.Accepted, previous.status)
            val disabled = NightlyWatch(db, clock, enabled = false, configured = false)
            assertEquals(NightlyWatch.Status.Disabled, disabled.status)
            assertFalse(disabled.due(clock.time))
            assertFalse(disabled.overdue(clock.time + hour))
            var destination = NightlyWatch(db, clock, enabled = true, configured = false)
            var accepts = false
            var attempts = 0
            fun schedule() = ServerJobs(db, clock, { true }, listOf(
                ServerJob("nightly", { _, now -> destination.due(now) }, retryMs = hour) {
                    destination.send {
                        attempts++
                        if (accepts) BackupService.Nightly.Written else BackupService.Nightly.NotWritten
                    }
                },
            ))
            val first = schedule()
            first.tick()
            assertEquals(NightlyWatch.Status.Missing, destination.status)
            assertEquals(null, db.meta("job:nightly"))
            assertFalse(destination.overdue(clock.time))
            clock.time += hour
            assertTrue(destination.overdue(clock.time))
            destination = NightlyWatch(db, clock, enabled = true, configured = true)
            val restarted = schedule()
            restarted.tick()
            assertEquals(NightlyWatch.Status.Failed, destination.status)
            assertEquals(null, destination.accepted)
            accepts = true
            restarted.tick()
            assertEquals(1, attempts, "a failed PUT waits an hour")
            clock.time += hour
            restarted.tick()
            assertEquals(clock.time.toString(), db.meta("job:nightly"))
            assertEquals(clock.time, destination.accepted)
            assertEquals(NightlyWatch.Status.Accepted, destination.status)
            assertFalse(destination.overdue(clock.time))
            assertFalse(destination.due(clock.time))
            assertTrue(destination.due(clock.time + 22 * hour))
            assertTrue(destination.overdue(clock.time + 23 * hour))
            accepts = false
            clock.time += 22 * hour
            restarted.tick()
            clock.time += 22 * hour
            assertTrue(destination.overdue(clock.time), "a pending failure survives midnight")
            accepts = true
            restarted.tick()
            assertFalse(destination.due(clock.time + 2 * hour), "already caught up using today's name")
        }
    }

    @Test
    fun `a PUT signs as AWS's worked example does`() {
        val payload = "Welcome to Amazon S3."
        val hash = Sigv4.sha256(payload.toByteArray())
        assertEquals("44ce7dd67c959e0d3524ffac1771dfbba87d2b6b4b4e99e42034a8b803f8b072", hash)
        val headers = mapOf(
            "date" to "Fri, 24 May 2013 00:00:00 GMT",
            "host" to "examplebucket.s3.amazonaws.com",
            "x-amz-content-sha256" to hash,
            "x-amz-date" to "20130524T000000Z",
            "x-amz-storage-class" to "REDUCED_REDUNDANCY",
        )
        val authorization = Sigv4.authorization("PUT", "/test\$file.text", headers, hash, "us-east-1", "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY")
        assertEquals(
            "AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/20130524/us-east-1/s3/aws4_request,SignedHeaders=date;host;x-amz-content-sha256;x-amz-date;x-amz-storage-class,Signature=98ad721746da40c64f1a55b78f14c238d841ea1380cd77a1b5971af0ece108bd",
            authorization,
        )
    }

    @Test
    fun `a path is encoded as S3 signs it, its slashes left`() {
        assertEquals("/test%24file.text", Sigv4.encoded("/test\$file.text"))
        assertEquals("/bucket/decrastination-2026-10-31.json", Sigv4.encoded("/bucket/decrastination-2026-10-31.json"))
        assertEquals("/a%20b", Sigv4.encoded("/a b"))
    }

    @Test
    fun `a time stamps as the header wants it`() {
        assertEquals("20130524T000000Z", Sigv4.stamp(1_369_353_600_000L))
    }

    @Test(timeout = 15_000)
    fun `an endpoint that takes the connection and says nothing is a failure, not a wait for ever`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { silent ->
            val folder = B2Folder("127.0.0.1:${silent.localPort}", "key", "secret", "bucket", timeout = Duration.ofMillis(300))
            assertFalse(folder.write("a-file", "text"))
        }
    }

    @Test
    fun `the bucket lets the old ones go by its own rule, so nothing's listed or deleted here`() {
        val folder = B2Folder("s3.eu-central-003.backblazeb2.com", "key", "secret", "bucket")
        assertTrue(folder.available)
        assertEquals(emptyList(), folder.names())
        assertEquals(false, folder.delete("anything"))
    }
}
