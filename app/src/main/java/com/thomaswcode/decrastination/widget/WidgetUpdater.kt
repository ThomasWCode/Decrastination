package com.thomaswcode.decrastination.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.learn.DailyAlarms
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Redraws every placed widget, and schedules the next redraw for when what's due turns over by itself. */
object WidgetUpdater {
    const val ACTION_REDRAW = "com.thomaswcode.decrastination.action.REDRAW"

    /** How late a redraw may come: Android 12+ widens shorter windows to 10 minutes anyway. */
    private const val REDRAW_WINDOW_MS = 10 * 60_000L

    suspend fun update(context: Context) {
        NextWidget().updateAll(context)
        scheduleRedraw(context, AppGraph.get(context))
    }

    /**
     * A non-waking alarm for the next moment the list changes with no new data: midnight, or the
     * next deadline (a task turns overdue). Delivered within [REDRAW_WINDOW_MS] while the phone is
     * in use, and at its next wake-up otherwise. With no widget placed it's cancelled instead.
     */
    fun scheduleRedraw(context: Context, graph: AppGraph) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val placed = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, NextWidgetReceiver::class.java))
        if (placed.isEmpty()) {
            alarms.cancel(redrawIntent(context))
            return
        }
        val teamsAsOf = graph.tasks.value.status(Source.Teams).dataAsOf
        val timerEndsAt = graph.focus.timer?.takeIf { it.running }?.endsAt
        alarms.setWindow(AlarmManager.RTC, nextRedrawAt(graph.tasks.value.tasks, graph.clock.now(), graph.clock.zone(), teamsAsOf, timerEndsAt), REDRAW_WINDOW_MS, redrawIntent(context))
    }

    /**
     * The next moment the list can change with no new data, at [now]: midnight, the next deadline of [tasks] (one turns overdue),
     * the moment Teams' data, as of [teamsAsOf], turns stale and earns its warning, and a running timer's zero ([timerEndsAt]),
     * where its pill turns to "over". A minute away at the soonest.
     */
    fun nextRedrawAt(tasks: List<TaskItem>, now: Long, zone: ZoneId, teamsAsOf: Long? = null, timerEndsAt: Long? = null): Long {
        val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val deadline = tasks.filter { it.isOpen }.mapNotNull { it.deadlineAt(now) }.filter { it > now }.minOrNull() ?: Long.MAX_VALUE
        val stale = teamsAsOf?.plus(WidgetModel.TEAMS_STALE_MS)?.takeIf { it > now } ?: Long.MAX_VALUE
        val zero = timerEndsAt?.takeIf { it > now } ?: Long.MAX_VALUE
        return maxOf(minOf(midnight, deadline, stale, zero), now + 60_000L)
    }

    fun cancelRedraw(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(redrawIntent(context))
    }

    private fun redrawIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, NextWidgetReceiver::class.java).setAction(ACTION_REDRAW),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class NextWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextWidget()

    override fun onDisabled(context: Context) {
        WidgetUpdater.cancelRedraw(context)
        super.onDisabled(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in REDRAW_ACTIONS) {
            super.onReceive(context, intent)
            return
        }
        // No sync, just draw the list again: at midnight or a deadline, or because the time zone
        // or clock changed, which moves both the day boundaries and the next alarm.
        // The zone or the clock moved: the daily alarms are wall-clock times, so they're set again.
        if (intent.action != WidgetUpdater.ACTION_REDRAW) DailyAlarms.schedule(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                // Long events' hours are put on days where you are: read again in the new zone.
                if (intent.action != WidgetUpdater.ACTION_REDRAW) AppGraph.get(context).sync.refreshCalendar()
                WidgetUpdater.update(context)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val REDRAW_ACTIONS = setOf(WidgetUpdater.ACTION_REDRAW, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)
    }
}
