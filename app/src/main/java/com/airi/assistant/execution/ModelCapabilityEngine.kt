package com.airi.assistant.execution

import com.airi.assistant.ai.ModelCapabilities
import com.airi.assistant.ai.ModelInfo

/** Single source of truth for model/input/output compatibility decisions. */
enum class Capability {
    TEXT_INPUT,
    TEXT_GENERATION,
    IMAGE_INPUT,
    IMAGE_UNDERSTANDING,
    IMAGE_GENERATION,
    AUDIO_INPUT,
    AUDIO_UNDERSTANDING,
    AUDIO_GENERATION,
    MUSIC_GENERATION,
    VIDEO_INPUT,
    VIDEO_UNDERSTANDING,
    VIDEO_GENERATION,
    DOCUMENT_INPUT,
    DOCUMENT_GENERATION,
    PDF_INPUT,
    FILE_GENERATION,
    OCR,
    TOOL_CALLING,
    FUNCTION_CALLING,
    STRUCTURED_OUTPUT,
    JSON_OUTPUT,
    STREAMING,
    VISION,
    LONG_CONTEXT,
}

enum class CapabilityStatus { SUPPORTED, UNSUPPORTED, SUPPORTED_WITH_LIMITS, UNKNOWN, TEMPORARILY_UNAVAILABLE }

enum class CapabilityConfidence { VERIFIED, DECLARED, INFERRED, UNKNOWN }

enum class CapabilityProfileSource { BUILTIN, USER, RUNTIME }

enum class AttachmentRequirement { TEXT, IMAGE, VIDEO, AUDIO, DOCUMENT, PDF }
enum class GenerationRequirement { IMAGE, AUDIO, MUSIC, VIDEO, DOCUMENT, FILE }
enum class GenerationExecutionMode { SYNCHRONOUS, ASYNC_JOB_POLL }

data class GenerationInputContract(
    val maxPromptChars: Int = 4_000,
    val minWidth: Int? = null,
    val maxWidth: Int? = null,
    val minHeight: Int? = null,
    val maxHeight: Int? = null,
    val minDurationSeconds: Int? = null,
    val maxDurationSeconds: Int? = null,
    val supportedCodecs: Set<String> = emptySet(),
    val supportedAspectRatios: Set<String> = emptySet(),
    val maxOutputBytes: Long = 25L * 1024L * 1024L,
)

data class GenerationOutputContract(
    val mimeTypes: Set<String>,
    val codecs: Set<String> = emptySet(),
)

data class GenerationRequest(
    val prompt: String,
    val outputMimeType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationSeconds: Int? = null,
    val codec: String? = null,
    val maxOutputBytes: Long? = null,
    val aspectRatio: String? = null,
)

data class GeneratedMediaPayload(
    val bytes: ByteArray,
    val mimeType: String,
    val codec: String? = null,
)

/** A route is executable only while its concrete provider binding is registered. */
interface GenerationProviderBinding {
    val routeId: String
    val providerId: String
    val requirement: GenerationRequirement
    val descriptor: ModelCapabilityDescriptor
    suspend fun generate(request: GenerationRequest): GeneratedMediaPayload
}

data class GenerationRoute(
    val id: String,
    val requirement: GenerationRequirement,
    val providerId: String,
    val input: GenerationInputContract = GenerationInputContract(),
    val output: GenerationOutputContract,
    val executionMode: GenerationExecutionMode = GenerationExecutionMode.SYNCHRONOUS,
    /** Retained for serialized/source compatibility; never substitutes for a binding. */
    val executable: Boolean = true,
)

/** Central allow-list of routes that have an actual provider binding. */
object GenerationRouteCatalog {
    private val routes = linkedMapOf<String, GenerationRoute>()
    private val bindings = linkedMapOf<String, GenerationProviderBinding>()

    @Synchronized
    fun register(route: GenerationRoute, binding: GenerationProviderBinding) {
        require(route.id.isNotBlank() && route.providerId.isNotBlank())
        require(route.executable) { "A non-executable generation route cannot be registered" }
        require(route.id == binding.routeId && route.requirement == binding.requirement && route.providerId == binding.providerId) {
            "Generation route and provider binding identity must match exactly"
        }
        require(route.input.maxPromptChars in 1..32_000 && route.input.maxOutputBytes > 0L)
        require((route.input.minWidth == null) == (route.input.maxWidth == null))
        require((route.input.minHeight == null) == (route.input.maxHeight == null))
        require(route.input.minWidth == null || route.input.minWidth > 0 && route.input.minWidth <= route.input.maxWidth!!)
        require(route.input.minHeight == null || route.input.minHeight > 0 && route.input.minHeight <= route.input.maxHeight!!)
        require((route.input.minDurationSeconds == null) == (route.input.maxDurationSeconds == null))
        require(route.input.minDurationSeconds == null || route.input.minDurationSeconds >= 0 && route.input.minDurationSeconds <= route.input.maxDurationSeconds!!)
        require(route.input.supportedCodecs.none { it.isBlank() })
        require(route.input.supportedAspectRatios.none { it.isBlank() })
        require(route.output.mimeTypes.isNotEmpty() && route.output.mimeTypes.all { it.trim().lowercase().substringBefore(';').isNotBlank() })
        routes[route.id] = route
        bindings[route.id] = binding
    }

