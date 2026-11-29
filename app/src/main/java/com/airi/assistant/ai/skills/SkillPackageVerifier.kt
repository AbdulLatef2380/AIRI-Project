package com.airi.assistant.ai.skills

import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * SkillPackageVerifier — enforces integrity, version compatibility, and trust
 * checks on every skill manifest before install.
 *
 * Checks performed:
 *  1. SHA-256 checksum verification (when declared in manifest)
 *  2. airi_min_version compatibility against the running app version
 *  3. Ed25519 signature verification against publisher keys pinned in [TrustedPublisherKeys]
 *
 * Integrity format (audit 1.1): the checksum and signature cover the CANONICAL manifest, i.e. the
 * manifest JSON without its own `checksum` and `signature` fields, with object keys sorted
 * recursively and no insignificant whitespace, encoded as UTF-8. Hashing the raw text could never
 * match, because the declared checksum lives inside that same text.
 *
 * This verifier is called by [GitHubSkillImporter] and [MarketplaceRepository]
 * as a pre-install gate. Failures block installation; warnings are advisory.
 */
object SkillPackageVerifier {

    /** Running app version (audit 1.1: was a hard-coded "1.0.0"). */
    internal val AIRI_APP_VERSION: String
        get() = com.airi.assistant.BuildConfig.VERSION_NAME

    data class VerificationResult(
        val passed:   Boolean,
        val errors:   List<String> = emptyList(),
        val warnings: List<String> = emptyList(),
        /** Localized counterparts of [errors], same order (audit 1.8). */
        val errorTexts: List<LocalizedText> = emptyList(),
    )

    sealed class VersionCompatResult {
        object Compatible                       : VersionCompatResult()
        data class Incompatible(val reason: String) : VersionCompatResult()
    }

    // ── Public API ─────────────────────────────────────────────────────────────

    /**
     * Canonical bytes of a manifest: `checksum` and `signature` removed, keys sorted recursively,
     * compact JSON. Returns null when [jsonString] is not a JSON object.
     */
    fun canonicalBytes(jsonString: String): ByteArray? {
        val obj = try { JSONObject(jsonString) } catch (_: Exception) { return null }
        obj.remove("checksum")
        obj.remove("signature")
        return canonicalize(obj).toByteArray(Charsets.UTF_8)
    }

    /**
     * SHA-256 (lowercase hex, 64 chars) of the canonical manifest. Publishers compute this value
     * and place it in the manifest's `checksum` field.
     */
    fun computeChecksum(jsonString: String): String {
        val bytes = canonicalBytes(jsonString) ?: jsonString.toByteArray(Charsets.UTF_8)
        return sha256Hex(bytes)
    }

    /**
     * Verify a manifest against an expected SHA-256 checksum of its canonical form.
     * Returns true when [expectedChecksum] is null/blank (no declared checksum = no failure).
     */
    fun verifyChecksum(jsonString: String, expectedChecksum: String?): Boolean {
        if (expectedChecksum.isNullOrBlank()) return true
        return computeChecksum(jsonString).equals(expectedChecksum.trim(), ignoreCase = true)
    }

    /** Result of checking the manifest `signature` field. */
    sealed class SignatureResult {
        /** Valid Ed25519 signature by a pinned publisher key. */
        data object Valid : SignatureResult()
        /** A pinned key exists but none validates the signature: tampering or wrong publisher. */
        data object Invalid : SignatureResult()
        /** Cannot be decided (no pinned keys, malformed signature, or Ed25519 unavailable). */
        data class Unverifiable(val reason: String) : SignatureResult()
    }

    /**
     * Ed25519 verification of the canonical manifest bytes. [signatureBase64] is the standard
     * Base64 of the 64-byte signature; [publisherKeys] are raw 32-byte Ed25519 public keys.
     */
    fun verifySignature(
        jsonString: String,
        signatureBase64: String,
        publisherKeys: List<ByteArray> = TrustedPublisherKeys.keys,
    ): SignatureResult {
        if (publisherKeys.isEmpty()) return SignatureResult.Unverifiable("no publisher key is pinned in this build")
        val message = canonicalBytes(jsonString)
            ?: return SignatureResult.Unverifiable("manifest is not a JSON object")
        val signature = try {
            Base64.getDecoder().decode(signatureBase64.trim())
        } catch (_: IllegalArgumentException) {
            return SignatureResult.Invalid
        }
        if (signature.size != 64) return SignatureResult.Invalid
        for (rawKey in publisherKeys) {
            if (rawKey.size != 32) continue
            val ok = try {
                val key = KeyFactory.getInstance("Ed25519")
                    .generatePublic(X509EncodedKeySpec(ED25519_X509_PREFIX + rawKey))
                Signature.getInstance("Ed25519").run {
                    initVerify(key)
                    update(message)
                    verify(signature)
                }
            } catch (e: java.security.NoSuchAlgorithmException) {
                return SignatureResult.Unverifiable("Ed25519 is not available on this device")
            } catch (_: Exception) {
                false
            }
            if (ok) return SignatureResult.Valid
        }
        return SignatureResult.Invalid
    }

