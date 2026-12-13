package com.thomaswcode.decrastination.core

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** When a job for your PC runs (D-190, your word): today's as the PC comes on, yesterday's within two days asked first, older let go. */
class PcJobsTest {
    private val london = ZoneId.of("Europe/London")

    private fun at(text: String) = LocalDateTime.parse(text).atZone(london).toInstant().toEpochMilli()

    @Test
    fun `a job asked for today runs, one from before midnight is asked about, and one two days old is dropped`() {
        assertEquals(PcJobs.Fate.Run, PcJobs.fate(at("2026-12-13T08:00"), at("2026-12-13T23:59"), london))
        assertEquals(PcJobs.Fate.Ask, PcJobs.fate(at("2026-12-13T23:50"), at("2026-12-14T00:05"), london))
        assertEquals(PcJobs.Fate.Ask, PcJobs.fate(at("2026-12-12T09:00"), at("2026-12-14T08:59"), london))
        assertEquals(PcJobs.Fate.Drop, PcJobs.fate(at("2026-12-12T09:00"), at("2026-12-14T09:00"), london))
    }
}
