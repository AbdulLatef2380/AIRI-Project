package com.airi.assistant.accessibility.security

/** Local-only heuristic; it never logs or retains the screen text it inspects. */
object SensitiveScreenContentDetector {
    private val sensitiveLabels = Regex(
        "(?i)\\b(password|passcode|one[- ]time code|verification code|otp|pin|ssn|social security|iban|credit card|card number|account number|medical record|diagnosis)\\b|كلمة\\s*المرور|رمز\\s*(التحقق|الدخول)|الرقم\\s*السري|رقم\\s*(الهوية|الحساب|البطاقة)|بيانات\\s*صحية"
    )
    private val email = Regex("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b")
    private val longNumericIdentifier = Regex("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)")

    fun containsSensitiveData(text: String): Boolean =
        text.isNotBlank() && (
            sensitiveLabels.containsMatchIn(text) ||
                email.containsMatchIn(text) ||
                longNumericIdentifier.containsMatchIn(text)
            )
}