    /**
     * Check whether [runningVersion] satisfies the skill's [airiMinVersion] requirement.
     */
    fun checkVersionCompatibility(
        airiMinVersion: String,
        runningVersion: String = AIRI_APP_VERSION
    ): VersionCompatResult {
        if (airiMinVersion.isBlank()) return VersionCompatResult.Compatible
        val required = parseVersion(airiMinVersion)
        val running  = parseVersion(runningVersion)
        return if (compareVersions(running, required) >= 0) {
            VersionCompatResult.Compatible
        } else {
            VersionCompatResult.Incompatible(
                "Skill requires AIRI v$airiMinVersion or later, but this build is v$runningVersion. " +
                "Update AIRI to install this skill."
            )
        }
    }

    /**
     * Run the full verification suite on a [manifest] parsed from [jsonString].
     *
     * @param jsonString  The raw skill.json text (used for checksum computation).
     * @param manifest    The already-parsed [SkillManifest].
     * @return            [VerificationResult] with all errors and warnings.
     */
    fun verify(jsonString: String, manifest: SkillManifest): VerificationResult {
        val errors   = mutableListOf<String>()
        val errorTexts = mutableListOf<LocalizedText>()
        val warnings = mutableListOf<String>()
        fun fail(res: Int, text: String) { errors.add(text); errorTexts.add(LocalizedText(res, fallback = text)) }

        // 1. Checksum
        if (!manifest.checksum.isNullOrBlank()) {
            if (!verifyChecksum(jsonString, manifest.checksum)) {
                fail(
                    com.airi.assistant.R.string.verify_err_checksum,
                    "Checksum mismatch — the manifest may have been tampered with or corrupted. " +
                    "Declared: ${manifest.checksum.take(16)}…  " +
                    "Computed (canonical form): ${computeChecksum(jsonString).take(16)}…"
                )
            }
        } else {
            warnings.add(
                "No 'checksum' field declared. Adding a SHA-256 checksum improves tamper detection."
            )
        }

        // 2. AIRI version compatibility
        if (manifest.airiMinVersion.isNotBlank()) {
            when (val compat = checkVersionCompatibility(manifest.airiMinVersion)) {
                is VersionCompatResult.Incompatible -> {
                    errors.add(compat.reason)
                    errorTexts.add(LocalizedText(
                        com.airi.assistant.R.string.verify_err_version,
                        args = listOf(manifest.airiMinVersion, AIRI_APP_VERSION),
                        fallback = compat.reason))
                }
                VersionCompatResult.Compatible      -> Unit
            }
        }

        // 3. Publisher signature (Ed25519, pinned keys). A checksum shipped in the same file proves
        //    transport integrity only; the signature is what ties the manifest to a publisher.
        if (!manifest.signature.isNullOrBlank()) {
            when (val sig = verifySignature(jsonString, manifest.signature)) {
                SignatureResult.Valid -> Unit
                SignatureResult.Invalid -> fail(
                    com.airi.assistant.R.string.verify_err_signature,
                    "Signature verification failed — the manifest was not signed by a trusted AIRI publisher."
                )
                is SignatureResult.Unverifiable -> warnings.add(
                    "Manifest declares a 'signature' but it could not be verified (${sig.reason}). " +
                    "Treat this skill as coming from an unverified publisher."
                )
            }
        } else {
            warnings.add("Manifest is not signed; the publisher's identity cannot be verified.")
        }

        // 4. Freshness warning (updatedAt > 2 years ago)
        if (manifest.updatedAt > 0L) {
            val ageMs = System.currentTimeMillis() - manifest.updatedAt
            val twoYearsMs = 2L * 365 * 24 * 3600 * 1000
            if (ageMs > twoYearsMs) {
                warnings.add("Skill has not been updated in over 2 years — consider checking for a maintained fork.")
            }
        }

        return VerificationResult(
            passed   = errors.isEmpty(),
            errors   = errors,
            warnings = warnings,
            errorTexts = errorTexts,
        )
    }

    // ── Version helpers ────────────────────────────────────────────────────────

    private fun parseVersion(version: String): List<Int> =
        version.trim().substringBefore("-").substringBefore("+")
            .split(".")
            .map { it.trim().toIntOrNull() ?: 0 }

    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val diff = (a.getOrElse(i) { 0 }) - (b.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    // ── Canonical JSON / hashing helpers ───────────────────────────────────────

    private val ED25519_X509_PREFIX = byteArrayOf(
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun canonicalize(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().toList().sorted()
            .joinToString(prefix = "{", postfix = "}", separator = ",") { k ->
                JSONObject.quote(k) + ":" + canonicalize(value.get(k))
            }
        is JSONArray -> (0 until value.length())
            .joinToString(prefix = "[", postfix = "]", separator = ",") { canonicalize(value.get(it)) }
        is String -> JSONObject.quote(value)
        is Boolean -> value.toString()
        else -> value.toString() // numbers
    }
}

/**
 * Ed25519 public keys (raw 32 bytes) of publishers whose signatures AIRI accepts.
 * Empty until a publisher key is pinned here; while empty, signed manifests are reported as
 * "unverified publisher" warnings instead of being trusted.
 */
object TrustedPublisherKeys {
    val keys: List<ByteArray> = emptyList()
}
