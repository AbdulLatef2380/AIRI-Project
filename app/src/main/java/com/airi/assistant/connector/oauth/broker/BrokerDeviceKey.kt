package com.airi.assistant.connector.oauth.broker

import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePrivateKey
import java.util.Base64

/**
 * One-time device key for ONE Broker operation. The server HPKE-seals the provider response to
 * [publicKey]; only this key can open it. X25519 alone is not encryption: HPKE (RFC 9180,
 * DHKEM(X25519, HKDF-SHA256) + HKDF-SHA256 + ChaCha20-Poly1305) supplies the AEAD, and the
 * canonical `info` binds the ciphertext to user, provider, connection and operation.
 */
interface BrokerDeviceKey {
    /** Raw 32-byte X25519 public key, base64url without padding. */
    val publicKeyB64Url: String
    /** Plaintext on authentication failure of ANY kind; never throws on bad input. */
    fun open(sealed: ByteArray, info: ByteArray): ByteArray?
    /** Opaque form for the ENCRYPTED pending-operation store only (contains the private key). */
    fun serialize(): String
}

interface BrokerDeviceKeyFactory {
    fun generate(): BrokerDeviceKey
    fun restore(serialized: String): BrokerDeviceKey?
}

/**
 * Tink-backed implementation (NO_PREFIX variant: ciphertext = enc || AEAD ciphertext, the layout
 * the server emits). UNVERIFIED: never compiled or run against the server in this repository
 * slice; interop must be proven with a real server-sealed payload before Box is enabled.
 */
class TinkBrokerDeviceKeyFactory : BrokerDeviceKeyFactory {
    private val registered by lazy { HybridConfig.register() }

    override fun generate(): BrokerDeviceKey {
        registered
        val params = HpkeParameters.builder()
            .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
            .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
            .setAeadId(HpkeParameters.AeadId.CHACHA20_POLY1305)
            .setVariant(HpkeParameters.Variant.NO_PREFIX)
            .build()
        return TinkKey(KeysetHandle.generateNew(params))
    }

    override fun restore(serialized: String): BrokerDeviceKey? = runCatching {
        registered
        val bytes = Base64.getDecoder().decode(serialized)
        TinkKey(TinkProtoKeysetFormat.parseKeyset(bytes, InsecureSecretKeyAccess.get()))
    }.getOrNull()

    private class TinkKey(private val handle: KeysetHandle) : BrokerDeviceKey {
        override val publicKeyB64Url: String = Base64.getUrlEncoder().withoutPadding().encodeToString(
            (handle.primary.key as HpkePrivateKey).publicKey.publicKeyBytes.toByteArray(),
        )

        override fun open(sealed: ByteArray, info: ByteArray): ByteArray? = runCatching {
            handle.getPrimitive(RegistryConfiguration.get(), HybridDecrypt::class.java).decrypt(sealed, info)
        }.getOrNull()

        override fun serialize(): String = Base64.getEncoder().encodeToString(
            TinkProtoKeysetFormat.serializeKeyset(handle, InsecureSecretKeyAccess.get()),
        )

        override fun toString() = "BrokerDeviceKey(<redacted>)"
    }
}
