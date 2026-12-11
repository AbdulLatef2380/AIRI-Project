package com.airi.assistant.core

import java.security.MessageDigest
import java.util.UUID

/**
 * PHASE 0 diagnostic trace only. It records routing evidence without changing
 * execution behavior and without persisting raw user/provider payloads.
 */
class UniversalRuntimeTraceRecorder(
    private val sink: (UniversalRuntimeTraceEvent) -> Unit = {}
) {
    private val lock = Any()
    private data class TraceState(
        val traceId: String,
        var sequence: Long = 0L,
        val events: MutableList<UniversalRuntimeTraceEvent> = mutableListOf(),
        val lifecycleEvents: MutableMap<String, UniversalRuntimeTraceEvent> = mutableMapOf(),
    )

    private val traces = linkedMapOf<String, TraceState>()
    private var latestExecutionId: String? = null
    private var unboundSequence = 0L

    val events: List<UniversalRuntimeTraceEvent>
        get() = synchronized(lock) { latestExecutionId?.let { traces[it]?.events?.toList() }.orEmpty() }

    fun eventsFor(executionId: String): List<UniversalRuntimeTraceEvent> = synchronized(lock) {
        traces[executionId]?.events?.toList().orEmpty()
    }

    fun begin(
        executionId: String,
        sessionId: String,
        modelId: String,
        providerId: String,
        executionMode: String,
        input: String,
        tools: List<com.airi.assistant.agent.loop.tool.ToolSchema>,
        additionalCapabilities: List<CapabilitySnapshotEntry> = emptyList(),
        permissionProfile: AgentPermissionProfile? = null,
        requestedTraceId: String? = null,
    ): String {
        val traceId = requestedTraceId?.trim()?.takeIf { it.matches(Regex("[A-Za-z0-9_.:-]{1,80}")) }
            ?: UUID.randomUUID().toString()
        synchronized(lock) {
            traces.remove(executionId)
            traces[executionId] = TraceState(traceId)
            latestExecutionId = executionId
            while (traces.size > MAX_RETAINED_EXECUTIONS) {
                traces.remove(traces.keys.first())
            }
        }
        record(
            traceId = traceId,
            executionId = executionId,
            sessionId = sessionId,
            eventType = UniversalTraceEventType.REQUEST_RECEIVED,
            component = "AgentLoop",
            outcome = "accepted",
            attributes = mapOf(
                "inputLength" to input.length.toString(),
                "intent" to "agent_loop",
            )
        )
        record(
            traceId = traceId,
            executionId = executionId,
            sessionId = sessionId,
            eventType = UniversalTraceEventType.MODEL_CONTEXT_RESOLVED,
            component = "AgentLoop",
            outcome = "resolved",
            attributes = mapOf(
                "provider" to RuntimeTraceRedaction.token(providerId),
                "model" to RuntimeTraceRedaction.token(modelId),
                "executionMode" to executionMode,
            ) + (permissionProfile?.summary()?.mapKeys { (key, _) -> "permission.$key" } ?: emptyMap())
        )
        val snapshot = additionalCapabilities + tools.map { tool ->
            CapabilitySnapshotEntry(
                id = tool.name,
                kind = "tool",
                exists = true,
                registered = true,
                connected = null,
                authenticated = null,
                healthy = null,
                permitted = null,
                executable = null,
                modelCompatible = null,
                exposed = true,
            )
        }
        record(
            traceId = traceId,
            executionId = executionId,
            sessionId = sessionId,
            eventType = UniversalTraceEventType.CAPABILITY_SNAPSHOT_RESOLVED,
            component = "AgentLoop",
            outcome = "resolved",
            capabilities = snapshot,
            attributes = mapOf("toolCount" to tools.size.toString())
                .plus(permissionProfile?.summary()?.mapKeys { (key, _) -> "permission.$key" } ?: emptyMap())
        )
        record(
            traceId = traceId,
            executionId = executionId,
            sessionId = sessionId,
            eventType = UniversalTraceEventType.CAPABILITY_FILTERED,
            component = "UniversalCapabilityDiscovery",
            outcome = "classified",
            attributes = UniversalCapabilityDiscovery.outcomeCounts(snapshot)
                .mapKeys { (outcome, _) -> "outcome.${outcome.name}" }
                .mapValues { (_, count) -> count.toString() }
        )
        record(
            traceId = traceId,
            executionId = executionId,
            sessionId = sessionId,
            eventType = UniversalTraceEventType.TOOLS_EXPOSED,
            component = "AgentLoop",
            outcome = if (tools.isEmpty()) "empty" else "exposed",
            toolNames = tools.map { it.name },
            attributes = tools.associate { tool ->
                "schema.${tool.name}.sha256" to RuntimeTraceRedaction.schemaHash(tool)
            } + tools.associate { tool ->
                "schema.${tool.name}.size" to RuntimeTraceRedaction.schemaSize(tool).toString()
            } + tools.associate { tool ->
                "schema.${tool.name}.hashAlgorithmVersion" to "sha256-v1"
            }
        )
        tools.forEach { tool ->
            capabilityStage(executionId, sessionId, tool.name, CapabilityRuntimeStage.EXPOSED_TO_MODEL, "exposed")
        }
        additionalCapabilities.forEach { capability ->
            val stages = listOf(
                CapabilityRuntimeStage.EXISTS to capability.exists,
                CapabilityRuntimeStage.REGISTERED to capability.registered,
                CapabilityRuntimeStage.CONNECTED to capability.connected,
                CapabilityRuntimeStage.AUTHENTICATED to capability.authenticated,
                CapabilityRuntimeStage.HEALTHY to capability.healthy,
                CapabilityRuntimeStage.PERMITTED to capability.permitted,
                CapabilityRuntimeStage.EXECUTABLE to capability.executable,
                CapabilityRuntimeStage.MODEL_COMPATIBLE to capability.modelCompatible,
                CapabilityRuntimeStage.EXPOSED_TO_MODEL to capability.exposed,
            )
            stages.forEach { (stage, value) ->
                capabilityStage(executionId, sessionId, capability.id, stage, value?.toString() ?: "unknown")
            }
        }
        return traceId
    }

    fun modelResponse(
        executionId: String,
        sessionId: String,
        response: String,
        containsToolCallCandidate: Boolean,
        parserInputClassification: String,
    ) = record(
        eventType = UniversalTraceEventType.MODEL_RESPONSE_RECEIVED,
        executionId = executionId,
        sessionId = sessionId,
        component = "AgentLoop",
        outcome = "received",
        attributes = mapOf(
            "length" to response.length.toString(),
            "containsToolCallCandidate" to containsToolCallCandidate.toString(),
            "parserInputClassification" to parserInputClassification,
        )
    )

    fun modelRequestBuilt(
        executionId: String,
        sessionId: String,
        modelId: String = "",
        providerId: String = "",
        promptTokens: Int,
        historyTurns: Int,
        toolCount: Int,
        requiresToolCalling: Boolean,
        requiresLongContext: Boolean,
    ) = record(
        eventType = UniversalTraceEventType.MODEL_REQUEST_BUILT,
        executionId = executionId,
        sessionId = sessionId,
        component = "AgentLoop",
        outcome = "built",
        attributes = mapOf(
            "model" to RuntimeTraceRedaction.token(modelId),
            "provider" to RuntimeTraceRedaction.token(providerId),
            "requestedModel" to RuntimeTraceRedaction.token(modelId),
            "requestedProvider" to RuntimeTraceRedaction.token(providerId),
            "promptTokens" to promptTokens.coerceAtLeast(0).toString(),
            "historyTurns" to historyTurns.coerceAtLeast(0).toString(),
            "toolCount" to toolCount.coerceAtLeast(0).toString(),
            "requiresToolCalling" to requiresToolCalling.toString(),
            "requiresLongContext" to requiresLongContext.toString(),
        ),
    )

    fun parser(
        executionId: String,
        sessionId: String,
        parsed: Boolean,
        toolName: String? = null,
        reason: String? = null,
        parserKind: String = "text_json_tool_call",
    ) = record(
        eventType = UniversalTraceEventType.TOOL_PARSE_COMPLETED,
        executionId = executionId,
        sessionId = sessionId,
        component = "AgentLoop.parseToolCall",
        outcome = if (parsed) "parsed" else "not_parsed",
        toolNames = toolName?.let(::listOf).orEmpty(),
        attributes = buildMap {
            put("parser", RuntimeTraceRedaction.safeReason(parserKind))
            reason?.let { put("reason", RuntimeTraceRedaction.safeReason(it)) }
        }
    )

    fun selected(executionId: String, sessionId: String, toolName: String, valid: Boolean) = record(
        eventType = UniversalTraceEventType.TOOL_SELECTED,
        executionId = executionId,
        sessionId = sessionId,
        component = "AgentLoop",
        outcome = if (valid) "selected" else "rejected",
        toolNames = listOf(toolName),
        attributes = mapOf("schemaValidation" to if (valid) "passed" else "failed")
    )

    fun toolCallRequested(executionId: String, sessionId: String, toolName: String, actionId: String,
        runId: String? = null, stepId: String? = null) = lifecycleEvent(
        UniversalTraceEventType.TOOL_CALL_REQUESTED, executionId, sessionId, toolName, actionId, runId, stepId, "requested")

    fun toolStarted(executionId: String, sessionId: String, toolName: String, actionId: String,
        runId: String? = null, stepId: String? = null) = lifecycleEvent(
        UniversalTraceEventType.TOOL_STARTED, executionId, sessionId, toolName, actionId, runId, stepId, "started")

    fun dispatched(executionId: String, sessionId: String, toolName: String, path: String,
        actionId: String? = null, runId: String? = null, stepId: String? = null) = record(
        eventType = UniversalTraceEventType.TOOL_DISPATCHED, executionId = executionId,
        sessionId = sessionId, component = "ToolDispatcher", outcome = "dispatched",
        toolNames = listOf(toolName), actionId = actionId, runId = runId, stepId = stepId,
        attributes = mapOf("executionPath" to path, "status" to "dispatched"))

    fun toolCancelled(executionId: String, sessionId: String, toolName: String, actionId: String,
        durationMs: Long, runId: String? = null, stepId: String? = null) = record(
        eventType = UniversalTraceEventType.TOOL_CANCELLED, executionId = executionId,
        sessionId = sessionId, component = "ToolDispatcher", outcome = "cancelled",
        toolNames = listOf(toolName), actionId = actionId, runId = runId, stepId = stepId,
        attributes = mapOf("status" to "cancelled", "durationMs" to durationMs.coerceAtLeast(0).toString()))

    fun nextModelRequest(executionId: String, sessionId: String, actionId: String? = null,
        runId: String? = null, stepId: String? = null) = record(
        eventType = UniversalTraceEventType.NEXT_MODEL_REQUEST, executionId = executionId,
        sessionId = sessionId, component = "AgentLoop", outcome = "requested",
        actionId = actionId, runId = runId, stepId = stepId)

    private fun lifecycleEvent(type: UniversalTraceEventType, executionId: String, sessionId: String,
        toolName: String, actionId: String, runId: String?, stepId: String?, outcome: String) = record(
        eventType = type, executionId = executionId, sessionId = sessionId,
        component = "AgentLoop", outcome = outcome, toolNames = listOf(toolName),
        actionId = actionId, runId = runId, stepId = stepId, attributes = mapOf("status" to outcome))

    fun pathResolved(
        executionId: String,
        sessionId: String,
        route: UniversalExecutionPath,
    ) = record(
        eventType = UniversalTraceEventType.EXECUTION_PATH_RESOLVED,
        executionId = executionId,
        sessionId = sessionId,
        component = "UniversalExecutionPathResolver",
        outcome = route.classification.name.lowercase(),
        toolNames = listOf(route.toolName),
        attributes = buildMap {
            put("expectedPath", route.expectedPath.name)
            put("actualPath", route.actualPath.name)
            route.connectorId?.let { put("connectorId", RuntimeTraceRedaction.token(it)) }
        }
    )

    fun executionCompleted(
        executionId: String,
        sessionId: String,
        toolName: String,
        success: Boolean,
        durationMs: Long,
        resultLength: Int,
        errorCategory: String? = null,
        evidenceKind: String? = null,
        evidenceExitCode: Int? = null,
        changedFiles: List<String> = emptyList(),
        evidenceUntrusted: Boolean = false,
        actionId: String? = null,
        runId: String? = null,
        stepId: String? = null,
    ) = record(
        eventType = if (success) UniversalTraceEventType.TOOL_FINISHED else UniversalTraceEventType.TOOL_FAILED,
        executionId = executionId,
        sessionId = sessionId,
        component = "ToolDispatcher",
        outcome = if (success) "success" else "failure",
        toolNames = listOf(toolName), actionId = actionId, runId = runId, stepId = stepId,
        attributes = buildMap {
            put("durationMs", durationMs.coerceAtLeast(0L).toString())
            put("resultLength", resultLength.coerceAtLeast(0).toString())
            put("status", if (success) "finished" else "failed")
            errorCategory?.let { put("errorCode", RuntimeTraceRedaction.safeReason(it)) }
            evidenceKind?.let { put("evidenceKind", RuntimeTraceRedaction.safeReason(it)) }
            evidenceExitCode?.let { put("evidenceExitCode", it.toString()) }
            if (changedFiles.isNotEmpty()) {
                put("changedFileCount", changedFiles.size.toString())
                put("changedFileNames", changedFiles.joinToString(",") { RuntimeTraceRedaction.token(it) })
            }
            put("evidenceUntrusted", evidenceUntrusted.toString())
        }
    )

    fun resultReturned(executionId: String, sessionId: String, toolName: String, actionId: String? = null,
        runId: String? = null, stepId: String? = null) = record(
        eventType = UniversalTraceEventType.RESULT_RETURNED, executionId = executionId,
        sessionId = sessionId, component = "AgentLoop", outcome = "returned",
        toolNames = listOf(toolName), actionId = actionId, runId = runId, stepId = stepId,
        attributes = mapOf("status" to "returned"))

    fun continuation(executionId: String, sessionId: String, continued: Boolean, terminalState: String) = record(
        eventType = UniversalTraceEventType.MODEL_CONTINUATION_COMPLETED,
        executionId = executionId,
        sessionId = sessionId,
        component = "AgentLoop",
        outcome = if (continued) "continued" else "terminal",
        attributes = mapOf("terminalState" to terminalState)
    )

    /** Records the single request-level terminal outcome for lifecycle diagnostics. */
    fun terminalOutcome(
        executionId: String,
        sessionId: String,
        outcome: String,
        reason: String? = null,
    ) = record(
        eventType = UniversalTraceEventType.EXECUTION_TERMINAL_OUTCOME,
        executionId = executionId,
        sessionId = sessionId,
        component = "AgentLoop",
        outcome = RuntimeTraceRedaction.safeReason(outcome),
        attributes = buildMap {
            reason?.let { put("reason", RuntimeTraceRedaction.safeReason(it)) }
        },
    )

    /** Evidence event for the request-scoped capability matrix. */
    fun capabilityStage(
        executionId: String,
        sessionId: String,
        capabilityId: String,
        stage: CapabilityRuntimeStage,
        outcome: String,
    ) = record(
        eventType = UniversalTraceEventType.CAPABILITY_STAGE_RECORDED,
        executionId = executionId,
        sessionId = sessionId,
        component = "CapabilitySurface",
        outcome = RuntimeTraceRedaction.safeReason(outcome),
        toolNames = listOf(capabilityId),
        attributes = mapOf("capabilityId" to RuntimeTraceRedaction.token(capabilityId), "stage" to stage.name),
    )

    /**
     * Records the outcome of projecting an assistant answer onto the native
     * GenUI surface. [outcome] must be one of [UiProjectionOutcome]; the
     * activity mapper reads the typed value, never a text prefix. Only answers
     * that actually contained an airi-ui candidate are recorded.
     */
    fun uiProjection(
        executionId: String,
        sessionId: String,
        outcome: String,
        reason: String? = null,
        blockCount: Int? = null,
        sourceMessageId: String? = null,
    ) = record(
        eventType = UniversalTraceEventType.UI_PROJECTION_COMPLETED,
        executionId = executionId,
        sessionId = sessionId,
        component = "ChatViewModel",
        outcome = RuntimeTraceRedaction.safeReason(outcome),
        attributes = buildMap {
            reason?.takeIf { it.isNotBlank() }?.let { put("reason", RuntimeTraceRedaction.safeReason(it)) }
            blockCount?.let { put("blockCount", it.coerceIn(0, 64).toString()) }
            sourceMessageId?.takeIf { it.isNotBlank() }?.let { put("sourceMessageId", RuntimeTraceRedaction.token(it)) }
        },
    )

    fun memoryContext(
        executionId: String,
        sessionId: String,
        source: String,
        resultCount: Int,
        chars: Int,
        fallback: Boolean,
    ) = record(
        eventType = UniversalTraceEventType.MEMORY_CONTEXT_RETRIEVED,
        executionId = executionId,
        sessionId = sessionId,
        component = "MemoryRetrieval",
        outcome = if (resultCount > 0) "retrieved" else "empty",
        attributes = mapOf(
            "source" to RuntimeTraceRedaction.safeReason(source),
            "resultCount" to resultCount.coerceAtLeast(0).toString(),
            "chars" to chars.coerceAtLeast(0).toString(),
            "fallback" to fallback.toString(),
        ),
    )

    fun providerResolution(
        executionId: String,
        sessionId: String,
        requestedProvider: String,
        requestedModel: String,
        resolvedProvider: String,
        resolvedModel: String,
        fallbackReason: String? = null,
    ) = record(
        eventType = UniversalTraceEventType.MODEL_PROVIDER_RESOLVED,
        executionId = executionId,
        sessionId = sessionId,
        component = "ProviderResolution",
        outcome = if (requestedProvider == resolvedProvider && requestedModel == resolvedModel) "requested" else "fallback",
        attributes = buildMap {
            put("requestedProvider", RuntimeTraceRedaction.token(requestedProvider))
            put("requestedModel", RuntimeTraceRedaction.token(requestedModel))
            put("resolvedProvider", RuntimeTraceRedaction.token(resolvedProvider))
            put("resolvedModel", RuntimeTraceRedaction.token(resolvedModel))
            fallbackReason?.let { put("fallbackReason", RuntimeTraceRedaction.safeReason(it)) }
        },
    )

    fun uiInteraction(
        executionId: String,
        sessionId: String,
        actionId: String,
        sourceMessageId: String?,
        parentExecutionId: String?,
        accepted: Boolean,
        fieldNames: Set<String>,
    ) = record(
        eventType = UniversalTraceEventType.UI_PROJECTION_COMPLETED,
        executionId = executionId,
        sessionId = sessionId,
        component = "GenerativeUiAction",
        outcome = if (accepted) "action_accepted" else "action_rejected",
        attributes = buildMap {
            put("actionId", RuntimeTraceRedaction.token(actionId))
            put("fieldCount", fieldNames.size.coerceAtMost(32).toString())
            put("fieldNames", fieldNames.asSequence().map(RuntimeTraceRedaction::token).sorted().take(32).joinToString(","))
            sourceMessageId?.takeIf { it.isNotBlank() }?.let { put("sourceMessageId", RuntimeTraceRedaction.token(it)) }
            parentExecutionId?.takeIf { it.isNotBlank() }?.let { put("parentExecutionId", RuntimeTraceRedaction.token(it)) }
        },
    )

    /** Records a GenUI lifecycle milestone in the same execution stream as tools and model turns. */
    fun genUiLifecycle(
        stage: GenUiLifecycleStage,
        executionId: String,
        sessionId: String,
        taskId: String?,
        taskRunId: String?,
        stepId: String?,
        actionId: String?,
        messageId: Long?,
        genUiDocumentId: String,
        schemaVersion: Int,
        artifactRefs: List<String> = emptyList(),
        accepted: Boolean = true,
        reason: String? = null,
    ) = record(
        eventType = stage.eventType,
        executionId = executionId,
        sessionId = sessionId,
        component = "GenerativeUi",
        outcome = if (accepted) "accepted" else "rejected",
        actionId = actionId,
        taskId = taskId,
        runId = taskRunId,
        stepId = stepId,
        messageId = messageId,
        genUiDocumentId = genUiDocumentId,
        schemaVersion = schemaVersion,
        artifactRefs = artifactRefs,
        attributes = buildMap {
            reason?.let { put("reason", RuntimeTraceRedaction.safeReason(it)) }
        },
    )

    fun intentStage(
        executionId: String,
        sessionId: String,
        stage: String,
        outcome: String,
        capabilityId: String? = null,
        reason: String? = null,
    ) = record(
        eventType = UniversalTraceEventType.INTENT_STAGE_RECORDED,
        executionId = executionId,
        sessionId = sessionId,
        component = "IntentResolution",
        outcome = RuntimeTraceRedaction.safeReason(outcome),
        toolNames = capabilityId?.let(::listOf).orEmpty(),
        attributes = buildMap {
            put("stage", RuntimeTraceRedaction.safeReason(stage))
            reason?.let { put("reason", RuntimeTraceRedaction.safeReason(it)) }
        },
    )

    private fun record(
        traceId: String? = null,
        executionId: String,
        sessionId: String,
        eventType: UniversalTraceEventType,
        component: String,
        outcome: String,
        toolNames: List<String> = emptyList(),
        capabilities: List<CapabilitySnapshotEntry> = emptyList(),
        attributes: Map<String, String> = emptyMap(),
        actionId: String? = null,
        runId: String? = null,
        stepId: String? = null,
        taskId: String? = null,
        messageId: Long? = null,
        genUiDocumentId: String? = null,
        schemaVersion: Int? = null,
        artifactRefs: List<String> = emptyList(),
    ): UniversalRuntimeTraceEvent {
        var duplicate = false
        val event = synchronized(lock) {
            val state = traces[executionId]
            val lifecycleKey = state?.let { lifecycleDeduplicationKey(eventType, actionId) }
            val previousLifecycleEvent = lifecycleKey?.let { state?.lifecycleEvents?.get(it) }
            if (previousLifecycleEvent != null) {
                duplicate = true
                return@synchronized previousLifecycleEvent
            }
            val resolvedTraceId = traceId ?: state?.traceId ?: "unbound"
            UniversalRuntimeTraceEvent(
                traceId = RuntimeTraceRedaction.token(resolvedTraceId),
                executionId = RuntimeTraceRedaction.token(executionId),
                sessionId = sessionId.takeIf { it.isNotBlank() }?.let(RuntimeTraceRedaction::token),
                sequence = state?.let { ++it.sequence } ?: ++unboundSequence,
                timestampMs = System.currentTimeMillis(),
                eventType = eventType,
                eventId = UUID.randomUUID().toString(),
                component = RuntimeTraceRedaction.token(component),
                outcome = RuntimeTraceRedaction.safeReason(outcome),
                actionId = actionId?.let(RuntimeTraceRedaction::token),
                runId = runId?.let(RuntimeTraceRedaction::token),
                stepId = stepId?.let(RuntimeTraceRedaction::token),
                taskId = taskId?.let(RuntimeTraceRedaction::token),
                messageId = messageId?.takeIf { it > 0L },
                genUiDocumentId = genUiDocumentId?.let(RuntimeTraceRedaction::token),
                schemaVersion = schemaVersion?.takeIf { it > 0 },
                artifactRefs = artifactRefs.map(RuntimeTraceRedaction::token).distinct().take(32),
                toolNames = toolNames.map(RuntimeTraceRedaction::token),
                capabilities = capabilities.map { capability -> capability.copy(
                    id = RuntimeTraceRedaction.token(capability.id),
                    kind = RuntimeTraceRedaction.safeReason(capability.kind),
                ) },
                attributes = attributes.mapValues { (key, value) ->
                    if (key.endsWith(".sha256") || key.endsWith(".fingerprint")) value.take(64)
                    else RuntimeTraceRedaction.attribute(value)
                },
                fieldClassifications = buildMap {
                    putAll(mapOf(
                        "traceId" to TraceFieldClassification.PUBLIC,
                        "eventId" to TraceFieldClassification.PUBLIC,
                        "sequence" to TraceFieldClassification.PUBLIC,
                        "timestampMs" to TraceFieldClassification.PUBLIC,
                        "executionId" to TraceFieldClassification.PUBLIC,
                        "sessionId" to TraceFieldClassification.PUBLIC,
                        "runId" to TraceFieldClassification.PUBLIC,
                        "stepId" to TraceFieldClassification.PUBLIC,
                        "taskId" to TraceFieldClassification.PUBLIC,
                        "messageId" to TraceFieldClassification.PUBLIC,
                        "actionId" to TraceFieldClassification.PUBLIC,
                        "genUiDocumentId" to TraceFieldClassification.PUBLIC,
                        "schemaVersion" to TraceFieldClassification.PUBLIC,
                        "artifactRefs" to TraceFieldClassification.REDACTED,
                        "component" to TraceFieldClassification.PUBLIC,
                        "outcome" to TraceFieldClassification.PUBLIC,
                        "toolNames" to TraceFieldClassification.REDACTED,
                        "capabilities" to TraceFieldClassification.REDACTED,
                        "rawPrompt" to TraceFieldClassification.FORBIDDEN,
                        "rawReply" to TraceFieldClassification.FORBIDDEN,
                        "rawToolArguments" to TraceFieldClassification.FORBIDDEN,
                        "providerPayload" to TraceFieldClassification.FORBIDDEN,
                    ))
                    attributes.keys.forEach { key -> put(key, when {
                        key.endsWith(".sha256") || key.endsWith(".fingerprint") -> TraceFieldClassification.HASHED
                        key in setOf("inputLength", "length", "promptTokens", "historyTurns", "toolCount", "durationMs", "resultLength", "model", "provider", "requestedModel", "requestedProvider") -> TraceFieldClassification.PUBLIC
                        else -> TraceFieldClassification.REDACTED
                    }) }
                },
            ).also { event ->
                if (lifecycleKey != null && state != null) state.lifecycleEvents[lifecycleKey] = event
                state?.events?.let { events ->
                    events += event
                    if (events.size > MAX_EVENTS_PER_EXECUTION) {
                        events.subList(0, events.size - MAX_EVENTS_PER_EXECUTION).clear()
                    }
                }
                // Keep event-bridge delivery serialized with sequence assignment.
                sink(event)
            }
        }
        return event
    }

    private fun lifecycleDeduplicationKey(eventType: UniversalTraceEventType, actionId: String?): String? {
        if (actionId.isNullOrBlank()) return null
        return when (eventType) {
            UniversalTraceEventType.TOOL_CALL_REQUESTED,
            UniversalTraceEventType.TOOL_DISPATCHED,
            UniversalTraceEventType.TOOL_STARTED,
            UniversalTraceEventType.RESULT_RETURNED -> "$actionId:${eventType.name}"
            UniversalTraceEventType.TOOL_FINISHED,
            UniversalTraceEventType.TOOL_FAILED,
            UniversalTraceEventType.TOOL_CANCELLED -> "$actionId:TOOL_TERMINAL"
            UniversalTraceEventType.GENUI_REQUESTED,
            UniversalTraceEventType.GENUI_SPEC_PROPOSED,
            UniversalTraceEventType.GENUI_SPEC_VALIDATED,
            UniversalTraceEventType.GENUI_RENDERED,
            UniversalTraceEventType.GENUI_ACTION_REQUESTED,
            UniversalTraceEventType.GENUI_ACTION_APPROVED,
            UniversalTraceEventType.GENUI_ACTION_EXECUTED,
            UniversalTraceEventType.GENUI_ACTION_FAILED,
            UniversalTraceEventType.GENUI_ARTIFACT_CREATED -> "$actionId:${eventType.name}"
            else -> null
        }
    }

    private companion object {
        const val MAX_RETAINED_EXECUTIONS = 8
        const val MAX_EVENTS_PER_EXECUTION = 600
    }
}

