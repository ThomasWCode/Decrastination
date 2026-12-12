package com.thomaswcode.decrastination.messages

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.ScreenChat
import com.thomaswcode.decrastination.core.ScreenRow
import com.thomaswcode.decrastination.core.ScreenRules
import com.thomaswcode.decrastination.core.WhatsAppKind
import com.thomaswcode.decrastination.messages.PhoneWhatsApp.Companion.WHATSAPP
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The chat open in WhatsApp, read off the screen by the focus service (A-6, D-180): what you send, as you send it, and what you read with
 * a chat open, which WhatsApp posts no notification for. Only the chat's own screen, its rows by the view ids they carry, which are
 * WhatsApp's to change: where one isn't there the row, or the chat, isn't read, and the night's backup has it. Never in the way of the
 * service: read off the main thread, at most every second and a half, and any failure logged by its kind alone.
 */
class WhatsAppScreen(private val service: AccessibilityService, private val scope: CoroutineScope, private val heard: suspend (ScreenChat) -> Unit) {
    private var waiting = false
    private var lastAt = 0L
    private var last: ScreenChat? = null

    /** Something changed in WhatsApp's window: looked at once it's had a moment, so the last change of a run is always seen. */
    fun changed() {
        if (waiting) return
        waiting = true
        val wait = maxOf(SETTLE_MS, lastAt + EVERY_MS - SystemClock.uptimeMillis())
        scope.launch {
            delay(wait)
            waiting = false
            lastAt = SystemClock.uptimeMillis()
            val shown = withContext(Dispatchers.Default) { runCatching(::read).onFailure(::failed).getOrNull() } ?: return@launch
            if (shown == last) return@launch
            last = shown
            runCatching { heard(shown) }.onFailure(::failed)
        }
    }

    /** The kind alone: its message could hold somebody's words. */
    private fun failed(error: Throwable) {
        Log.w(AppGraph.TAG, "Reading WhatsApp's screen failed: ${error::class.simpleName}")
    }

    private fun read(): ScreenChat? {
        val root = service.windows.firstNotNullOfOrNull { window -> window.root?.takeIf { it.packageName == WHATSAPP } } ?: return null
        val name = root.findAccessibilityNodeInfosByViewId("${IDS}conversation_contact_name").firstOrNull()?.text?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val list = root.findAccessibilityNodeInfosByViewId("android:id/list").firstOrNull() ?: return null
        val rows = (0 until list.childCount).mapNotNull { at -> list.getChild(at)?.let(::row) }
        // A list that can go no further down shows the chat's last message: one scrolled up may show any day's.
        val atEnd = list.actionList.none { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id }
        return rows.takeIf { it.isNotEmpty() }?.let { ScreenChat(name, it, atEnd) }
    }

    /** A row of the chat: a message, or only the day over it where it's no message; null for what's neither. */
    private fun row(node: AccessibilityNodeInfo): ScreenRow? {
        val id = node.viewIdResourceName?.removePrefix(IDS) ?: return null
        if (!id.startsWith(ROW)) return null
        val texts = HashMap<String, String>()
        var ticks = false
        val chat = Rect().also(node::getBoundsInScreen)
        var bubble: Rect? = null
        var looked = 0
        fun walk(at: AccessibilityNodeInfo) {
            if (looked++ >= MAX_NODES) return
            val name = at.viewIdResourceName?.removePrefix(IDS)
            if (name == STATUS) ticks = true
            if (name == BUBBLE && bubble == null) bubble = Rect().also(at::getBoundsInScreen)
            if (name != null) at.text?.toString()?.takeIf { it.isNotBlank() }?.let { texts.putIfAbsent(name, it) }
            for (i in 0 until at.childCount) at.getChild(i)?.let(::walk)
        }
        walk(node)
        val kind = kindOf(id.removePrefix(ROW))
        val divider = texts[DIVIDER]
        val mine = ScreenRules.mine(ticks, bubble?.let { it.left - chat.left }, bubble?.let { chat.right - it.right })
        // A call's row, a notice's, or one whose side isn't sure is no message here; its divider still starts a day.
        if (kind == null || mine == null || DATE !in texts) return divider?.let { ScreenRow(it, mine = false, time = "") }
        return ScreenRow(divider, mine, if (mine) null else SENDERS.firstNotNullOfOrNull(texts::get), texts.getValue(DATE), kind, texts[TEXT].orEmpty())
    }

    companion object {
        private const val IDS = "$WHATSAPP:id/"
        private const val ROW = "conversation_row"
        private const val TEXT = "message_text"
        private const val DATE = "date"

        /** The ticks, on your messages alone. */
        private const val STATUS = "status"
        private const val BUBBLE = "main_layout"
        private const val DIVIDER = "conversation_row_date_divider"

        /** Who wrote a message in a group, over the first of a run of theirs. */
        private val SENDERS = listOf("name_in_group", "name_in_group_tv", "pushname_in_group", "pushname_in_group_tv")

        /** What a row of [type] (`_text`, `_image`) is, or null for one that's no message. */
        fun kindOf(type: String): WhatsAppKind? = when {
            "call" in type || "divider" in type || "system" in type || "notice" in type -> null
            "text" in type -> WhatsAppKind.Text
            "image" in type || "photo" in type || "album" in type -> WhatsAppKind.Photo
            "video" in type || "gif" in type -> WhatsAppKind.Video
            "voice" in type || "audio" in type || "ptt" in type -> WhatsAppKind.Voice
            "document" in type -> WhatsAppKind.Document
            "sticker" in type -> WhatsAppKind.Sticker
            "location" in type -> WhatsAppKind.Place
            "contact" in type -> WhatsAppKind.Contact
            "poll" in type -> WhatsAppKind.Poll
            "revoked" in type || "deleted" in type -> WhatsAppKind.Deleted
            else -> WhatsAppKind.Other
        }

        private const val SETTLE_MS = 400L
        private const val EVERY_MS = 1_500L

        /** More than a row ever has. */
        private const val MAX_NODES = 120
    }
}
