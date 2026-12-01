package com.airi.assistant.ui.generative

/**
 * Decides whether a model-authored form asks for a credential or another secret.
 *
 * A generated form is attractive for phishing (a prompt-injected page can ask a
 * "login" question), and everything typed into it travels back to the model
 * provider when the action is sent. AIRI never needs a password, PIN, card
 * number, token or recovery phrase through this surface, so such forms are
 * rejected at compile time instead of being masked at render time.
 *
 * Matching is run on text folded by [GenerativeUiTextSanitizer.foldForMatching]
 * so `api_key`, `API-Key`, `apiKey` and Arabic spelling variants are all caught.
 */
internal object GenerativeUiSensitiveInputPolicy {
    // Two groups on purpose: the password family may be a prefix (`passwordConfirm`),
    // while short words need a trailing boundary so `pinterest` or `secretary` pass.
    private val latin = Regex(
        "\\bpass ?(?:word|code|phrase|wd)|" +
            "\\b(?:pin ?(?:code|number)?|cvv2?|cvc2?|csc|security code|" +
            "card ?number|credit card|debit card|ssn|social security|" +
            "secrets?|secret ?key|private ?key|api ?key|access ?token|auth(?:entication)? ?token|bearer ?token|" +
            "seed ?phrase|recovery ?phrase|mnemonic|otp|one ?time ?(?:code|password|passcode)|" +
            "verification ?code|2fa|mfa ?code|national ?id|passport ?number)\\b",
    )

    private val arabic = listOf(
        "كلمة المرور", "كلمة السر", "كلمة مرور", "الرقم السري", "رقم سري", "الرمز السري", "رمز سري",
        "رمز التحقق", "كود التحقق", "رمز الأمان", "رمز الدخول", "رقم البطاقة", "بطاقة الائتمان",
        "مفتاح api", "المفتاح الخاص", "مفتاح الوصول", "العبارة السرية", "الرقم القومي", "رقم الهوية",
        "رقم الضمان الاجتماعي",
    ).map(GenerativeUiTextSanitizer::foldForMatching)

    /** True when any of [texts] names a credential or secret. Null and blank entries are ignored. */
    fun isSensitive(vararg texts: String?): Boolean =
        texts.any { text ->
            if (text.isNullOrBlank()) return@any false
            val folded = GenerativeUiTextSanitizer.foldForMatching(text)
            latin.containsMatchIn(folded) || arabic.any { phrase -> folded.contains(phrase) }
        }
}
