package com.airi.assistant.connector.api

import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * T31 — Certificate-pinning infrastructure for LLM API endpoints. STATUS: DISABLED (audit 2.1).
 *
 * Nothing in this file is active while [PINNING_ENABLED] is false: OkHttp only applies standard
 * platform TLS validation. The values below were NOT verified against the live production chains
 * of the providers, and several comments that used to describe expiry dates and intermediates
 * (for example a Let's Encrypt R3 pin for openrouter.ai, or a Gemini pin "expiring 2026-12")
 * were unverified and are removed. Do not turn pinning on from these values.
 *
 * To enable it safely:
 *  1. Re-derive every pin from a live connection (SPKI SHA-256):
 *       openssl s_client -connect <host>:443 </dev/null | openssl x509 -pubkey -noout \
 *         | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64
 *  2. Prefer `network_security_config.xml` with `<pin-set expiration="...">` and a backup key, so an
 *     expired pin set fails open to normal validation instead of locking users out.
 *  3. Do not pin Let's Encrypt intermediates: they rotate. Pin a stable root/backup key.
 *  4. Add a CI job that checks the live chains against these pins before each release.
 *  5. Route every cloud call through one OkHttp client (RemoteModelExecutor still uses
 *     HttpURLConnection and would bypass any pinning).
 */
object LlmCertPins {

    /**
     * Pinning stays disabled until every pin is verified against the current
     * production certificate chain and exercised on supported Android versions.
     * OkHttp still enforces standard platform TLS validation while it is off.
     */
    const val PINNING_ENABLED = false

    // ── OpenAI (api.openai.com) ───────────────────────────────────────────────
    // Unverified values: see the status note above.
    private const val OPENAI_PIN_PRIMARY = "sha256/DiQYz/e/WEFVBW+LBMaLyoChJcO/5DAkE7m3S3D1h8k="
    private const val OPENAI_PIN_BACKUP  = "sha256/r/mIkG3eEpVdm+u/ko/cwxzOMo1bk4TyHIlByibiA5E="

    // ── Anthropic (api.anthropic.com) ─────────────────────────────────────────
    // Unverified values: see the status note above.
    private const val ANTHROPIC_PIN_PRIMARY = "sha256/++MBgDH5WGvL9Bcn5Be30cRcL0f5O+NyoXuWtQdX1aI="
    private const val ANTHROPIC_PIN_BACKUP  = "sha256/f0KW/FtqTjs108NpYj42SrGvOB2PpxIVM8nWxjPqJGE="

    // ── Google Gemini (generativelanguage.googleapis.com) ─────────────────────
    // Unverified values: see the status note above.
    private const val GEMINI_PIN_PRIMARY = "sha256/zCTnfLwLKbS9S2sbp+uFz4KZOocFvXxkV06Ce9O5M2w="
    private const val GEMINI_PIN_BACKUP  = "sha256/hxqRlPTu1bMS/0DITB1SSu0vd4u/8l8TjPgfaAp63Vg="

    // ── OpenRouter (openrouter.ai) ────────────────────────────────────────────
    // Unverified values: see the status note above (Let's Encrypt intermediates rotate; do not pin them).
    private const val OPENROUTER_PIN_PRIMARY = "sha256/jQJTbIh0grw0/1TkHSumWb+Fs0Ggogr621gT3PvPKG0="
    private const val OPENROUTER_PIN_BACKUP  = "sha256/C5+lpZ7tcVwmwQIMcRtPbsQtWLABXhQzejna0wHFr8M="

    /**
     * Pinner covering all LLM API domains.
     * Only referenced when [PINNING_ENABLED] is true.
     */
    private val pinner: CertificatePinner by lazy {
        CertificatePinner.Builder()
            .add("api.openai.com",                    OPENAI_PIN_PRIMARY,    OPENAI_PIN_BACKUP)
            .add("api.anthropic.com",                 ANTHROPIC_PIN_PRIMARY, ANTHROPIC_PIN_BACKUP)
            .add("generativelanguage.googleapis.com", GEMINI_PIN_PRIMARY,    GEMINI_PIN_BACKUP)
            .add("openrouter.ai",                     OPENROUTER_PIN_PRIMARY, OPENROUTER_PIN_BACKUP)
            .build()
    }

    /**
     * Exposes pins for inspection by SecurityScannerScreen.
     * Value = list of [sha256/...] pin strings for each host.
     */
    val pins: Map<String, List<String>> = mapOf(
        "api.openai.com"                    to listOf(OPENAI_PIN_PRIMARY, OPENAI_PIN_BACKUP),
        "api.anthropic.com"                 to listOf(ANTHROPIC_PIN_PRIMARY, ANTHROPIC_PIN_BACKUP),
        "generativelanguage.googleapis.com" to listOf(GEMINI_PIN_PRIMARY, GEMINI_PIN_BACKUP),
        "openrouter.ai"                     to listOf(OPENROUTER_PIN_PRIMARY, OPENROUTER_PIN_BACKUP)
    )

    /**
     * Build an [OkHttpClient] with optional certificate pinning and the given timeouts.
     *
     * Pinning is applied only when [PINNING_ENABLED] is true. While [PINNING_ENABLED]
     * is false the returned client uses the system trust store (normal TLS verification).
     *
     * Callers may customize further via the [customize] block (e.g. to override timeouts).
     */
    fun pinnedClient(customize: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)

        if (PINNING_ENABLED) {
            builder.certificatePinner(pinner)
        }

        builder.addNetworkInterceptor(com.airi.assistant.net.CredentialRedirectGuard)
        return builder.apply(customize).build()
    }
}
