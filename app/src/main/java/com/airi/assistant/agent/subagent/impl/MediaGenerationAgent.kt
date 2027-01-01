package com.airi.assistant.agent.subagent.impl

import android.content.Context
import android.util.Log
import com.airi.assistant.agent.subagent.AgentEvent
import com.airi.assistant.agent.subagent.SubAgent
import com.airi.assistant.agent.subagent.SubAgentCapability
import com.airi.assistant.agent.subagent.SubAgentContext
import com.airi.assistant.attachments.ArtifactGenerationRequest
import com.airi.assistant.attachments.DefaultArtifactGenerationRuntime
import kotlin.coroutines.cancellation.CancellationException
import com.airi.assistant.core.ServiceLocator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * MediaGenerationAgent: image generation through the chat model's provider and saved key,
 * on the same artifact path as the generate_image_from_prompt tool.
 *
 * It sends nothing under PRIVACY_MAXIMUM or before the cloud terms are accepted.
 */
class MediaGenerationAgent(
    private val context: Context
) : SubAgent {

    companion object {
        private const val TAG         = "MediaGenerationAgent"
    }

    override val capability = SubAgentCapability(
        agentId        = "media_generation_agent",
        displayName    = "Media Generation",
        description    = "Generate AI images from text descriptions.",
        intentKeywords = listOf(
            "generate image", "create image", "draw", "paint", "illustrate",
            "make a picture", "show me an image", "render", "generate art",
            "create art", "make art", "design an image", "create a photo",
            "generate a photo", "dall-e", "image of", "picture of", "photo of",
            "visualize", "create visual"
        ),
        domains             = listOf("image", "media", "art", "generation", "visual"),
        requiresCloud       = true,
        requiredTools       = listOf("image_generator"),
        costTier            = SubAgentCapability.CostTier.HIGH,
        latencyProfile      = SubAgentCapability.LatencyProfile.SLOW,
        supportsBackground  = true,
        maxParallelSubTasks = 1,
        supportsResume      = false
    )

    override suspend fun canHandle(input: String, context: SubAgentContext): Boolean {
        if (context.privacyLevel == SubAgentContext.PRIVACY_MAXIMUM) return false
        val lower = input.lowercase()
        return MEDIA_SIGNALS.any { lower.contains(it) }
    }

    override fun execute(input: String, context: SubAgentContext): Flow<AgentEvent> = flow {
        val start = System.currentTimeMillis()
        Log.i(TAG, "MEDIA_GENERATION_STARTED inputChars=${input.length}")

        if (context.privacyLevel == SubAgentContext.PRIVACY_MAXIMUM) {
            emit(AgentEvent.Failed("Image generation blocked: privacy=MAXIMUM", recoverable = false))
            return@flow
        }

        if (!com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences(this@MediaGenerationAgent.context).termsAccepted()) {
            emit(AgentEvent.Failed("Image generation needs the cloud terms to be accepted first.", recoverable = true))
            return@flow
        }

        emit(AgentEvent.Progress("Preparing image prompt…", 10, "prompt_prep"))
        val prompt = cleanPrompt(input)
        val width  = if (context.cloudAllowed) 1024 else 512
        val height = width

        emit(AgentEvent.Progress("Generating image (this may take ~20s)…", 25, "generating"))
        emit(AgentEvent.ToolCall(
            toolName  = "image_generator",
            params    = mapOf(
                "prompt" to prompt,
                "width"  to width.toString(),
                "height" to height.toString()
            ),
            reasoning = "Generate an image with the chat model's provider"
        ))

        // Same path as the built-in tool: a durable single-step task owns the generated file.
        val tasks = ServiceLocator.durableTaskManager
        val parent = context.parentTaskId.takeIf { it.isNotBlank() }?.let { tasks.getTask(it) }
        val execution = com.airi.assistant.agent.loop.AgentLoopTaskRuntime(
            durableTaskManager = tasks,
            projectId = context.projectId,
            sourceSessionId = context.sessionId,
            parentTaskId = parent?.id,
            parentRunId = context.parentTaskRunId.takeIf { parent != null && it.isNotBlank() },
        ).createFor(TOOL_NAME)
        val artifact = try {
            execution?.let { owner ->
                DefaultArtifactGenerationRuntime(this@MediaGenerationAgent.context, ServiceLocator.artifactManager).generate(
                    ArtifactGenerationRequest(
                        toolName = TOOL_NAME,
                        sessionId = context.sessionId,
                        args = mapOf("prompt" to prompt, "width" to width.toString(), "height" to height.toString()),
                        runId = context.executionId.takeIf { it.isNotBlank() },
                        traceId = context.parentId,
                        taskId = owner.taskId,
                        stepId = owner.stepId,
                        taskRunId = owner.runId,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "MEDIA_GENERATION_FAILURE causeType=${e::class.simpleName}")
            null
        } finally {
            execution?.let { tasks.settleArtifactToolTask(it.taskId) }
        }

        val durationMs = System.currentTimeMillis() - start

        emit(AgentEvent.ToolResult("image_generator", artifact?.let { "Image created: ${it.artifactId}" } ?: "Image generation failed", artifact != null))
        if (artifact != null) {
            Log.i(TAG, "MEDIA_GENERATION_COMPLETE success=true durationMs=$durationMs")
            emit(AgentEvent.PartialResult(
                "Here is your generated image:\n${artifact.structured()}",
                isFinal = true
            ))
        } else {
            emit(AgentEvent.PartialResult(
                "Image generation is currently unavailable. The service may be temporarily down. " +
                "Try again in a moment, or describe what you want and I can suggest alternatives.",
                isFinal = true
            ))
        }

        emit(AgentEvent.Complete(
            result     = "[MediaGen: ${if (artifact != null) "success artifact=${artifact.artifactId}" else "failed"} durationMs=$durationMs]",
            durationMs = durationMs,
            toolsUsed  = listOf("image_generator")
        ))
    }

    // ── Internals ──────────────────────────────────────────────────────────────

    // Only the leading order is removed; words inside the description stay whole.
    private fun cleanPrompt(input: String): String =
        input.trim()
            .replace(Regex("(?i)^(?:please\\s+)?(?:(?:generate|create|make|design|show me|draw|paint|render|visualize)\\b\\s*)" +
                "(?:(?:a|an)\\s+)?(?:(?:image|picture|photo|art|visual)\\b\\s*(?:of\\b)?)?"), "")
            .trim()
            .ifBlank { input }

    private val TOOL_NAME = "generate_image_from_prompt"

    private val MEDIA_SIGNALS = listOf(
        "generate image", "create image", "draw ", "paint ", "illustrate",
        "make a picture", "show me an image", "render ", "generate art",
        "create art", "make art", "design an image", "create a photo",
        "generate a photo", "image of", "picture of", "photo of",
        "visualize", "create visual"
    )
}
