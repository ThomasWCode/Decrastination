package com.thomaswcode.decrastination

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The real snapshots in the repository's `fixtures/` (see its README). */
object Fixtures {
    val LONDON: ZoneId = ZoneId.of("Europe/London")

    fun file(name: String): File =
        listOf(File("../fixtures/$name"), File("fixtures/$name")).firstOrNull { it.exists() }
            ?: error("No fixture $name (run the tests from the repository or the app module)")

    fun text(name: String): String = file(name).readText()

    /**
     * The stores' shapes in `fixtures/stores`, a folder each, the oldest first: by its day, then by its version read as
     * numbers, so 7.10.1 comes after 7.9.0 of the same day, which by its name alone it wouldn't.
     */
    fun storeShapes(): List<File> =
        file("stores").listFiles { f -> f.isDirectory }.orEmpty().sortedWith(compareBy<File>({ it.name.take(10) }, { shape -> shape.name.drop(11).split('.').joinToString(".") { it.padStart(5, '0') } }))

    /** Epoch millis of a London local time, "2026-10-07T22:00". */
    fun at(local: String): Long = ZonedDateTime.of(LocalDateTime.parse(local), LONDON).toInstant().toEpochMilli()
}
