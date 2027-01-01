package com.airi.assistant.execution.router

import com.airi.assistant.ai.QueryType
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.PrivacyLevel
import com.airi.assistant.execution.backend.RuntimeBackend

/**
 * Pure-function routing rule engine.
 *
 * [select] is a deterministic, side-effect-free function that maps a
 * (request, device signals, preferences) triple to an ordered list of
 * backend candidates. The first entry is the primary backend; remaining
 * entries are fallbacks tried in order if the primary fails.
 *
 * The function never performs I/O. It reads only the parameters passed in
 * so it is safe to call from any thread, including unit tests.
 *
 * ## Rule priority (evaluated top to bottom, first match wins for primary):
 *
 *  1. ExecutionMode.LOCAL_ONLY          → always [local], no fallback to cloud
 *  2. PrivacyLevel.MAXIMUM              → same as LOCAL_ONLY, always [local]
 *  3. No internet permission            → [local] only
 *  4. ExecutionMode.CLOUD_ONLY + online → [cloud], fallback = [local] if
 *                                         offlineFallback is enabled
 *  5. Capability mismatch (local can't  → [cloud], fallback = [local]
 *     satisfy request requirements)
 *  6. Device under severe thermal/RAM   → [cloud], fallback = [local]
 *     pressure AND cloud is available
 *  7. Deep reasoning / large context    → [cloud] preferred in HYBRID
 *     query (ANALYTICAL, long prompt)
 *  8. Privacy / local task              → [local] preferred in HYBRID
 *     (ACTION, SIMPLE, offline, a11y)
 *  9. Cloud budget exhausted            → [local]
 * 10. Default HYBRID                    → [local], fallback = [cloud]
 *
 * Rationale for rule 10 default: local inference preserves privacy and
 * avoids network latency. Cloud is the fallback, not the primary.
 */
object RoutingPolicy {

    /**
     * Selection result — ordered list of backends to attempt.
     * At least one backend will always be in the list.
     *
     * @param backends  Ordered candidates, primary first.
     * @param rationale Short human-readable explanation (for event log).
     */
    enum class DecisionReason {
        HARD_LOCAL_GATE,
        OFFLINE_REQUIRED,
        CLOUD_ONLY_ONLINE,
        CLOUD_ONLY_OFFLINE_FALLBACK,
        CLOUD_ONLY_UNAVAILABLE,
        LOCAL_CAPABILITY_MISMATCH,
        LOCAL_BEST_EFFORT,
        DEVICE_STRESS,
        CLOUD_PREFERRED,
        EXPLICIT_CLOUD_TARGET,
        CLOUD_BUDGET_EXHAUSTED,
        NETWORK_UNAVAILABLE,
        EXTERNAL_OPERATION_IN_FLIGHT,
        HYBRID_LOCAL_DEFAULT
    }

    data class Selection(
        val backends: List<RuntimeBackend>,
        val rationale: String,
        val reason: DecisionReason
    ) {
        val primary:  RuntimeBackend  get() = backends.first()
        val fallback: RuntimeBackend? get() = backends.getOrNull(1)
    }

