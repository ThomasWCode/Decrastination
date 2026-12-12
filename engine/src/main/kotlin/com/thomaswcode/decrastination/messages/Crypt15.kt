package com.thomaswcode.decrastination.messages

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Why a backup couldn't be read, in words for Settings. */
class BackupUnreadable(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * WhatsApp's end-to-end encrypted backup file, `.crypt15`, opened with its 64-digit key (docs/spec/messages.md §The backup): a length
 * byte, a `1` where the file says which features it has, a protobuf whose field 3 holds the IV, the AES-GCM ciphertext with its tag,
 * and an MD5 of all before it. Inside, deflated, is what was backed up. WhatsApp publishes none of this: it's as its files hold it.
 */
object Crypt15 {
    private const val KEY_BYTES = 32
    private const val MD5_BYTES = 16
    private const val TAG_BITS = 128
    private val DIGITS = Regex("[0-9a-fA-F]{64}")

    /** [typed], a key as you'd enter it, spaces and all, or null where it isn't 64 hexadecimal digits. */
    fun key(typed: String): String? = typed.filterNot { it.isWhitespace() || it == '-' }.takeIf(DIGITS::matches)?.lowercase()

    /** What [file] holds, opened with [key] and inflated onto [out]. Throws [BackupUnreadable]. */
    fun open(file: ByteArray, key: String, out: OutputStream) {
        try {
            val root = ByteArray(KEY_BYTES) { key.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            var at = 0
            val size = file[at++].toInt() and 0xff
            if (file[at] == 1.toByte()) at++
            val iv = Proto(file.copyOfRange(at, at + size)).message(3)?.bytes(1) ?: throw BackupUnreadable("That isn't an end-to-end encrypted backup")
            at += size
            // The last 16 bytes are an MD5 of the rest; a file that ends otherwise ends with the cipher's tag.
            val end = file.size - MD5_BYTES
            val summed = MessageDigest.getInstance("MD5").run { update(file, 0, end); digest() }.contentEquals(file.copyOfRange(end, file.size))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(backupKey(root), "AES"), GCMParameterSpec(TAG_BITS, iv))
            inflate(cipher.doFinal(file, at, (if (summed) end else file.size) - at), out)
        } catch (failed: GeneralSecurityException) {
            throw BackupUnreadable("The key doesn't open WhatsApp's backup", failed)
        } catch (failed: DataFormatException) {
            throw BackupUnreadable("WhatsApp's backup couldn't be read", failed)
        } catch (failed: IndexOutOfBoundsException) {
            throw BackupUnreadable("WhatsApp's backup is cut short", failed)
        }
    }

    fun open(file: ByteArray, key: String): ByteArray = ByteArrayOutputStream(file.size * 2).also { open(file, key, it) }.toByteArray()

    /** The key a backup is sealed with, made from the 64 digits: HMAC-SHA256 under that of the digits with a key of zeros. */
    private fun backupKey(root: ByteArray): ByteArray = hmac(hmac(ByteArray(KEY_BYTES), root), "backup encryption".toByteArray() + 1)

    private fun hmac(key: ByteArray, of: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(of)

    private fun inflate(data: ByteArray, out: OutputStream) {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw DataFormatException("cut short")
                out.write(buffer, 0, n)
            }
        } finally {
            inflater.end()
        }
    }
}

/** A protobuf message read by its fields' numbers, as WhatsApp publishes no schema for what its backups hold. A field of a wire type that isn't one throws [IndexOutOfBoundsException]. */
class Proto(private val from: ByteArray) {
    private val fields = HashMap<Int, MutableList<Any>>()

    init {
        var at = 0
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val b = from[at++].toInt()
                value = value or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
                if (shift > 63) throw IndexOutOfBoundsException("a number too long")
            }
        }
        while (at < from.size) {
            val tag = varint()
            val value: Any = when ((tag and 7).toInt()) {
                0 -> varint()
                1 -> slice(at, 8).also { at += 8 }
                2 -> varint().let { n -> slice(at, n.toInt().takeIf { n in 0..from.size } ?: throw IndexOutOfBoundsException("a field too long")).also { at += n.toInt() } }
                5 -> slice(at, 4).also { at += 4 }
                else -> throw IndexOutOfBoundsException("no such wire type")
            }
            fields.getOrPut((tag ushr 3).toInt()) { mutableListOf() } += value
        }
    }

    private fun slice(at: Int, size: Int): ByteArray {
        if (at + size > from.size) throw IndexOutOfBoundsException("a field cut short")
        return from.copyOfRange(at, at + size)
    }

    /** The fields it holds. */
    val numbers: Set<Int> get() = fields.keys

    fun number(field: Int): Long? = fields[field]?.lastOrNull() as? Long

    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray

    fun text(field: Int): String? = bytes(field)?.decodeToString()

    fun message(field: Int): Proto? = bytes(field)?.let(::Proto)

    fun messages(field: Int): List<Proto> = fields[field].orEmpty().filterIsInstance<ByteArray>().map(::Proto)

    companion object {
        /** The messages of [from] one after another, each with its length before it. */
        fun stream(from: ByteArray): List<Proto> = buildList {
            var at = 0
            while (at < from.size) {
                var size = 0
                var shift = 0
                while (true) {
                    val b = from[at++].toInt()
                    size = size or ((b and 0x7f) shl shift)
                    if (b and 0x80 == 0) break
                    shift += 7
                }
                if (size < 0 || at + size > from.size) throw IndexOutOfBoundsException("a message cut short")
                add(Proto(from.copyOfRange(at, at + size)))
                at += size
            }
        }
    }
}
