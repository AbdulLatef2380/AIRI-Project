package com.airi.assistant.agent.loop.tool

/**
 * Canonical request-time admission boundary for every AgentLoop capability.
 *
 * This is a decision layer, not an authorization grant. It combines facts from
 * the resolver, model exposure, durable ownership, sandbox availability and
 * the typed side-effect policy. The dispatcher and provider runtimes remain
 * authoritative for their own final checks.
 */
internal object CapabilityExecutionGateway {
    enum class State {
        REGISTERED,
        NOT_REGISTERED,
        NOT_EXPOSED,
        DISABLED,
        UNAVAILABLE,
        UNAUTHORIZED,
        NOT_READY,
        SANDBOX_REQUIRED,
        DURABLE_CONTEXT_REQUIRED,
        APPROVAL_REQUIRED,
        ADMITTED,
    }

    data class Request(
        val schema: ToolSchema?,
        val registered: Boolean,
        val exposed: Boolean,
        val dispatcherRouteAvailable: Boolean,
        /** Registration is not the same as an enabled product/runtime feature. */
        val enabled: Boolean = true,
        /** Availability is a runtime/provider fact, not an authorization grant. */
        val available: Boolean = true,
        /** Authorization is evaluated independently from registration and exposure. */
        val authorized: Boolean = true,
        val runtimeReady: Boolean = true,
        val sandboxAvailable: Boolean,
        val hasDurableExecutionContext: Boolean,
        val explicitlyRequested: Boolean = false,
    )

    data class Decision(
        val state: State,
        val policy: AgentLoopSideEffectPolicy.Decision?,
        val requiresApproval: Boolean,
        val reasonCode: String,
    ) {
        val admitted: Boolean get() = state == State.ADMITTED
    }

    fun evaluate(request: Request): Decision {
        val schema = request.schema
        if (!request.registered || schema == null) {
            return Decision(State.NOT_REGISTERED, null, false, "tool_not_registered")
        }
        if (!request.exposed) {
            return Decision(State.NOT_EXPOSED, null, false, "tool_not_exposed")
        }
        if (!request.enabled) {
            return Decision(State.DISABLED, null, false, "capability_disabled")
        }
        if (!request.available) {
            return Decision(State.UNAVAILABLE, null, false, "capability_unavailable")
        }
        if (!request.authorized) {
            return Decision(State.UNAUTHORIZED, null, false, "capability_unauthorized")
        }
        if (!request.runtimeReady) {
            return Decision(State.NOT_READY, null, false, "runtime_not_ready")
        }
        if (!request.dispatcherRouteAvailable) {
            return Decision(State.NOT_READY, null, false, "dispatcher_route_unavailable")
        }

        val policy = AgentLoopSideEffectPolicy.decide(
            schema = schema,
            hasDurableExecutionContext = request.hasDurableExecutionContext,
            explicitlyRequested = request.explicitlyRequested,
        )
        if (policy == AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED) {
            return Decision(State.DURABLE_CONTEXT_REQUIRED, policy, false, "durable_context_required")
        }
        if (schema.name.startsWith("skill_") && !request.sandboxAvailable) {
            return Decision(State.SANDBOX_REQUIRED, policy, false, "sandbox_required")
        }

        val requiresApproval = schema.actionClass != ToolSchema.ActionClass.READ ||
            schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION
        return Decision(
            state = if (requiresApproval) State.APPROVAL_REQUIRED else State.ADMITTED,
            policy = policy,
            requiresApproval = requiresApproval,
            reasonCode = if (requiresApproval) "approval_required" else "admitted",
        )
    }
}
