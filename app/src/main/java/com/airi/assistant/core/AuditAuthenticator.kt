package com.airi.assistant.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/** HMAC provider for tamper-evident audit frames; production uses a non-exportable Android Keystore key. */
interface AuditAuthenticator {
    val version: String
    fun authenticate(canonicalFrame: String): String
}

/** Deterministic unkeyed fallback intended for JVM unit tests only. */
object Sha256AuditAuthenticator : AuditAuthenticator {
    override val version = "unkeyed-sha256-test-v1"
    override fun authenticate(canonicalFrame: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(canonicalFrame.toByteArray(Charsets.UTF_8)).toHex()
}

class AndroidKeystoreAuditAuthenticator(
    private val alias: String = "airi_execution_audit_hmac_v1",
) : AuditAuthenticator {
    override val version = "android-keystore-hmac-sha256-v1"

    override fun authenticate(canonicalFrame: String): String {
        val key = key()
        return Mac.getInstance("HmacSHA256").run {
            init(key)
            doFinal(canonicalFrame.toByteArray(Charsets.UTF_8)).toHex()
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build(),
        )
        return generator.generateKey()
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
