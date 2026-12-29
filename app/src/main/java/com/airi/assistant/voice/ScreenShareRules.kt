package com.airi.assistant.voice

import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.execution.privacy.SanitizationResult
import com.airi.assistant.execution.router.RoutingPreferences
import com.airi.assistant.execution.PrivacyLevel

/** A picture cannot be redacted like text, so [PrivacyGuard] decides it as a raw attachment. */
object ScreenSharePolicy {
    fun allowed(level: PrivacyLevel, mode: ExecutionMode): Boolean = PrivacyGuard.evaluate(
        ExecutionRequest(
            prompt = "screen",
            imageParts = listOf(ExecutionRequest.ImagePart(mimeType = "image/jpeg", base64Data = "screen")),
        ),
        level,
        mode,
    ) is SanitizationResult.Allowed

    fun allowed(preferences: RoutingPreferences): Boolean =
        allowed(preferences.privacyLevel, preferences.effectiveMode)
}

/**
 * Picks which captured pictures are worth sending: at most one a second, a changed screen at once,
 * and an unchanged one again now and then so it stays in the model's recent context.
 */
class ScreenFramePacer(
    private val minIntervalMs: Long = 1_000L,
    private val refreshMs: Long = 10_000L,
) {
    private var lastHash = 0
    private var lastAtMs: Long? = null

    fun shouldSend(hash: Int, nowMs: Long): Boolean {
        val last = lastAtMs ?: return true
        val age = nowMs - last
        return age >= minIntervalMs && (hash != lastHash || age >= refreshMs)
    }

    /** Call only after the picture really left, so a dropped one is tried again. */
    fun sent(hash: Int, nowMs: Long) {
        lastHash = hash
        lastAtMs = nowMs
    }

    companion object {
        /** The size to capture at: the longer side capped, the shape kept, both sides even. */
        fun captureSize(width: Int, height: Int, maxSide: Int = 1280): Pair<Int, Int> {
            val longer = maxOf(width, height, 1)
            val scale = if (longer > maxSide) maxSide.toDouble() / longer else 1.0
            fun even(value: Int) = ((value * scale).toInt() / 2 * 2).coerceAtLeast(2)
            return even(width) to even(height)
        }
    }
}