    fun select(
        request:  ExecutionRequest,
        signals:  DeviceSignals,
        prefs:    RoutingPreferences,
        local:    RuntimeBackend,
        cloud:    RuntimeBackend
    ): Selection {

        val mode    = prefs.effectiveMode    // already applies privacy + perm gates
        val privacy = prefs.privacyLevel
        val fallbackEnabled = prefs.offlineFallbackEnabled && request.allowBackendFallback

        val explicitCloudTarget = request.requestedProviderId.isNotBlank() &&
            !request.requestedProviderId.equals("local", ignoreCase = true)

        // A model retry cannot safely change the owner of an unresolved external
        // operation. Keep the request on its admitted backend and fail closed if
        // that backend is no longer present; never replay the operation on a
        // different engine.
        if (request.externalOperationInFlight) {
            val active = listOf(local, cloud).firstOrNull { it.id == request.activeBackendId }
            return if (active != null) {
                Selection(listOf(active), "External operation in flight — backend switching disabled", DecisionReason.EXTERNAL_OPERATION_IN_FLIGHT)
            } else {
                Selection(listOf(local), "External operation owner unavailable — fail closed", DecisionReason.EXTERNAL_OPERATION_IN_FLIGHT)
            }
        }

        // ── Rule 1 + 2: hard local gates ──────────────────────────────────────
        if (!request.allowCloud ||
            mode == ExecutionMode.LOCAL_ONLY ||
            privacy == PrivacyLevel.MAXIMUM) {
            return Selection(listOf(local), "LOCAL_ONLY / privacy=MAXIMUM / no internet permission", DecisionReason.HARD_LOCAL_GATE)
        }

        if (!prefs.internetPermissionGranted && !explicitCloudTarget) {
            return Selection(listOf(local), "No internet permission", DecisionReason.HARD_LOCAL_GATE)
        }

        if (!prefs.internetPermissionGranted && explicitCloudTarget) {
            return Selection(listOf(cloud), "Explicit cloud target blocked by missing internet permission", DecisionReason.EXPLICIT_CLOUD_TARGET)
        }

        // A user-selected cloud provider/model is an ownership request, not a
        // hint for hybrid optimization. Keep cloud primary and only permit a
        // local fallback when the explicit fallback policy allows it.
        if (explicitCloudTarget) {
            val candidates = if (fallbackEnabled && local.isAvailable) listOf(cloud, local) else listOf(cloud)
            return Selection(candidates, "Explicit cloud target=${request.requestedProviderId}", DecisionReason.EXPLICIT_CLOUD_TARGET)
        }

        // The person made the on-device model the main one: never hand the turn to the
        // cloud behind their back, online or offline.
        if (prefs.localPrimary) {
            return Selection(listOf(local), "On-device model is the main model", DecisionReason.HARD_LOCAL_GATE)
        }

        val cloudBudgetExceeded = prefs.isCloudBudgetExhausted ||
            (prefs.maxDailyCloudTokens > 0 &&
                request.estimatedTotalTokens > (prefs.maxDailyCloudTokens - prefs.cloudTokensUsedToday).coerceAtLeast(0))
        if (cloudBudgetExceeded) {
            return Selection(listOf(local), "Cloud token budget exhausted — local only", DecisionReason.CLOUD_BUDGET_EXHAUSTED)
        }

        // ── Rule 4: caller signals offline ────────────────────────────────────
        // Checked before CLOUD_ONLY so we never attempt cloud on a request that
        // the caller already knows will fail (e.g. ConnectivityMonitor = false).
        if (request.requiresOffline) {
            return Selection(listOf(local), "requiresOffline=true — local only", DecisionReason.OFFLINE_REQUIRED)
        }

        // ── Rule 5: CLOUD_ONLY ─────────────────────────────────────────────────
        if (mode == ExecutionMode.CLOUD_ONLY) {
            return if (signals.networkAvailable && cloud.isAvailable) {
                val fallbacks = if (fallbackEnabled && local.isAvailable) listOf(cloud, local) else listOf(cloud)
                Selection(fallbacks, "CLOUD_ONLY mode — online", DecisionReason.CLOUD_ONLY_ONLINE)
            } else if (fallbackEnabled && local.isAvailable) {
                Selection(listOf(local), "CLOUD_ONLY mode — offline, falling back to local", DecisionReason.CLOUD_ONLY_OFFLINE_FALLBACK)
            } else {
                Selection(listOf(cloud), "CLOUD_ONLY mode — offline, no fallback", DecisionReason.CLOUD_ONLY_UNAVAILABLE)
            }
        }

        // ── Rule 6: capability mismatch ────────────────────────────────────────
        val localCaps = local.capabilities
        if (!localCaps.satisfies(request)) {
            if (signals.networkAvailable && cloud.isAvailable) {
                val fallbacks = if (local.isAvailable) listOf(cloud, local) else listOf(cloud)
                return Selection(fallbacks,
                    "Local cannot satisfy: ${request.requirementSummary}",
                    DecisionReason.LOCAL_CAPABILITY_MISMATCH)
            }
            // Cloud also unavailable — proceed with local anyway (best-effort)
            return Selection(listOf(local),
                "Local cap mismatch but cloud unavailable; local best-effort",
                DecisionReason.LOCAL_BEST_EFFORT)
        }

        // ── Rule 7: device stress → cloud offload ──────────────────────────────
        if (signals.preferCloudForPerformance &&
            signals.networkAvailable && cloud.isAvailable) {
            val fallbacks = if (local.isAvailable) listOf(cloud, local) else listOf(cloud)
return Selection(fallbacks,
                    "Device stress (thermal=${signals.thermalLevel} ram=${signals.availRamMb}MB) → cloud offload",
                    DecisionReason.DEVICE_STRESS)
        }

        // ── Rules 8 + 9: HYBRID query-type routing ────────────────────────────
        if (mode == ExecutionMode.HYBRID && signals.networkAvailable && cloud.isAvailable) {
            val cloudPreferred = isCloudPreferred(request, signals, prefs)
            if (cloudPreferred) {
                val fallbacks = if (local.isAvailable) listOf(cloud, local) else listOf(cloud)
                return Selection(fallbacks,
                    "HYBRID: cloud preferred for ${request.queryType.name} / long=${request.requiresLongContext}",
                    DecisionReason.CLOUD_PREFERRED)
            }
        }

        // ── Rule 10: no network → local only (belt-and-suspenders) ────────────
        if (!signals.networkAvailable) {
            return Selection(listOf(local), "No network detected — local only", DecisionReason.NETWORK_UNAVAILABLE)
        }

        // ── Rule 12: default HYBRID → local primary, cloud fallback ──────────
        val fallbacks = if (mode == ExecutionMode.HYBRID &&
            signals.networkAvailable && cloud.isAvailable)
            listOf(local, cloud) else listOf(local)
        return Selection(fallbacks, "HYBRID default: local primary, cloud fallback", DecisionReason.HYBRID_LOCAL_DEFAULT)
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    /**
     * Returns true when the request characteristics suggest cloud will
     * produce a meaningfully better result than local inference.
     *
     * Heuristics (not exhaustive):
     *  - ANALYTICAL or CREATIVE query type (deep reasoning)
     *  - Long context required
     *  - Prompt is large (> 600 chars ≈ > 150 tokens, suggesting summarisation)
     *  - Speculative research or planning keywords detected
     */
    private fun isCloudPreferred(
        request: ExecutionRequest,
        signals: DeviceSignals,
        prefs:   RoutingPreferences
    ): Boolean {
        if (request.requiresLongContext)     return true
        if (request.requiresVision &&
            !request.requiresOffline)        return true

        val isDeepQuery = request.queryType == QueryType.ANALYTICAL ||
                          request.queryType == QueryType.CREATIVE
        if (isDeepQuery && request.estimatedPromptTokens > 200) return true

        // Large prompt → likely summarisation or document analysis
        if (request.prompt.length > 1200)    return true

        // Device can't run local well right now even if not in stress zone
        if (!signals.isLocalCapable)         return true

        // Low battery on cellular: heavy local inference drains battery faster
        // than a cloud round-trip. Prefer cloud when battery < 15% and not charging.
        if (!signals.isCharging && signals.batteryLevel < 15 &&
            signals.networkAvailable)        return true

        // ACTION queries on cellular with sufficient battery → local preferred
        // (avoids cloud round-trip latency for quick device actions)
        if (request.queryType == QueryType.ACTION &&
            signals.networkType == DeviceSignals.NetworkType.CELLULAR) return false

        return false
    }
}