/** Stable outcome values of a GenUI projection event. */
object UiProjectionOutcome {
    const val ACCEPTED = "accepted"
    const val REJECTED = "rejected"
}

enum class UniversalTraceEventType {
    REQUEST_RECEIVED,
    MODEL_CONTEXT_RESOLVED,
    CAPABILITY_SNAPSHOT_RESOLVED,
    CAPABILITY_FILTERED,
    CAPABILITY_STAGE_RECORDED,
    TOOLS_EXPOSED,
    MODEL_REQUEST_BUILT,
    MODEL_RESPONSE_RECEIVED,
    TOOL_PARSE_COMPLETED,
    TOOL_SELECTED,
    TOOL_CALL_REQUESTED,
    TOOL_DISPATCHED,
    TOOL_STARTED,
    TOOL_FINISHED,
    TOOL_FAILED,
    TOOL_CANCELLED,
    NEXT_MODEL_REQUEST,
    EXECUTION_PATH_RESOLVED,
    CONNECTOR_EXECUTION_COMPLETED,
    RESULT_RETURNED,
    MODEL_CONTINUATION_COMPLETED,
    UI_PROJECTION_COMPLETED,
    MEMORY_CONTEXT_RETRIEVED,
    MODEL_PROVIDER_RESOLVED,
    INTENT_STAGE_RECORDED,
    EXECUTION_TERMINAL_OUTCOME,
    GENUI_REQUESTED,
    GENUI_SPEC_PROPOSED,
    GENUI_SPEC_VALIDATED,
    GENUI_RENDERED,
    GENUI_ACTION_REQUESTED,
    GENUI_ACTION_APPROVED,
    GENUI_ACTION_EXECUTED,
    GENUI_ACTION_FAILED,
    GENUI_ARTIFACT_CREATED,
}

