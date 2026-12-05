package com.airi.assistant.attachments

/**
 * Picker URIs can outlive the picker activity while an attachment waits in the
 * composer or is staged on a worker. App-owned FileProvider URIs are already
 * governed by this app's storage and do not need a persisted read grant.
 */
internal object AttachmentUriAccessPolicy {
    fun shouldPersistReadGrant(isAppOwnedUri: Boolean): Boolean = !isAppOwnedUri
}
