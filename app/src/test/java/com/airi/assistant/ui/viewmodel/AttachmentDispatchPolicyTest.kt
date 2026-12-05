package com.airi.assistant.ui.viewmodel

import com.airi.core.attachments.AttachmentPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentDispatchPolicyTest {

    @Test
    fun genericPayloadsReachProviderAwareCapabilityAdmission() {
        assertNull(AttachmentDispatchPolicy.payloadTransportFailure(AttachmentPolicy.ContentType.IMAGE))
        assertNull(AttachmentDispatchPolicy.payloadTransportFailure(AttachmentPolicy.ContentType.TEXT))
        listOf(
            AttachmentPolicy.ContentType.VIDEO,
            AttachmentPolicy.ContentType.DOCUMENT,
            AttachmentPolicy.ContentType.FILE,
        ).forEach { type ->
            assertNull(AttachmentDispatchPolicy.payloadTransportFailure(type))
        }
    }

    @Test
    fun preflightRejectsWhileTheModelIsLoading() {
        assertEquals(
            AttachmentDispatchFailure.MODEL_LOADING,
            AttachmentDispatchPolicy.preflight(
                modelLoading = true,
                generationInProgress = false,
                hasVisualImage = false,
                visionReady = true,
            ),
        )
    }

    @Test
    fun preflightRejectsDuringAnExistingGeneration() {
        assertEquals(
            AttachmentDispatchFailure.GENERATION_IN_PROGRESS,
            AttachmentDispatchPolicy.preflight(
                modelLoading = false,
                generationInProgress = true,
                hasVisualImage = false,
                visionReady = true,
            ),
        )
    }

    @Test
    fun visualAttachmentRequiresAVisionReadyModel() {
        assertEquals(
            AttachmentDispatchFailure.VISION_UNAVAILABLE,
            AttachmentDispatchPolicy.preflight(
                modelLoading = false,
                generationInProgress = false,
                hasVisualImage = true,
                visionReady = false,
            ),
        )
        assertNull(
            AttachmentDispatchPolicy.preflight(
                modelLoading = false,
                generationInProgress = false,
                hasVisualImage = true,
                visionReady = true,
            ),
        )
    }

    @Test
    fun stagingIsRejectedWhenTheOwningSessionChanges() {
        assertEquals(
            AttachmentDispatchFailure.SESSION_CHANGED,
            AttachmentDispatchPolicy.sessionOwnership(
                sessionAtDispatch = "session-a",
                currentSession = "session-b",
            ),
        )
        assertNull(
            AttachmentDispatchPolicy.sessionOwnership(
                sessionAtDispatch = "session-a",
                currentSession = "session-a",
            ),
        )
    }

    @Test
    fun missingSessionOwnershipIsRejectedFailClosed() {
        assertEquals(
            AttachmentDispatchFailure.SESSION_CHANGED,
            AttachmentDispatchPolicy.sessionOwnership(
                sessionAtDispatch = "",
                currentSession = "session-a",
            ),
        )
        assertEquals(
            AttachmentDispatchFailure.SESSION_CHANGED,
            AttachmentDispatchPolicy.sessionOwnership(
                sessionAtDispatch = "session-a",
                currentSession = "",
            ),
        )
    }

    @Test
    fun stagingFailureRemainsVisibleToTheComposer() {
        assertEquals(
            AttachmentDispatchFailure.STAGING_FAILED,
            AttachmentDispatchPolicy.afterStaging(allAttachmentsPersisted = false),
        )
        assertNull(AttachmentDispatchPolicy.afterStaging(allAttachmentsPersisted = true))
    }

    @Test
    fun multipleImagesRouteToCloudOnlyWhenCloudCanAcceptAllImages() {
        assertEquals(
            ImageDispatchRoute.CLOUD_VISION,
            AttachmentDispatchPolicy.imageRoute(
                imageCount = 3,
                localVisionReady = true,
                cloudVisionReady = true,
                cloudMaxImages = 4,
            ),
        )
        assertNull(
            AttachmentDispatchPolicy.imageRoute(
                imageCount = 3,
                localVisionReady = true,
                cloudVisionReady = false,
                cloudMaxImages = 0,
            ),
        )
        assertNull(
            AttachmentDispatchPolicy.imageRoute(
                imageCount = 5,
                localVisionReady = false,
                cloudVisionReady = true,
                cloudMaxImages = 4,
            ),
        )
    }

    @Test
    fun oneImagePrefersLocalWhenAvailableAndOtherwiseUsesCompatibleCloud() {
        assertEquals(
            ImageDispatchRoute.LOCAL_SINGLE_IMAGE,
            AttachmentDispatchPolicy.imageRoute(1, localVisionReady = true, cloudVisionReady = true, cloudMaxImages = 4),
        )
        assertEquals(
            ImageDispatchRoute.CLOUD_VISION,
            AttachmentDispatchPolicy.imageRoute(1, localVisionReady = false, cloudVisionReady = true, cloudMaxImages = 4),
        )
    }

    @Test
    fun actualPersistedBytesUseTextSpecificAndGeneralLimits() {
        assertEquals(
            AttachmentDispatchFailure.TEXT_ATTACHMENT_TOO_LARGE,
            AttachmentDispatchPolicy.sizeFailure(
                AttachmentPolicy.MAX_TEXT_ATTACHMENT_BYTES + 1,
                AttachmentPolicy.ContentType.TEXT,
            ),
        )
        assertEquals(
            AttachmentDispatchFailure.ATTACHMENT_TOO_LARGE,
            AttachmentDispatchPolicy.sizeFailure(
                AttachmentPolicy.MAX_ATTACHMENT_BYTES + 1,
                AttachmentPolicy.ContentType.VIDEO,
            ),
        )
        assertEquals(
            null,
            AttachmentDispatchPolicy.sizeFailure(
                AttachmentPolicy.MAX_TEXT_ATTACHMENT_BYTES,
                AttachmentPolicy.ContentType.TEXT,
            ),
        )
    }

    @Test
    fun cloudAttachmentTransportRequiresOneShotConsent() {
        assertEquals(
            AttachmentDispatchFailure.CLOUD_ATTACHMENT_CONSENT_REQUIRED,
            AttachmentDispatchPolicy.cloudConsentFailure(cloudCanReceiveAttachments = true, oneShotConsent = false),
        )
        assertNull(AttachmentDispatchPolicy.cloudConsentFailure(cloudCanReceiveAttachments = true, oneShotConsent = true))
        assertNull(AttachmentDispatchPolicy.cloudConsentFailure(cloudCanReceiveAttachments = false, oneShotConsent = false))
    }

    @Test
    fun aggregateAttachmentCapIsFiniteAndAtLeastOneGeneralFileLimit() {
        assertEquals(40L * 1024L * 1024L, AttachmentDispatchPolicy.MAX_TOTAL_ATTACHMENT_BYTES)
        assertTrue(AttachmentDispatchPolicy.MAX_TOTAL_ATTACHMENT_BYTES >= AttachmentPolicy.MAX_ATTACHMENT_BYTES)
    }

    @Test
    fun attachmentPayloadMayBeSentWithoutAnInstruction() {
        assertTrue(AttachmentDispatchPolicy.acceptsComposerInput("", hasAttachmentPayload = true))
        assertTrue(AttachmentDispatchPolicy.acceptsComposerInput("  ", hasAttachmentPayload = true))
    }

    @Test
    fun textOnlyTurnStillRequiresUserText() {
        assertTrue(!AttachmentDispatchPolicy.acceptsComposerInput("", hasAttachmentPayload = false))
        assertTrue(!AttachmentDispatchPolicy.acceptsComposerInput("  ", hasAttachmentPayload = false))
        assertTrue(AttachmentDispatchPolicy.acceptsComposerInput("طلب المستخدم", hasAttachmentPayload = false))
    }

    @Test
    fun sensitiveFileWarningRecognizesSecretIndicatorsByNameOnly() {
        assertEquals("env", AttachmentDispatchPolicy.sensitiveFileWarning(".env.production"))
        assertEquals("private-key", AttachmentDispatchPolicy.sensitiveFileWarning("id_rsa"))
        assertEquals("certificate", AttachmentDispatchPolicy.sensitiveFileWarning("client.p12"))
        assertEquals("credential", AttachmentDispatchPolicy.sensitiveFileWarning("credentials.json"))
        assertNull(AttachmentDispatchPolicy.sensitiveFileWarning("notes.txt"))
    }
}