enum class GenUiLifecycleStage(val eventType: UniversalTraceEventType) {
    REQUESTED(UniversalTraceEventType.GENUI_REQUESTED),
    SPEC_PROPOSED(UniversalTraceEventType.GENUI_SPEC_PROPOSED),
    SPEC_VALIDATED(UniversalTraceEventType.GENUI_SPEC_VALIDATED),
    RENDERED(UniversalTraceEventType.GENUI_RENDERED),
    ACTION_REQUESTED(UniversalTraceEventType.GENUI_ACTION_REQUESTED),
    ACTION_APPROVED(UniversalTraceEventType.GENUI_ACTION_APPROVED),
    ACTION_EXECUTED(UniversalTraceEventType.GENUI_ACTION_EXECUTED),
    ACTION_FAILED(UniversalTraceEventType.GENUI_ACTION_FAILED),
    ARTIFACT_CREATED(UniversalTraceEventType.GENUI_ARTIFACT_CREATED),
}

enum class CapabilityRuntimeStage {
    EXISTS,
    REGISTERED,
    CONNECTED,
    AUTHENTICATED,
    HEALTHY,
    PERMITTED,
    EXECUTABLE,
    MODEL_COMPATIBLE,
    EXPOSED_TO_MODEL,
    MODEL_SELECTED,
    EXECUTED,
    RESULT_RETURNED,
    MODEL_CONTINUED,
}

