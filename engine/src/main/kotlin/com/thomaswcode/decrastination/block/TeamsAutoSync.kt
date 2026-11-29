package com.thomaswcode.decrastination.block

import com.thomaswcode.decrastination.core.Settings
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * When the app asks the Teams widget to sync on its own (Q21): on the first unlock after the
 * first-unlock time (16:45 by default), and every three hours (a setting), never while asleep
 * (22:30–07:00), a school day's hours as any other day's (D-105); and at an unlock in the hour and
 * a half after the morning briefing. Soon after Teams notifies you of assignments, too, within the
 * same hours (D-169). Any sync of Teams, yours or one of these, puts off every one of them but the
 * notice's for those three hours (D-169), and drops one put off that was offered before it. Only while the phone is
 * unlocked and in use, which the focus service knows; every one is announced first by a banner
 * counting down 10 s, with Delay 5 and Skip today, the skip taken back by the banner's Undo or
 * Settings' Resume (D-11). Pure.
 */
object TeamsAutoSync {

    @Serializable
    data class State(
        /** When an automatic sync was last offered, whether it ran, was skipped or delayed. */
        val lastOfferedAt: Long? = null,
        /** "Delay 5" was tapped: offer again then. */
        val delayedUntil: Long? = null,
        /** The day the first-unlock sync was last offered. */
        val firstUnlockDay: String? = null,
        /** The morning briefing's: a sync is offered at an unlock before then (before school too). */
        val morningUntil: Long? = null,
        /** Offers in a row the widget didn't start (its sync service off, no answer). */
        val retries: Int = 0,
        /** The day "Skip today" was tapped: no automatic sync is offered till the next (D-11). */
        val skippedDay: String? = null,
        /** When the sync [delayedUntil] puts off was offered, or null where none is: Teams read since, it's dropped. */
        val delayedOfferAt: Long? = null,
    )

    enum class Trigger { FirstUnlock, Every3Hours, Delayed, Morning, Noticed }

    /** Minutes before an automatic sync the widget didn't start is offered again. */
    const val RETRY_MIN = 15

    /** Offers in a row that come to nothing before the next waits for its usual time. */
    const val RETRIES = 2

    fun due(
        now: Long,
        zone: ZoneId,
        settings: Settings,
        state: State,
        /** When the Teams widget last read Teams: a sync of any kind, or both its lists seen in full while you had Teams open. */
        teamsSyncedAt: Long?,
        /** The phone was unlocked just now. */
        unlocked: Boolean,
        /** When Teams last notified you of assignments, as the widget saw it, or null. */
        noticedAt: Long? = null,
    ): Trigger? {
        if (!settings.teamsAutoSync) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        // Skipped today: none till tomorrow, a delay or the morning's included (D-11).
        if (skippedToday(state, now, zone)) return null
        val every = settings.teamsSyncEveryMin * 60_000L
        // Any sync this recent, yours included, puts off the timed ones (D-169).
        val recent = teamsSyncedAt != null && now - teamsSyncedAt < every
        // Put off with "Delay 5": not before then, and then at once, though never at night. Teams read since it was
        // offered, it isn't needed: the usual rules from then (D-169).
        val delayed = state.delayedUntil
        if (delayed != null) {
            if (now < delayed) return null
            if (!readSince(state.delayedOfferAt, teamsSyncedAt)) return if (!BlockPolicy.isQuiet(now, zone, settings)) Trigger.Delayed else null
        }
        // The morning briefing's sync: at the next unlock in its hour and a half, school day or not.
        val morning = state.morningUntil
        if (unlocked && morning != null && now < morning && !recent && !BlockPolicy.isQuiet(now, zone, settings)) return Trigger.Morning
        if (!allowed(now, zone, settings)) return null
        // Teams notified you of assignments since it was last read, and nothing's been offered since: once a notice, so
        // a sync that fails isn't offered again and again (D-169).
        if (noticedAt != null && (teamsSyncedAt == null || noticedAt > teamsSyncedAt) && (state.lastOfferedAt == null || noticedAt > state.lastOfferedAt)) {
            return Trigger.Noticed
        }
        val minute = BlockPolicy.minuteOfDay(now, zone)
        if (unlocked && state.firstUnlockDay != today && minute >= settings.teamsFirstUnlockMin && !recent) return Trigger.FirstUnlock
        val notLately = state.lastOfferedAt == null || now - state.lastOfferedAt >= every
        return if (!recent && notLately) Trigger.Every3Hours else null
    }