    @Synchronized
    fun resolve(id: String?, requirement: GenerationRequirement): GenerationRoute? =
        routes[id]?.takeIf {
            it.requirement == requirement && it.executable && bindings[id]?.let { binding ->
                binding.routeId == it.id && binding.providerId == it.providerId && binding.requirement == it.requirement
            } == true
        }

    @Synchronized
    fun binding(id: String?, requirement: GenerationRequirement): GenerationProviderBinding? =
        resolve(id, requirement)?.let { bindings[it.id] }

    @Synchronized
    fun unregister(id: String) {
        bindings.remove(id)
        routes.remove(id)
    }

    @Synchronized
    fun clearRegistered() {
        bindings.clear()
        routes.clear()
    }
}

enum class CompatibilityDecision { ALLOW, ALLOW_WITH_WARNING, BLOCK, ROUTE_TO_COMPATIBLE_MODEL }
enum class ModelAvailability { AVAILABLE, UNAVAILABLE, UNKNOWN }
enum class ModelFeasibility { FEASIBLE, INSUFFICIENT_RESOURCES, UNKNOWN }

data class ModelReadiness(
    val availability: ModelAvailability = ModelAvailability.UNKNOWN,
    val feasibility: ModelFeasibility = ModelFeasibility.UNKNOWN,
    val reason: String = "",
)

data class CapabilityLimit(
    val maxImages: Int? = null,
    val maxFileSizeBytes: Long? = null,
    val maxInputBytes: Long? = null,
    val supportedMimeTypes: Set<String> = emptySet(),
)

/**
 * A capability declaration for a model family or an exact model ID.
 *
 * Profiles are intentionally provider-string based. This lets a user add a
 * future provider without changing [CloudProvider] or this engine. A profile
 * can match exact IDs, prefixes, or regular expressions. Exact IDs should be
 * preferred for safety; patterns are useful for a provider's documented model
 * family and remain declarations until runtime evidence verifies them.
 */
data class ModelCapabilityProfile(
    val profileId: String,
    val providerId: String? = null,
    val modelIds: Set<String> = emptySet(),
    val modelIdPrefixes: Set<String> = emptySet(),
    val modelIdPatterns: List<Regex> = emptyList(),
    val declared: Map<Capability, CapabilityStatus>,
    /** A concrete runtime route is required before an output capability can run. */
    val generationRoutes: Map<GenerationRequirement, String> = emptyMap(),
    val limits: CapabilityLimit = CapabilityLimit(),
    val nativeAttachmentRequirements: Set<AttachmentRequirement> = emptySet(),
    val confidence: CapabilityConfidence = CapabilityConfidence.DECLARED,
    val source: CapabilityProfileSource = CapabilityProfileSource.USER,
    val explanation: String = "",
) {
    init {
        require(profileId.isNotBlank()) { "profileId must not be blank" }
        require(modelIds.isNotEmpty() || modelIdPrefixes.isNotEmpty() || modelIdPatterns.isNotEmpty()) {
            "A capability profile must match at least one model ID, prefix, or pattern"
        }
    }

    fun matches(provider: String?, modelId: String): Boolean {
        val normalizedProvider = provider.orEmpty().trim().lowercase()
        val normalizedModel = modelId.trim().lowercase()
        val providerMatches = providerId.isNullOrBlank() || providerId.trim().lowercase() == normalizedProvider
        if (!providerMatches || normalizedModel.isBlank()) return false
        return normalizedModel in modelIds.mapTo(mutableSetOf()) { it.trim().lowercase() } ||
            modelIdPrefixes.any { normalizedModel.startsWith(it.trim().lowercase()) } ||
            modelIdPatterns.any { it.matches(modelId) || it.matches(normalizedModel) }
    }
}