data class CapabilitySnapshotEntry(
    val id: String,
    val kind: String,
    val exists: Boolean?,
    val registered: Boolean?,
    val connected: Boolean?,
    val authenticated: Boolean?,
    val healthy: Boolean?,
    val permitted: Boolean?,
    val executable: Boolean?,
    val modelCompatible: Boolean?,
    val exposed: Boolean?,
    val selected: Boolean? = null,
    val executed: Boolean? = null,
    val resultReturned: Boolean? = null,
)

data class UniversalRuntimeTraceEvent(
    val traceId: String,
    val executionId: String,
    val sessionId: String?,
    val sequence: Long,
    val timestampMs: Long = System.currentTimeMillis(),
    val eventType: UniversalTraceEventType,
    val eventId: String = UUID.randomUUID().toString(),
    val component: String,
    val outcome: String,
    val actionId: String? = null,
    val runId: String? = null,
    val stepId: String? = null,
    val taskId: String? = null,
    val messageId: Long? = null,
    val genUiDocumentId: String? = null,
    val schemaVersion: Int? = null,
    val artifactRefs: List<String> = emptyList(),
    val toolNames: List<String> = emptyList(),
    val capabilities: List<CapabilitySnapshotEntry> = emptyList(),
    val attributes: Map<String, String> = emptyMap(),
    val fieldClassifications: Map<String, TraceFieldClassification> = emptyMap(),
)

