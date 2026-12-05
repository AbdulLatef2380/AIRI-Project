package com.airi.assistant.ui.viewmodel

import com.airi.assistant.ai.ModelCapabilities
import com.airi.assistant.ai.ModelInfo
import com.airi.assistant.ai.ModelSource
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ModelAvailability
import com.airi.assistant.execution.ModelCapabilityDescriptor
import com.airi.assistant.execution.ModelCapabilityEngine
import com.airi.assistant.execution.ModelReadiness
import com.airi.core.attachments.AttachmentPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentDispatchCoordinatorTest {
    private val coordinator = AttachmentDispatchCoordinator()

    private fun request(
        attachment: ChatAttachment = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "notes.txt",
            mimeType = "text/plain",
            sizeBytes = 10L,
        ),
        modelLoading: Boolean = false,
        generationInProgress: Boolean = false,
        cloudCanReceiveAttachments: Boolean = false,
        cloudAttachmentConsent: Boolean = false,
        candidateDescriptors: List<ModelCapabilityDescriptor> = emptyList(),
        sessionId: String = "session-a",
    ) = AttachmentDispatchCoordinator.Request(
        attachments = listOf(attachment),
        modelLoading = modelLoading,
        generationInProgress = generationInProgress,
        localAllowed = true,
        cloudAllowed = false,
        cloudCanReceiveAttachments = cloudCanReceiveAttachments,
        cloudAttachmentConsent = cloudAttachmentConsent,
        localVisionReady = false,
        cloudVisionReady = false,
        cloudDescriptor = null,
        cloudProvider = null,
        candidateDescriptors = candidateDescriptors,
        sessionId = sessionId,
    )

    private fun localTextDescriptor(capabilities: ModelCapabilities = ModelCapabilities(true, false, false, false, "loaded")) =
        ModelCapabilityEngine.fromLocal(
            model = ModelInfo("local-chat", "local-chat.gguf", 1L, "Q4", "/models/local-chat.gguf", ModelSource.LOCAL_FILE),
            capabilities = capabilities,
            mmprojLoaded = false,
            modelAvailable = true,
        )

    @Test
    fun rejectsWhileModelIsLoadingBeforeCapabilityAdmission() {
        val decision = coordinator.admit(request(modelLoading = true))
        assertEquals(
            AttachmentDispatchFailure.MODEL_LOADING,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun rejectsGenerationInProgressBeforeStaging() {
        val decision = coordinator.admit(request(generationInProgress = true))
        assertEquals(
            AttachmentDispatchFailure.GENERATION_IN_PROGRESS,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun requiresOneShotConsentBeforeCloudStaging() {
        val decision = coordinator.admit(
            request(cloudCanReceiveAttachments = true, cloudAttachmentConsent = false)
        )
        assertEquals(
            AttachmentDispatchFailure.CLOUD_ATTACHMENT_CONSENT_REQUIRED,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun rejectsUnknownCapabilityBeforeAnyStaging() {
        val decision = coordinator.admit(request(sessionId = ""))
        assertEquals(
            AttachmentDispatchFailure.CAPABILITY_UNKNOWN,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun acceptsTxtViaPromptExtractionForGeminiAndAnthropicWithoutNativeTextMime() {
        val descriptors = listOf(
            ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, "gemini-2.5-flash"),
            ModelCapabilityEngine.fromCloud(CloudProvider.ANTHROPIC, "claude-sonnet-4-5"),
        )

        descriptors.forEach { descriptor ->
            val decision = coordinator.admit(request(candidateDescriptors = listOf(descriptor)))
            assertTrue("${descriptor.providerId} should accept extracted text", decision is AttachmentDispatchCoordinator.Decision.Accepted)
        }
    }

    @Test
    fun acceptsLocalTextWhenDescriptionIsUnavailableButLoadedContextProvesTextRuntime() {
        val textIsReady = ModelCapabilities.hasTextRuntime(ModelCapabilities.UNKNOWN_DESC, contextTokens = 4096)
        val descriptor = localTextDescriptor(
            ModelCapabilities(
                text = textIsReady,
                vision = false,
                embeddings = false,
                toolCalling = false,
                rawDescription = ModelCapabilities.UNKNOWN_DESC,
            )
        )

        assertTrue(textIsReady)
        assertTrue(coordinator.admit(request(candidateDescriptors = listOf(descriptor))) is AttachmentDispatchCoordinator.Decision.Accepted)
    }

    @Test
    fun rejectsTextWhenCandidateModelIsUnavailable() {
        val descriptor = ModelCapabilityEngine.fromCloud(CloudProvider.ANTHROPIC, "claude-sonnet-4-5")
            .copy(readiness = ModelReadiness(availability = ModelAvailability.UNAVAILABLE, reason = "offline"))
        val decision = coordinator.admit(request(candidateDescriptors = listOf(descriptor)))
        assertEquals(
            AttachmentDispatchFailure.CAPABILITY_UNAVAILABLE,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun rejectsTextAboveAttachmentPolicyLimitBeforeStaging() {
        val attachment = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "large.txt",
            mimeType = "text/plain",
            sizeBytes = AttachmentPolicy.MAX_TEXT_ATTACHMENT_BYTES + 1L,
        )
        val decision = coordinator.admit(
            request(attachment = attachment, candidateDescriptors = listOf(localTextDescriptor()))
        )
        assertEquals(
            AttachmentDispatchFailure.TEXT_ATTACHMENT_TOO_LARGE,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun textOnlyModelDoesNotConvertBinaryImageToPromptText() {
        val image = ChatAttachment(
            kind = ChatAttachment.Kind.IMAGE,
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 128L,
        )
        val decision = coordinator.admit(
            request(attachment = image, candidateDescriptors = listOf(localTextDescriptor()))
        )
        assertEquals(
            AttachmentDispatchFailure.VISION_UNAVAILABLE,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }

    @Test
    fun imageOnlyComposerInputIsAdmittedOnAReadyVisionRoute() {
        val image = ChatAttachment(
            kind = ChatAttachment.Kind.IMAGE,
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 128L,
        )
        val descriptor = ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, "gemini-2.5-flash")
        val request = request(attachment = image, candidateDescriptors = listOf(descriptor)).copy(
            cloudAllowed = true,
            cloudCanReceiveAttachments = true,
            cloudAttachmentConsent = true,
            cloudVisionReady = true,
            cloudDescriptor = descriptor,
            cloudProvider = CloudProvider.GEMINI,
        )

        assertTrue(AttachmentDispatchPolicy.acceptsComposerInput("", hasAttachmentPayload = true))
        val decision = coordinator.admit(request)
        assertTrue("image-only request should pass admission", decision is AttachmentDispatchCoordinator.Decision.Accepted)
        assertEquals(ImageDispatchRoute.CLOUD_VISION, (decision as AttachmentDispatchCoordinator.Decision.Accepted).imageRoute)
    }

    @Test
    fun rejectsEmptyAttachmentListWithoutCallingTheStager() {
        val decision = coordinator.admit(request().copy(attachments = emptyList()))
        assertEquals(
            AttachmentDispatchFailure.DISPATCH_FAILED,
            (decision as AttachmentDispatchCoordinator.Decision.Rejected).failure,
        )
    }
}
