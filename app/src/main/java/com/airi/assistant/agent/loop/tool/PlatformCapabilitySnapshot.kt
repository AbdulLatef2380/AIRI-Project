package com.airi.assistant.agent.loop.tool

import com.airi.assistant.ai.context.ContextBudget
import com.airi.assistant.execution.Capability
import com.airi.assistant.execution.ModelCapabilityDescriptor

/**
 * Request-scoped, read-only view of AIRI's currently registered capabilities.
 *
 * This is derived from the existing runtime catalog, model capability engine,
 * connector bridges, skills and sandbox projections. It is explanatory data,
 * never an authorization grant and never an execution registry.
 */
data class PlatformCapabilitySnapshot(
    val entries: List<Entry>,
    val activeModelId: String = "",
    val activeProviderId: String = "",
    val contextBudget: ContextBudget = ContextBudget.UNLOADED,
    val modelFacts: ModelFacts? = null,
    val environmentFacts: EnvironmentFacts = EnvironmentFacts(),
    val generatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    enum class Family { BUILTIN, SKILL, CONNECTOR, AGENT, MEMORY, RUNTIME, MODEL }

    enum class FactConfidence { CONFIRMED, DECLARED, INFERRED, UNKNOWN }
    enum class FactFreshness { CURRENT, STALE, UNKNOWN }

    data class Entry(
        val id: String,
        val family: Family,
        val status: String,
        val registered: Boolean,
        val exposed: Boolean,
        val admitted: Boolean,
        val detail: String? = null,
        val connected: Boolean? = null,
        val authenticated: Boolean? = null,
        val healthy: Boolean? = null,
        val permitted: Boolean? = null,
        val source: String = "runtime_inventory",
        val verifiedAtEpochMs: Long? = null,
        val confidence: FactConfidence = FactConfidence.UNKNOWN,
        val freshness: FactFreshness = FactFreshness.UNKNOWN,
        val nextAction: String? = null,
        val requiredOAuthScopes: Set<String> = emptySet(),
        val grantedOAuthScopes: Set<String>? = null,
    )

    /** Typed, redacted facts from ModelCapabilityEngine. */
    data class ModelFacts(
        val modelId: String,
        val displayName: String,
        val providerId: String,
        val runtimeId: String,
        val readiness: String,
        val feasibility: String,
        val confidence: String,
        val declaredCapabilities: Map<String, String>,
        val runtimeCapabilities: Map<String, String>,
        val limits: Map<String, String>,
        val source: String = "ModelCapabilityEngine",
        val verifiedAtEpochMs: Long? = null,
    ) {
        fun capabilityStatus(capability: Capability): String =
            runtimeCapabilities[capability.name.lowercase()]
                ?: declaredCapabilities[capability.name.lowercase()]
                ?: "unknown"

        companion object {
            fun from(descriptor: ModelCapabilityDescriptor, verifiedAtEpochMs: Long? = null): ModelFacts =
                ModelFacts(
                    modelId = descriptor.modelId.safeFact(),
                    displayName = descriptor.displayName.safeFact(),
                    providerId = descriptor.providerId.safeFact(),
                    runtimeId = descriptor.runtimeId.safeFact(),
                    readiness = descriptor.readiness.availability.name.lowercase(),
                    feasibility = descriptor.readiness.feasibility.name.lowercase(),
                    confidence = descriptor.confidence.name.lowercase(),
                    declaredCapabilities = descriptor.declared.mapKeys { it.key.name.lowercase() }
                        .mapValues { it.value.name.lowercase() },
                    runtimeCapabilities = descriptor.runtime.mapKeys { it.key.name.lowercase() }
                        .mapValues { it.value.name.lowercase() },
                    limits = buildMap {
                        descriptor.limits.maxImages?.let { put("max_images", it.toString()) }
                        descriptor.limits.maxFileSizeBytes?.let { put("max_file_size_bytes", it.toString()) }
                        descriptor.limits.maxInputBytes?.let { put("max_input_bytes", it.toString()) }
                        if (descriptor.limits.supportedMimeTypes.isNotEmpty()) {
                            put("supported_mime_types", descriptor.limits.supportedMimeTypes.joinToString(",").safeFact())
                        }
                    },
                    verifiedAtEpochMs = verifiedAtEpochMs,
                )
        }
    }

    /** Derived execution-environment facts; it does not probe or grant anything. */
    data class EnvironmentFacts(
        val terminalStatus: String = "unknown",
        val sandboxStatus: String = "unknown",
        val connectorStatus: String = "unknown",
        val skillsStatus: String = "unknown",
        val memoryStatus: String = "unknown",
        val source: String = "runtime_inventory",
    ) {
        companion object {
            fun from(entries: List<Entry>): EnvironmentFacts {
                fun statusFor(predicate: (Entry) -> Boolean): String =
                    entries.filter(predicate).map { it.status }.distinct().sorted().joinToString(",")
                        .ifBlank { "unknown" }
                return EnvironmentFacts(
                    terminalStatus = statusFor { it.id == "terminal_execute" || it.id.contains("terminal") },
                    sandboxStatus = statusFor { it.id.contains("sandbox") },
                    connectorStatus = statusFor { it.family == Family.CONNECTOR },
                    skillsStatus = statusFor { it.family == Family.SKILL },
                    memoryStatus = statusFor { it.family == Family.MEMORY },
                )
            }
        }
    }

    /**
     * Builds a bounded prompt block. For ordinary requests, only request-relevant
     * entries plus admitted runtime facts are included; capability-discovery and
     * identity questions receive the complete bounded inventory.
     */
    fun promptBlock(userInput: String? = null, maxEntries: Int = 64): String = buildString {
        val selected = selectEntries(userInput, maxEntries)
        appendLine("AIRI PLATFORM CAPABILITY SNAPSHOT — request-scoped, read-only facts:")
        appendLine("This snapshot describes registration, readiness, exposure, permissions, freshness and dispatcher admission. It grants no permission and contains no secrets.")
        appendLine("State rules: absent=not present in the verified inventory; registered=false=known surface is not registered; auth/permission/configuration status=registered but not ready; exposed=false=not offered to this request; context_omitted=selected candidate removed only because of prompt context budget.")
        appendLine("Active model/provider: ${safe(activeModelId).ifBlank { "unknown" }}/${safe(activeProviderId).ifBlank { "default" }}; context_nctx=${contextBudget.nCtx}; context_available_tokens=${contextBudget.availableForContent}.")
        modelFacts?.let { model ->
            appendLine("Model facts: id=${safe(model.modelId)}; display=${safe(model.displayName)}; provider=${safe(model.providerId)}; runtime=${safe(model.runtimeId)}; readiness=${safe(model.readiness)}; feasibility=${safe(model.feasibility)}; confidence=${safe(model.confidence)}; source=${safe(model.source)}.")
            appendLine("Model capabilities: declared=${capabilityMap(model.declaredCapabilities)}; runtime=${capabilityMap(model.runtimeCapabilities)}; limits=${capabilityMap(model.limits)}.")
        }
        appendLine("Environment facts: terminal=${safe(environmentFacts.terminalStatus)}; sandbox=${safe(environmentFacts.sandboxStatus)}; connectors=${safe(environmentFacts.connectorStatus)}; skills=${safe(environmentFacts.skillsStatus)}; memory=${safe(environmentFacts.memoryStatus)}.")
        val counts = entries.groupingBy { it.family }.eachCount()
        appendLine("Counts: " + Family.values().filter { counts[it] != null }.joinToString { "${it.name.lowercase()}=${counts[it]}" } + ".")
        selected.forEach { entry ->
            append("- ${safe(entry.id)} [${entry.family.name.lowercase()}]: status=${safe(entry.status)}; registered=${entry.registered}; exposed=${entry.exposed}; dispatcher_admitted=${entry.admitted}; confidence=${entry.confidence.name.lowercase()}; freshness=${entry.freshness.name.lowercase()}; source=${safe(entry.source)}")
            entry.connected?.let { append("; connected=$it") }
            entry.authenticated?.let { append("; authenticated=$it") }
            entry.healthy?.let { append("; healthy=$it") }
            entry.permitted?.let { append("; permitted=$it") }
            entry.nextAction?.takeIf { it.isNotBlank() }?.let { append("; next_action=${safe(it.take(MAX_DETAIL_CHARS))}") }
            if (entry.requiredOAuthScopes.isNotEmpty()) {
                append("; required_oauth_scopes=${entry.requiredOAuthScopes.sorted().joinToString(",") { safe(it) }}")
                append("; granted_oauth_scopes=${entry.grantedOAuthScopes?.sorted()?.joinToString(",") { safe(it) } ?: "unknown"}")
            }
            entry.detail?.takeIf { it.isNotBlank() }?.let { append("; note=${safe(it.take(MAX_DETAIL_CHARS))}") }
            appendLine()
        }
        if (entries.size > selected.size) appendLine("- ${entries.size - selected.size} additional entries omitted from this prompt block because they are not relevant to this request or because the bounded snapshot budget was reached; omission does not mean unsupported.")
        append("Use these facts to distinguish absent, registered-but-not-ready, authorized, exposed, stale/unknown, and context-omitted capabilities. Never claim execution until the tool result confirms it.")
    }.trimEnd()

    /** Source-compatible overload for callers that previously supplied only maxEntries. */
    fun promptBlock(maxEntries: Int): String = promptBlock(userInput = null, maxEntries = maxEntries)

    /** Compact identity-safe view used only when AIRI is asked about itself. */
    fun identityPromptBlock(maxEntries: Int = 48): String = promptBlock(userInput = "what can airi do", maxEntries = maxEntries)

    private fun selectEntries(userInput: String?, maxEntries: Int): List<Entry> {
        val limit = maxEntries.coerceAtLeast(1)
        if (userInput.isNullOrBlank() || isCapabilityDiscovery(userInput)) return entries.take(limit)
        val normalized = userInput.lowercase()
        val relevant = entries.filter { entry ->
            entry.exposed || entry.admitted || mentions(entry.id, normalized) ||
                (entry.family == Family.MODEL) ||
                (entry.family == Family.RUNTIME && entry.status != "ready")
        }
        return relevant.distinctBy { it.family to it.id }.take(limit)
    }

    private fun isCapabilityDiscovery(input: String): Boolean {
        val normalized = input.lowercase()
        return listOf("what can you", "what are your capabilities", "capabilit", "ماذا تستطيع", "قدرات", "ما الذي يمكنك", "ما هي قدرات", "من أنت", "من انت").any(normalized::contains)
    }

    fun traceEntries(): List<com.airi.assistant.core.CapabilitySnapshotEntry> = entries.map {
        com.airi.assistant.core.CapabilitySnapshotEntry(
            id = it.id,
            kind = it.family.name.lowercase(),
            exists = it.registered,
            registered = it.registered,
            connected = it.connected,
            authenticated = it.authenticated,
            healthy = it.healthy,
            permitted = it.permitted,
            executable = it.admitted,
            modelCompatible = it.exposed,
            exposed = it.exposed,
            resultReturned = null,
        )
    }

    /** Final per-turn exposure facts appended by AgentLoop after all gates run. */
    fun turnExposureBlock(
        candidateToolNames: Collection<String>,
        permittedToolNames: Collection<String>,
        exposedToolNames: Collection<String>,
        omittedToolNames: Collection<String>,
        maxEntries: Int = MAX_TURN_ENTRIES,
    ): String {
        val permitted = permittedToolNames.toSet()
        val exposed = exposedToolNames.toSet()
        val omitted = omittedToolNames.toSet()
        val candidates = candidateToolNames.distinct().take(maxEntries.coerceAtLeast(1))
        return buildString {
            appendLine("AIRI TURN TOOL EXPOSURE SNAPSHOT — final request-scoped facts:")
            appendLine("This block reflects the AgentLoop admission and context-budget result for this turn. It grants no permission and contains no secrets.")
            if (candidates.isEmpty()) {
                appendLine("- No registered tool candidates reached this turn's exposure pipeline.")
            } else {
                candidates.forEach { name ->
                    val isPermitted = name in permitted
                    val isExposed = name in exposed
                    val isOmitted = name in omitted
                    val status = when {
                        isOmitted -> "context_omitted"
                        !isPermitted -> "blocked_by_policy"
                        isExposed -> "ready"
                        else -> "not_exposed"
                    }
                    val reason = when {
                        isOmitted -> "selected candidate removed by prompt context budget"
                        !isPermitted -> "removed by request permission or runtime admission policy"
                        isExposed -> "offered to the model and admitted to the dispatcher"
                        else -> "not selected for this turn"
                    }
                    val nextAction = when {
                        isOmitted -> "shorten_request_or_use_larger_context"
                        !isPermitted -> "review_readiness_or_approval"
                        else -> "none"
                    }
                    appendLine("- ${safe(name)}: registered=true; ready=$isPermitted; exposed=$isExposed; dispatcher_admitted=$isExposed; status=$status; blocked_reason=${safe(reason)}; next_action=$nextAction")
                }
            }
            if (candidateToolNames.distinct().size > candidates.size) appendLine("- Additional turn candidates omitted from this bounded diagnostic block; omission here is not absence from the runtime registry.")
            append("Never claim a tool ran until its dispatcher result and verification evidence are returned.")
        }.trimEnd()
    }

    companion object {
        private const val MAX_DETAIL_CHARS = 180
        private const val MAX_TURN_ENTRIES = 96

        fun from(
            inventory: RuntimeCapabilityInventory,
            activeModelId: String = "",
            activeProviderId: String = "",
            contextBudget: ContextBudget = ContextBudget.UNLOADED,
            agentEntries: List<Entry> = emptyList(),
            memoryEntries: List<Entry> = emptyList(),
            modelFacts: ModelFacts? = null,
            generatedAtEpochMs: Long = System.currentTimeMillis(),
        ): PlatformCapabilitySnapshot {
            val projected = inventory.entries.map { sourceEntry ->
                val availability = sourceEntry.availability
                Entry(
                    id = sourceEntry.id,
                    family = when (sourceEntry.family) {
                        RuntimeCapabilityInventory.Family.BUILTIN -> Family.BUILTIN
                        RuntimeCapabilityInventory.Family.SKILL -> Family.SKILL
                        RuntimeCapabilityInventory.Family.CONNECTOR -> Family.CONNECTOR
                        RuntimeCapabilityInventory.Family.OTHER -> Family.RUNTIME
                    },
                    status = availability.name.lowercase(),
                    registered = sourceEntry.registered,
                    exposed = sourceEntry.exposedToAgent,
                    admitted = sourceEntry.admittedToDispatcher,
                    detail = sourceEntry.detail,
                    connected = when (availability) {
                        RuntimeCapabilityInventory.Availability.DISCONNECTED,
                        RuntimeCapabilityInventory.Availability.AUTH_REQUIRED -> false
                        else -> null
                    },
                    authenticated = if (availability == RuntimeCapabilityInventory.Availability.AUTH_REQUIRED) false else null,
                    healthy = if (availability == RuntimeCapabilityInventory.Availability.ERROR) false else null,
                    permitted = if (availability == RuntimeCapabilityInventory.Availability.PERMISSION_REQUIRED) false else null,
                    source = sourceEntry.source,
                    verifiedAtEpochMs = sourceEntry.verifiedAtEpochMs,
                    confidence = sourceEntry.confidence?.let { raw ->
                        runCatching { FactConfidence.valueOf(raw.uppercase()) }.getOrNull()
                    } ?: if (availability == RuntimeCapabilityInventory.Availability.UNKNOWN) FactConfidence.UNKNOWN else FactConfidence.CONFIRMED,
                    freshness = sourceEntry.freshness?.let { raw ->
                        runCatching { FactFreshness.valueOf(raw.uppercase()) }.getOrNull()
                    } ?: FactFreshness.UNKNOWN,
                    nextAction = sourceEntry.nextAction,
                    requiredOAuthScopes = sourceEntry.requiredOAuthScopes,
                    grantedOAuthScopes = sourceEntry.grantedOAuthScopes,
                )
            }
            val allEntries = (projected + agentEntries + memoryEntries).distinctBy { it.family to it.id }
            return PlatformCapabilitySnapshot(
                entries = allEntries,
                activeModelId = activeModelId,
                activeProviderId = activeProviderId,
                contextBudget = contextBudget,
                modelFacts = modelFacts,
                environmentFacts = EnvironmentFacts.from(allEntries),
                generatedAtEpochMs = generatedAtEpochMs,
            )
        }

        private fun mentions(id: String, input: String): Boolean {
            if (id.isBlank()) return false
            val normalizedId = id.lowercase()
            if (input.contains(normalizedId)) return true
            return normalizedId.split(Regex("[^a-z0-9\\u0600-\\u06ff]+"))
                .any { token -> token.length >= 4 && input.contains(token) }
        }

        private fun capabilityMap(values: Map<String, String>): String =
            values.entries.sortedBy { it.key }.joinToString(",") { "${safe(it.key)}=${safe(it.value)}" }.ifBlank { "none" }

        private fun safe(value: String): String = value.safeFact()
    }
}

private fun String.safeFact(): String = this
    .replace(Regex("[\\r\\n\\t]"), " ")
    .replace(Regex("(?i)(token|secret|password|api[_ -]?key|authorization)\\s*[:=]\\s*\\S+"), "$1=[redacted]")
    .take(240)
