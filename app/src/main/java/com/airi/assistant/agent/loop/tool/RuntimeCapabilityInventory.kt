package com.airi.assistant.agent.loop.tool

import com.airi.assistant.core.CapabilitySnapshotEntry

/**
 * Per-request facts projected from the existing runtime catalog. This is a
 * snapshot, not another registry and not an authorization grant.
 */
data class RuntimeCapabilityInventory(
    val entries: List<Entry>,
) {
    enum class Family { BUILTIN, SKILL, CONNECTOR, OTHER }

    enum class Availability {
        READY,
        /** Registered and selected for this request, but omitted by prompt budget. */
        CONTEXT_OMITTED,
        NOT_READY,
        AUTH_REQUIRED,
        PERMISSION_REQUIRED,
        CONFIGURATION_REQUIRED,
        DEPENDENCY_MISSING,
        BLOCKED,
        DISCONNECTED,
        ERROR,
        UNSUPPORTED,
        UNKNOWN,
    }

    enum class LifecycleStage {
        REGISTERED,
        NOT_READY,
        REQUIRES_AUTH,
        REQUIRES_PERMISSION,
        BLOCKED,
        READY,
        SELECTED,
        EXPOSED,
        ADMITTED,
        DISPATCHER_ROUTE,
        REQUIRES_APPROVAL,
        EXECUTABLE,
        INVOKED,
        SUCCEEDED,
        FAILED,
    }

    /** One request-scoped projection of the complete capability lifecycle. */
    data class LifecycleProjection(
        val stages: List<LifecycleStage>,
        val current: LifecycleStage,
        val reason: String? = null,
    )

    data class Entry(
        val id: String,
        val family: Family,
        val registered: Boolean,
        val availability: Availability,
        /** Included by request-scoped catalog policy; distinct from model exposure. */
        val inRequestCatalog: Boolean,
        val exposedToAgent: Boolean,
        /** Readiness plus exposure; final runtime/OS/provider gates still run at invocation. */
        val admittedToDispatcher: Boolean,
        /** Approval is an execution gate, not a readiness failure and never grants access. */
        val requiresApproval: Boolean = false,
        val detail: String? = null,
        /** Machine-readable recovery hint, when readiness is not available. */
        val nextAction: String? = null,
        /** Canonical execution route used after catalog admission. */
        val dispatcherRoute: String? = null,
        val invoked: Boolean = false,
        val succeeded: Boolean? = null,
        /** OAuth scopes required by the projected connector surface, when known. */
        val requiredOAuthScopes: Set<String> = emptySet(),
        /** Granted scopes; null means the provider/runtime did not verify them. */
        val grantedOAuthScopes: Set<String>? = null,
        /** Provenance carried from the producer when it has a real verification timestamp. */
        val source: String = "RuntimeCapabilityInventory",
        val verifiedAtEpochMs: Long? = null,
        val confidence: String? = null,
        val freshness: String? = null,
        /** Lifecycle facts are separate from registration; registration alone never grants use. */
        val enabled: Boolean = availability != Availability.BLOCKED,
        val authorized: Boolean = availability != Availability.AUTH_REQUIRED &&
            availability != Availability.PERMISSION_REQUIRED,
        val approved: Boolean = !requiresApproval,
        /** Bounded execution contract metadata; never contains prompts, secrets, or outputs. */
        val inputContract: String? = null,
        val outputContract: String? = null,
        val riskClass: String = if (requiresApproval) "SIDE_EFFECT" else "READ_ONLY",
    ) {
        /**
         * The lifecycle is derived only from this immutable snapshot. A blocked
         * capability stops at REGISTERED and carries the exact readiness reason;
         * it is never presented as an absent feature.
         */
        val lifecycle: LifecycleProjection
            get() {
                val stages = buildList {
                    if (!registered) return@buildList
                    add(LifecycleStage.REGISTERED)
                    if (!enabled) { add(LifecycleStage.BLOCKED); return@buildList }
                    if (!authorized) {
                        add(if (availability == Availability.PERMISSION_REQUIRED) LifecycleStage.REQUIRES_PERMISSION else LifecycleStage.REQUIRES_AUTH)
                        return@buildList
                    }
                    when (availability) {
                        Availability.AUTH_REQUIRED -> { add(LifecycleStage.REQUIRES_AUTH); return@buildList }
                        Availability.PERMISSION_REQUIRED -> { add(LifecycleStage.REQUIRES_PERMISSION); return@buildList }
                        Availability.BLOCKED -> { add(LifecycleStage.BLOCKED); return@buildList }
                        Availability.READY -> add(LifecycleStage.READY)
                        else -> { add(LifecycleStage.NOT_READY); return@buildList }
                    }
                    if (!inRequestCatalog) return@buildList
                    add(LifecycleStage.SELECTED)
                    if (!exposedToAgent) return@buildList
                    add(LifecycleStage.EXPOSED)
                    if (!admittedToDispatcher) return@buildList
                    add(LifecycleStage.ADMITTED)
                    if (dispatcherRoute.isNullOrBlank()) { add(LifecycleStage.FAILED); return@buildList }
                    add(LifecycleStage.DISPATCHER_ROUTE)
                    if (requiresApproval && !approved) add(LifecycleStage.REQUIRES_APPROVAL)
                    add(LifecycleStage.EXECUTABLE)
                    if (invoked) add(LifecycleStage.INVOKED)
                    if (succeeded == true) add(LifecycleStage.SUCCEEDED)
                    if (succeeded == false) add(LifecycleStage.FAILED)
                }
                return LifecycleProjection(
                    stages = stages,
                    current = stages.lastOrNull() ?: LifecycleStage.REGISTERED,
                    reason = if (stages.lastOrNull() != LifecycleStage.EXECUTABLE) {
                        detail ?: availability.name.lowercase()
                    } else null,
                )
            }
    }

    data class ConnectorReadinessFacts(
        val supported: Boolean = true,
        val registered: Boolean,
        val hasActions: Boolean,
        val hasPermittedActions: Boolean,
        val connected: Boolean,
        val healthy: Boolean,
        val providerAuthorizationRequired: Boolean = false,
        val requiredProviderScopesGranted: Boolean = true,
    )

    /**
     * Builds the model-facing inventory. Discovery questions intentionally receive a larger,
     * still bounded projection so the model cannot mistake the small relevant subset for the
     * complete AIRI capability surface. This changes description only; it never grants access.
     */
    fun promptBlock(userInput: String, maxEntries: Int = 16): String {
        if (entries.isEmpty()) return "APPLICATION CAPABILITY INVENTORY: no runtime entries were verified."

        val counts = entries.groupingBy { it.family }.eachCount()
        val ready = entries.count { it.availability == Availability.READY }
        val selected = entries.count { it.inRequestCatalog }
        val exposed = entries.count { it.exposedToAgent }
        val admitted = entries.count { it.admittedToDispatcher }
        val normalizedInput = userInput.lowercase()
        val asksSkills = "skill" in normalizedInput || "مهار" in normalizedInput
        val asksConnectors = "connector" in normalizedInput || "موصل" in normalizedInput ||
            entries.any { entry -> entry.family == Family.CONNECTOR && mentions(entry.id, normalizedInput) }
        val mentioned = entries.filter { entry -> mentions(entry.id, normalizedInput) || mentionsByDomain(entry, normalizedInput) }
        val familyRequested = entries.filter { entry ->
            (asksSkills && entry.family == Family.SKILL) ||
                (asksConnectors && entry.family == Family.CONNECTOR && entry.registered)
        }
        val important = (mentioned + familyRequested + entries.filter {
            it.family == Family.BUILTIN && it.id in IMPORTANT_BUILTINS
        })
            .distinctBy { it.family to it.id }
            .take(maxEntries.coerceAtLeast(1))

        return buildString {
            appendLine("AIRI APPLICATION CAPABILITY INVENTORY — per-request snapshot from existing runtime registries (not a new permission grant):")
            appendLine("- Registered entries: ${entries.count { it.registered }}; readiness READY: $ready; included by request-catalog policy: $selected; exposed after request-level permission filtering: $exposed; eligible for dispatcher admission before final runtime rechecks: $admitted.")
            appendLine("- Counts by family: built-ins=${counts[Family.BUILTIN] ?: 0}, skills=${counts[Family.SKILL] ?: 0}, connector actions/surfaces=${counts[Family.CONNECTOR] ?: 0}.")
            entries.groupBy { it.family }.forEach { (family, group) ->
                if (family != Family.OTHER && group.isNotEmpty()) {
                    val stateCounts = group.groupingBy { it.availability }.eachCount()
                    appendLine("- ${family.name.lowercase()} readiness counts: " + stateCounts.entries
                        .sortedBy { it.key.name }
                        .joinToString { "${it.key.name.lowercase()}=${it.value}" } + ".")
                }
            }
            appendLine("- 'Not exposed' normally means this request's intent/policy did not include that tool; status=context_omitted is different and means the selected candidate was removed only by the prompt context budget. Neither state means the product feature is absent. 'Exposed/admitted' is not proof that a provider, OS permission, sandbox, or approval will succeed. Never claim execution until the real tool result confirms it.")
            appendLine("- When asked what AIRI supports, answer from this snapshot and distinguish registered, ready, auth/permission/configuration-required, and request-exposed states. Do not turn a missing tool schema into a claim that AIRI has no such feature.")
            if (important.isNotEmpty()) {
                appendLine("- Relevant registered entries (status fields are independent):")
                important.forEach { entry ->
                    val lifecycle = entry.lifecycle
                    append("  • ${entry.id}: registered=${entry.registered}, enabled=${entry.enabled}, available=${entry.availability == Availability.READY}, authorized=${entry.authorized}, approved=${entry.approved}, availability=${entry.availability.name.lowercase()}, approval=${if (entry.requiresApproval) "required" else "not_required"}, risk=${entry.riskClass}, in_request_catalog=${entry.inRequestCatalog}, exposed=${entry.exposedToAgent}, dispatcher_admitted=${entry.admittedToDispatcher}, lifecycle=${lifecycle.stages.joinToString(">") { it.name.lowercase() }}, current=${lifecycle.current.name.lowercase()}")
                    entry.detail?.takeIf(String::isNotBlank)?.let { append("; note=${it.take(MAX_DETAIL_CHARS)}") }
                    entry.nextAction?.takeIf(String::isNotBlank)?.let { append("; next_action=${it.take(MAX_DETAIL_CHARS)}") }
                    if (entry.requiredOAuthScopes.isNotEmpty()) {
                        append("; required_oauth_scopes=${entry.requiredOAuthScopes.sorted().joinToString(",")}")
                        append("; granted_oauth_scopes=${entry.grantedOAuthScopes?.sorted()?.joinToString(",") ?: "unknown"}")
                    }
                    lifecycle.reason?.takeIf(String::isNotBlank)?.let { append("; reason=${it.take(MAX_DETAIL_CHARS)}") }
                    appendLine()
                }
            }
        }.trimEnd()
    }

    /** Project this request snapshot into the existing runtime trace contract. */
    fun traceEntries(): List<CapabilitySnapshotEntry> = entries.map { entry ->
        CapabilitySnapshotEntry(
            id = entry.id,
            kind = entry.family.name.lowercase(),
            exists = entry.registered,
            registered = entry.registered,
            connected = when (entry.availability) {
                Availability.DISCONNECTED, Availability.AUTH_REQUIRED -> false
                else -> null
            },
            authenticated = if (entry.availability == Availability.AUTH_REQUIRED) false else null,
            healthy = if (entry.availability == Availability.ERROR) false else null,
            permitted = if (entry.availability == Availability.PERMISSION_REQUIRED) false else null,
            executable = entry.admittedToDispatcher,
            modelCompatible = entry.exposedToAgent,
            exposed = entry.exposedToAgent,
            selected = entry.inRequestCatalog,
            executed = null,
            resultReturned = null,
        )
    }

    companion object {
        private const val MAX_DETAIL_CHARS = 180
        private val IMPORTANT_BUILTINS = setOf("terminal_execute", "current_time", "memory_recall", "web_search")
        // Confirmation is a runtime/UI protocol, not a model capability. The
        // AgentLoop may emit its internal marker for a typed high-impact gate,
        // but the model must not be able to request approval for arbitrary text.
        private val VERIFIED_BUILTINS = setOf("current_time")

        fun connectorAvailability(facts: ConnectorReadinessFacts): Availability = when {
            !facts.supported -> Availability.UNSUPPORTED
            !facts.registered -> Availability.CONFIGURATION_REQUIRED
            !facts.hasActions -> Availability.UNSUPPORTED
            !facts.hasPermittedActions -> Availability.PERMISSION_REQUIRED
            !facts.connected -> if (facts.providerAuthorizationRequired) Availability.AUTH_REQUIRED else Availability.DISCONNECTED
            facts.providerAuthorizationRequired -> Availability.AUTH_REQUIRED
            !facts.healthy -> Availability.ERROR
            !facts.requiredProviderScopesGranted -> Availability.AUTH_REQUIRED
            else -> Availability.READY
        }

        private fun mentionsByDomain(entry: Entry, input: String): Boolean {
            if (entry.family != Family.CONNECTOR) return false
            val id = entry.id.lowercase()
            val requestedDomains = when {
                listOf("email", "e-mail", "gmail", "inbox", "بريد", "ايميل", "إيميل", "البريد").any(input::contains) -> setOf("gmail", "email", "mail")
                listOf("calendar", "meeting", "event", "تقويم", "موعد", "اجتماع").any(input::contains) -> setOf("calendar")
                listOf("drive", "file", "document", "ملف", "مستند", "درايف").any(input::contains) -> setOf("drive")
                else -> emptySet()
            }
            return requestedDomains.any { domain -> id.contains(domain) || entry.requiredOAuthScopes.any { it.contains(domain, true) } }
        }

        private fun mentions(id: String, input: String): Boolean {
            if (id.isBlank()) return false
            val normalizedId = id.lowercase()
            if (input.contains(normalizedId)) return true
            if (id == "terminal_execute" && "sandbox" in input) return true
            return normalizedId.split(Regex("[^a-z0-9\\u0600-\\u06ff]+")).any { token ->
                token.length >= 4 && input.contains(token)
            }
        }

        fun from(
            catalog: RuntimeToolCatalog.Result,
            dispatcherAdmittedNames: Set<String>,
            additionalEntries: List<Entry> = emptyList(),
            contextOmittedNames: Set<String> = emptySet(),
        ): RuntimeCapabilityInventory {
            val selected = catalog.exposed.mapTo(mutableSetOf()) { it.schema.name }
            val entries = catalog.candidates.map { contract ->
                val name = contract.schema.name
                val availability = if (name in contextOmittedNames) {
                    Availability.CONTEXT_OMITTED
                } else when (contract.source) {
                    // Built-in schemas are declarations. Device permissions, current
                    // session, sandbox, and side-effect policy are only authoritative
                    // at runtime, so schema presence alone cannot certify readiness.
                    RuntimeToolContract.Source.BUILTIN -> when {
                        contract.readiness == RuntimeToolContract.Readiness.BLOCKED -> Availability.BLOCKED
                        contract.readiness == RuntimeToolContract.Readiness.PERMISSION_REQUIRED -> Availability.PERMISSION_REQUIRED
                        contract.readiness == RuntimeToolContract.Readiness.CONFIGURATION_REQUIRED -> Availability.CONFIGURATION_REQUIRED
                        contract.readiness == RuntimeToolContract.Readiness.DEPENDENCY_MISSING -> Availability.DEPENDENCY_MISSING
                        contract.readiness == RuntimeToolContract.Readiness.REQUIRES_AUTH -> Availability.AUTH_REQUIRED
                        contract.readiness == RuntimeToolContract.Readiness.DISCONNECTED -> Availability.DISCONNECTED
                        contract.readiness == RuntimeToolContract.Readiness.ERROR -> Availability.ERROR
                        contract.readiness == RuntimeToolContract.Readiness.UNSUPPORTED -> Availability.UNSUPPORTED
                        contract.readiness == RuntimeToolContract.Readiness.AVAILABLE && name in VERIFIED_BUILTINS -> Availability.READY
                        contract.readiness == RuntimeToolContract.Readiness.AVAILABLE -> Availability.UNKNOWN
                        else -> Availability.NOT_READY
                    }
                    RuntimeToolContract.Source.SKILL -> when (contract.readiness) {
                        RuntimeToolContract.Readiness.AVAILABLE -> Availability.READY
                        RuntimeToolContract.Readiness.NOT_READY -> Availability.NOT_READY
                        RuntimeToolContract.Readiness.REQUIRES_AUTH -> Availability.AUTH_REQUIRED
                        RuntimeToolContract.Readiness.PERMISSION_REQUIRED -> Availability.PERMISSION_REQUIRED
                        RuntimeToolContract.Readiness.CONFIGURATION_REQUIRED -> Availability.CONFIGURATION_REQUIRED
                        RuntimeToolContract.Readiness.DEPENDENCY_MISSING -> Availability.DEPENDENCY_MISSING
                        RuntimeToolContract.Readiness.DISCONNECTED -> Availability.DISCONNECTED
                        RuntimeToolContract.Readiness.ERROR -> Availability.ERROR
                        RuntimeToolContract.Readiness.UNSUPPORTED -> Availability.UNSUPPORTED
                        RuntimeToolContract.Readiness.BLOCKED -> Availability.BLOCKED
                    }
                    RuntimeToolContract.Source.CONNECTOR -> when (contract.readiness) {
                        RuntimeToolContract.Readiness.AVAILABLE -> Availability.READY
                        RuntimeToolContract.Readiness.NOT_READY -> Availability.NOT_READY
                        RuntimeToolContract.Readiness.REQUIRES_AUTH -> Availability.AUTH_REQUIRED
                        RuntimeToolContract.Readiness.PERMISSION_REQUIRED -> Availability.PERMISSION_REQUIRED
                        RuntimeToolContract.Readiness.CONFIGURATION_REQUIRED -> Availability.CONFIGURATION_REQUIRED
                        RuntimeToolContract.Readiness.DEPENDENCY_MISSING -> Availability.DEPENDENCY_MISSING
                        RuntimeToolContract.Readiness.DISCONNECTED -> Availability.DISCONNECTED
                        RuntimeToolContract.Readiness.ERROR -> Availability.ERROR
                        RuntimeToolContract.Readiness.UNSUPPORTED -> Availability.UNSUPPORTED
                        RuntimeToolContract.Readiness.BLOCKED -> Availability.BLOCKED
                    }
                }
                Entry(
                    id = name,
                    family = when (contract.source) {
                        RuntimeToolContract.Source.BUILTIN -> Family.BUILTIN
                        RuntimeToolContract.Source.SKILL -> Family.SKILL
                        RuntimeToolContract.Source.CONNECTOR -> Family.CONNECTOR
                    },
                    registered = true,
                    availability = availability,
                    inRequestCatalog = name in selected,
                    exposedToAgent = name in dispatcherAdmittedNames,
                    admittedToDispatcher = name in dispatcherAdmittedNames && availability == Availability.READY,
                    requiresApproval = contract.schema.actionClass != ToolSchema.ActionClass.READ,
                    detail = if (name in contextOmittedNames) {
                        "Registered candidate omitted from the model prompt because of the current context budget."
                    } else contract.reason ?: if (
                        contract.source == RuntimeToolContract.Source.BUILTIN && availability == Availability.UNKNOWN
                    ) "Registered handler; actual device/session/policy readiness is checked at invocation." else null,
                    nextAction = contract.nextAction,
                    dispatcherRoute = when (contract.source) {
                        RuntimeToolContract.Source.BUILTIN -> "ToolDispatcher"
                        RuntimeToolContract.Source.SKILL -> "SkillToolBridge"
                        RuntimeToolContract.Source.CONNECTOR -> "ConnectorToolBridge"
                    },
                )
            }
            return RuntimeCapabilityInventory((entries + additionalEntries).distinctBy { it.family to it.id })
        }
    }
}
