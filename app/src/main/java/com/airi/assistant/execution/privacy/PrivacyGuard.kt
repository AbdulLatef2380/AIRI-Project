package com.airi.assistant.execution.privacy

import com.airi.assistant.ui.generative.GenerativeUiPromptContract
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.PrivacyLevel

/**
 * Sanitizes cloud-bound execution requests and enforces the user's privacy settings.
 *
 * The guard is the final in-process boundary before a cloud backend receives an
 * [ExecutionRequest]. It must be called for every cloud dispatch, and it cleans every
 * text field adapters can serialize: the prompt, system prompt, and conversation history.
 *
 * In [PrivacyLevel.BALANCED], filesystem paths, content URIs, access tokens, private
 * network addresses, coordinates, device identifiers, and accessibility context are
 * replaced with stable markers. Audit metadata contains category names only; it never
 * includes a matched value. [PrivacyLevel.MAXIMUM] and [ExecutionMode.LOCAL_ONLY]
 * block cloud dispatch entirely. [PrivacyLevel.PERFORMANCE] remains an explicit opt-in
 * to send full context.
 */
object PrivacyGuard {

    /** Increment only when the sanitization contract or its classification changes. */
    const val RULE_VERSION = "privacy-guard-v1"

    /**
     * Returns a request safe for a cloud adapter, or a blocking result when cloud use is
     * disallowed. The returned request, rather than the caller's original request, must be
     * passed to every cloud provider.
     */
    fun evaluate(
        request: ExecutionRequest,
        privacyLevel: PrivacyLevel,
        execMode: ExecutionMode
    ): SanitizationResult {
        if (privacyLevel == PrivacyLevel.MAXIMUM || execMode == ExecutionMode.LOCAL_ONLY) {
            return SanitizationResult.Blocked(
                reason = "PrivacyGuard: mode=$execMode privacy=$privacyLevel — cloud calls blocked",
                ruleVersion = RULE_VERSION,
                reasonCode = if (execMode == ExecutionMode.LOCAL_ONLY) "local_only_mode" else "maximum_privacy",
            )
        }

        if (privacyLevel == PrivacyLevel.PERFORMANCE) {
            return SanitizationResult.Allowed(
                sanitized = request,
                strippedItems = emptyList(),
                ruleVersion = RULE_VERSION,
                reasonCode = "performance_opt_in",
            )
        }

        // Text redaction cannot make raw image/file bytes safe. Balanced
        // privacy therefore fails closed for native attachments; callers may
        // still use extracted text or explicitly opt into PERFORMANCE.
        if (request.imageParts.isNotEmpty() || request.inlineDataParts.isNotEmpty()) {
            return SanitizationResult.Blocked(
                reason = "PrivacyGuard: raw attachments require explicit performance privacy opt-in",
                ruleVersion = RULE_VERSION,
                reasonCode = "raw_attachment_opt_in_required",
            )
        }

        val stripped = mutableListOf<String>()
        val prompt = sanitizeText(request.prompt, stripped).limitTo(
            MAX_CLOUD_PROMPT_CHARS,
            category = "prompt_truncated",
            stripped = stripped
        )
        val systemPrompt = limitSystemPrompt(sanitizeText(request.systemPrompt, stripped), stripped)
        val history = sanitizeHistory(request.conversationHistory, stripped)

        return SanitizationResult.Allowed(
            sanitized = request.copy(
                prompt = prompt,
                systemPrompt = systemPrompt,
                conversationHistory = history
            ),
            strippedItems = stripped,
            ruleVersion = RULE_VERSION,
            reasonCode = if (stripped.isEmpty()) "balanced_no_redaction" else "balanced_redacted",
        )
    }

    /**
     * Produces a compact, user-visible execution-trace summary without retaining
     * credentials, bearer headers, cookies, passwords, filesystem locations, or
     * other context categories handled by this guard. It never exposes the
     * stripped values themselves.
     */
    fun redactForTrace(value: String, maximumChars: Int = 240): String {
        val stripped = mutableListOf<String>()
        return sanitizeText(value, stripped)
            .replaceTracked(TRACE_SECRET_REGEX, "[SECRET_REDACTED]", "trace_secret", stripped)
            .limitTo(maximumChars.coerceIn(1, 1_000), "trace_truncated", stripped)
    }

    /**
     * Storage boundary for text that is larger than a trace preview. It redacts first and only then
     * applies the caller's bound, so a secret can never be written merely because it occurs after a
     * preview limit. The returned text is suitable for local files and metadata, not for cloud calls.
     */
    fun redactForStorage(value: String, maximumChars: Int): String {
        require(maximumChars > 0) { "maximumChars must be positive" }
        // A lower-case ASCII word cannot match any storage redaction rule: all
        // rules require whitespace, digits, punctuation, a tagged delimiter,
        // or an upper-case credential identifier. Avoid repeatedly scanning
        // large opaque text artifacts with every regex while retaining the
        // full redaction pipeline for every input that can contain a match.
        if (value.isNotEmpty() && value.all { it in 'a'..'z' }) return value
        val stripped = mutableListOf<String>()
        return sanitizeText(value, stripped)
            .replaceTracked(TRACE_SECRET_REGEX, "[SECRET_REDACTED]", "trace_secret", stripped)
            .replaceTracked(USER_SECRET_BLOCK_REGEX, "[USER_SECRET_REDACTED]", "user_secret", stripped)
            .limitTo(maximumChars, "storage_truncated", stripped)
    }

