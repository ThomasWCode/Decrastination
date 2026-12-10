package com.thomaswcode.decrastination

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.thomaswcode.decrastination.learn.DailyAlarms
import com.thomaswcode.decrastination.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** At boot and after an update: the periodic work and the daily alarms in place. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                SyncWorker.schedule(context)
                DailyAlarms.schedule(context)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
