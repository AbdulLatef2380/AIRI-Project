package com.airi.assistant.connector

import com.airi.assistant.agent.loop.tool.ToolSchema
import com.airi.assistant.agent.loop.tool.TypedArgumentAdapters
import com.airi.assistant.domain.tool.TypedArgumentContract

/**
 * Canonical bridge between live ConnectorRegistry entries and AgentLoop.
 * Only registered, connected, healthy, and user-granted actions are exposed by default.
 * Actions requiring separate confirmation stay hidden until a typed approval path exists.
 */
class ConnectorToolBridge(
    private val registry: ConnectorRegistry,
    private val runtime: ConnectorRuntimeManager,
    private val accessProfiles: ConnectorAccessProfileStore = InMemoryConnectorAccessProfileStore(),
) {
    private data class Binding(
        val connectorId: String,
        val action: ConnectorAgentAction,
    )

    fun asToolSchemas(): List<ToolSchema> = bindings(onlyExecutable = true, onlyGranted = true)
        .map { (toolName, binding) -> binding.toSchema(toolName) }
        .sortedBy { it.name }

    /**
     * Expose granted actions even when disconnected/unhealthy when the
     * caller needs a truthful readiness result. Invocation remains guarded by
     * ConnectorRuntimeManager and returns not_connected/unhealthy/auth errors.
     */
    fun asToolSchemas(includeUnavailable: Boolean): List<ToolSchema> {
        if (!includeUnavailable) return asToolSchemas()
        // Inventory mode retains registered actions even when a user grant,
        // provider login, or health check is missing. RuntimeToolCatalog keeps
        // them non-executable; hiding them made capability reports misleading.
        return bindings(onlyExecutable = false, onlyGranted = false)
            .map { (toolName, binding) -> binding.toSchema(toolName) }
            .sortedBy { it.name }
    }

    /** Keep known bindings resolvable after a disconnect so runtime returns a
     * stable not_connected result instead of misclassifying the call as unknown. */
    fun handles(toolName: String): Boolean {
        val available = bindings(onlyExecutable = false, onlyGranted = false)
        return available.containsKey(toolName) || (toolName == "github_push" && available.containsKey("connector_github_push"))
    }

    /** Runtime connector identity for request-intent filtering; never inferred from action-name tokens. */
    fun connectorIdForTool(toolName: String): String? =
        bindings(onlyExecutable = false, onlyGranted = false)[resolveToolName(toolName)]?.connectorId

    /** Declared authorization contract for readiness checks; does not execute or grant access. */
    fun actionForTool(toolName: String): ConnectorAgentAction? =
        bindings(onlyExecutable = false, onlyGranted = false)[resolveToolName(toolName)]?.action

    /** Single model/UI-safe authorization state for this action surface. */
    fun authorizationForTool(toolName: String): ConnectorAuthorizationState? {
        val binding = bindings(onlyExecutable = false, onlyGranted = false)[resolveToolName(toolName)] ?: return null
        val connector = registry.get(binding.connectorId) ?: return null
        return ConnectorAuthorizationProjection.forAction(connector, binding.action, accessProfiles)
    }

    suspend fun invoke(
        toolName: String,
        args: Map<String, String>,
        executionId: String? = null,
        traceId: String? = null,
        sessionId: String? = null,
        messageId: String? = null,
        actionId: String? = null,
        execution: ConnectorExecutionContext? = null,
    ): ConnectorOutput {
        val canonicalToolName = resolveToolName(toolName)
        val binding = bindings(onlyExecutable = false, onlyGranted = false)[canonicalToolName]
            ?: return ConnectorOutput.Failure("unknown_tool", "Unknown connector tool: $toolName")
        val typed = TypedArgumentContract.validate(
            TypedArgumentAdapters.fromConnector(binding.action.parameters), args
        )
        if (!typed.isValid) {
            val failure = typed.failure!!
            return ConnectorOutput.Failure("invalid_argument", "${failure.message} ${failure.repairHint}")
        }
        when (ConnectorAccessPolicy.evaluate(
            accessProfiles.get(binding.action.surfaceId ?: binding.connectorId),
            binding.action,
            accessProfiles.deleteGranted(binding.action.surfaceId ?: binding.connectorId),
        )) {
            ConnectorAccessDecision.ALLOWED -> Unit
            ConnectorAccessDecision.NOT_GRANTED -> return ConnectorOutput.Failure(
                "permission_denied",
                ConnectorReadinessMessage.failure(
                    connectorName = binding.connectorId,
                    code = "permission_denied",
                    detail = "No matching user access profile is granted for this connector action",
                ),
            )
            // P1-11: an action with a working approval path proceeds to the runtime, which
            // validates it and then creates the durable approval. Anything else stays blocked.
            ConnectorAccessDecision.CONFIRMATION_REQUIRED -> if (!runtime.canRequestApproval(binding.action)) {
                return ConnectorOutput.Failure(
                    "approval_required", "This action requires a typed approval flow and was not executed"
                )
            }
        }
        val text = if (binding.action.maxTextChars > 0) {
            args["text"] ?: args["prompt"] ?: args["query"].orEmpty()
        } else {
            ""
        }
        return when (val output = runtime.execute(
            connectorId = binding.connectorId,
            input = ConnectorInput(
                action = binding.action.runtimeAction,
                text = text,
                execution = execution,
                params = typed.value!!.canonical.filterKeys { it != "text" || it in binding.action.parameters } + binding.action.fixedParams,
                executionId = executionId?.takeIf(String::isNotBlank),
                traceId = traceId?.takeIf(String::isNotBlank),
                sessionId = sessionId?.takeIf(String::isNotBlank),
                messageId = messageId?.takeIf(String::isNotBlank),
                actionId = actionId?.takeIf(String::isNotBlank),
                authorizationActionId = binding.action.id,
            )
        )) {
            is ConnectorOutput.Failure -> output.copy(
                message = ConnectorReadinessMessage.failure(binding.connectorId, output.code, output.message)
            )
            else -> output
        }
    }

    private fun bindings(onlyExecutable: Boolean, onlyGranted: Boolean): Map<String, Binding> = buildMap {
        registry.all().forEach { connector ->
            connector.agentActions()
                .filter { it.id.isNotBlank() }
                .filter { action ->
                    if (!onlyExecutable) true
                    else connector.stateForAction(action).let { state ->
                        state.connected && state.healthy &&
                            // Match invocation enforcement: unknown scope coverage is compatible,
                            // but a reported missing scope makes the action non-executable.
                            ConnectorScopeCoverage.evaluate(
                                required = action.requiredOAuthScopes,
                                granted = state.takeIf { it.connected }?.grantedScopes,
                            ) !is ConnectorScopeCoverage.Missing
                    }
                }
                .filter { action -> !onlyGranted ||
                    ConnectorAccessPolicy.evaluate(
                        accessProfiles.get(action.surfaceId ?: connector.id),
                        action,
                        accessProfiles.deleteGranted(action.surfaceId ?: connector.id),
                    ).let { decision ->
                        // Write tools are announced only when they can really complete after approval.
                        decision == ConnectorAccessDecision.ALLOWED ||
                            (decision == ConnectorAccessDecision.CONFIRMATION_REQUIRED && runtime.canRequestApproval(action))
                    }
                }
                .forEach { action ->
                    val toolName = toolName(connector.id, action.id)
                    put(toolName, Binding(connector.id, action))
                }
        }
    }

    private fun toolName(connectorId: String, actionId: String): String =
        "connector_${connectorId}_${actionId}"
            .lowercase()
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')

    private fun resolveToolName(toolName: String): String =
        if (toolName == "github_push") "connector_github_push" else toolName

    private fun Binding.toSchema(toolName: String): ToolSchema {
        val authorization = registry.get(connectorId)?.let {
            ConnectorAuthorizationProjection.forAction(it, action, accessProfiles)
        }
        val authorizationHint = authorization?.let { state ->
            " [AUTH=${state.status.name.lowercase()}" +
                (state.reasonCode?.let { "; reason=$it" } ?: "") + "]"
        }.orEmpty()
        return ToolSchema(
            name = toolName,
            description = "[$connectorId] ${action.description}$authorizationHint",
            parameters = action.parameters.mapValues { (_, parameter) -> parameter.toToolSchemaParam() },
            category = ToolSchema.Category.EXTERNAL,
            sideEffectPolicy = when {
                action.permission == ConnectorPermissionLevel.READ ->
                    ToolSchema.SideEffectPolicy.READ_ONLY
                action.requiresConfirmation ->
                    ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION
                else ->
                    ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT
            },
        )
    }

    private fun ConnectorAgentParameter.toToolSchemaParam(): ToolSchema.Param = ToolSchema.Param(
        type = type,
        description = description,
        required = required,
        nullable = nullable,
        defaultValue = defaultValue,
        minLength = minLength,
        maxLength = maxLength,
        minInt = minInt,
        maxInt = maxInt,
        minNumber = minNumber,
        maxNumber = maxNumber,
        allowedValues = allowedValues,
        items = items?.toToolSchemaParam(),
        properties = properties.mapValues { (_, property) -> property.toToolSchemaParam() },
    )
}
