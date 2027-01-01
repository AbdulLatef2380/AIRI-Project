package com.airi.assistant.computer.execution

import android.content.Context
import com.airi.assistant.agent.loop.AgentLoop
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.computer.contracts.ComputerActionProposal
import com.airi.assistant.computer.policy.UserControlledActionGate

/**
 * Runs an APPROVED proposal through the same typed native boundary the chat agent uses
 * (ToolDispatcher -> DeviceActionRuntime). There is no second execution path.
 */
class ComputerActionExecutor(
    private val context: Context,
    private val dispatcher: ToolDispatcher,
) {
    data class Outcome(val handedOff: Boolean, val message: String)

    suspend fun execute(sessionId: String, approved: UserControlledActionGate.Pending): Outcome {
        // Opening an address needs the internet; say so before handing off to the device.
        if (approved.proposal is ComputerActionProposal.OpenUrl) {
            val online = runCatching {
                com.airi.assistant.execution.network.ConnectivityMonitor.isOnline(context.applicationContext)
            }.getOrDefault(true)
            com.airi.assistant.execution.network.ConnectionPolicy.webPageRefusal(online)
                ?.let { return Outcome(false, it) }
        }
        val (tool, args) = when (val proposal = approved.proposal) {
            is ComputerActionProposal.OpenApp -> "open_app" to mapOf("app_name" to proposal.appName)
            is ComputerActionProposal.OpenUrl -> "open_url" to mapOf("url" to proposal.url)
            is ComputerActionProposal.PrepareMessage ->
                "prepare_message" to mapOf("recipient" to proposal.recipient, "body" to proposal.body)
            // The person performs these; AIRI only records that they confirmed it.
            is ComputerActionProposal.UserStep -> return Outcome(true, "user step: ${proposal.instruction}")
            is ComputerActionProposal.Done -> return Outcome(true, proposal.summary)
        }
        val result = dispatcher.executeNativeDeviceAction(
            toolName = tool,
            args = args,
            context = context,
            executionId = sessionId,
            actionId = approved.id,
            agentId = AgentLoop.SANDBOX_AGENT_ID,
        )
        return when (result) {
            is ToolDispatcher.ToolResult.Success -> Outcome(true, result.output)
            // A started handoff is reported as "not yet successful" plus a confirmation request.
            is ToolDispatcher.ToolResult.Error ->
                Outcome(result.confirmationRequest != null, result.message)
        }
    }
}
