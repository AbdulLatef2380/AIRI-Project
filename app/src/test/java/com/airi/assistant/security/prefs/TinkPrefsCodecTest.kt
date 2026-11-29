package com.airi.assistant.security.prefs

import com.google.crypto.tink.Aead
import com.google.crypto.tink.DeterministicAead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AesGcmKeyManager
import com.google.crypto.tink.daead.AesSivKeyManager
import com.google.crypto.tink.daead.DeterministicAeadConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class TinkPrefsCodecTest {
    private lateinit var codec: TinkPrefsCodec

    private fun newCodec(file: String, aead: Aead, daead: DeterministicAead) = TinkPrefsCodec(daead, aead, file)

    private lateinit var aead: Aead
    private lateinit var daead: DeterministicAead

    @Before fun setUp() {
        AeadConfig.register(); DeterministicAeadConfig.register()
        aead = KeysetHandle.generateNew(AesGcmKeyManager.aes256GcmTemplate())
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        daead = KeysetHandle.generateNew(AesSivKeyManager.aes256SivTemplate())
            .getPrimitive(RegistryConfiguration.get(), DeterministicAead::class.java)
        codec = newCodec("store_a", aead, daead)
    }

    private fun roundTrip(key: String, value: Any): Any {
        val k = codec.encryptKey(key)
        return codec.decryptValue(k, codec.encryptValue(k, value))
    }

    @Test fun roundTripsAllTypes() {
        assertEquals("مرحبا 😀 token", roundTrip("k", "مرحبا 😀 token"))
        assertEquals(42, roundTrip("k", 42))
        assertEquals(Long.MAX_VALUE, roundTrip("k", Long.MAX_VALUE))
        assertEquals(1.5f, roundTrip("k", 1.5f))
        assertEquals(true, roundTrip("k", true))
        assertEquals(false, roundTrip("k", false))
        assertEquals(setOf("a", "ب", ""), roundTrip("k", setOf("a", "ب", "")))
        assertEquals(emptySet<String>(), roundTrip("k", emptySet<String>()))
    }

    @Test fun keyEncryptionIsDeterministicAndReversible() {
        assertEquals(codec.encryptKey("github_token"), codec.encryptKey("github_token"))
        assertNotEquals(codec.encryptKey("a"), codec.encryptKey("b"))
        assertEquals("github_token", codec.decryptKey(codec.encryptKey("github_token")))
    }

    @Test fun valueIsBoundToItsKey() {
        val k1 = codec.encryptKey("one")
        val k2 = codec.encryptKey("two")
        val enc = codec.encryptValue(k1, "secret")
        try { codec.decryptValue(k2, enc); fail("value moved to another key must not decrypt") } catch (_: Exception) {}
    }

    @Test fun keyIsBoundToItsFile() {
        val other = newCodec("store_b", aead, daead)
        val enc = codec.encryptKey("x")
        try { other.decryptKey(enc); fail("key from another file must not decrypt") } catch (_: Exception) {}
    }

    @Test fun tamperedCiphertextIsRejected() {
        val k = codec.encryptKey("k")
        val enc = codec.encryptValue(k, "secret")
        val flipped = enc.dropLast(2) + (if (enc.takeLast(2) == "AA") "BB" else "AA")
        try { codec.decryptValue(k, flipped); fail("tampered value must not decrypt") } catch (_: Exception) {}
    }

    @Test fun ciphertextDoesNotContainPlaintext() {
        val k = codec.encryptKey("k")
        assertTrue(!codec.encryptValue(k, "plain-secret-value").contains("plain"))
    }
}
