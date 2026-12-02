package com.airi.assistant.connector.app

/** A Graph request may replay once after a forced token refresh, never more than once. */
internal object MicrosoftUnauthorizedRetryPolicy {
    fun shouldRefreshAndReplay(status: Int, alreadyReplayed: Boolean): Boolean =
        status == 401 && !alreadyReplayed
}
