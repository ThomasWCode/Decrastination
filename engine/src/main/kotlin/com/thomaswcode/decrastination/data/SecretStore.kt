package com.thomaswcode.decrastination.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/** The credentials and keys the app holds. Their values are never logged, shown or exported. */
enum class Secret {
    PowerPlannerUsername,
    PowerPlannerPassword,

    /** The web API's session for the account, reused until it stops working. */
    PowerPlannerSession,
    PowerPlannerAccountId,
    GmailAddress,
    GmailAppPassword,
    AnthropicApiKey,

    /** Historical key name (Q17, D-171). Keep it when rewriting an older secrets file. No current feature reads its value. */
    TotpSecret,

    /** What this phone shows the server it's paired with (docs/spec/sync.md §Pairing). */
    DeviceToken,

    /** The 64 digits WhatsApp's end-to-end encrypted backup is opened with (D-180). */
    WhatsAppKey,
    ;

    companion object {
        /** What a Power Planner sign-in left: it goes with the login, or a new one would never be tried and a cleared one would go on working. */
        val POWER_PLANNER_SESSION = listOf(PowerPlannerSession, PowerPlannerAccountId)
    }
}

/** Encrypts the secrets file. The real one keeps its key in the Android Keystore. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/**
 * The secrets, encrypted as one file under a key that never leaves the Android Keystore. It
 * replaces EncryptedSharedPreferences (planned, now deprecated) with the same idea and no
 * dependency. A file that can't be decrypted (the key lost with a reinstall) reads as empty, and
 * the setup checklist shows which credentials need entering again; it's set aside first, so the
 * next save can't overwrite it, and [problem] says so (IMP-P1-003): told apart from none saved.
 */
class SecretStore(
    private val file: File,
    private val cipher: SecretCipher,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Between tries to decrypt: the keystore can fail for a moment. */
    private val retryWaitMs: Long = RETRY_WAIT_MS,
    /** What's written, as it's written, sealed: the server keeps a copy where its database's backups reach. */
    private val saved: (ByteArray) -> Unit = {},
) {
    private val mutex = Mutex()

    /** Why the secrets couldn't be read at start, and where they were set aside; null if they could. */
    var problem: JsonStore.Unreadable? = null
        private set

    private val _values = MutableStateFlow(load())

    /** Which secrets are set, for the setup checklist. Never the values. */
    private val _present = MutableStateFlow(_values.value.keys)
    val present: StateFlow<Set<Secret>> = _present.asStateFlow()

    operator fun get(secret: Secret): String? = _values.value[secret]

    fun has(secret: Secret): Boolean = !_values.value[secret].isNullOrEmpty()

    /**
     * Sets (or, with null or blank, removes) each of [values]. The write and the values' change are one
     * section a cancel can't split, as a store's update is ([JsonStore.update]).
     */
    suspend fun put(values: Map<Secret, String?>) = mutex.withLock {
        val next = _values.value.toMutableMap()
        for ((key, value) in values) {
            if (value.isNullOrBlank()) next.remove(key) else next[key] = value
        }
        if (next != _values.value) {
            withContext(NonCancellable + Dispatchers.IO) {
                write(next)
                _values.value = next
                _present.value = next.keys
            }
        }
    }

    suspend fun put(secret: Secret, value: String?) = put(mapOf(secret to value))

    private fun load(): Map<Secret, String> {
        if (!file.exists()) return emptyMap()
        // Tried again, briefly: the keystore can fail for a moment.
        var tries = 0
        while (true) {
            val read = runCatching {
                val plain = cipher.decrypt(file.readBytes()).decodeToString()
                JsonStore.json.decodeFromString(serializer, plain)
                    .mapNotNull { (key, value) -> Secret.entries.firstOrNull { it.name == key }?.let { it to value } }
                    .toMap()
            }
            read.getOrNull()?.let { return it }
            if (++tries >= DECRYPT_TRIES) break
            Thread.sleep(retryWaitMs)
        }
        // Left where it is: a failure that passes (the keystore back) reads it again at the next start,
        // with nothing lost. A copy is kept beside it, once, and each start that finds it says so:
        // till it's on record, which counts it once, and not after you've seen it
        // ([RuntimeState.withUnreadable]).
        val aside = JsonStore.alreadyAside(file) ?: JsonStore.setAside(file, clock())
        problem = JsonStore.Unreadable(file.name, aside?.name, kept = false, at = clock())
        return emptyMap()
    }

    private fun write(values: Map<Secret, String>) {
        val plain = JsonStore.json.encodeToString(serializer, values.mapKeys { it.key.name })
        val dir = requireNotNull(file.absoluteFile.parentFile)
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        val sealed = cipher.encrypt(plain.encodeToByteArray())
        tmp.writeBytes(sealed)
        // As the stores are written: a replace refused for a moment (Windows) tried a few times more.
        JsonStore.moveOver(tmp, file)
        saved(sealed)
    }

    private companion object {
        val serializer = MapSerializer(String.serializer(), String.serializer())
        const val DECRYPT_TRIES = 3
        const val RETRY_WAIT_MS = 200L
    }
}