data class ModelCapabilityDescriptor(
    val modelId: String,
    val displayName: String,
    val providerId: String,
    val runtimeId: String,
    val declared: Map<Capability, CapabilityStatus>,
    val runtime: Map<Capability, CapabilityStatus>,
    val confidence: CapabilityConfidence,
    val limits: CapabilityLimit = CapabilityLimit(),
    val explanation: String = "",
    val readiness: ModelReadiness = ModelReadiness(),
    /** Profile that supplied the declaration, if any. */
    val profileId: String? = null,
    val profileSource: CapabilityProfileSource? = null,
    /** Transport declarations are separate from model modality declarations. */
    val nativeAttachmentRequirements: Set<AttachmentRequirement> = emptySet(),
    val generationRoutes: Map<GenerationRequirement, String> = emptyMap(),
) {
    fun status(capability: Capability): CapabilityStatus =
        runtime[capability] ?: declared[capability] ?: CapabilityStatus.UNKNOWN

    fun isReady(capability: Capability): Boolean =
        status(capability) == CapabilityStatus.SUPPORTED ||
            status(capability) == CapabilityStatus.SUPPORTED_WITH_LIMITS

    fun routeFor(requirement: GenerationRequirement): String? = generationRoutes[requirement]
}

data class AttachmentCompatibility(
    val decision: CompatibilityDecision,
    val status: CapabilityStatus,
    val capability: Capability,
    val reason: String,
    val descriptor: ModelCapabilityDescriptor,
)

/** Output-generation admission result. A declaration alone never proves a usable route. */
data class GenerationCompatibility(
    val decision: CompatibilityDecision,
    val status: CapabilityStatus,
    val capability: Capability,
    val routeId: String?,
    val reason: String,
    val descriptor: ModelCapabilityDescriptor,
    val inputErrors: List<String> = emptyList(),
)

/**
 * Extensible, fail-closed model capability registry.
 *
 * The engine never treats an unknown model as multimodal merely because its
 * provider is known. Official profiles describe reviewed model/adapter pairs;
 * users and future integrations can register profiles without editing this
 * class. A registered declaration still cannot bypass runtime readiness or
 * transport checks.
 */
object ModelCapabilityEngine {
    private const val LOCAL_PROVIDER = "local"
    private const val DEFAULT_LOCAL_FILE_LIMIT = 12L * 1024L * 1024L
    private const val DEFAULT_CLOUD_FILE_LIMIT = 12L * 1024L * 1024L
    private const val DEFAULT_NATIVE_CLOUD_FILE_LIMIT = 20L * 1024L * 1024L

