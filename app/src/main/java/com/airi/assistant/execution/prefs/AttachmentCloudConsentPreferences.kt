package com.airi.assistant.execution.prefs

import android.content.Context
import com.airi.assistant.execution.CloudProvider

/**
 * Persists the user's explicit decision to allow attachment content to reach a
 * specific cloud provider. The provider enum is the scope boundary: filenames,
 * prompt text, and model names never become consent keys.
 */
class AttachmentCloudConsentPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    fun isAllowed(provider: CloudProvider): Boolean =
        termsAccepted() || preferences.getBoolean(key(provider), false)

    /**
     * One-time acceptance of the cloud terms. It covers attachments and prompt
     * media for every provider, so no per-request prompt follows it.
     */
    fun termsAccepted(): Boolean = preferences.getBoolean(TERMS_KEY, false)

    fun acceptTerms() {
        preferences.edit().putBoolean(TERMS_KEY, true).apply()
    }

    fun setAllowed(provider: CloudProvider, allowed: Boolean) {
        preferences.edit().putBoolean(key(provider), allowed).apply()
    }

    /** Clears the saved consent for one provider. */
    fun clear(provider: CloudProvider) {
        preferences.edit().remove(key(provider)).apply()
    }

    /** Clears all saved cloud attachment consent, for a privacy reset action. */
    fun clearAll() {
        preferences.edit().clear().apply()
    }

    private fun key(provider: CloudProvider): String = "allow_attachments_${provider.name}"

    private companion object {
        const val PREFS_NAME = "airi_attachment_cloud_consent"
        /** Raise the version when the terms change materially, so they are shown again. */
        const val TERMS_KEY = "cloud_terms_accepted_v1"
    }
}
