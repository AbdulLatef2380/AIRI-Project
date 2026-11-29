package com.airi.assistant.security.prefs

import com.google.crypto.tink.Aead
import com.google.crypto.tink.DeterministicAead
import java.nio.ByteBuffer

/**
 * Audit 2.2: Tink-based replacement for the deprecated androidx.security-crypto
 * EncryptedSharedPreferences. Pure crypto/serialization, no Android storage, so it is unit-testable
 * on the JVM with in-memory keysets.
 *
 *  - Keys are encrypted deterministically (AES-SIV) so lookups work; the file name is the
 *    associated data, so entries cannot be moved between files.
 *  - Values are AES-GCM encrypted with the *encrypted key* as associated data, so a value cannot be
 *    swapped between keys. A one-byte type tag preserves SharedPreferences types.
 */
class TinkPrefsCodec(
    private val keyCipher: DeterministicAead,
    private val valueCipher: Aead,
    private val fileName: String,
) {
    enum class Type(val tag: Byte) { STRING(1), STRING_SET(2), INT(3), LONG(4), FLOAT(5), BOOLEAN(6) }

    fun encryptKey(key: String): String =
        b64(keyCipher.encryptDeterministically(key.toByteArray(Charsets.UTF_8), fileName.toByteArray(Charsets.UTF_8)))

    fun decryptKey(encrypted: String): String =
        String(keyCipher.decryptDeterministically(unb64(encrypted), fileName.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)

    fun encryptValue(encryptedKey: String, value: Any): String {
        val (type, payload) = when (value) {
            is String -> Type.STRING to value.toByteArray(Charsets.UTF_8)
            is Int -> Type.INT to ByteBuffer.allocate(4).putInt(value).array()
            is Long -> Type.LONG to ByteBuffer.allocate(8).putLong(value).array()
            is Float -> Type.FLOAT to ByteBuffer.allocate(4).putFloat(value).array()
            is Boolean -> Type.BOOLEAN to byteArrayOf(if (value) 1 else 0)
            is Set<*> -> Type.STRING_SET to encodeSet(value.map { it as String })
            else -> throw IllegalArgumentException("Unsupported preference type: ${value.javaClass.name}")
        }
        val plain = ByteArray(payload.size + 1).also { it[0] = type.tag; payload.copyInto(it, 1) }
        return b64(valueCipher.encrypt(plain, encryptedKey.toByteArray(Charsets.UTF_8)))
    }

    /** Returns the typed value (String, Int, Long, Float, Boolean or Set<String>). */
    fun decryptValue(encryptedKey: String, encryptedValue: String): Any {
        val plain = valueCipher.decrypt(unb64(encryptedValue), encryptedKey.toByteArray(Charsets.UTF_8))
        require(plain.isNotEmpty()) { "empty plaintext" }
        val payload = plain.copyOfRange(1, plain.size)
        return when (plain[0]) {
            Type.STRING.tag -> String(payload, Charsets.UTF_8)
            Type.INT.tag -> ByteBuffer.wrap(payload).int
            Type.LONG.tag -> ByteBuffer.wrap(payload).long
            Type.FLOAT.tag -> ByteBuffer.wrap(payload).float
            Type.BOOLEAN.tag -> payload[0].toInt() != 0
            Type.STRING_SET.tag -> decodeSet(payload)
            else -> throw IllegalArgumentException("Unknown type tag ${plain[0]}")
        }
    }

    private fun encodeSet(items: List<String>): ByteArray {
        val parts = items.map { it.toByteArray(Charsets.UTF_8) }
        val out = ByteBuffer.allocate(4 + parts.sumOf { 4 + it.size })
        out.putInt(parts.size)
        parts.forEach { out.putInt(it.size); out.put(it) }
        return out.array()
    }

    private fun decodeSet(bytes: ByteArray): Set<String> {
        val buf = ByteBuffer.wrap(bytes)
        val count = buf.int
        require(count in 0..100_000) { "bad set size" }
        val result = LinkedHashSet<String>(count)
        repeat(count) {
            val len = buf.int
            require(len in 0..buf.remaining()) { "bad item size" }
            val item = ByteArray(len).also { buf.get(it) }
            result.add(String(item, Charsets.UTF_8))
        }
        return result
    }

    private fun b64(bytes: ByteArray): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = java.util.Base64.getUrlDecoder().decode(text)
}
