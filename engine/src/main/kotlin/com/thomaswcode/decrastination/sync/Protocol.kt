package com.thomaswcode.decrastination.sync

import com.thomaswcode.decrastination.data.Secret
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * What the phone and the server say to each other (docs/spec/sync.md). Every request names [VERSION]
 * in [HEADER]; the server takes its own and the one before, and a client behind that gets a 409 and carries on from
 * what it holds till it's installed (W-16).
 */
object Protocol {
    const val VERSION = 1
    const val HEADER = "X-Protocol"

    /** The phone's time zone, said with each exchange once it's sending commands, as a seed says it in its body. */
    const val ZONE_HEADER = "X-Zone"

    /** The server must be at least this far along before applying a checked batch, even on a full pull. */
    const val MIN_REVISION = "X-Min-Revision"
    const val PREPARED_RESET = "X-Prepared-Reset"
    const val MAX_COMMANDS_BYTES = 32 * 1024 * 1024

    /** A store's text as a hash, as both ends count it. */
    fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** A store's whole text, as its file holds it. */
@Serializable
data class StoreText(val name: String, val version: Int, val text: String)

/** The phone's stores as they are (the server in mirror mode, stage 1): those changed since it last sent them. */
@Serializable
data class SeedBatch(
    /** The phone's time zone, which the server keeps to: a day is the owner's wherever they are. */
    val zone: String,
    /** The phone's build, for the record. */
    val build: String,
    val stores: List<StoreText>,
)

/**
 * What came of a [SeedBatch]: the revision it took, the stores refused, as newer than the server can read, the server's
 * version, and each store it now holds by its hash ([Protocol.hash]), so the phone goes by what's there rather than what it
 * last sent: a server restored to an older copy is sent what it's lost.
 */
@Serializable
data class SeedAnswer(val revision: Long, val refused: List<String> = emptyList(), val server: String = "", val holds: Map<String, String> = emptyMap())

/**
 * The phone's last whole seed (D-141): the server goes over to commands in the transaction that takes it, and keeps its answer
 * under [id], so an answer lost on the way is said again, not asked for by a pull. With it, when the phone last ran each of the
 * jobs at a set time that are the server's from then ([ran], by the server's names: `morning`, `check-in`, `review`), so none
 * is run again for a day the phone's had it.
 */
@Serializable
data class SwitchSeed(val id: String, val seed: SeedBatch, val ran: Map<String, Long> = emptyMap())

/** A store as a pull brings it: its text as JSON. */
@Serializable
data class PulledStore(val name: String, val version: Int, val revision: Long, val json: JsonElement)

/**
 * Every store above the revision asked for, the revision they're as of, and the server's mode: a restore can take it back to
 * mirroring. With them, the stores whose copies a clear or a reset let go of since ([letGo], D-94), each by the revision that let
 * them go, so the phone lets go of its own, once.
 */
@Serializable
data class PulledState(val revision: Long, val stores: List<PulledStore>, val mode: String? = null, val letGo: Map<String, Long> = emptyMap(), val keys: ServiceKeys? = null)

/** Only whether each sign-in is configured. No credential, account name or key fragment crosses here. */
@Serializable
data class ServiceKeys(val claude: Boolean, val powerPlanner: Boolean, val gmail: Boolean) {
    companion object {
        fun of(held: Set<String>, claude: Boolean) = ServiceKeys(
            claude,
            Secret.PowerPlannerUsername.name in held && Secret.PowerPlannerPassword.name in held,
            Secret.GmailAddress.name in held && Secret.GmailAppPassword.name in held,
        )
    }
}

/** What a client can ask of the server with no sign-in: its version, the protocol and each store's version. */
@Serializable
data class ServerVersion(val version: String, val protocol: Int, val mode: String, val stores: Map<String, Int>)

/** A phone's claim to be paired: the code the website showed, and what to call it. */
@Serializable
data class DeviceClaim(val code: String, val name: String)

/** A claim that held: the device's id and its token, which is shown this once. */
@Serializable
data class DeviceToken(val id: String, val token: String)

/** A device, as the website lists it: a phone, or the PC's worker ([kind], `phone` or `worker`, D-177). */
@Serializable
data class DeviceLine(val id: String, val name: String, val createdAt: Long, val lastSeenAt: Long? = null, val kind: String = "phone")

/** The code the website shows, to type into the phone. */
@Serializable
data class PairingCode(val code: String, val expiresAt: Long)

/** This phone's Firebase Installation ID: where Firebase Cloud Messaging reaches it, to tell it of a change it didn't make (W-18). */
@Serializable
data class PushId(val fid: String)
/** What came of a push the server was asked to send this phone at once: whether Firebase took it, and if not, why. */
@Serializable
data class PushTried(val sent: Boolean, val why: String? = null)
