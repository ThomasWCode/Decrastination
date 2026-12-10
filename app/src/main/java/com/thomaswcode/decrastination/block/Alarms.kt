package com.thomaswcode.decrastination.block

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.felix.FelixWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Felix's next look ([armFelix]) and your reminders' next moment ([armReminder]). */
object Alarms {
    /** Felix's next look (LR-03). */
    const val ACTION_FELIX_CHECK = "com.thomaswcode.decrastination.FELIX_CHECK"
    /** Your reminders' next moment. */
    const val ACTION_REMINDER = "com.thomaswcode.decrastination.REMINDER"

    /** How long after a failed sweep the reminders' alarm rings again: its moment's gone by, so it would ring at once, and a failure that lasts mustn't wake the phone over and over. */
    const val REMINDER_RETRY_MS = 5 * 60_000L

    /** Felix's next look (LR-03) at [at], or none: set again with each look. */
    fun armFelix(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(
            context,
            3,
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_FELIX_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        alarms.cancel(intent)
        at?.let { set(alarms, it, intent) }
    }

    /**
     * Your reminders' next wake ([com.thomaswcode.decrastination.core.Reminders.nextWake]) at [at], or
     * none: one's moment, or the start of his window to write for one; set again with every change to the
     * tasks or to them, as a BeforeDue's moment moves with its task's due, and at each of its own.
     */
    fun armReminder(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(
            context,
            4,
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_REMINDER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        alarms.cancel(intent)
        at?.let { set(alarms, it, intent) }
    }

    /** [intent] at [at], to the minute's window where exact alarms aren't allowed: the timer's too ([TimerAlarms]). */
    internal fun set(alarms: AlarmManager, at: Long, intent: PendingIntent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            alarms.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000L, intent)
        }
    }
}

/** Felix's look; your reminder's moment ([Alarms]). */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Alarms.ACTION_FELIX_CHECK && intent.action != Alarms.ACTION_REMINDER) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val graph = AppGraph.get(context)
                // Your reminder's moment: sent now in his words written for it, or yours, with no call, so the receiver's
                // time is enough; one whose words are to be asked for afresh is left to work of its own ([Looks.remindNow]).
                // Or the start of his window to write one, which the look after this writes. Either way the alarm's set for the next.
                if (intent.action == Alarms.ACTION_REMINDER) {
                    // A failure sending them is logged, so the alarm's still set again, a while on, and the look queued; so
                    // is one waiting for his words, as its moment's gone by and the alarm would ring again at once.
                    val asking = runCatching { graph.looks.sweepReminders() }.onFailure { Log.w(AppGraph.TAG, "Sending reminders failed", it) }.getOrNull()
                    graph.armReminder(after = if (asking == false) null else graph.clock.now() + Alarms.REMINDER_RETRY_MS)
                }
                // Each is a moment Felix may have something to say (LR-03): his look is work of its own,
                // as the model's answer may take longer than a receiver is given, and the app may go
                // once it's let go.
                FelixWorker.enqueue(context)
            } finally {
                pending.finish()
            }
        }
    }
}
