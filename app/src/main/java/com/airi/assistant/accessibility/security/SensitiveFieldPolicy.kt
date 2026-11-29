package com.airi.assistant.accessibility.security

/**
 * Decides whether an input field (hint / content description / view id) is one where typed text
 * is consequential — recipient, amount, account/card/IBAN, credentials, OTP (audit 10.6).
 * Such fields need explicit approval before the agent types into them.
 *
 * Pure Kotlin. Text is normalised with [ConfirmationTermMatcher.normalize], matched on whole
 * tokens (tolerating Arabic prefixes), and view ids are split on `_`/`.`/`:`/`/` so
 * "com.x:id/recipient_address" yields "recipient". Covers English, Arabic, Spanish, Chinese.
 */
object SensitiveFieldPolicy {
    private val PREFIXES = listOf("وال", "بال", "ال", "و", "ب", "ل", "ف", "ك")
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private val TOKENS: Set<String> = setOf(
        // English
        "recipient", "receiver", "payee", "beneficiary", "to", "amount", "total", "iban", "swift", "account",
        "card", "cvv", "cvc", "expiry", "password", "passcode", "pin", "otp", "code", "wallet", "routing",
        // Arabic (normalised)
        "مستلم", "المستلم", "مبلغ", "المبلغ", "حساب", "الحساب", "بطاقه", "البطاقه", "كلمه", "رمز", "ايبان", "محفظه",
        "مستفيد", "رقم", "المرسل",
        // Spanish (accents stripped)
        "destinatario", "importe", "monto", "cuenta", "tarjeta", "contrasena", "clave", "codigo", "beneficiario",
    )
    private val CJK: List<String> = listOf("收款", "金额", "金額", "账户", "帳戶", "银行卡", "密码", "密碼", "验证码", "驗證碼", "卡号")

    fun isSensitive(label: String): Boolean {
        if (label.isBlank()) return false
        val norm = ConfirmationTermMatcher.normalize(label)
        if (CJK.any { norm.contains(it) }) return true
        val tokens = norm.split(SPLIT).filter { it.isNotEmpty() }
        return tokens.any { t ->
            t in TOKENS || PREFIXES.any { p -> t.length > p.length + 1 && t.startsWith(p) && t.substring(p.length) in TOKENS }
        }
    }
}
