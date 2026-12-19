package com.thomaswcode.decrastination.messages

import com.thomaswcode.decrastination.core.DayMark
import com.thomaswcode.decrastination.core.HeardMessage
import com.thomaswcode.decrastination.core.WhatsAppChat
import com.thomaswcode.decrastination.core.WhatsAppMessage
import com.thomaswcode.decrastination.net.Http
import com.thomaswcode.decrastination.net.HttpResponse
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.Replica
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What the server holds of WhatsApp: how many messages from a backup, their digest ([mark], [com.thomaswcode.decrastination.core.WhatsAppDays.whole]), the [newest] one's time,
 * and how many heard live since ([heard]).
 */
@Serializable
data class MessagesHeld(val count: Int = 0, val mark: String = "", val newest: Long? = null, val heard: Int = 0)

/**
 * A day's messages, all of them: what the server holds of the day after. Empty, a day gone. With [more], the rest of a day too long to
 * go at once, beside what was sent of it just before.
 */
@Serializable
data class MessageDay(val day: Long, val messages: List<WhatsAppMessage> = emptyList(), val more: Boolean = false)

/** The chats and the people of a backup by name, in place of those before. */
@Serializable
data class MessageNames(val chats: List<WhatsAppChat>, val people: Map<String, String>)

/** A backup all sent: its newest message's time, and when it was written, so what was heard live that it stands for goes. */
@Serializable
data class BackupThrough(val newest: Long, val at: Long)

/** Part of a backup: some days, and with the last of them the names and how far it stands. */
@Serializable
data class MessageBatch(val days: List<MessageDay> = emptyList(), val names: MessageNames? = null, val through: BackupThrough? = null)

/** What the live readers heard. */
@Serializable
data class HeardBatch(val messages: List<HeardMessage>)

/** The messages' own way to the server (docs/spec/messages.md §On the way): never a command, as those are kept and copied off the box. */
class MessagesWire(private val http: Http, private val server: () -> String, private val token: () -> String?) {
    /** Whether this phone is paired with a server to send to. */
    val paired: Boolean get() = token() != null

    /** What it holds. */
    fun held(): MessagesHeld = json.decodeFromString(MessagesHeld.serializer(), asked(http.get("${server()}/api/messages", headers())))

    /** Each day it holds, by its digest. */
    fun days(): List<DayMark> = json.decodeFromString(ListSerializer(DayMark.serializer()), asked(http.get("${server()}/api/messages/days", headers())))

    fun send(batch: MessageBatch, merge: Boolean = false): MessagesHeld =
        post(if (merge) "merge" else "days", json.encodeToString(MessageBatch.serializer(), batch))

    fun heard(messages: List<HeardMessage>): MessagesHeld = post("heard", json.encodeToString(HeardBatch.serializer(), HeardBatch(messages)))

    /** All of it let go, at your word on the phone. */
    fun clear(): MessagesHeld = post("clear", "{}")

    private fun post(route: String, body: String): MessagesHeld = json.decodeFromString(MessagesHeld.serializer(), asked(http.post("${server()}/api/messages/$route", headers() + ("Content-Type" to "application/json"), body)))

    private fun headers() = mapOf("Authorization" to "Bearer ${token()}", Protocol.HEADER to Protocol.VERSION.toString())

    private fun asked(answer: HttpResponse): String = when {
        answer.ok -> answer.body
        answer.code == 404 -> throw Refused("The server is behind this app: it can't hold WhatsApp's messages yet")
        answer.code == 401 -> throw Refused("The server doesn't know this phone: pair it again")
        // Asleep (Q211): what wasn't sent stays to be sent once it's woken.
        answer.code == 503 -> throw Refused(Replica.ASLEEP)
        else -> throw Refused("The server said no (${answer.code})")
    }

    /** The server answered, and it was no. */
    class Refused(val why: String) : IOException(why)

    companion object {
        /** The most the server takes at once, in bytes. */
        const val MAX_BYTES = 16 * 1024 * 1024L

        /** The most sent at once, by [room]: well inside it. */
        const val ROOM = MAX_BYTES / 2

        /** The most a message of these [texts] can come to on the way: a character is six bytes at worst, and its fields' names a few hundred. */
        fun room(vararg texts: String): Long = 400L + 6L * texts.sumOf { it.length }

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
