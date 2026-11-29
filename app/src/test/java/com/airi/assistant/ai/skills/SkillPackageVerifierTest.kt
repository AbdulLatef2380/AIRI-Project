package com.airi.assistant.ai.skills

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class SkillPackageVerifierTest {

    private val body = """{"id":"custom_demo","name":"Demo","version":"1.2.0","tools":[{"b":1,"a":"x"}],"note":"مرحبا\t"}"""

    /** Same manifest, different key order and whitespace. */
    private val reordered = """{ "note": "مرحبا\t", "tools": [ {"a":"x","b":1} ], "version":"1.2.0", "name":"Demo", "id":"custom_demo" }"""

    private fun withField(json: String, key: String, value: String): String =
        JSONObject(json).put(key, value).toString()

    @Test
    fun checksumDeclaredInsideTheManifestVerifies() {
        // The old implementation hashed the raw text, which includes the checksum itself: impossible.
        val checksum = SkillPackageVerifier.computeChecksum(body)
        val published = withField(body, "checksum", checksum)
        assertTrue(SkillPackageVerifier.verifyChecksum(published, checksum))
    }

    @Test
    fun checksumIsIndependentOfKeyOrderAndWhitespace() {
        assertEquals(SkillPackageVerifier.computeChecksum(body), SkillPackageVerifier.computeChecksum(reordered))
    }

    @Test
    fun checksumIgnoresSignatureAndChecksumFields() {
        val base = SkillPackageVerifier.computeChecksum(body)
        val decorated = withField(withField(body, "signature", "AAAA"), "checksum", "deadbeef")
        assertEquals(base, SkillPackageVerifier.computeChecksum(decorated))
    }

    @Test
    fun changingOneCharacterBreaksTheChecksum() {
        val checksum = SkillPackageVerifier.computeChecksum(body)
        val tampered = body.replace("Demo", "Demp")
        assertFalse(SkillPackageVerifier.verifyChecksum(withField(tampered, "checksum", checksum), checksum))
    }

    @Test
    fun missingFieldBreaksTheChecksum() {
        val checksum = SkillPackageVerifier.computeChecksum(body)
        val without = JSONObject(body).apply { remove("note") }.toString()
        assertFalse(SkillPackageVerifier.verifyChecksum(without, checksum))
    }

    @Test
    fun blankChecksumIsNotAFailure() {
        assertTrue(SkillPackageVerifier.verifyChecksum(body, null))
        assertTrue(SkillPackageVerifier.verifyChecksum(body, "  "))
    }

    @Test
    fun ed25519SignatureVerifiesAgainstPinnedKeyOnly() {
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val raw = pair.public.encoded.takeLast(32).toByteArray() // strip the X.509 prefix
        val message = SkillPackageVerifier.canonicalBytes(body)!!
        val sig = Signature.getInstance("Ed25519").run {
            initSign(pair.private); update(message); sign()
        }
        val sigB64 = Base64.getEncoder().encodeToString(sig)

        assertEquals(SkillPackageVerifier.SignatureResult.Valid,
            SkillPackageVerifier.verifySignature(withField(body, "signature", sigB64), sigB64, listOf(raw)))

        val tampered = body.replace("1.2.0", "9.9.9")
        assertEquals(SkillPackageVerifier.SignatureResult.Invalid,
            SkillPackageVerifier.verifySignature(tampered, sigB64, listOf(raw)))

        val otherKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().public.encoded.takeLast(32).toByteArray()
        assertEquals(SkillPackageVerifier.SignatureResult.Invalid,
            SkillPackageVerifier.verifySignature(body, sigB64, listOf(otherKey)))
    }

    @Test
    fun noPinnedKeysMeansUnverifiableNotTrusted() {
        val r = SkillPackageVerifier.verifySignature(body, "AAAA", emptyList())
        assertTrue(r is SkillPackageVerifier.SignatureResult.Unverifiable)
    }

    @Test
    fun versionCompatibilityComparesNumerically() {
        assertEquals(SkillPackageVerifier.VersionCompatResult.Compatible,
            SkillPackageVerifier.checkVersionCompatibility("1.2.0", runningVersion = "1.10.0"))
        assertTrue(SkillPackageVerifier.checkVersionCompatibility("2.0.0", runningVersion = "1.9.9")
            is SkillPackageVerifier.VersionCompatResult.Incompatible)
    }
}
