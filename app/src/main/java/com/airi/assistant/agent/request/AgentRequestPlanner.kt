package com.airi.assistant.agent.request

import com.airi.assistant.ai.CapabilityIntentDetector
import com.airi.assistant.ai.CapabilityIntentDetector.Capability
import com.airi.assistant.ai.QueryType
import com.airi.assistant.execution.ExecutionRequest.ToolChoice

/** The single record of one admission decision: what was understood, offered, withheld and why. */
data class RequestPlan(
    val kind: Kind,
    val queryType: QueryType,
    val confidence: Confidence,
    val capabilities: Set<Capability>,
    val exposedTools: List<String>,
    /** Every tool that was candidate but not offered, with the reason. */
    val blockedTools: Map<String, BlockReason>,
    /** Tools the request cannot be fulfilled without. */
    val requiredTools: Set<String>,
    val toolChoice: ToolChoice,
    /** Non-null when the request needs tools that cannot be offered; the UI must say so. */
    val unfulfillable: Unfulfillable?,
    val reason: String,
    val understanding: StructuredTaskUnderstanding = StructuredTaskUnderstanding.understand(""),
    val requestMode: AgentRequestPlanner.RequestMode = AgentRequestPlanner.RequestMode.STANDARD,
) {
    enum class Kind { CHAT, ACTION, CODE_TASK }
    enum class Confidence { LOW, MEDIUM, HIGH }
    enum class BlockReason { CONVERSATION_ONLY, NOT_RELEVANT, MODEL_HAS_NO_TOOLS, NOT_AVAILABLE }
    enum class Unfulfillable { MODEL_HAS_NO_TOOLS, REQUIRED_TOOL_MISSING }
}

/**
 * Pure planner (closure plan, phase 1.1). ChatViewModel and AgentLoop are meant to call this one
 * function so the two never disagree about intent, exposed tools or tool choice. It reads only its
 * arguments, so every decision is unit-testable and can be recorded with its values.
 */
object AgentRequestPlanner {
    enum class RequestMode { STANDARD, PROMPT_REVIEW }

    private val toolsFor: Map<Capability, Set<String>> = mapOf(
        Capability.CODE_TASK to setOf("write_file", "check_syntax"),
        Capability.FILE_WRITE to setOf("write_file"),
        Capability.TERMINAL_EXECUTE to setOf("terminal_execute"),
        Capability.WEB_SEARCH to setOf("web_search"),
        Capability.CURRENT_TIME to setOf("current_time"),
        Capability.MEMORY_READ to setOf("memory_recall"),
        Capability.MEMORY_WRITE to setOf(com.airi.assistant.agent.loop.tool.ToolSchema.MEMORY_SAVE_TOOL_NAME),
        Capability.IMAGE_GENERATE to setOf("generate_image_from_prompt"),
        Capability.VIDEO_GENERATE to setOf("generate_video_from_prompt"),
        Capability.MUSIC_GENERATE to setOf("generate_music_from_prompt"),
        Capability.PRESENTATION_GENERATE to setOf("generate_presentation"),
        Capability.WEBSITE_GENERATE to setOf("generate_website"),
        Capability.APP_GENERATE to setOf("generate_app"),
        Capability.DOCUMENT_GENERATE to setOf(
            "generate_document", "generate_pdf", "generate_spreadsheet", "generate_text_artifact",
        ),
    )

    /** Capabilities whose request is not satisfied by a text answer. */
    private val requiredFor: Map<Capability, String> = mapOf(
        Capability.CODE_TASK to "write_file",
        Capability.FILE_WRITE to "write_file",
        Capability.TERMINAL_EXECUTE to "terminal_execute",
        Capability.MEMORY_WRITE to com.airi.assistant.agent.loop.tool.ToolSchema.MEMORY_SAVE_TOOL_NAME,
        Capability.IMAGE_GENERATE to "generate_image_from_prompt",
        Capability.VIDEO_GENERATE to "generate_video_from_prompt",
        Capability.MUSIC_GENERATE to "generate_music_from_prompt",
        Capability.PRESENTATION_GENERATE to "generate_presentation",
        Capability.WEBSITE_GENERATE to "generate_website",
        Capability.APP_GENERATE to "generate_app",
        Capability.DOCUMENT_GENERATE to "generate_document",
    )

