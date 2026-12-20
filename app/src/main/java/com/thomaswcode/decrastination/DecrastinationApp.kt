package com.thomaswcode.decrastination

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.work.WorkManager
import com.thomaswcode.decrastination.data.BackupWorker
import com.thomaswcode.decrastination.data.Crashes
import com.thomaswcode.decrastination.learn.DailyAlarms
import com.thomaswcode.decrastination.notify.AndroidChannels
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sync.ReplicaWorker
import com.thomaswcode.decrastination.sync.SyncWorker

class DecrastinationApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // The engine's log, before anything writes to it.
        Log.sink = AndroidLog
        // A crash written down before the app goes (AR-06), then handed on as it would have been.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            Crashes.record(filesDir, thread, error, runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?")
            previous?.uncaughtException(thread, error)
        }
        // The channels first: the graph may show a waiting alert as it starts.
        AndroidChannels.create(this)
        AppGraph.get(this)
        SyncWorker.schedule(this)
        // The watchdog's periodic work, gone with protection (7.0.0): cancelled by its name, as WorkManager otherwise goes on
        // trying every 15 minutes to make a class that no longer exists.
        WorkManager.getInstance(this).cancelUniqueWork(WATCHDOG_WORK)
        // Retire a Sunday report that an older build queued while offline (D-203).
        WorkManager.getInstance(this).cancelUniqueWork("review")
        BackupWorker.schedule(this)
        DailyAlarms.schedule(this)
        // Coming to the front, the server hears at once (the phone's to tell it, in mirror mode).
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (AppGraph.get(this@DecrastinationApp).replica.paired) ReplicaWorker.now(this@DecrastinationApp)
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        /** The name the watchdog's periodic work had (to 6.16.0). */
        const val WATCHDOG_WORK = "watchdog"
    }
}
