package com.thomaswcode.decrastination.block

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.notify.Channels
import com.thomaswcode.decrastination.notify.NoticeId
import com.thomaswcode.decrastination.notify.Notify
import com.thomaswcode.decrastination.sync.protocol.SESSION_CHANGED
import com.thomaswcode.decrastination.sync.protocol.NoteActivity
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.ui.Format
import com.thomaswcode.decrastination.ui.MainActivity
import com.thomaswcode.decrastination.ui.timerOverText
import com.thomaswcode.decrastination.ui.timerOverTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * A timer on a task or a step (D-112) on the phone: Start and Stop as the sheet, the widget and its notification
 * ask, and its notifications and alarm made to match what Focus holds ([sync]). The one place that touches them; the
 * timer itself is Focus's. A running timer keeps the chosen apps and sites blocked, even after zero.
 */
object TimerAlarms {
    /** Its zero. */
    const val ACTION_END = "com.thomaswcode.decrastination.TIMER_END"
    /** *Stop* on its notification. */
    const val ACTION_STOP = "com.thomaswcode.decrastination.TIMER_STOP"
    /** How long after its zero "time's up", gone by unseen, is still worth saying. */
    private const val TIMELY_MS = 30 * 60_000L

    /**
     * A timer started on the task or step [action] showed (D-112): something done on its task; its notification and
     * alarm set. What to tell you.
     */
    suspend fun start(context: Context, action: StartSession): String {
        val graph = AppGraph.get(context)
        val before = graph.focus.timer?.takeIf { it.running }
        val timer = graph.act(action)
        if (timer != null) graph.act(NoteActivity(listOf(action.taskId)))
        sync(context)
        return when {
            timer == null -> SESSION_CHANGED
            before == timer -> "The timer's already on it."
            before != null -> "Timer moved from ${before.label}: ${Format.minutes(timer.minutes)}."
            else -> "Timer started: ${Format.minutes(timer.minutes)}."
        }
    }

    /** The running timer stopped by hand: its notifications gone ([sync]). What to tell you. */
    suspend fun stop(context: Context, action: StopSession): String {
        val stopped = AppGraph.get(context).act(action)
        sync(context)
        return if (stopped) "Timer stopped." else SESSION_CHANGED
    }

    /**
     * The notifications and alarms made to match the timer as Focus holds it, so this can run any number of times: at
     * each change of it, at a start (a restart or a boot), at its alarms. Running, its countdown, and an alarm at its zero;
     * its zero gone by (here, or while the app was down), "time's up" said once while it's [timely], the countdown
     * retitled to run on past it; stopped by hand, both gone; none, everything gone. "Time's up" stays only beside the
     * timer it's about ([keepsTimeUp]).
     */
    suspend fun sync(context: Context) {
        val graph = AppGraph.get(context)
        val now = graph.clock.now()
        // Its zero gone by and not yet told: told now, once; said only while it's timely, not hours on (a boot).
        graph.focus.timer?.let { t -> if (t.running && !t.told && t.endsAt <= now && graph.timerOver() && timely(t, now)) over(context, t) }
        val timer = graph.focus.timer
        val alarms = context.getSystemService(AlarmManager::class.java)
        alarms?.cancel(alarm(context, ACTION_END))
        if (!keepsTimeUp(timer)) graph.notifier.cancel(NoticeId.TimerOver)
        if (timer?.running == true) {
            graph.notifier.post(NoticeId.Timer, running(context, timer))
            if (alarms != null && !timer.told) Alarms.set(alarms, timer.endsAt, alarm(context, ACTION_END))
        } else {
            graph.notifier.cancel(NoticeId.Timer)
        }
    }

    /**
     * Whether "Time's up" for [timer]'s zero, gone by unseen (the phone off, or its clock moved, at its alarm), is still
     * worth saying at [now]: within half an hour of it, not hours on, when it's marked told without a word.
     */
    fun timely(timer: TaskTimer, now: Long): Boolean = now < timer.endsAt + TIMELY_MS

    /** Whether "Time's up" may stay showing beside [timer]: only while it runs past its zero; a fresh one replacing it, a stop or its task done takes it away. */
    fun keepsTimeUp(timer: TaskTimer?): Boolean = timer != null && timer.running && timer.told

    /**
     * The running timer's notification, a focus session's (D-175): its task or step, its minutes, that blocked apps are
     * covered till it's stopped, and *Stop*, counting down to its zero by Android's own chronometer, so nothing wakes the
     * phone to keep it current; past its zero, "Over on", the same chronometer running on as −mm:ss (the owner's choice:
     * Q68). Its tap opens the task's sheet.
     */
    private fun running(context: Context, timer: TaskTimer) = Notify.builder(context, Channels.TIMER)
        .setContentTitle(if (timer.told) "Over on: ${timer.label}" else timer.label)
        .setContentText(if (timer.told) "Blocked apps stay covered till you stop." else "${Format.minutes(timer.minutes)}. Blocked apps covered till you stop.")
        .setWhen(timer.endsAt)
        .setShowWhen(true)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setOngoing(true)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .let { Notify.opening(it, context, NoticeId.Timer.code(0), sheet(context, timer)) }
        // The data distinguishes PendingIntents. Updating extras alone would retarget an old notification.
        .let { Notify.button(it, context, "Stop", NoticeId.Timer.code(1), Intent(context, TimerReceiver::class.java).setAction(ACTION_STOP).setData(Uri.fromParts("session", timer.sessionId, null))) }
        .build()

    /** "Time's up", once at its zero, popping up whatever the hour: you started it, and it isn't Felix's. */
    private fun over(context: Context, timer: TaskTimer) {
        AppGraph.get(context).notifier.post(
            NoticeId.TimerOver,
            Notify.builder(context, Channels.TIMER_OVER)
                .setContentTitle(timerOverTitle(timer))
                .setContentText(timerOverText(timer))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .let { Notify.opening(it, context, NoticeId.TimerOver.code(), sheet(context, timer)) }
                .build(),
        )
    }

    /** The timer's task opened on its sheet in Tasks, as one of your own opens. */
    fun sheet(context: Context, timer: TaskTimer): Intent = Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_TASKS)
        .putExtra(MainActivity.EXTRA_TASK, timer.taskId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** The one pending intent for its alarm (set again by [sync]). */
    private fun alarm(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        1,
        Intent(context, TimerReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** The timer's alarms and its notification's *Stop* ([TimerAlarms]). */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (intent.action) {
                    // Its zero: "time's up" said, the countdown retitled.
                    TimerAlarms.ACTION_END -> TimerAlarms.sync(context)
                    TimerAlarms.ACTION_STOP -> intent.data?.schemeSpecificPart?.let { TimerAlarms.stop(context, StopSession(it)) } ?: TimerAlarms.sync(context)
                }
            } catch (e: Exception) {
                // Logged, not a crash: it would take the focus service's connection with it.
                Log.w(AppGraph.TAG, "The timer's alarm failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
