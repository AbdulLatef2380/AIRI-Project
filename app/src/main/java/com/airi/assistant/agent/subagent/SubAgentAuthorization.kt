package com.airi.assistant.agent.subagent

/**
 * Single fail-closed authorization decision used by both automatic routing and
 * explicit agent-id dispatch. Metadata is descriptive until this policy checks it.
 */
object SubAgentAuthorization {
    sealed interface Decision {
        data object Allow : Decision
        data class Deny(val reason: String) : Decision
    }

    fun evaluate(
        capability: SubAgentCapability,
        context: SubAgentContext,
        runtimeCapabilities: Set<String> = emptySet(),
    ): Decision {
        if (context.nestingDepth !in 0..SubAgentContext.MAX_NESTING_DEPTH) {
            return Decision.Deny("invalid delegation depth")
        }
        if (context.remainingCloudTokenBudget < 0) {
            return Decision.Deny("invalid cloud token budget")
        }
        if (context.timeoutMs == 0L || context.timeoutMs < -1L) {
            return Decision.Deny("invalid execution timeout")
        }
        // Registry capabilities are ambient grants for a top-level request only.
        // A child must use the immutable permission ceiling inherited from its
        // parent; otherwise a global service grant could silently escalate it.
        val grantedPermissions = context.grantedPermissions.toSet() +
            if (context.nestingDepth == 0) runtimeCapabilities else emptySet()
        if (capability.requiresCloud && !context.cloudAllowed) {
            return Decision.Deny("cloud access is not allowed by privacy policy")
        }
        if (capability.accessesPrivateData && !context.privateDataAllowed) {
            return Decision.Deny("private-data consent is not granted")
        }
        val missingPermissions = capability.requiredPermissions.filterNot(grantedPermissions::contains)
        if (missingPermissions.isNotEmpty()) {
            return Decision.Deny("missing permissions: ${missingPermissions.joinToString()}")
        }
        val missingTools = capability.requiredTools.filterNot(context.allowedTools.toSet()::contains)
        if (missingTools.isNotEmpty()) {
            return Decision.Deny("missing tools: ${missingTools.joinToString()}")
        }
        if (capability.requiresCloud &&
            capability.costTier.estimatedTokensPerCall.first > context.remainingCloudTokenBudget
        ) {
            return Decision.Deny("cloud token budget is insufficient")
        }
        return Decision.Allow
    }
}
