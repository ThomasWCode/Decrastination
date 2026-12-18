package com.thomaswcode.decrastination.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.MessageKind
import com.thomaswcode.decrastination.sync.protocol.AnswerPcAsk
import com.thomaswcode.decrastination.ui.AskActivity
import com.thomaswcode.decrastination.views.ChatViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * What a job on your PC asks of you (D-190): a notification of its own, popping up whatever the hour, as the job waits on it, with
 * Allow and Deny; the same card is in the chat. One at a time, the newest waiting, taken away once it's answered, anywhere, or its time's up.
 */
object PcAskNotice {
    const val ACTION_ALLOW = "com.thomaswcode.decrastination.PC_ALLOW"
    const val ACTION_DENY = "com.thomaswcode.decrastination.PC_DENY"
    const val EXTRA_ID = "id"

    /** The ask that waits for you at [now], the newest; null where none does. */
    fun waiting(messages: List<ChatMessage>, now: Long): ChatMessage? =
        messages.lastOrNull { it.kind == MessageKind.Ask && it.ask?.waiting(now) == true }

    /** [message]'s ask shown, or, with none, the one shown taken away. */
    fun sync(context: Context, message: ChatMessage?, now: Long) {
        val notifier = AppGraph.get(context).notifier
        val ask = message?.ask
        if (message == null || ask == null) {
            notifier.cancel(NoticeId.PcAsk)
            return
        }
        val view = ChatViews.ask(message.id, ask, live = true, now = now)
        val text = view.what.lineSequence().first().take(LINE)
        val open = AskActivity.intent(context, openAt = message.id).setData(Notify.message(message.id))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val preview = view.what.take(BIG) + if (view.what.length > BIG) "… Open the chat for the full action." else ""
        notifier.post(
            NoticeId.PcAsk,
            Notify.builder(context, Channels.PC_ASKS)
                .setContentTitle(view.heading)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(preview + if (ask.keys) "\n\nThis would read your keys." else ""))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter((ask.until - now).coerceAtLeast(1_000))
                .let { Notify.opening(it, context, NoticeId.PcAsk.code(0), open) }
                .let { if (view.what.length > BIG) it else Notify.button(it, context, view.yes, NoticeId.PcAsk.code(1), answer(context, ACTION_ALLOW, message.id)) }
                .let { Notify.button(it, context, view.no, NoticeId.PcAsk.code(2), answer(context, ACTION_DENY, message.id)) }
                .build(),
        )
    }

    private fun answer(context: Context, action: String, id: String): Intent =
        Intent(context, PcAskReceiver::class.java).setAction(action).setData(Notify.message(id)).putExtra(EXTRA_ID, id)

    /** The most of a step said in the notification's one line, and folded open. */
    private const val LINE = 120
    private const val BIG = 1_000
}

/** A notification's Allow or Deny for what a job on your PC asks ([PcAskNotice]): your answer sent as a command, as the chat's card sends it. */
class PcAskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(PcAskNotice.EXTRA_ID) ?: return
        val allow = when (intent.action) {
            PcAskNotice.ACTION_ALLOW -> true
            PcAskNotice.ACTION_DENY -> false
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val graph = AppGraph.get(context)
                graph.act(AnswerPcAsk(id, allow))
                PcAskNotice.sync(context, PcAskNotice.waiting(graph.chat.value.messages, graph.clock.now()), graph.clock.now())
            } catch (e: Exception) {
                // Logged, not a crash: it would take the focus service's connection with it.
                Log.w(AppGraph.TAG, "Your answer to your PC couldn't be sent", e)
            } finally {
                pending.finish()
            }
        }
    }
}
