package com.airi.assistant.ai.skills

import android.content.Context
import androidx.annotation.StringRes

/**
 * A user-facing message that is resolved against the app locale at the UI boundary (audit 1.8).
 *
 * The English [fallback] is kept for logs, tests and any caller without a [Context]. Policy and
 * verifier code stays free of Android lookups; only [resolve] touches resources.
 */
data class LocalizedText(
    @StringRes val res: Int,
    val args: List<Any> = emptyList(),
    val fallback: String,
) {
    fun resolve(context: Context): String =
        runCatching { context.getString(res, *args.toTypedArray()) }.getOrDefault(fallback)
}