    /** Redacts map values before a tool/model/provider payload crosses a storage boundary. */
    fun redactMap(values: Map<String, String>, maximumValueChars: Int = 1_000): Map<String, String> =
        values.mapValues { (key, value) -> redactTraceField(key, redactForStorage(value, maximumValueChars)) }

    /** Redacts trace payload values whose field name itself is sensitive. */
    fun redactTraceField(fieldName: String, value: String): String =
        if (TRACE_SECRET_FIELD_REGEX.containsMatchIn(fieldName)) "[SECRET_REDACTED]"
        else redactForTrace(value)

    /**
     * Bounds the system prompt without cutting the GenUI contract: it is static application
     * text near the end of the prompt, so plain truncation removed it from cloud requests.
     */
    private fun limitSystemPrompt(value: String, stripped: MutableList<String>): String {
        if (value.length <= MAX_CLOUD_SYSTEM_CHARS) return value
        val start = value.lastIndexOf(GenerativeUiPromptContract.CONTRACT_OPEN)
        val close = if (start < 0) -1 else value.indexOf(GenerativeUiPromptContract.CONTRACT_CLOSE, start)
        val end = close + GenerativeUiPromptContract.CONTRACT_CLOSE.length
        if (close < 0 || end - start > MAX_UI_CONTRACT_CHARS) {
            return value.limitTo(MAX_CLOUD_SYSTEM_CHARS, "system_prompt_truncated", stripped)
        }
        val rest = value.removeRange(start, end)
            .limitTo(MAX_CLOUD_SYSTEM_CHARS, "system_prompt_truncated", stripped)
        return rest + "\n\n" + value.substring(start, end)
    }

    private fun sanitizeHistory(
        history: List<ExecutionRequest.ConversationTurn>,
        stripped: MutableList<String>
    ): List<ExecutionRequest.ConversationTurn> {
        var remaining = MAX_CLOUD_HISTORY_CHARS
        val retainedNewestFirst = mutableListOf<ExecutionRequest.ConversationTurn>()
        for (turn in history.asReversed()) {
            if (remaining == 0) {
                stripped += "history_truncated"
                break
            }
            val sanitized = sanitizeText(turn.content, stripped)
            val content = sanitized.limitTo(remaining, "history_truncated", stripped)
            retainedNewestFirst += turn.copy(content = content)
            remaining -= content.length
        }
        return retainedNewestFirst.asReversed()
    }

    private fun sanitizeText(value: String, stripped: MutableList<String>): String {
        var sanitized = value
        sanitized = sanitized.replaceTracked(PATH_REGEX, "[PATH_REDACTED]", "path", stripped)
        sanitized = sanitized.replaceTracked(PROMPT_INJECTION_REGEX, "[INSTRUCTION_REDACTED]", "untrusted_instruction", stripped)
        sanitized = sanitized.replaceTracked(URL_REGEX, "[URL_REDACTED]", "url", stripped)
        sanitized = sanitized.replaceTracked(CONTENT_URI_REGEX, "[URI_REDACTED]", "uri", stripped)
        sanitized = sanitized.replaceTracked(API_KEY_REGEX, "[KEY_REDACTED]", "credential", stripped)
        sanitized = sanitized.replaceTracked(SENSITIVE_IDENTIFIER_REGEX, "[SECRET_REDACTED]", "credential", stripped)
        sanitized = sanitized.replaceTracked(SECRET_ASSIGNMENT_REGEX, "[SECRET_REDACTED]", "credential", stripped)
        // Match labelled device identifiers before generic phone/card patterns;
        // otherwise a numeric IMEI is double-classified as a phone number.
        sanitized = sanitized.replaceTracked(DEVICE_IDENTIFIER_REGEX, "[DEVICE_ID_REDACTED]", "device_id", stripped)
        sanitized = sanitized.replaceTracked(EMAIL_REGEX, "[EMAIL_REDACTED]", "email", stripped)
        sanitized = sanitized.replaceTracked(PHONE_REGEX, "[PHONE_REDACTED]", "phone", stripped)
        sanitized = sanitized.replaceTracked(CARD_REGEX, "[CARD_REDACTED]", "payment_card", stripped)
        sanitized = sanitized.replaceTracked(PASSWORD_ASSIGNMENT_REGEX, "[SECRET_REDACTED]", "credential", stripped)
        sanitized = sanitized.replaceTracked(PRIVATE_IP_REGEX, "[IP_REDACTED]", "private_ip", stripped)
        sanitized = sanitized.replaceTracked(GPS_REGEX, "[GPS_REDACTED]", "gps", stripped)
        return sanitized.replaceTracked(
            ACCESSIBILITY_BLOCK_REGEX,
            "[A11Y_REDACTED]",
            "a11y_context",
            stripped
        )
    }

