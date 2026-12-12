package com.airi.assistant.ai.tools

import android.content.Context
import com.airi.assistant.ai.intent.ToolCall
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.domain.customskill.CustomSkillRepository
import com.airi.assistant.domain.customskill.CustomSkillApprovalPolicy
import com.airi.assistant.domain.error.AppError
import com.airi.assistant.domain.error.AppErrorHandler
import com.airi.assistant.domain.skill.SkillService

class ToolExecutor(
    private val context: Context,
    private val agentId: String = "agent_loop"
) {

    private val registry = ToolRegistry(context)
    private val firewall = ServiceLocator.executionFirewall

    suspend fun execute(
        toolCall: ToolCall,
        executionId: String = "",
        sessionId: String = "",
        actionId: String? = null,
    ): ToolResult {
        try {
            firewall.guard(agentId, toolCall.toolName)
        } catch (e: SecurityException) {
            val error = AppError.PermissionDenied(
                permission = toolCall.toolName,
                message = "Tool '${toolCall.toolName}' is not permitted for agent '$agentId'."
            )
            AppErrorHandler.log(error)
            return ToolResult(false, "", AppErrorHandler.toUserMessage(error))
        }
        val tool = registry.getToolByName(toolCall.toolName)
            ?: return ToolResult(
                success = false,
                data    = "",
                error   = "Tool '${toolCall.toolName}' is not available. " +
                          "Make sure the required integration is connected."
            )

        if (tool.requiresNetwork) {
            val networkService = runCatching { ServiceLocator.networkService }.getOrNull()
            val isOnline = networkService?.isOnline() ?: registry.isNetworkAvailable()
            if (!isOnline) {
                val error = AppError.NetworkUnavailable(
                    "This feature requires a connection. Tool: ${toolCall.toolName.replace("_", " ")}"
                )
                AppErrorHandler.log(error)
                return ToolResult(success = false, data = "", error = AppErrorHandler.toUserMessage(error))
            }
        }

        if (toolCall.toolName.startsWith("custom_skill_")) {
            val customSkill = CustomSkillRepository.shared(context).getAllSkills()
                .firstOrNull { customSkillToolName(it) == toolCall.toolName }
                ?: return ToolResult(false, "", "Custom skill '${toolCall.toolName}' is not available.")
            if (CustomSkillApprovalPolicy.requiresExplicitApproval(customSkill.effectivePermission())) {
                return ToolResult(
                    success = false,
                    data = "",
                    error = "This custom skill action requires your explicit approval. No trusted request-bound approval flow is available, so it was not executed.",
                )
            }
            return try {
                val result = SkillService(
                    context,
                    ServiceLocator.customSkillRuntimePort,
                ).executeCustomSkill(
                    skill = customSkill,
                    input = toolCall.params,
                    executionId = executionId,
                    sessionId = sessionId,
                    parentActionId = actionId,
                )
                ToolResult(result.success, result.data, result.error)
            } catch (e: Exception) {
                val error = AppErrorHandler.capture(e, "ToolExecutor[${toolCall.toolName}]")
                ToolResult(false, "", AppErrorHandler.toUserMessage(error))
            }
        }

        return try {
            tool.execute(toolCall.params)
        } catch (e: Exception) {
            val error = AppErrorHandler.capture(e, "ToolExecutor[${toolCall.toolName}]")
            ToolResult(success = false, data = "", error = AppErrorHandler.toUserMessage(error))
        }
    }

    fun getToolList(): List<Pair<String, String>> = registry.getToolInfos()
}
