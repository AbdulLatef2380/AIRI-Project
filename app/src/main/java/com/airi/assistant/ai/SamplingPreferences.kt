package com.airi.assistant.ai

import android.content.Context

/**
 * The single reader/writer of the Generation Settings dialog values for the local model.
 * Defaults match the constants the native sampler used before these were wired.
 */
object SamplingPreferences {
    data class Values(
        val topK: Int = 40,
        val topP: Float = 0.9f,
        val minP: Float = 0.05f,
        val repeatPenalty: Float = 1.1f,
        val penaltyLastN: Int = 64,
        val presencePenalty: Float = 0.0f,
        val frequencyPenalty: Float = 0.0f,
    )

    private const val FILE = "airi_ui_state"
    private const val TOP_K = "gen_top_k"
    private const val TOP_P = "gen_top_p"
    private const val MIN_P = "gen_min_p"
    private const val REPEAT = "gen_repeat_penalty"
    private const val LAST_N = "gen_penalty_last_n"
    private const val PRESENCE = "gen_presence_penalty"
    private const val FREQUENCY = "gen_frequency_penalty"
    private const val CONTEXT = "gen_context_size"
    private const val CONTEXT_PENDING = "gen_context_pending"
    private const val MAX_TOKENS = "gen_max_tokens"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(context: Context): Values {
        val p = prefs(context)
        val d = Values()
        return Values(
            topK = p.getInt(TOP_K, d.topK),
            topP = p.getFloat(TOP_P, d.topP),
            minP = p.getFloat(MIN_P, d.minP),
            repeatPenalty = p.getFloat(REPEAT, d.repeatPenalty),
            penaltyLastN = p.getInt(LAST_N, d.penaltyLastN),
            presencePenalty = p.getFloat(PRESENCE, d.presencePenalty),
            frequencyPenalty = p.getFloat(FREQUENCY, d.frequencyPenalty),
        )
    }

    fun write(context: Context, v: Values) {
        prefs(context).edit()
            .putInt(TOP_K, v.topK)
            .putFloat(TOP_P, v.topP)
            .putFloat(MIN_P, v.minP)
            .putFloat(REPEAT, v.repeatPenalty)
            .putInt(LAST_N, v.penaltyLastN)
            .putFloat(PRESENCE, v.presencePenalty)
            .putFloat(FREQUENCY, v.frequencyPenalty)
            .apply()
    }

    /** Null until the user picks one; the performance mode then decides. */
    fun contextSize(context: Context): Int? = prefs(context).getInt(CONTEXT, 0).takeIf { it > 0 }

    fun setContextSize(context: Context, size: Int?) {
        prefs(context).edit().apply { if (size == null) remove(CONTEXT) else putInt(CONTEXT, size) }.apply()
    }

    /** User ceiling on reply length, or null when never set. */
    fun maxTokensCap(context: Context): Int? = prefs(context).getInt(MAX_TOKENS, 0).takeIf { it > 0 }

    /**
     * Crash guard for large contexts: the flag is committed before the native allocation and
     * cleared after it. Finding it still set means the last attempt killed the process.
     */
    fun beginContextAttempt(context: Context): Boolean {
        val p = prefs(context)
        if (p.getBoolean(CONTEXT_PENDING, false)) {
            p.edit().remove(CONTEXT).remove(CONTEXT_PENDING).commit()
            return false
        }
        return p.edit().putBoolean(CONTEXT_PENDING, true).commit()
    }

    fun endContextAttempt(context: Context) {
        prefs(context).edit().remove(CONTEXT_PENDING).apply()
    }

    fun reset(context: Context) {
        prefs(context).edit().apply {
            listOf(TOP_K, TOP_P, MIN_P, REPEAT, LAST_N, PRESENCE, FREQUENCY, CONTEXT, CONTEXT_PENDING, MAX_TOKENS)
                .forEach { remove(it) }
        }.apply()
    }
}
