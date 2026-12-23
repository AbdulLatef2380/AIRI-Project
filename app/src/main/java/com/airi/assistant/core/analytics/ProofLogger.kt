package com.airi.assistant.core.analytics

import android.util.Log
import com.airi.assistant.execution.privacy.PrivacyGuard

object ProofLogger {

    private const val TAG = "AIRI"

    fun log(event: String, data: String) {
        val safeEvent = event.trim().take(80).ifBlank { "UNKNOWN" }
        val safeData = PrivacyGuard.redactForTrace(data, maximumChars = 240)
        Log.d(TAG, "$safeEvent | $safeData")
    }
}
