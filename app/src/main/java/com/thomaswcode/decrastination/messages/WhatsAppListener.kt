package com.thomaswcode.decrastination.messages

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.HeardRules
import kotlinx.coroutines.launch

/**
 * WhatsApp's messages as they arrive (A-6, D-180), from its notifications. Android gives a listener every app's: any but WhatsApp's is left
 * at its package's name, unread. A chat's notification lists its unread messages, each with its sender and time; its summary, its calls
 * and its own notices list none. A muted chat posts none, and nothing you send in WhatsApp is here.
 */
class WhatsAppListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(AppGraph.TAG, "WhatsApp's notifications are heard")
        // Those there already: posted while nothing listened.
        runCatching { if (AppGraph.get(this).messages.activeRead != null) activeNotifications.orEmpty().forEach(::look) }.onFailure(::failed)
    }

    override fun onNotificationPosted(posted: StatusBarNotification) {
        runCatching { look(posted) }.onFailure(::failed)
    }

    private fun look(posted: StatusBarNotification) {
        if (posted.packageName != PhoneWhatsApp.WHATSAPP) return
        val graph = AppGraph.get(this)
        val session = graph.messages.activeRead ?: return
        val notice = seen(posted.tag, posted.notification) ?: return
        graph.scope.launch { runCatching { graph.messages.heard(notice, session) }.onFailure(::failed) }
    }

    /** The kind alone: its message could hold somebody's words. */
    private fun failed(error: Throwable) {
        Log.w(AppGraph.TAG, "Hearing a notification of WhatsApp's failed: ${error::class.simpleName}")
    }

    companion object {
        /** [notification] as [NoticeSeen], or null where it lists no messages. */
        fun seen(tag: String?, notification: Notification): NoticeSeen? {
            if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) ?: return null
            val title = (style.conversationTitle ?: notification.extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.takeIf { it.isNotBlank() } ?: return null
            return NoticeSeen(
                tag, title, style.isGroupConversation,
                style.messages.map { message ->
                    // Yours, sent from the notification itself, name nobody, or you.
                    val sender = message.person?.takeUnless { HeardRules.yours(it.key, it.name?.toString(), style.user.key, style.user.name?.toString()) }
                    NoticeSeen.Line(sender?.let { it.name?.toString() ?: title }, message.text?.toString().orEmpty(), message.timestamp)
                },
            )
        }
    }
}
