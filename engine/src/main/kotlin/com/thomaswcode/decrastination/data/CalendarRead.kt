package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.learn.CalendarEvent
import com.thomaswcode.decrastination.learn.EventJudge
import kotlinx.serialization.Serializable

/**
 * The phone's calendar as it last read it, told to the server (`calendar-read.json` there): the calendar is the phone's
 * to read, and Felix is told of it wherever he's asked.
 */
@Serializable
data class CalendarRead(
    val events: List<CalendarEvent> = emptyList(),
    /** What was read, from when to when. */
    val from: Long = 0,
    val to: Long = 0,
    val version: Int = 2,
) {
    /** It as the phone has it: its events, and from when to when it was read. */
    fun time(): EventJudge.Time = EventJudge.Time(events, read = (from to to).takeIf { to > 0 })

    /**
     * Whether it says more than [sent], the read last sent, did: its events or how far it reaches. Not when the read
     * began, which moves with every read, so a day's reads each sent the whole calendar, nearly all of the commands on record
     * (6.3.3). How far it reaches moves each midnight, so it's sent at least once a day, its start with it.
     */
    fun news(sent: CalendarRead?): Boolean = sent == null || copy(from = 0) != sent.copy(from = 0)

    companion object {
        /** Its name among the server's stores. */
        const val NAME = "calendar-read.json"

        /** What brings an older shape to this one. */
        val MIGRATIONS: List<Migration> = listOf(NoQuietMigration.CALENDAR_READ)
    }
}