    /**
     * Connector tools are generated from the live registry, so they cannot be kept in a
     * static Capability -> tool-name map.  The canonical bridge names them as
     * `connector_<runtime-connector-id>_<action>`; use the detector's explicit connector
     * targets to retain only the requested connector family.
     */
    private fun isRequestedConnectorTool(
        toolName: String,
        connectorIds: Set<String>,
    ): Boolean {
        if (!toolName.startsWith("connector_")) return false
        if ("*" in connectorIds) return true
        return connectorIds.any { id -> toolName.startsWith("connector_${id.lowercase()}_") }
    }

    fun plan(
        text: String,
        support: ModelToolSupport,
        availableTools: Set<String>,
        requestedSkillToolNames: Set<String> = emptySet(),
        catalogRequiredToolNames: Set<String> = emptySet(),
        requestMode: RequestMode = RequestMode.STANDARD,
    ): RequestPlan {
        if (requestMode == RequestMode.PROMPT_REVIEW) {
            return RequestPlan(
                kind = RequestPlan.Kind.CHAT,
                queryType = QueryType.SIMPLE,
                confidence = RequestPlan.Confidence.HIGH,
                capabilities = emptySet(),
                exposedTools = emptyList(),
                blockedTools = availableTools.sorted().associateWith { RequestPlan.BlockReason.CONVERSATION_ONLY },
                requiredTools = emptySet(),
                toolChoice = ToolChoice.NONE,
                unfulfillable = null,
                reason = "mode=prompt_review; execution and tool dispatch are disabled",
                understanding = StructuredTaskUnderstanding.understand(""),
                requestMode = requestMode,
            )
        }
        val understanding = StructuredTaskUnderstanding.understand(text)
        val runtimeIntent = CapabilityIntentDetector.detect(text)
        val concreteArtifactGeneration = runtimeIntent.capabilities.any {
            it in setOf(
                Capability.IMAGE_GENERATE,
                Capability.VIDEO_GENERATE,
                Capability.MUSIC_GENERATE,
                Capability.PRESENTATION_GENERATE,
                Capability.DOCUMENT_GENERATE,
                Capability.WEBSITE_GENERATE,
                Capability.APP_GENERATE,
            )
        }
        val capabilities = buildSet {
            addAll(understanding.requiredCapabilities)
            addAll(runtimeIntent.capabilities)
            // A concrete artifact-generation route owns the requested output
            // contract. Do not also require generic file writing merely because
            // the phrasing contains "write/create a PDF" or another file target.
            if (concreteArtifactGeneration) {
                remove(Capability.FILE_WRITE)
                remove(Capability.CODE_TASK)
            }
        }
        val kind = when {
            concreteArtifactGeneration -> RequestPlan.Kind.ACTION
            understanding.taskType == StructuredTaskUnderstanding.TaskType.CODE_GENERATION ||
                understanding.taskType == StructuredTaskUnderstanding.TaskType.CODE_ANALYSIS ||
                understanding.taskType == StructuredTaskUnderstanding.TaskType.CODE_EXECUTION ||
                understanding.taskType == StructuredTaskUnderstanding.TaskType.FILE_CREATION -> RequestPlan.Kind.CODE_TASK
            requestedSkillToolNames.isNotEmpty() -> RequestPlan.Kind.ACTION
            capabilities.isNotEmpty() -> RequestPlan.Kind.ACTION
            else -> RequestPlan.Kind.CHAT
        }
        val queryType = when (kind) {
            RequestPlan.Kind.CODE_TASK, RequestPlan.Kind.ACTION -> QueryType.ACTION
            RequestPlan.Kind.CHAT -> com.airi.assistant.ai.QueryClassifier.classifyQuery(text)
        }
        val confidence = when {
            understanding.confidence >= 0.9 -> RequestPlan.Confidence.HIGH
            understanding.confidence >= 0.65 || capabilities.isNotEmpty() -> RequestPlan.Confidence.MEDIUM
            else -> RequestPlan.Confidence.LOW
        }

        val staticWanted = capabilities.flatMap { toolsFor[it].orEmpty() }.toSet()
        // The catalog may identify request-specific built-ins (such as a concrete
        // device action or explicit memory save). Connector siblings remain optional:
        // the planner selects that family as a group and prompt budgeting may trim it.
        val catalogRequired = catalogRequiredToolNames.filterNot { it.startsWith("connector_") }.toSet()
        val connectorRequested = capabilities.contains(Capability.CONNECTOR_READ) ||
            capabilities.contains(Capability.CONNECTOR_WRITE)
        val wanted = buildSet {
            addAll(staticWanted)
            addAll(catalogRequired)
            // Explicitly selected skills are request-scoped capabilities. They must
            // enter the same canonical admission path as builtins and connectors;
            // mentioning them only in the system prompt does not make a tool callable.
            addAll(requestedSkillToolNames.filter { it in availableTools })
            if (connectorRequested) {
                addAll(availableTools.filter { isRequestedConnectorTool(it, runtimeIntent.connectorIds) })
            }
        }
        val required = buildSet {
            addAll(capabilities.mapNotNull { requiredFor[it] })
            addAll(catalogRequired)
            // A connector action is fulfilled by at least one matching live connector tool.
            // Keep the concrete names out of requiredTools: a request may legitimately have
            // several actions (for example Gmail list + read), while the absence of all matching
            // tools must still be reported as an admission failure below.
        }
        val blocked = linkedMapOf<String, RequestPlan.BlockReason>()
        val exposed = mutableListOf<String>()

        for (tool in availableTools.sorted()) {
            when {
                !support.canCallTools -> blocked[tool] = RequestPlan.BlockReason.MODEL_HAS_NO_TOOLS
                kind == RequestPlan.Kind.CHAT -> blocked[tool] = RequestPlan.BlockReason.CONVERSATION_ONLY
                tool !in wanted -> blocked[tool] = RequestPlan.BlockReason.NOT_RELEVANT
                else -> exposed += tool
            }
        }
        for (tool in required) if (tool !in availableTools) blocked[tool] = RequestPlan.BlockReason.NOT_AVAILABLE

        val capabilityDiscoveryQuestion = CapabilityIntentDetector.isCapabilityDiscovery(text)
        val matchingConnectorTools = if (connectorRequested) {
            availableTools.filter { isRequestedConnectorTool(it, runtimeIntent.connectorIds) }
        } else emptyList()
        val unfulfillable = when {
            required.isNotEmpty() && !support.canCallTools -> RequestPlan.Unfulfillable.MODEL_HAS_NO_TOOLS
            required.any { it !in availableTools } -> RequestPlan.Unfulfillable.REQUIRED_TOOL_MISSING
            // A capability INVENTORY question ("what tools/connectors do you have?") asks
            // about connectors, it does not ask to USE one. "No connector is connected" is a
            // valid answer to it, so an empty connector set must not abort the turn.
            connectorRequested && matchingConnectorTools.isEmpty() && !capabilityDiscoveryQuestion ->
                RequestPlan.Unfulfillable.REQUIRED_TOOL_MISSING
            else -> null
        }
        // Forcing is only possible where the provider carries tool declarations. Text-protocol models
        // are covered by the action-completion guard instead.
        val choice = when {
            exposed.isEmpty() -> ToolChoice.NONE
            required.isNotEmpty() && support == ModelToolSupport.NATIVE -> ToolChoice.REQUIRED
            else -> ToolChoice.AUTO
        }
        return RequestPlan(
            kind = kind,
            queryType = queryType,
            confidence = confidence,
            capabilities = capabilities,
            exposedTools = exposed,
            blockedTools = blocked,
            requiredTools = required,
            toolChoice = choice,
            unfulfillable = unfulfillable,
            reason = "kind=$kind goal=${understanding.userGoal} outcome=${understanding.requestedOutcome} capabilities=${capabilities.sorted()} support=$support exposed=${exposed.size} blocked=${blocked.size}",
            understanding = understanding,
            requestMode = requestMode,
        )
    }
}
