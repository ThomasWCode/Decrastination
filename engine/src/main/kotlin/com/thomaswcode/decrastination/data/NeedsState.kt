package com.thomaswcode.decrastination.data

import com.thomaswcode.decrastination.core.MailDate
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.PcSeen
import kotlinx.serialization.Serializable

/**
 * What's waiting on you (docs/spec/needs.md, D-178), `needs.json`: one [Need] for each conversation, open or lately closed;
 * which conversations a reading has judged, each by the messages it then held ([judged], key to version), so none is read twice
 * as it is; the dates a reading found in them ([dates], D-198); how each place was last read; and whether the PC's worker is there (D-177). The server's to make: it reads the mail
 * and runs the readings, and the phone takes it as it pulls. [com.thomaswcode.decrastination.needs.Needs] alone writes it. In
 * no backup, as the mail gives it back; no reset clears it.
 */
@Serializable
data class NeedsState(
    val needs: List<Need> = emptyList(),
    val judged: Map<String, String> = emptyMap(),
    val gmail: PlaceRead = PlaceRead(),
    val school: PlaceRead = PlaceRead(),
    val pc: PcSeen = PcSeen(),
    /** How WhatsApp's chats were last read for what needs you (D-183). */
    val chats: PlaceRead = PlaceRead(),
    /** The dates found in your mail that nobody's waiting on you for (D-198), the soonest first: the morning's look round's to weigh. */
    val dates: List<MailDate> = emptyList(),
    /** The shape this is in ([Migration]): raised with each change of it, a migration bringing older files to it. */
    val version: Int = 3,
)

/**
 * How a place was last read: when ([readAt], moved on only with something else, or once an hour, so a read that finds nothing
 * new writes nothing), what went wrong ([note]), and, for the school's mail, since when a read has been waiting for the PC
 * ([askedAt]).
 */
@Serializable
data class PlaceRead(val readAt: Long? = null, val note: String? = null, val askedAt: Long? = null)
