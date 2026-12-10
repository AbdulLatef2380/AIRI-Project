package com.airi.assistant.execution

import com.airi.assistant.ai.ModelCapabilities
import com.airi.assistant.ai.ModelInfo
import com.airi.assistant.ai.ModelSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCapabilityEngineTest {
    private fun local(name: String) = ModelInfo(name, "$name.gguf", 1L, "Q4", "/models/$name.gguf", ModelSource.LOCAL_FILE)
    private val textCaps = ModelCapabilities(true, false, false, true, "llama")
    private val visionCaps = ModelCapabilities(true, true, false, true, "llava")

    @After
    fun clearUserProfiles() {
        ModelCapabilityEngine.clearRegisteredProfiles()
        GenerationRouteCatalog.clearRegistered()
    }

    private fun testBinding(routeId: String, providerId: String, requirement: GenerationRequirement) =
        object : GenerationProviderBinding {
            override val routeId = routeId
            override val providerId = providerId
            override val requirement = requirement
            override val descriptor = ModelCapabilityEngine.fromProvider(
                providerId,
                "$providerId-fixture",
                runtimeEvidence = mapOf(
                    when (requirement) {
                        GenerationRequirement.IMAGE -> Capability.IMAGE_GENERATION
                        GenerationRequirement.AUDIO -> Capability.AUDIO_GENERATION
                        GenerationRequirement.MUSIC -> Capability.MUSIC_GENERATION
                        GenerationRequirement.VIDEO -> Capability.VIDEO_GENERATION
                        GenerationRequirement.DOCUMENT -> Capability.DOCUMENT_GENERATION
                        GenerationRequirement.FILE -> Capability.FILE_GENERATION
                    } to CapabilityStatus.SUPPORTED
                ),
            ).copy(generationRoutes = mapOf(requirement to routeId))

            override suspend fun generate(request: GenerationRequest) = GeneratedMediaPayload(
                byteArrayOf(1, 2, 3), request.outputMimeType ?: "application/octet-stream"
            )
        }

    private fun testRoute(
        id: String,
        requirement: GenerationRequirement,
        providerId: String,
        input: GenerationInputContract = GenerationInputContract(),
        outputMime: String = "application/octet-stream",
    ) = GenerationRoute(
        id = id,
        requirement = requirement,
        providerId = providerId,
        input = input,
        output = GenerationOutputContract(setOf(outputMime)),
    )

    @Test fun textOnlyBlocksImageAndAllowsText() {
        val d = ModelCapabilityEngine.fromLocal(local("llama-3.1-8b"), textCaps, mmprojLoaded = false)
        assertEquals(CapabilityStatus.UNSUPPORTED, d.status(Capability.IMAGE_UNDERSTANDING))
        assertEquals(CompatibilityDecision.BLOCK, ModelCapabilityEngine.check(d, AttachmentRequirement.IMAGE, "image/jpeg", 100).decision)
        assertEquals(CompatibilityDecision.ALLOW, ModelCapabilityEngine.check(d, AttachmentRequirement.TEXT, "text/plain", 100).decision)
    }

    @Test fun declaredVisionWithoutProjectorIsUnavailable() {
        val d = ModelCapabilityEngine.fromLocal(local("llava-1.6"), visionCaps, mmprojLoaded = false)
        assertEquals(CapabilityStatus.TEMPORARILY_UNAVAILABLE, d.status(Capability.IMAGE_UNDERSTANDING))
        assertEquals(CompatibilityDecision.BLOCK, ModelCapabilityEngine.check(d, AttachmentRequirement.IMAGE, "image/jpeg", 100).decision)
    }

    @Test fun visionWithProjectorAllowsImage() {
        val d = ModelCapabilityEngine.fromLocal(local("llava-1.6"), visionCaps, mmprojLoaded = true)
        assertEquals(CompatibilityDecision.ALLOW, ModelCapabilityEngine.check(d, AttachmentRequirement.IMAGE, "image/jpeg", 100).decision)
    }

    @Test fun cloudUsesExactModelIdAndCustomIsUnknown() {
        val gemini = ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, "gemini-2.5-flash")
        assertEquals(CapabilityStatus.SUPPORTED, gemini.status(Capability.IMAGE_UNDERSTANDING))
        val custom = ModelCapabilityEngine.fromCloud(CloudProvider.CUSTOM, "my-model")
        assertEquals(CapabilityStatus.UNKNOWN, custom.status(Capability.IMAGE_UNDERSTANDING))
        assertTrue(custom.confidence == CapabilityConfidence.UNKNOWN)
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.check(custom, AttachmentRequirement.IMAGE, "image/jpeg", 100).decision,
        )
    }

    @Test fun cloudAttachmentMatrixRequiresExactReviewedModelAndNativeMime() {
        val openAi = ModelCapabilityEngine.fromCloud(CloudProvider.OPENAI, "gpt-4o-mini")
        val unknownOpenAi = ModelCapabilityEngine.fromCloud(CloudProvider.OPENAI, "gpt-4.1-experimental")
        val openRouter = ModelCapabilityEngine.fromCloud(CloudProvider.OPENROUTER, "qwen/qwen3.8-27b:free")
        val kimi = ModelCapabilityEngine.fromCloud(CloudProvider.KIMI, "moonshot-v1-8k")

        assertTrue(ModelCapabilityEngine.hasNativeAttachmentTransport(openAi, AttachmentRequirement.IMAGE, "image/png"))
        assertTrue(ModelCapabilityEngine.hasNativeAttachmentTransport(openAi, AttachmentRequirement.PDF, "application/pdf"))
        assertTrue(ModelCapabilityEngine.hasNativeAttachmentTransport(openAi, AttachmentRequirement.DOCUMENT, "text/plain"))
        assertFalse(ModelCapabilityEngine.hasNativeAttachmentTransport(openAi, AttachmentRequirement.IMAGE, "image/heic"))
        assertEquals(CapabilityStatus.UNKNOWN, unknownOpenAi.status(Capability.IMAGE_UNDERSTANDING))
        assertEquals(CompatibilityDecision.BLOCK, ModelCapabilityEngine.check(
            unknownOpenAi, AttachmentRequirement.IMAGE, "image/jpeg", 100,
        ).decision)
        assertEquals(CapabilityStatus.UNKNOWN, openRouter.status(Capability.IMAGE_UNDERSTANDING))
        assertEquals(CapabilityStatus.UNKNOWN, kimi.status(Capability.IMAGE_UNDERSTANDING))
    }

    @Test fun providerAndModelNamesDoNotClaimStructuredOutput() {
        val firstParty = ModelCapabilityEngine.fromCloud(CloudProvider.OPENAI, "unreviewed-model")
        val custom = ModelCapabilityEngine.fromProvider("openrouter", "model-with-structured-in-name")
        assertEquals(CapabilityStatus.UNKNOWN, firstParty.status(Capability.STRUCTURED_OUTPUT))
        assertEquals(CapabilityStatus.UNKNOWN, custom.status(Capability.STRUCTURED_OUTPUT))
        assertEquals(CapabilityStatus.UNKNOWN, custom.status(Capability.JSON_OUTPUT))
    }

    @Test fun localModelsDoNotClaimNativeSchemaFromTextGeneration() {
        val descriptor = ModelCapabilityEngine.fromLocal(local("plain"), textCaps, mmprojLoaded = false)
        assertEquals(CapabilityStatus.UNKNOWN, descriptor.status(Capability.STRUCTURED_OUTPUT))
        assertEquals(CapabilityStatus.UNKNOWN, descriptor.status(Capability.JSON_OUTPUT))
    }

    @Test fun extractedPromptTextDoesNotRequireNativeMimeTransport() {
        val gemini = ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, "gemini-2.5-flash")
        val anthropic = ModelCapabilityEngine.fromCloud(CloudProvider.ANTHROPIC, "claude-sonnet-4-5")

        listOf(gemini, anthropic).forEach { descriptor ->
            // This remains a native MIME check and must not be weakened.
            assertEquals(
                CompatibilityDecision.BLOCK,
                ModelCapabilityEngine.check(descriptor, AttachmentRequirement.TEXT, "text/plain", 100).decision,
            )
            // Extracted text is prompt content, so only text capability/readiness/size apply.
            assertEquals(CompatibilityDecision.ALLOW, ModelCapabilityEngine.checkPromptText(descriptor, 100).decision)
        }
    }

    @Test fun promptTextStillHonorsSizeAndModelReadiness() {
        val descriptor = ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, "gemini-2.5-flash")
        val sizeLimited = descriptor.copy(limits = CapabilityLimit(maxFileSizeBytes = 8L))
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.checkPromptText(sizeLimited, 9L).decision,
        )
        val unavailable = descriptor.copy(
            readiness = ModelReadiness(availability = ModelAvailability.UNAVAILABLE, reason = "not ready"),
        )
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.checkPromptText(unavailable, 1L).decision,
        )
    }

    @Test fun unavailableLocalMetadataOnlyEnablesTextWhenAContextIsActuallyLoaded() {
        assertTrue(ModelCapabilities.hasTextRuntime(ModelCapabilities.UNKNOWN_DESC, contextTokens = 4096))
        assertFalse(ModelCapabilities.hasTextRuntime(ModelCapabilities.UNKNOWN_DESC, contextTokens = 0))
        assertTrue(ModelCapabilities.hasTextRuntime("llama model", contextTokens = 0))
    }

    @Test fun geminiAdvertisesOnlyImplementedPdfImageAndSupportedVideoRoutes() {
        val local = ModelCapabilityEngine.fromLocal(local("llama-3.1-8b"), textCaps, mmprojLoaded = false)
        val cloud = ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, "gemini-2.5-flash")
        listOf(local).forEach { descriptor ->
            assertEquals(CapabilityStatus.UNSUPPORTED, descriptor.status(Capability.DOCUMENT_INPUT))
            assertEquals(CapabilityStatus.UNSUPPORTED, descriptor.status(Capability.PDF_INPUT))
            assertEquals(CapabilityStatus.UNSUPPORTED, descriptor.status(Capability.VIDEO_INPUT))
            assertEquals(CapabilityStatus.UNSUPPORTED, descriptor.status(Capability.VIDEO_UNDERSTANDING))
        }
        assertEquals(CapabilityStatus.UNSUPPORTED, cloud.status(Capability.DOCUMENT_INPUT))
        assertEquals(CapabilityStatus.SUPPORTED_WITH_LIMITS, cloud.status(Capability.PDF_INPUT))
        assertEquals(CapabilityStatus.SUPPORTED_WITH_LIMITS, cloud.status(Capability.VIDEO_UNDERSTANDING))
        assertTrue(ModelCapabilityEngine.hasNativeAttachmentTransport(cloud, AttachmentRequirement.VIDEO, "video/mp4"))
        assertFalse(ModelCapabilityEngine.hasNativeAttachmentTransport(cloud, AttachmentRequirement.VIDEO, "application/octet-stream"))
    }

    @Test fun capabilityIsNotFeasibility() {
        val model = local("llama-7b").copy(ramRequiredMb = 4096)
        val descriptor = ModelCapabilityEngine.fromLocal(
            model,
            textCaps,
            mmprojLoaded = false,
            availableRamMb = 1800,
        )
        assertEquals(CapabilityStatus.SUPPORTED, descriptor.status(Capability.TEXT_INPUT))
        assertEquals(ModelAvailability.AVAILABLE, descriptor.readiness.availability)
        assertEquals(ModelFeasibility.INSUFFICIENT_RESOURCES, descriptor.readiness.feasibility)
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.check(descriptor, AttachmentRequirement.TEXT, "text/plain", 10).decision,
        )
    }

    @Test fun unavailableModelBlocksBeforeAttachmentCapability() {
        val descriptor = ModelCapabilityEngine.fromLocal(
            local("llama-3.1-8b"),
            textCaps,
            mmprojLoaded = false,
            modelAvailable = false,
        )
        assertEquals(ModelAvailability.UNAVAILABLE, descriptor.readiness.availability)
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.check(descriptor, AttachmentRequirement.TEXT, "text/plain", 10).decision,
        )
    }

    @Test fun sufficientResourcesAreFeasible() {
        val descriptor = ModelCapabilityEngine.fromLocal(
            local("llama-3.1-8b").copy(ramRequiredMb = 2048),
            textCaps,
            mmprojLoaded = false,
            availableRamMb = 4096,
        )
        assertEquals(ModelFeasibility.FEASIBLE, descriptor.readiness.feasibility)
        assertEquals(
            CompatibilityDecision.ALLOW,
            ModelCapabilityEngine.check(descriptor, AttachmentRequirement.TEXT, "text/plain", 10).decision,
        )
    }

    @Test fun unknownResourcesRemainUnknownInsteadOfClaimingFeasibility() {
        val descriptor = ModelCapabilityEngine.fromLocal(
            local("llama-3.1-8b").copy(ramRequiredMb = 2048),
            textCaps,
            mmprojLoaded = false,
            availableRamMb = null,
        )
        assertEquals(ModelFeasibility.UNKNOWN, descriptor.readiness.feasibility)
    }

    @Test fun openAiAndAnthropicAdvertiseOnlyImplementedNativeDocumentRoutes() {
        val openAi = ModelCapabilityEngine.fromCloud(CloudProvider.OPENAI, "gpt-4.1")
        assertEquals(CapabilityStatus.SUPPORTED_WITH_LIMITS, openAi.status(Capability.DOCUMENT_INPUT))
        assertEquals(CapabilityStatus.SUPPORTED_WITH_LIMITS, openAi.status(Capability.PDF_INPUT))
        assertEquals(CapabilityStatus.UNSUPPORTED, openAi.status(Capability.VIDEO_UNDERSTANDING))
        assertEquals(
            CompatibilityDecision.ALLOW_WITH_WARNING,
            ModelCapabilityEngine.check(openAi, AttachmentRequirement.PDF, "application/pdf", 100).decision,
        )

        val anthropic = ModelCapabilityEngine.fromCloud(CloudProvider.ANTHROPIC, "claude-sonnet-4-5")
        assertEquals(CapabilityStatus.UNSUPPORTED, anthropic.status(Capability.DOCUMENT_INPUT))
        assertEquals(CapabilityStatus.SUPPORTED_WITH_LIMITS, anthropic.status(Capability.PDF_INPUT))
        assertEquals(CapabilityStatus.SUPPORTED, anthropic.status(Capability.IMAGE_UNDERSTANDING))
    }

    @Test fun unknownFutureProviderFailsClosedUntilAProfileIsRegistered() {
        val unknown = ModelCapabilityEngine.fromProvider("future-provider", "future-model-1")
        assertEquals(CapabilityStatus.UNKNOWN, unknown.status(Capability.IMAGE_UNDERSTANDING))
        assertEquals(CapabilityStatus.UNKNOWN, unknown.status(Capability.VIDEO_GENERATION))
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.check(unknown, AttachmentRequirement.IMAGE, "image/png", 100).decision,
        )
        assertFalse(ModelCapabilityEngine.hasNativeAttachmentTransport(unknown, AttachmentRequirement.IMAGE, "image/png"))
    }

    @Test fun userProfileAddsFutureModelWithoutEditingTheEngine() {
        ModelCapabilityEngine.registerProfile(
            ModelCapabilityProfile(
                profileId = "user-future-vision-v1",
                providerId = "future-provider",
                modelIdPrefixes = setOf("future-vision-"),
                declared = mapOf(
                    Capability.IMAGE_UNDERSTANDING to CapabilityStatus.SUPPORTED,
                    Capability.VISION to CapabilityStatus.SUPPORTED,
                    Capability.MUSIC_GENERATION to CapabilityStatus.SUPPORTED,
                    Capability.VIDEO_GENERATION to CapabilityStatus.SUPPORTED_WITH_LIMITS,
                ),
                limits = CapabilityLimit(
                    maxImages = 2,
                    maxFileSizeBytes = 8L * 1024L * 1024L,
                    supportedMimeTypes = setOf("image/png", "image/jpeg"),
                ),
                nativeAttachmentRequirements = setOf(AttachmentRequirement.IMAGE),
            ),
        )

        val descriptor = ModelCapabilityEngine.fromProvider("future-provider", "future-vision-2027")
        assertEquals("user-future-vision-v1", descriptor.profileId)
        assertEquals(CapabilityStatus.SUPPORTED, descriptor.status(Capability.MUSIC_GENERATION))
        assertEquals(CapabilityStatus.SUPPORTED_WITH_LIMITS, descriptor.status(Capability.VIDEO_GENERATION))
        assertTrue(ModelCapabilityEngine.hasNativeAttachmentTransport(descriptor, AttachmentRequirement.IMAGE, "image/png"))
    }

    @Test fun generationDeclarationWithoutRouteIsBlocked() {
        ModelCapabilityEngine.registerProfile(
            ModelCapabilityProfile(
                profileId = "declared-image-only",
                providerId = "future-provider",
                modelIds = setOf("image-model"),
                declared = mapOf(Capability.IMAGE_GENERATION to CapabilityStatus.SUPPORTED),
            ),
        )
        val result = ModelCapabilityEngine.checkGeneration(
            ModelCapabilityEngine.fromProvider("future-provider", "image-model"),
            GenerationRequirement.IMAGE,
        )
        assertEquals(CompatibilityDecision.BLOCK, result.decision)
        assertTrue(result.reason.contains("route"))
    }

    @Test fun generationRouteAllowsVerifiedCapability() {
        ModelCapabilityEngine.registerProfile(
            ModelCapabilityProfile(
                profileId = "routed-image",
                providerId = "future-provider",
                modelIds = setOf("image-model"),
                declared = mapOf(Capability.IMAGE_GENERATION to CapabilityStatus.SUPPORTED),
                generationRoutes = mapOf(GenerationRequirement.IMAGE to "image.pollinations.v1"),
            ),
        )
        GenerationRouteCatalog.register(
            testRoute("image.pollinations.v1", GenerationRequirement.IMAGE, "pollinations"),
            testBinding("image.pollinations.v1", "pollinations", GenerationRequirement.IMAGE),
        )
        val result = ModelCapabilityEngine.checkGeneration(
            ModelCapabilityEngine.fromProvider("future-provider", "image-model"),
            GenerationRequirement.IMAGE,
        )
        assertEquals(CompatibilityDecision.ALLOW, result.decision)
        assertEquals("image.pollinations.v1", result.routeId)
    }

    @Test fun unknownAndUnsupportedGenerationRemainBlocked() {
        val unknown = ModelCapabilityEngine.fromProvider("future-provider", "unknown-model")
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.checkGeneration(unknown, GenerationRequirement.MUSIC).decision,
        )
        ModelCapabilityEngine.registerProfile(
            ModelCapabilityProfile(
                profileId = "no-video",
                providerId = "future-provider",
                modelIds = setOf("text-model"),
                declared = mapOf(Capability.VIDEO_GENERATION to CapabilityStatus.UNSUPPORTED),
                generationRoutes = mapOf(GenerationRequirement.VIDEO to "video-route"),
            ),
        )
        val unsupported = ModelCapabilityEngine.fromProvider("future-provider", "text-model")
        assertEquals(
            CompatibilityDecision.BLOCK,
            ModelCapabilityEngine.checkGeneration(unsupported, GenerationRequirement.VIDEO).decision,
        )
    }

    @Test fun unregisteredGenerationRouteIsBlockedEvenWhenCapabilityIsDeclared() {
        ModelCapabilityEngine.registerProfile(
            ModelCapabilityProfile(
                profileId = "unregistered-route",
                providerId = "future-provider",
                modelIds = setOf("route-model"),
                declared = mapOf(Capability.IMAGE_GENERATION to CapabilityStatus.SUPPORTED),
                generationRoutes = mapOf(GenerationRequirement.IMAGE to "not-registered"),
            ),
        )
        val result = ModelCapabilityEngine.checkGeneration(
            ModelCapabilityEngine.fromProvider("future-provider", "route-model"),
            GenerationRequirement.IMAGE,
        )
        assertEquals(CompatibilityDecision.BLOCK, result.decision)
        assertTrue(result.reason.contains("registered executable provider binding"))
    }

    @Test fun musicAndVideoRemainBlockedWithoutRealProviderBindings() {
        listOf(
            GenerationRequirement.MUSIC to Capability.MUSIC_GENERATION,
            GenerationRequirement.VIDEO to Capability.VIDEO_GENERATION,
        ).forEach { (requirement, capability) ->
            val modelId = "model-${requirement.name.lowercase()}"
            val routeId = "${requirement.name.lowercase()}.unbound"
            ModelCapabilityEngine.registerProfile(
                ModelCapabilityProfile(
                    profileId = "profile-$modelId",
                    providerId = "future-provider",
                    modelIds = setOf(modelId),
                    declared = mapOf(capability to CapabilityStatus.SUPPORTED),
                    generationRoutes = mapOf(requirement to routeId),
                ),
            )
            val compatibility = ModelCapabilityEngine.checkGeneration(
                ModelCapabilityEngine.fromProvider("future-provider", modelId),
                requirement,
                GenerationRequest(prompt = "A test prompt", durationSeconds = 8),
            )
            assertEquals(CompatibilityDecision.BLOCK, compatibility.decision)
            assertTrue(compatibility.reason.contains("binding"))
        }
    }

    @Test fun musicAndVideoRequestsValidatePromptDurationMimeCodecAndSize() {
        listOf(
            Triple(GenerationRequirement.MUSIC, Capability.MUSIC_GENERATION, "audio/mpeg"),
            Triple(GenerationRequirement.VIDEO, Capability.VIDEO_GENERATION, "video/mp4"),
        ).forEach { (requirement, capability, mime) ->
            val modelId = "fixture-${requirement.name.lowercase()}"
            val routeId = "${requirement.name.lowercase()}.fixture.v1"
            val providerId = "fixture-provider"
            val contract = GenerationInputContract(
                maxPromptChars = 40,
                minDurationSeconds = 5,
                maxDurationSeconds = 20,
                supportedCodecs = setOf("aac", "h264"),
                supportedAspectRatios = if (requirement == GenerationRequirement.VIDEO) setOf("16:9", "9:16") else emptySet(),
                maxOutputBytes = 1_000L,
            )
            GenerationRouteCatalog.register(
                testRoute(routeId, requirement, providerId, contract, mime),
                testBinding(routeId, providerId, requirement),
            )
            ModelCapabilityEngine.registerProfile(
                ModelCapabilityProfile(
                    profileId = "profile-$modelId",
                    providerId = "future-provider",
                    modelIds = setOf(modelId),
                    declared = mapOf(capability to CapabilityStatus.SUPPORTED),
                    generationRoutes = mapOf(requirement to routeId),
                ),
            )
            val descriptor = ModelCapabilityEngine.fromProvider("future-provider", modelId)
            val invalid = ModelCapabilityEngine.checkGeneration(
                descriptor,
                requirement,
                GenerationRequest(
                    prompt = "x".repeat(41),
                    outputMimeType = "application/x-unknown",
                    durationSeconds = 21,
                    codec = "unknown",
                    maxOutputBytes = 1_001L,
                    aspectRatio = "4:3",
                ),
            )
            assertEquals(CompatibilityDecision.BLOCK, invalid.decision)
            assertEquals(6, invalid.inputErrors.size)
            val valid = ModelCapabilityEngine.checkGeneration(
                descriptor,
                requirement,
                GenerationRequest(
                    prompt = "A clear scene",
                    outputMimeType = mime,
                    durationSeconds = 8,
                    codec = if (requirement == GenerationRequirement.MUSIC) "aac" else "h264",
                    maxOutputBytes = 900L,
                    aspectRatio = if (requirement == GenerationRequirement.VIDEO) "9:16" else null,
                ),
            )
            assertEquals(CompatibilityDecision.ALLOW, valid.decision)
        }
    }

    @Test fun providerOutputMustMatchMimeSizeAndCodecContract() {
        val route = testRoute(
            id = "video.output.fixture",
            requirement = GenerationRequirement.VIDEO,
            providerId = "fixture-provider",
            input = GenerationInputContract(maxOutputBytes = 10L),
            outputMime = "video/mp4",
        ).copy(output = GenerationOutputContract(setOf("video/mp4"), setOf("h264")))

        assertTrue(GenerationContractValidator.outputErrors(
            route,
            GeneratedMediaPayload(ByteArray(11), "video/mp4", "h264"),
        ).contains("Provider output exceeds the route's maximum byte size."))
        assertTrue(GenerationContractValidator.outputErrors(
            route,
            GeneratedMediaPayload(ByteArray(3), "video/mp4", "h264"),
            requestedMaxOutputBytes = 2L,
        ).contains("Provider output exceeds the route's maximum byte size."))
        assertTrue(GenerationContractValidator.outputErrors(
            route,
            GeneratedMediaPayload(byteArrayOf(1), "video/webm", "vp9"),
        ).containsAll(listOf(
            "Provider output MIME type does not match the route contract.",
            "Provider output codec does not match the route contract.",
        )))
        assertTrue(GenerationContractValidator.outputErrors(
            route,
            GeneratedMediaPayload(byteArrayOf(1), "video/mp4", null),
        ).contains("Provider output omitted the codec required by the route contract."))
    }

    @Test fun imageInputsRequirePairedSupportedDimensionsAndNonBlankPrompt() {
        val routeId = "image.dimensions.fixture"
        val providerId = "image-fixture"
        val requirement = GenerationRequirement.IMAGE
        val contract = GenerationInputContract(
            minWidth = 256,
            maxWidth = 2048,
            minHeight = 256,
            maxHeight = 2048,
            maxOutputBytes = 10_000L,
        )
        GenerationRouteCatalog.register(
            testRoute(routeId, requirement, providerId, contract, "image/png"),
            testBinding(routeId, providerId, requirement),
        )
        val descriptor = ModelCapabilityEngine.fromProvider(providerId, "image-test").copy(
            generationRoutes = mapOf(requirement to routeId),
        )
        val missingDimension = ModelCapabilityEngine.checkGeneration(
            descriptor, requirement, GenerationRequest(prompt = "image", width = 512),
        )
        assertEquals(CompatibilityDecision.BLOCK, missingDimension.decision)
        assertTrue(missingDimension.inputErrors.any { it.contains("supplied together") })

        val outOfRange = ModelCapabilityEngine.checkGeneration(
            descriptor, requirement, GenerationRequest(prompt = "image", width = 128, height = 512),
        )
        assertEquals(CompatibilityDecision.BLOCK, outOfRange.decision)
        assertTrue(outOfRange.inputErrors.any { it.contains("width") })

        val blank = ModelCapabilityEngine.checkGeneration(
            descriptor, requirement, GenerationRequest(prompt = "  ", width = 512, height = 512),
        )
        assertEquals(CompatibilityDecision.BLOCK, blank.decision)
        assertTrue(blank.inputErrors.any { it.contains("non-empty prompt") })
    }

    @Test fun generationRejectsDurationWhenRouteDoesNotAcceptDuration() {
        val requirement = GenerationRequirement.VIDEO
        val routeId = "video.no-duration.fixture"
        val providerId = "video-fixture"
        GenerationRouteCatalog.register(
            testRoute(routeId, requirement, providerId, outputMime = "video/mp4"),
            testBinding(routeId, providerId, requirement),
        )
        val descriptor = ModelCapabilityEngine.fromProvider(providerId, "video-test").copy(
            generationRoutes = mapOf(requirement to routeId),
        )
        val result = ModelCapabilityEngine.checkGeneration(
            descriptor,
            requirement,
            GenerationRequest(prompt = "clip", durationSeconds = 8),
        )
        assertEquals(CompatibilityDecision.BLOCK, result.decision)
        assertTrue(result.inputErrors.any { it.contains("does not accept a duration") })
    }
}
