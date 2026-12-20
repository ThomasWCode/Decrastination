package com.thomaswcode.decrastination.felix

import android.content.Context
import com.thomaswcode.decrastination.block.Alarms
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.enrich.EnrichWorker
import com.thomaswcode.decrastination.learn.DailyAlarms
import com.thomaswcode.decrastination.ui.TaskOpener

/** [FelixPorts] on the phone. */
class AndroidFelixPorts(private val context: Context) : FelixPorts {
    override fun show(notice: Outbox.Notice) = FelixNotifications.show(context, notice)

    override fun cancel() = FelixNotifications.cancel(context)

    override fun armLook(at: Long?) = Alarms.armFelix(context, at)

    override fun remindLater() = ReminderWorker.enqueue(context)

    override fun readAgain() = EnrichWorker.enqueue(context)

    override fun scheduleReminders() = DailyAlarms.schedule(context)

    override fun answerLater() = FelixReplyWorker.enqueue(context)

    override fun readLater() = FelixReplyWorker.enqueue(context, read = true)

    override suspend fun openSource(task: TaskItem): Pair<Boolean, String?> = TaskOpener.opened(context, task)
}