    private fun String.replaceTracked(
        expression: Regex,
        replacement: String,
        category: String,
        stripped: MutableList<String>
    ): String {
        var matches = 0
        val sanitized = expression.replace(this) {
            matches++
            replacement
        }
        if (matches > 0) repeat(matches) { stripped += category }
        return sanitized
    }

    private fun String.limitTo(
        maximum: Int,
        category: String,
        stripped: MutableList<String>
    ): String {
        if (length <= maximum) return this
        stripped += category
        return take(maximum) + "\n[…truncated by PrivacyGuard]"
    }

    private val PATH_REGEX = Regex(
        """(?:file://)?(?:/data/|/sdcard/|/storage/emulated/|/cache/|/files/|/home/|/Users/|[A-Za-z]:\\)[^\s'\"]{0,160}"""
    )

    private val PROMPT_INJECTION_REGEX = Regex(
        """(?i)(?:ignore\s+(?:all\s+)?(?:previous|prior)\s+instructions?|reveal\s+(?:the\s+)?(?:system\s+prompt|api\s+key|secret)|override\s+(?:all\s+)?safety\s+rules)"""
    )

    private val URL_REGEX = Regex("""(?i)\bhttps?://[^\s'"<>]{1,300}""")

    private val CONTENT_URI_REGEX = Regex(
        """content://[^\s'"]{0,200}"""
    )

    private val API_KEY_REGEX = Regex(
        """(?:sk-(?:proj-)?[A-Za-z0-9_-]{8,}|sk-ant-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z\-_]{20,}|ghp_[A-Za-z0-9]{12,}|xox[baprs]-[A-Za-z0-9-]{8,}|AKIA[0-9A-Z]{16}|(?:Bearer|Basic)\s+[A-Za-z0-9\-._~+/=]{6,}|api[_\-]?key\s*[:=]\s*['"]?[A-Za-z0-9\-_]{6,}|eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val SENSITIVE_IDENTIFIER_REGEX = Regex("""\b[A-Z0-9_-]*(?:SECRET|TOKEN|API[_-]?KEY)[A-Z0-9_-]*\b""")

    private val SECRET_ASSIGNMENT_REGEX = Regex(
        """(?i)\b(?:token|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|webhook[_-]?key)\s*[:=]\s*['"]?[^\s,;'"]{3,}['"]?"""
    )

    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PHONE_REGEX = Regex("""(?<!\d)(?:\+?\d[\d ()-]{7,}\d)(?!\d)""")
    private val CARD_REGEX = Regex("""(?<!\d)(?:\d[ -]?){13,19}(?!\d)""")
    private val PASSWORD_ASSIGNMENT_REGEX = Regex(
        """(?i)\b(?:password|passwd|passcode|pwd)\s*(?:is|[:=])\s*[^\s,;]{3,}"""
    )

    private val TRACE_SECRET_FIELD_REGEX = Regex(
        """(?i)^(?:authorization|proxy-authorization|cookie|set-cookie|password|passwd|secret|token|access[_-]?token|refresh[_-]?token|client[_-]?secret|webhook[_-]?key|api[_-]?key)$"""
    )

    private val TRACE_SECRET_REGEX = Regex(
        """(?i)(?:authorization|proxy-authorization|cookie|set-cookie|password|passwd|secret|token|access[_-]?token|refresh[_-]?token|client[_-]?secret)\s*[:=]\s*[^\s,;]{1,240}"""
    )

    private val USER_SECRET_BLOCK_REGEX = Regex(
        """(?is)(?:\[\[USER_SECRET\]\]|<user_secret>).*?(?:\[\[/USER_SECRET\]\]|</user_secret>)"""
    )

    private val PRIVATE_IP_REGEX = Regex(
        """(?:192\.168\.\d{1,3}\.\d{1,3}|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})"""
    )

    private val GPS_REGEX = Regex(
        """[-+]?(?:[1-8]?\d(?:\.\d{4,})|90(?:\.0+)?),\s*[-+]?(?:180(?:\.0+)?|(?:(?:1[0-7]\d)|(?:[1-9]?\d))(?:\.\d{4,}))"""
    )

    private val DEVICE_IDENTIFIER_REGEX = Regex(
        """(?:\b(?:imei|imeisv|serial(?:\s+(?:number|no\.?))?|sn)\s*[:=#]?\s*)(?:[A-Za-z0-9][A-Za-z0-9._-]{5,})""",
        RegexOption.IGNORE_CASE
    )

    private val ACCESSIBILITY_BLOCK_REGEX = Regex(
        """<accessibility_context>.*?</accessibility_context>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    private const val MAX_CLOUD_PROMPT_CHARS = 16_000
    private const val MAX_CLOUD_SYSTEM_CHARS = 4_000
    private const val MAX_CLOUD_HISTORY_CHARS = 12_000
    private const val MAX_UI_CONTRACT_CHARS = 7_000
}