    /**
     * Whether an offer made a moment ago, at [offeredAt], still stands when its banner runs out:
     * automatic syncs still on, not into quiet hours since, and Teams not read since, but for a
     * notice newer than that read.
     */
    fun stillWanted(now: Long, zone: ZoneId, settings: Settings, offeredAt: Long, teamsSyncedAt: Long?, noticedAt: Long?): Boolean {
        if (!settings.teamsAutoSync || BlockPolicy.isQuiet(now, zone, settings)) return false
        return !readSince(offeredAt, teamsSyncedAt) || (noticedAt != null && teamsSyncedAt != null && noticedAt > teamsSyncedAt)
    }

    /** Whether Teams was read after the offer made at [offeredAt]. */
    private fun readSince(offeredAt: Long?, teamsSyncedAt: Long?): Boolean = offeredAt != null && teamsSyncedAt != null && teamsSyncedAt > offeredAt

    /** Within the hours automatic syncs may happen: outside quiet hours, a school day's as any other's (D-105). */
    fun allowed(now: Long, zone: ZoneId, settings: Settings): Boolean = !BlockPolicy.isQuiet(now, zone, settings)

    /**
     * What offering one at [now] does to the state, whatever the answer. One offered after the
     * first-unlock time counts as that day's first-unlock sync too: Teams has just been read.
     */
    fun offered(state: State, now: Long, zone: ZoneId, settings: Settings): State {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        val afterFirstUnlockTime = BlockPolicy.minuteOfDay(now, zone) >= settings.teamsFirstUnlockMin
        return state.copy(
            lastOfferedAt = now,
            delayedUntil = null,
            delayedOfferAt = null,
            firstUnlockDay = if (afterFirstUnlockTime) today else state.firstUnlockDay,
            morningUntil = null,
            retries = 0,
        )
    }

    /**
     * The offer made at [offeredAt] came to nothing at [now]: the widget didn't start the sync (its sync service
     * off, no answer). As things were [before] it, so the day's first-unlock sync isn't used up,
     * and offered again in [RETRY_MIN] minutes, as a delayed one is. After [RETRIES] such offers in
     * a row, the last ([offered]) stands, and the next comes at its usual time.
     */
    fun retry(before: State, offered: State, now: Long, offeredAt: Long): State =
        if (before.retries >= RETRIES) offered else before.copy(delayedUntil = now + RETRY_MIN * 60_000L, retries = before.retries + 1, delayedOfferAt = offeredAt)

    /** The offer made at [offeredAt] put off at [now]. */
    fun delayed(state: State, now: Long, offeredAt: Long, minutes: Int = 5): State = state.copy(delayedUntil = now + minutes * 60_000L, delayedOfferAt = offeredAt)

    /**
     * "Skip today" tapped at [now]: no automatic sync offered again till the next day, counted as
     * offered (as [offered] is) so the day's first-unlock sync is used up, and any delay or
     * morning's offer dropped (D-11). A tap on Refresh Teams still syncs.
     */
    fun skipped(state: State, now: Long, zone: ZoneId, settings: Settings): State =
        offered(state, now, zone, settings).copy(skippedDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString())

    /**
     * "Skip today" taken back: the banner's Undo, or Resume in Settings. Automatic syncs come
     * again at their usual times; the skipped banner still counts as offered, so the next timed one
     * comes three hours after it (D-11).
     */
    fun resumed(state: State): State = state.copy(skippedDay = null)

    /** Whether "Skip today" holds at [now]: tapped today. */
    fun skippedToday(state: State, now: Long, zone: ZoneId): Boolean =
        state.skippedDay == Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
}
