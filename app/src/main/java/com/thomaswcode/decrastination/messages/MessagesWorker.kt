package com.thomaswcode.decrastination.messages

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.thomaswcode.decrastination.AppGraph
import java.util.concurrent.TimeUnit

/**
 * WhatsApp's messages sent to the server ([Messages.step]): as work of its own, as Android 15 cuts an app's network seconds after it
 * leaves the screen. Within a minute of one heard, so a run of them is one send; the 15-minute sync does the same, and finds the night's backup.
 */
class MessagesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AppGraph.get(applicationContext).messages.step(again = inputData.getBoolean(AGAIN, false))
        return Result.success()
    }

    companion object {
        private const val SOON = "messages-soon"
        private const val NOW = "messages-now"
        private const val AGAIN = "again"
        private const val COALESCE_S = 60L

        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Within the minute. One heard while a send's running waits for the next: the run in hand may have read what's kept already. */
        fun soon(context: Context) {
            val request = OneTimeWorkRequestBuilder<MessagesWorker>().setConstraints(online).setInitialDelay(COALESCE_S, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.KEEP, request)
        }

        /** Now: with [again], the backup read whatever's known of it. */
        fun now(context: Context, again: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<MessagesWorker>().setConstraints(online)
                .setInputData(workDataOf(AGAIN to again)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
