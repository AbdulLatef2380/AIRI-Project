package com.airi.assistant.ui.viewmodel

import com.airi.assistant.R

/** Shared user-facing copy mapping for normal attachment sends and automatic long-text conversion. */
internal object AttachmentDispatchFailurePresentation {
    fun messageResource(failure: AttachmentDispatchFailure): Int = when (failure) {
        AttachmentDispatchFailure.MODEL_LOADING -> R.string.attachment_model_loading
        AttachmentDispatchFailure.GENERATION_IN_PROGRESS -> R.string.attachment_generation_in_progress
        AttachmentDispatchFailure.SESSION_CHANGED -> R.string.attachment_session_changed
        AttachmentDispatchFailure.VISION_UNAVAILABLE -> R.string.attachment_vision_unavailable
        AttachmentDispatchFailure.CAPABILITY_UNAVAILABLE -> R.string.attachment_capability_unavailable
        AttachmentDispatchFailure.CAPABILITY_UNKNOWN -> R.string.attachment_capability_unknown
        AttachmentDispatchFailure.STAGING_FAILED -> R.string.attachment_staging_failed
        AttachmentDispatchFailure.UNSUPPORTED_CONTENT -> R.string.attachment_unsupported_content
        AttachmentDispatchFailure.TEXT_EXTRACTION_FAILED -> R.string.attachment_text_extraction_failed
        AttachmentDispatchFailure.MULTI_IMAGE_UNSUPPORTED -> R.string.attachment_multiple_images_unsupported
        AttachmentDispatchFailure.ATTACHMENT_TOO_LARGE -> R.string.attachment_too_large
        AttachmentDispatchFailure.ATTACHMENT_BATCH_TOO_LARGE -> R.string.attachment_batch_too_large
        AttachmentDispatchFailure.TEXT_ATTACHMENT_TOO_LARGE -> R.string.text_attachment_too_large
        AttachmentDispatchFailure.CLOUD_ATTACHMENT_CONSENT_REQUIRED -> R.string.attachment_cloud_consent_required
        AttachmentDispatchFailure.DISPATCH_FAILED -> R.string.attachment_dispatch_failed
    }
}
