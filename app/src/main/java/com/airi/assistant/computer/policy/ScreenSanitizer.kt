package com.airi.assistant.computer.policy

import com.airi.assistant.accessibility.security.SensitiveScreenContentDetector
import com.airi.assistant.computer.contracts.ScreenElement

/**
 * Removes sensitive-looking lines before recognised text can reach a model.
 *
 * MediaProjection does not say which app is on screen, so package deny-lists cannot apply here;
 * this content filter, FLAG_SECURE (honoured by Android) and the person's consent are the guards.
 */
object ScreenSanitizer {
    const val REDACTED = "[redacted]"
    private const val MAX_ELEMENTS = 80
    private const val MAX_CHARS = 200

    /** Matched against [normalize]d text, so Arabic spellings here are the folded ones. */
    private val secretContext = Regex(
        "(?i)\\b(password|passcode|otp|one[- ]time|verification|security code|cvv|cvc|pin|balance|iban)\\b|" +
            "كلمه\\s*(المرور|السر)|رمز\\s*(التحقق|الدخول|الامان|التاكيد|السري)|الرقم\\s*السري|رصيد|ايبان",
    )
    private val arabicMarks = Regex("[\u064B-\u065F\u0670\u0640]")

    /** OCR often drops hamzas and the dots of ta marbuta, so both sides ignore them. */
    private fun normalize(text: String): String = text.replace(arabicMarks, "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace('ة', 'ه').replace('ى', 'ي')

    private val digitRun = Regex("\\p{Nd}{3,}")

    data class Result(val elements: List<ScreenElement>, val redacted: List<ScreenElement>)

    fun sanitize(elements: List<ScreenElement>): Result {
        val lines = elements.filter { it.text.isNotBlank() }
        // A secret's value often sits on its own line, next to the label rather than inside it.
        val secretScreen = lines.any { secretContext.containsMatchIn(normalize(it.text)) }
        val redacted = mutableListOf<ScreenElement>()
        val safe = lines.map { element ->
            val sensitive = SensitiveScreenContentDetector.containsSensitiveData(element.text) ||
                // A labelled line is hidden even when its value is not a recognisable number.
                secretContext.containsMatchIn(normalize(element.text)) ||
                (secretScreen && (digitRun.containsMatchIn(element.text) || looksLikeSecretValue(element.text)))
            if (sensitive) {
                redacted += element
                element.copy(text = REDACTED)
            } else {
                element.copy(text = element.text.replace('\n', ' ').take(MAX_CHARS))
            }
        }
        // The cap limits what a model reads, never what gets checked and masked.
        return Result(safe.take(MAX_ELEMENTS), redacted)
    }

    /** A single token mixing letters and digits or symbols, e.g. a revealed password. */
    private fun looksLikeSecretValue(text: String): Boolean {
        val value = text.trim()
        return value.length >= 6 && value.none { it.isWhitespace() } &&
            value.any { it.isLetter() } && value.any { !it.isLetter() }
    }
}