enum class TraceFieldClassification { PUBLIC, REDACTED, HASHED, FORBIDDEN }

object RuntimeTraceRedaction {
    private const val MAX_PREVIEW = 160
    private val secretPattern = Regex("(?i)(?:bearer\\s+[^,;\\s]+|(?:token|api[_-]?key|secret|password|authorization)\\s*[:=]\\s*[^,;\\s]+)")
    private val emailPattern = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun preview(value: String): String = attribute(value)
        .replace(secretPattern, "[REDACTED]")
        .replace(emailPattern, "[EMAIL]")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(MAX_PREVIEW)

    /** Free-form diagnostics are never retained: only stable enum/code atoms cross this boundary. */
    fun safeReason(value: String): String {
        val atom = value.trim().take(80)
        if (atom.matches(Regex("[A-Z][A-Z0-9_]{0,63}"))) return atom
        if (atom.matches(Regex("-?\\d{1,12}")) || atom == "true" || atom == "false") return atom
        val allowed = setOf(
            "success", "failure", "returned", "dispatched", "started", "finished", "cancelled", "received", "completed", "accepted", "built", "tool", "capability",
            "requested", "selected", "rejected", "resolved", "classified", "parsed", "not_parsed",
            "continued", "terminal", "empty", "exposed", "blocked", "fallback", "requested",
            "unknown", "unspecified", "intent", "agent_loop", "local", "cloud", "connector",
            "tool_dispatcher", "text_json_tool_call", "native_tool_envelope", "single_pass",
            "deterministic_success", "deterministic_failure", "returned_to_model_context",
            "dispatch_started", "action_accepted", "action_rejected", "permission_denied",
            "invalid_argument", "execution_failed", "timeout", "network_unavailable",
            "permission_denied", "duplicate_call", "duplicate_id", "dependency_unresolved", "tool_not_found",
            "schema_candidate", "action_accepted", "action_rejected",
            "unsupported", "approval_required", "memory_unavailable", "memory_scope_unavailable",
        )
        return atom.takeIf { it in allowed } ?: "unspecified"
    }

    fun token(value: String): String = value.trim().take(80)
        .takeIf { it.matches(Regex("[A-Za-z0-9_.:-]{1,80}")) } ?: "unknown"

    fun attribute(value: String): String = com.airi.assistant.execution.privacy.PrivacyGuard
        .redactForTrace(value, MAX_PREVIEW)
        .replace(secretPattern, "[REDACTED]")
        .replace(emailPattern, "[EMAIL]")
        .take(MAX_PREVIEW)

    fun schemaSize(tool: com.airi.assistant.agent.loop.tool.ToolSchema): Int =
        schemaText(tool).length

    fun schemaHash(tool: com.airi.assistant.agent.loop.tool.ToolSchema): String =
        sha256(schemaText(tool))

    private fun schemaText(tool: com.airi.assistant.agent.loop.tool.ToolSchema): String = buildString {
        append(tool.name).append('|').append(tool.category.name).append('|').append(tool.dangerous)
        tool.parameters.toSortedMap().forEach { (name, parameter) ->
            append('|').append(name).append(':').append(parameter.type).append(':').append(parameter.required)
        }
    }
}
