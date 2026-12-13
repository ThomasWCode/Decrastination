package com.thomaswcode.decrastination.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** The app's notification channels ([Channels]), created at start-up (creating one that exists changes nothing). */
object AndroidChannels {
    /** The focus sessions' channel, gone with them (AR-09). */
    private const val SESSION = "session"

    /** The one channel the next four were (before 1.8.0): taken over by them, then deleted once nothing's left on it. */
    private const val DAILY = "daily"

    /** "How was it?" after each completion, now Felix's question (LR-05): deleted once nothing's left on it. */
    private const val HOW_IT_WENT = "how-it-went"

    /** "Time's up"'s first channel, at the middle level, which Android keeps as made: deleted for [Channels.TIMER_OVER]'s. */
    private const val TIMER_OVER_QUIET = "timer-over"

    fun create(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // The two of the four that were one still made start as you'd set it (silenced, say): Android keeps a channel's
        // settings once it's made, so this is their one chance.
        val old = manager.getNotificationChannel(DAILY)
        val was = old?.importance ?: NotificationManager.IMPORTANCE_DEFAULT
        // Its sound (or none), vibration, light, badge and lock-screen showing too: each is a setting
        // of its own, so a quiet one isn't made to ring or buzz.
        fun NotificationChannel.asWas() = apply {
            old ?: return@apply
            setSound(old.sound, old.audioAttributes)
            enableVibration(old.shouldVibrate())
            vibrationPattern = old.vibrationPattern
            enableLights(old.shouldShowLights())
            lightColor = old.lightColor
            setShowBadge(old.canShowBadge())
            lockscreenVisibility = old.lockscreenVisibility
        }
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(Channels.WEEKLY, "Weekly check-in", was).apply {
                    description = "The Sunday check-in's reminder, where Felix can't ask it"
                }.asWas(),
            ),
        )
        // The old one goes once nothing's left on it: deleting a channel takes its notifications with
        // it (a calendar question, a "How was it?"), and nothing would post them again. Till then
        // it's kept, with nothing new on it, and a later start deletes it.
        if (manager.getNotificationChannel(DAILY) != null && manager.activeNotifications.none { it.notification.channelId == DAILY }) {
            manager.deleteNotificationChannel(DAILY)
        }
        // Felix asks how it went (LR-05): its channel goes, as the old one did, once nothing's left on it.
        if (manager.getNotificationChannel(HOW_IT_WENT) != null && manager.activeNotifications.none { it.notification.channelId == HOW_IT_WENT }) {
            manager.deleteNotificationChannel(HOW_IT_WENT)
        }
        // The morning is Felix's message, on his channel: the briefing's goes likewise.
        if (manager.getNotificationChannel(Channels.BRIEFING) != null && manager.activeNotifications.none { it.notification.channelId == Channels.BRIEFING }) {
            manager.deleteNotificationChannel(Channels.BRIEFING)
        }
        // Sessions are gone (AR-09): their channel, and a session's notification left on it, with them.
        if (manager.getNotificationChannel(SESSION) != null) manager.deleteNotificationChannel(SESSION)
        if (manager.getNotificationChannel(TIMER_OVER_QUIET) != null) manager.deleteNotificationChannel(TIMER_OVER_QUIET)
        // Protection, free time and the calendar's moves are gone (D-170, D-171): their channels with them.
        for (gone in listOf(Channels.PROTECTION, Channels.FREE_TIME, Channels.FREE_TIME_ENDING, Channels.CALENDAR)) {
            if (manager.getNotificationChannel(gone) != null) manager.deleteNotificationChannel(gone)
        }
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(Channels.SYNC, "Reading your tasks", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown only on older Android versions, while a sync runs"
                },
                NotificationChannel(Channels.FELIX, "Felix", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Everything he says: the morning, his messages about your work, his questions and answers"
                },
                NotificationChannel(Channels.MODEL, "Claude", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When Claude's reading of a task is dropped, or its API key stops working"
                },
                NotificationChannel(Channels.SOURCES, "Your sources", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When an email finished here couldn't be unstarred or archived in Gmail"
                },
                NotificationChannel(Channels.STORAGE, "Storage", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When what the box, R2 or B2 holds nears its free allowance"
                },
                // Silent while it counts down; at its zero once, popping up, so it's seen on silent too, whatever the hour, as you
                // started it.
                NotificationChannel(Channels.TIMER, "Timer", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "A timer you started on a task or a step, counting down"
                },
                NotificationChannel(Channels.TIMER_OVER, "Timer over", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When a timer you started reaches its end"
                },
                // Popping up, as a job on your PC waits on your answer, and is denied if it isn't given in five minutes.
                NotificationChannel(Channels.PC_ASKS, "Your PC asking", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When a job on your PC asks before it deletes something or reads your keys"
                },
            ),
        )
    }
}
