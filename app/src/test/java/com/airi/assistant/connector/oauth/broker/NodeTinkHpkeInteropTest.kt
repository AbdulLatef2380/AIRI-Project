package com.airi.assistant.connector.oauth.broker

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Base64
import java.util.concurrent.TimeUnit

/** End-to-end wire compatibility check: production Node HPKE -> a real Tink HybridDecrypt key. */
class NodeTinkHpkeInteropTest {
    @Test
    fun production_node_ciphertext_opens_with_tink_and_is_bound_to_context() {
        val repositoryRoot = findRepositoryRoot()
        val deviceKey = try {
            TinkBrokerDeviceKeyFactory().generate()
        } catch (failure: Throwable) {
            fail("Could not generate real Tink HPKE device key: ${failure.javaClass.simpleName}: ${failure.message}")
            return
        }

        val context = Context(
            kind = "refresh",
            uid = "interop-user",
            serverProjectId = "interop-project",
            provider = "box",
            connectionId = "box-connection",
            operationId = "123e4567-e89b-42d3-a456-426614174000",
            fingerprint = "ab12cd34",
        )
        val plaintext = "{\"access_token\":\"interop-known-value\",\"expires_in\":3600}"
        val jsonInput = JSONObject().apply {
            put("publicKeyB64Url", deviceKey.publicKeyB64Url)
            put("context", context.toJson())
            put("plaintext", plaintext)
        }.toString()

        val command = """
            const fs = require('node:fs');
            const root = process.argv[1];
            const input = JSON.parse(fs.readFileSync(0, 'utf8'));
            const canonical = require(root + '/functions/broker/canonical.js');
            const hpke = require(root + '/functions/broker/hpke.js');
            const publicKey = Buffer.from(input.publicKeyB64Url, 'base64url');
            const info = canonical.sealInfo(input.context);
            const sealed = hpke.seal(publicKey, info, Buffer.from(input.plaintext, 'utf8'));
            process.stdout.write(sealed.toString('base64url'));
        """.trimIndent()

        val process = try {
            ProcessBuilder("node", "-e", command, repositoryRoot.toString())
                .directory(repositoryRoot.toFile())
                .redirectErrorStream(true)
                .start()
        } catch (failure: IOException) {
            fail("Node.js is required for this interop test but could not be started: ${failure.message}")
            return
        }

        try {
            process.outputStream.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.write(jsonInput)
                writer.newLine()
            }
            val completed = process.waitFor(NODE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                fail("Node HPKE child process exceeded ${NODE_TIMEOUT_SECONDS}s timeout")
            }
            val childOutput = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }.trim()
            if (process.exitValue() != 0) {
                fail("Node HPKE child exited with code ${process.exitValue()}; output: ${childOutput.take(MAX_DIAGNOSTIC_CHARS)}")
            }
            if (!BASE64URL_CIPHERTEXT.matches(childOutput)) {
                fail("Node HPKE child stdout was not a base64url ciphertext (got ${childOutput.length} characters)")
            }
            val sealed = try {
                Base64.getUrlDecoder().decode(childOutput)
            } catch (failure: IllegalArgumentException) {
                fail("Node HPKE child stdout was not valid base64url ciphertext")
                return
            }
            if (sealed.size < MIN_HPKE_CIPHERTEXT_BYTES) {
                fail("Node HPKE child stdout decoded to an undersized ciphertext (${sealed.size} bytes)")
            }

            val correctInfo = BrokerCanonical.sealInfo(
                context.kind, context.uid, context.serverProjectId, context.provider,
                context.connectionId, context.operationId, context.fingerprint,
            )
            val opened = deviceKey.open(sealed, correctInfo)
            assertNotNull("Tink must decrypt the ciphertext sealed by production Node HPKE", opened)
            assertArrayEquals(plaintext.toByteArray(StandardCharsets.UTF_8), opened!!)

            val wrongProjectInfo = BrokerCanonical.sealInfo(
                context.kind, context.uid, "different-project", context.provider,
                context.connectionId, context.operationId, context.fingerprint,
            )
            val wrongOperationInfo = BrokerCanonical.sealInfo(
                context.kind, context.uid, context.serverProjectId, context.provider,
                context.connectionId, "different-operation", context.fingerprint,
            )
            assertNullFromOpen("different project", deviceKey.open(sealed, wrongProjectInfo))
            assertNullFromOpen("different operationId", deviceKey.open(sealed, wrongOperationInfo))
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun findRepositoryRoot(): Path {
        val candidates = mutableListOf<Path>()
        System.getenv("GITHUB_WORKSPACE")?.takeIf { it.isNotBlank() }?.let {
            candidates.add(Paths.get(it).toAbsolutePath().normalize())
        }
        var current: Path? = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize()
        while (current != null) {
            candidates.add(current)
            current = current.parent
        }
        return candidates.firstOrNull { Files.isRegularFile(it.resolve("functions/broker/hpke.js")) }
            ?: throw AssertionError("Repository root not found: set GITHUB_WORKSPACE or run tests below a directory containing functions/broker/hpke.js")
    }

    private fun assertNullFromOpen(contextDescription: String, result: ByteArray?) {
        if (result != null) fail("Tink unexpectedly opened ciphertext with $contextDescription info")
    }

    private data class Context(
        val kind: String,
        val uid: String,
        val serverProjectId: String,
        val provider: String,
        val connectionId: String,
        val operationId: String,
        val fingerprint: String,
    ) {
        fun toJson() = JSONObject().apply {
            put("kind", kind)
            put("uid", uid)
            put("serverProjectId", serverProjectId)
            put("provider", provider)
            put("connectionId", connectionId)
            put("operationId", operationId)
            put("fingerprint", fingerprint)
        }
    }

    companion object {
        private const val NODE_TIMEOUT_SECONDS = 30L
        private const val MAX_DIAGNOSTIC_CHARS = 300
        private const val MIN_HPKE_CIPHERTEXT_BYTES = 48 // 32-byte enc + 16-byte AEAD tag
        private val BASE64URL_CIPHERTEXT = Regex("[A-Za-z0-9_-]+")
    }
}