    private val nativeImageMimeTypes = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
    private val openAiFileMimeTypes = setOf(
        "application/pdf", "text/plain", "text/markdown", "application/json", "text/html",
        "text/xml", "application/xml", "application/rtf", "text/rtf",
        "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.oasis.opendocument.text", "text/csv", "text/tsv",
        "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )
    private val geminiVideoMimeTypes = setOf("video/mp4", "video/mpeg", "video/mov", "video/avi", "video/x-flv", "video/mpg", "video/webm", "video/wmv", "video/3gpp")
    private val profileLock = Any()

    private val builtinProfiles = listOf(
        profile(
            id = "gemini-vision-reviewed",
            provider = "gemini",
            ids = setOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-3.5-flash-lite", "gemini-3.6-flash"),
            patterns = listOf(Regex("gemini-(\\d|flash|pro)(?!.*(embed|tts|image|audio|live|computer-use|robotics)).*")),
        ),
        profile(
            id = "openai-vision-reviewed",
            provider = "openai",
            ids = setOf(
                "gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-4.1-mini", "gpt-4.1-nano",
                "gpt-4.5-preview", "gpt-5", "gpt-5-mini", "gpt-5-nano", "o1", "o3", "o3-mini", "o4-mini",
            ),
        ),
        profile(
            id = "anthropic-vision-reviewed",
            provider = "anthropic",
            ids = setOf(
                "claude-haiku-4-5", "claude-sonnet-4-5", "claude-opus-4-1", "claude-sonnet-4-0",
                "claude-opus-4-0", "claude-3-7-sonnet-latest", "claude-3-5-sonnet-latest",
            ),
        ),
    )

    private val userProfiles = LinkedHashMap<String, ModelCapabilityProfile>()

    /** Register or replace a user/future integration profile by [profileId]. */
    fun registerProfile(profile: ModelCapabilityProfile) {
        require(profile.source != CapabilityProfileSource.BUILTIN) {
            "Built-in profiles are owned by AIRI and cannot be registered as user profiles"
        }
        synchronized(profileLock) { userProfiles[profile.profileId] = profile }
    }

    fun unregisterProfile(profileId: String): Boolean = synchronized(profileLock) {
        userProfiles.remove(profileId) != null
    }

    fun registeredProfiles(): List<ModelCapabilityProfile> = synchronized(profileLock) {
        userProfiles.values.toList()
    }

    fun clearRegisteredProfiles() = synchronized(profileLock) { userProfiles.clear() }

    /** Build a descriptor for any provider ID, including user-added providers. */
    fun fromProvider(
        providerId: String,
        modelId: String,
        runtimeEvidence: Map<Capability, CapabilityStatus> = emptyMap(),
        runtimeId: String = providerId,
    ): ModelCapabilityDescriptor {
        val normalizedProvider = providerId.normalizeId()
        val normalizedModel = modelId.normalizeId()
        val profile = matchingProfile(normalizedProvider, normalizedModel)
        val named = normalizedModel.isNotBlank()
        val declared = cloudBaseline(named).toMutableMap()
        if (profile != null) declared.putAll(profile.declared)

        val runtime = runtimeEvidence.toMutableMap()
        // A reviewed profile explicitly declares that the adapter has a native
        // transport for the requirement. It is not inferred from provider name.
        profile?.nativeAttachmentRequirements.orEmpty().forEach { requirement ->
            val capability = requirement.toCapability()
            if (declared[capability] == CapabilityStatus.SUPPORTED ||
                declared[capability] == CapabilityStatus.SUPPORTED_WITH_LIMITS
            ) runtime[capability] = declared[capability]!!
        }

        val limits = profile?.limits ?: CapabilityLimit(maxFileSizeBytes = DEFAULT_CLOUD_FILE_LIMIT)
        val explanation = when {
            profile != null && profile.explanation.isNotBlank() -> profile.explanation
            profile != null -> "Matched capability profile '${profile.profileId}'."
            named -> "No reviewed capability profile exists for this model; unsupported modalities remain unknown and are blocked until verified."
            else -> "No active model ID was supplied; capabilities cannot be verified."
        }
        val confidence = profile?.confidence ?: CapabilityConfidence.UNKNOWN
        return ModelCapabilityDescriptor(
            modelId = normalizedModel,
            displayName = modelId,
            providerId = normalizedProvider,
            runtimeId = runtimeId,
            declared = declared,
            runtime = runtime,
            confidence = confidence,
            limits = limits,
            explanation = explanation,
            readiness = ModelReadiness(
                availability = if (named) ModelAvailability.AVAILABLE else ModelAvailability.UNKNOWN,
                feasibility = ModelFeasibility.UNKNOWN,
            ),
            profileId = profile?.profileId,
            profileSource = profile?.source,
            nativeAttachmentRequirements = profile?.nativeAttachmentRequirements.orEmpty(),
            generationRoutes = profile?.generationRoutes.orEmpty(),
        )
    }

    fun fromCloud(
        provider: CloudProvider,
        modelId: String,
        runtimeEvidence: Map<Capability, CapabilityStatus> = emptyMap(),
    ): ModelCapabilityDescriptor = fromProvider(provider.name, modelId, runtimeEvidence, provider.name)

    fun fromLocal(
        model: ModelInfo,
        capabilities: ModelCapabilities,
        mmprojLoaded: Boolean,
        availableRamMb: Int? = null,
        modelAvailable: Boolean = true,
    ): ModelCapabilityDescriptor {
        val normalizedModel = (model.id.ifBlank { model.fileName }).normalizeId()
        val profile = matchingProfile(LOCAL_PROVIDER, normalizedModel)
        val declaredVision = ModelCapabilities.declaresVision(model) || profile?.declaredVision() == true
        val runtimeVision = when {
            !declaredVision -> CapabilityStatus.UNSUPPORTED
            mmprojLoaded && capabilities.vision -> CapabilityStatus.SUPPORTED
            else -> CapabilityStatus.TEMPORARILY_UNAVAILABLE
        }
        val baseline = localBaseline(model, capabilities, declaredVision).toMutableMap()
        if (profile != null) baseline.putAll(profile.declared)
        baseline[Capability.IMAGE_INPUT] = if (declaredVision) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED
        baseline[Capability.IMAGE_UNDERSTANDING] = if (declaredVision) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED
        baseline[Capability.VISION] = if (declaredVision) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED

        val runtime = baseline.toMutableMap()
        runtime[Capability.IMAGE_INPUT] = runtimeVision
        runtime[Capability.IMAGE_UNDERSTANDING] = runtimeVision
        runtime[Capability.VISION] = runtimeVision
        val feasibility = when {
            model.ramRequiredMb <= 0 || availableRamMb == null -> ModelFeasibility.UNKNOWN
            availableRamMb >= model.ramRequiredMb -> ModelFeasibility.FEASIBLE
            else -> ModelFeasibility.INSUFFICIENT_RESOURCES
        }
        val readinessReason = when {
            !modelAvailable -> "The model is not available in the configured storage path."
            feasibility == ModelFeasibility.INSUFFICIENT_RESOURCES -> "Available memory is below the model's known requirement."
            declaredVision && runtimeVision != CapabilityStatus.SUPPORTED -> "A compatible multimodal projector must be loaded."
            else -> ""
        }
        return ModelCapabilityDescriptor(
            modelId = model.id,
            displayName = model.name,
            providerId = LOCAL_PROVIDER,
            runtimeId = "llama.cpp",
            declared = baseline,
            runtime = runtime,
            confidence = profile?.confidence ?: if (declaredVision) CapabilityConfidence.DECLARED else CapabilityConfidence.VERIFIED,
            limits = profile?.limits ?: CapabilityLimit(
                maxImages = if (runtimeVision == CapabilityStatus.SUPPORTED) 1 else null,
                maxFileSizeBytes = DEFAULT_LOCAL_FILE_LIMIT,
            ),
            explanation = profile?.explanation.orEmpty(),
            readiness = ModelReadiness(
                availability = if (modelAvailable) ModelAvailability.AVAILABLE else ModelAvailability.UNAVAILABLE,
                feasibility = feasibility,
                reason = readinessReason,
            ),
            profileId = profile?.profileId,
            profileSource = profile?.source,
            nativeAttachmentRequirements = profile?.nativeAttachmentRequirements.orEmpty(),
            generationRoutes = profile?.generationRoutes.orEmpty(),
        )
    }

    /** A declaration alone never proves that an executable generation route exists. */
    fun checkGeneration(
        descriptor: ModelCapabilityDescriptor,
        requirement: GenerationRequirement,
        request: GenerationRequest? = null,
    ): GenerationCompatibility {
        val capability = requirement.toCapability()
        val status = descriptor.status(capability)
        val route = descriptor.routeFor(requirement)
        val resolvedRoute = GenerationRouteCatalog.resolve(route, requirement)
        val inputErrors = if (resolvedRoute != null && request != null) {
            validateGenerationRequest(resolvedRoute, request)
        } else {
            emptyList()
        }
        val reason = when {
            descriptor.readiness.availability != ModelAvailability.AVAILABLE -> "The active model is not available."
            descriptor.readiness.feasibility == ModelFeasibility.INSUFFICIENT_RESOURCES -> "The active model does not have sufficient known resources."
            status == CapabilityStatus.UNKNOWN -> "AIRI has not verified this output capability."
            status == CapabilityStatus.UNSUPPORTED -> "The active model does not support this output type."
            route.isNullOrBlank() -> "The capability is declared but no generation route is registered."
            resolvedRoute == null -> "The generation route has no registered executable provider binding or does not match this output type."
            status == CapabilityStatus.TEMPORARILY_UNAVAILABLE -> "The generation route is temporarily unavailable."
            inputErrors.isNotEmpty() -> inputErrors.joinToString(" ")
            else -> ""
        }
        val decision = when {
            reason.isNotBlank() -> CompatibilityDecision.BLOCK
            status == CapabilityStatus.SUPPORTED_WITH_LIMITS -> CompatibilityDecision.ALLOW_WITH_WARNING
            else -> CompatibilityDecision.ALLOW
        }
        return GenerationCompatibility(decision, status, capability, resolvedRoute?.id, reason, descriptor, inputErrors)
    }

    private fun validateGenerationRequest(route: GenerationRoute, request: GenerationRequest): List<String> = buildList {
        val contract = route.input
        if (request.prompt.isBlank()) add("A non-empty prompt is required.")
        if (request.prompt.length > contract.maxPromptChars) add("The prompt exceeds the route's ${contract.maxPromptChars}-character limit.")

        val hasWidth = request.width != null
        val hasHeight = request.height != null
        if (hasWidth != hasHeight) add("Width and height must be supplied together.")
        if (hasWidth && contract.minWidth == null) add("This route does not accept image dimensions.")
        if (hasHeight && contract.minHeight == null) add("This route does not accept image dimensions.")
        request.width?.let { width ->
            val minimum = contract.minWidth
            val maximum = contract.maxWidth
            if (minimum != null && width < minimum || maximum != null && width > maximum) {
                add("The requested width is outside the route's supported range.")
            }
        }
        request.height?.let { height ->
            val minimum = contract.minHeight
            val maximum = contract.maxHeight
            if (minimum != null && height < minimum || maximum != null && height > maximum) {
                add("The requested height is outside the route's supported range.")
            }
        }

        request.durationSeconds?.let { duration ->
            val minimum = contract.minDurationSeconds
            val maximum = contract.maxDurationSeconds
            if (minimum == null || maximum == null) {
                add("This route does not accept a duration parameter.")
            } else if (duration < minimum || duration > maximum) {
                add("The requested duration is outside the route's supported range.")
            }
        }
        request.outputMimeType?.let { mime ->
            if (route.output.mimeTypes.none { it.normalizeMime() == mime.normalizeMime() }) {
                add("The requested output MIME type is not supported by this route.")
            }
        }
        request.codec?.let { codec ->
            if (contract.supportedCodecs.isEmpty() || contract.supportedCodecs.none { it.equals(codec, ignoreCase = true) }) {
                add("The requested codec is not supported by this route.")
            }
        }
        request.aspectRatio?.let { aspectRatio ->
            if (contract.supportedAspectRatios.isEmpty() || aspectRatio !in contract.supportedAspectRatios) {
                add("The requested aspect ratio is not supported by this route.")
            }
        }
        request.maxOutputBytes?.let { size ->
            if (size <= 0L || size > contract.maxOutputBytes) {
                add("The requested output size exceeds the route's safe limit.")
            }
        }
    }

    /** True only when the descriptor and its selected adapter transport agree. */
    fun hasNativeAttachmentTransport(
        descriptor: ModelCapabilityDescriptor,
        requirement: AttachmentRequirement,
        mimeType: String?,
    ): Boolean {
        if (requirement !in descriptor.nativeAttachmentRequirements) return false
        if (!descriptor.isReady(requirement.toCapability())) return false
        val mime = mimeType.normalizeMime()
        return when (requirement) {
            AttachmentRequirement.IMAGE -> mime.isBlank() || mime == "application/octet-stream" || mime in nativeImageMimeTypes
            AttachmentRequirement.PDF -> mime == "application/pdf"
            AttachmentRequirement.TEXT -> true
            AttachmentRequirement.DOCUMENT,
            AttachmentRequirement.VIDEO,
            AttachmentRequirement.AUDIO -> mime.isNotBlank() && mime in descriptor.limits.supportedMimeTypes
        }
    }

    fun check(
        descriptor: ModelCapabilityDescriptor,
        requirement: AttachmentRequirement,
        mimeType: String?,
        sizeBytes: Long?,
        count: Int = 1,
    ): AttachmentCompatibility {
        val capability = requirement.toCapability()
        val status = descriptor.status(capability)
        val limit = descriptor.limits
        val normalizedMime = mimeType.normalizeMime()
        val tooLarge = listOfNotNull(limit.maxFileSizeBytes, limit.maxInputBytes)
            .minOrNull()?.let { sizeBytes != null && sizeBytes > it } == true
        val tooMany = requirement == AttachmentRequirement.IMAGE && limit.maxImages?.let { count > it } == true
        val unsupportedMime = limit.supportedMimeTypes.isNotEmpty() && normalizedMime.isNotBlank() && normalizedMime !in limit.supportedMimeTypes
        val reason = when {
            descriptor.readiness.availability == ModelAvailability.UNAVAILABLE -> descriptor.readiness.reason.ifBlank { "The active model is unavailable." }
            descriptor.readiness.availability == ModelAvailability.UNKNOWN -> "The active model has not been verified."
            descriptor.readiness.feasibility == ModelFeasibility.INSUFFICIENT_RESOURCES -> descriptor.readiness.reason.ifBlank { "Device resources are insufficient for this model." }
            tooLarge -> "The attachment exceeds the model's known size limit."
            tooMany -> "The number of images exceeds the model's known limit."
            unsupportedMime -> "This MIME type is not supported by the active model profile."
            status == CapabilityStatus.TEMPORARILY_UNAVAILABLE -> descriptor.explanation.ifBlank { "The capability is declared but the runtime is not ready." }
            status == CapabilityStatus.UNKNOWN -> "AIRI has not verified this capability for the active model."
            status == CapabilityStatus.UNSUPPORTED -> "The active model does not support this input type."
            else -> ""
        }
        val decision = when {
            descriptor.readiness.availability != ModelAvailability.AVAILABLE ||
                descriptor.readiness.feasibility == ModelFeasibility.INSUFFICIENT_RESOURCES ||
                tooLarge || tooMany || unsupportedMime ||
                status == CapabilityStatus.UNSUPPORTED || status == CapabilityStatus.UNKNOWN ||
                status == CapabilityStatus.TEMPORARILY_UNAVAILABLE -> CompatibilityDecision.BLOCK
            status == CapabilityStatus.SUPPORTED_WITH_LIMITS -> CompatibilityDecision.ALLOW_WITH_WARNING
            else -> CompatibilityDecision.ALLOW
        }
        return AttachmentCompatibility(decision, status, capability, reason, descriptor)
    }

    /**
     * Check text that AIRI has already extracted and will place in the prompt.
     * It is text input, not a provider-native file upload, so native MIME
     * allowlists must not reject it. Readiness, text capability, and size
     * limits are still enforced by the same compatibility engine.
     */
    fun checkPromptText(
        descriptor: ModelCapabilityDescriptor,
        sizeBytes: Long?,
    ): AttachmentCompatibility = check(
        descriptor = descriptor,
        requirement = AttachmentRequirement.TEXT,
        mimeType = null,
        sizeBytes = sizeBytes,
    )

    private fun matchingProfile(providerId: String, modelId: String): ModelCapabilityProfile? {
        val userMatch = synchronized(profileLock) {
            userProfiles.values.firstOrNull { it.matches(providerId, modelId) }
        }
        return userMatch ?: builtinProfiles.firstOrNull { it.matches(providerId, modelId) }
    }

    private fun cloudBaseline(named: Boolean): Map<Capability, CapabilityStatus> {
        val unknown = Capability.entries.associateWith { CapabilityStatus.UNKNOWN }.toMutableMap()
        unknown[Capability.TEXT_INPUT] = if (named) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN
        unknown[Capability.TEXT_GENERATION] = if (named) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN
        unknown[Capability.STREAMING] = if (named) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN
        // Provider/model identity is not capability evidence. Adapter and model
        // profiles (or runtime discovery) must supply these values explicitly.
        return unknown
    }

    private fun localBaseline(
        model: ModelInfo,
        capabilities: ModelCapabilities,
        declaredVision: Boolean,
    ): Map<Capability, CapabilityStatus> = Capability.entries.associateWith { CapabilityStatus.UNKNOWN }.toMutableMap().apply {
        put(Capability.TEXT_INPUT, if (capabilities.text) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN)
        put(Capability.TEXT_GENERATION, if (capabilities.text) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN)
        put(Capability.IMAGE_INPUT, if (declaredVision) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED)
        put(Capability.IMAGE_UNDERSTANDING, if (declaredVision) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED)
        put(Capability.VISION, if (declaredVision) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED)
        put(Capability.AUDIO_INPUT, CapabilityStatus.UNSUPPORTED)
        put(Capability.AUDIO_UNDERSTANDING, CapabilityStatus.UNSUPPORTED)
        put(Capability.VIDEO_INPUT, CapabilityStatus.UNSUPPORTED)
        put(Capability.VIDEO_UNDERSTANDING, CapabilityStatus.UNSUPPORTED)
        put(Capability.DOCUMENT_INPUT, CapabilityStatus.UNSUPPORTED)
        put(Capability.PDF_INPUT, CapabilityStatus.UNSUPPORTED)
        put(Capability.OCR, if (declaredVision) CapabilityStatus.UNKNOWN else CapabilityStatus.UNSUPPORTED)
        put(Capability.TOOL_CALLING, if (capabilities.toolCalling) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN)
        put(Capability.FUNCTION_CALLING, if (capabilities.toolCalling) CapabilityStatus.SUPPORTED else CapabilityStatus.UNKNOWN)
        put(Capability.STREAMING, CapabilityStatus.SUPPORTED)
        // Local text generation can use the canonical JSON fence fallback, but
        // native schema enforcement is unknown until the loaded runtime proves it.
        put(Capability.STRUCTURED_OUTPUT, CapabilityStatus.UNKNOWN)
        put(Capability.JSON_OUTPUT, CapabilityStatus.UNKNOWN)
        put(Capability.LONG_CONTEXT, if (model.contextSize >= 8192) CapabilityStatus.SUPPORTED else CapabilityStatus.SUPPORTED_WITH_LIMITS)
    }

    private fun profile(
        id: String,
        provider: String,
        ids: Set<String>,
        patterns: List<Regex> = emptyList(),
    ): ModelCapabilityProfile {
        val supportsOpenAiDocuments = provider == "openai"
        val supportsGeminiVideo = provider == "gemini"
        val nativeRequirements = buildSet {
            add(AttachmentRequirement.IMAGE)
            add(AttachmentRequirement.PDF)
            if (supportsOpenAiDocuments) add(AttachmentRequirement.DOCUMENT)
            if (supportsGeminiVideo) add(AttachmentRequirement.VIDEO)
        }
        val supportedMimes = buildSet {
            addAll(nativeImageMimeTypes)
            add("application/pdf")
            if (supportsOpenAiDocuments) addAll(openAiFileMimeTypes)
            if (supportsGeminiVideo) addAll(geminiVideoMimeTypes)
        }
        val declared = buildMap {
            put(Capability.IMAGE_INPUT, CapabilityStatus.SUPPORTED)
            put(Capability.IMAGE_UNDERSTANDING, CapabilityStatus.SUPPORTED)
            put(Capability.VISION, CapabilityStatus.SUPPORTED)
            put(Capability.PDF_INPUT, CapabilityStatus.SUPPORTED_WITH_LIMITS)
            put(Capability.DOCUMENT_INPUT, if (supportsOpenAiDocuments) CapabilityStatus.SUPPORTED_WITH_LIMITS else CapabilityStatus.UNSUPPORTED)
            put(Capability.VIDEO_INPUT, if (supportsGeminiVideo) CapabilityStatus.SUPPORTED_WITH_LIMITS else CapabilityStatus.UNSUPPORTED)
            put(Capability.VIDEO_UNDERSTANDING, if (supportsGeminiVideo) CapabilityStatus.SUPPORTED_WITH_LIMITS else CapabilityStatus.UNSUPPORTED)
            put(Capability.AUDIO_INPUT, CapabilityStatus.UNSUPPORTED)
            put(Capability.AUDIO_UNDERSTANDING, CapabilityStatus.UNSUPPORTED)
            put(Capability.AUDIO_GENERATION, CapabilityStatus.UNSUPPORTED)
            put(Capability.MUSIC_GENERATION, CapabilityStatus.UNSUPPORTED)
            put(Capability.VIDEO_GENERATION, CapabilityStatus.UNSUPPORTED)
            put(Capability.DOCUMENT_GENERATION, CapabilityStatus.UNSUPPORTED)
            put(Capability.FILE_GENERATION, CapabilityStatus.UNSUPPORTED)
            put(Capability.IMAGE_GENERATION, CapabilityStatus.UNSUPPORTED)
            put(Capability.OCR, CapabilityStatus.UNSUPPORTED)
            put(Capability.TOOL_CALLING, CapabilityStatus.SUPPORTED)
            put(Capability.FUNCTION_CALLING, CapabilityStatus.SUPPORTED)
            // Native structured output is a model-specific property and is not
            // inferred from the transport provider.
            put(Capability.STRUCTURED_OUTPUT, CapabilityStatus.SUPPORTED)
            put(Capability.JSON_OUTPUT, CapabilityStatus.SUPPORTED)
        }
        return ModelCapabilityProfile(
        profileId = id,
        providerId = provider,
        modelIds = ids,
            modelIdPatterns = patterns,
        declared = declared,
        limits = CapabilityLimit(
            maxImages = 4,
            maxFileSizeBytes = DEFAULT_NATIVE_CLOUD_FILE_LIMIT,
            supportedMimeTypes = supportedMimes,
        ),
        nativeAttachmentRequirements = nativeRequirements,
        confidence = CapabilityConfidence.DECLARED,
        source = CapabilityProfileSource.BUILTIN,
        explanation = when {
            supportsOpenAiDocuments -> "Reviewed OpenAI Responses transport for images, PDFs, and supported document files."
            supportsGeminiVideo -> "Reviewed Gemini inline media transport for images, PDFs, and supported video MIME types."
            else -> "Reviewed provider transport for native images and PDF documents."
        },
        )
    }

    private fun GenerationRequirement.toCapability(): Capability = when (this) {
        GenerationRequirement.IMAGE -> Capability.IMAGE_GENERATION
        GenerationRequirement.AUDIO -> Capability.AUDIO_GENERATION
        GenerationRequirement.MUSIC -> Capability.MUSIC_GENERATION
        GenerationRequirement.VIDEO -> Capability.VIDEO_GENERATION
        GenerationRequirement.DOCUMENT -> Capability.DOCUMENT_GENERATION
        GenerationRequirement.FILE -> Capability.FILE_GENERATION
    }

    private fun ModelCapabilityProfile.declaredVision(): Boolean =
        declared[Capability.VISION] in setOf(CapabilityStatus.SUPPORTED, CapabilityStatus.SUPPORTED_WITH_LIMITS) ||
            declared[Capability.IMAGE_UNDERSTANDING] in setOf(CapabilityStatus.SUPPORTED, CapabilityStatus.SUPPORTED_WITH_LIMITS)

    private fun AttachmentRequirement.toCapability(): Capability = when (this) {
        AttachmentRequirement.TEXT -> Capability.TEXT_INPUT
        AttachmentRequirement.IMAGE -> Capability.IMAGE_UNDERSTANDING
        AttachmentRequirement.VIDEO -> Capability.VIDEO_UNDERSTANDING
        AttachmentRequirement.AUDIO -> Capability.AUDIO_UNDERSTANDING
        AttachmentRequirement.DOCUMENT -> Capability.DOCUMENT_INPUT
        AttachmentRequirement.PDF -> Capability.PDF_INPUT
    }

    private fun String?.normalizeId(): String = this.orEmpty().trim().lowercase()

    private fun String?.normalizeMime(): String =
        VideoMimeAliases.canonical(this.orEmpty().trim().lowercase().substringBefore(';'))
}
