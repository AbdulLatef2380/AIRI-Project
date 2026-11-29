package com.airi.assistant.accessibility.security

/**
 * Shared fail-closed gate for accessibility reads and UI actions.
 *
 * This gate intentionally does not manufacture user approval. Actions that need
 * confirmation are rejected until a caller can provide a request-bound approval
 * token; a model-generated confirmation string is not authorization.
 */
object AccessibilityActionGateway {
    sealed interface Decision {
        data object Allowed : Decision
        data class Denied(val reason: String) : Decision
        data class NeedsConfirmation(val reason: String) : Decision
    }

    fun authorize(packageName: String, action: String, target: String = ""): Decision {
        if (packageName.isBlank() || packageName == "unknown") {
            return Decision.Denied("Active package is unknown; accessibility operation refused.")
        }
        return try {
            when (val decision = AccessibilityPolicyGuard.checkPackage(packageName)) {
                AccessibilityPolicyGuard.PolicyDecision.Allowed -> Unit
                is AccessibilityPolicyGuard.PolicyDecision.Denied ->
                    return Decision.Denied(decision.reason)
            }
            if (SensitiveApps.isReadDenied(packageName)) {
                return Decision.Denied("Accessibility is disabled for this sensitive package.")
            }
            // Audit 10.5: protected apps are denied above; everything else must be on the
            // user's allowlist (or approved on first use), and a user block always wins.
            val verdict = AppAllowlist.verdictFor(packageName)
            if (verdict != AppAllowlist.Verdict.ALLOWED) {
                return Decision.Denied(AppAllowlist.denialReason(packageName, verdict))
            }
            val lower = "$action $target".lowercase()
            if (CONFIRMATION_ACTIONS.any { it in action.lowercase() } ||
                AccessibilityPolicyGuard.requiresConfirmation(lower) ||
                ConfirmationTermMatcher.matches("$action $target")
            ) {
                Decision.NeedsConfirmation("Explicit, request-bound user approval is required for this action.")
            } else {
                Decision.Allowed
            }
        } catch (_: Exception) {
            Decision.Denied("Accessibility policy evaluation failed; operation refused.")
        }
    }

    /**
     * True when a concrete UI element label (visible text / content description / view id)
     * names a consequential action. Used on the node that will ACTUALLY be clicked, so the
     * decision does not depend on how the user phrased the request.
     */
    fun labelRequiresConfirmation(label: String): Boolean {
        if (label.isBlank()) return false
        val lower = label.lowercase()
        return AccessibilityPolicyGuard.requiresConfirmation(lower) ||
            ConfirmationTermMatcher.matches(label)
    }

    private val CONFIRMATION_ACTIONS = setOf("send", "delete", "publish", "post", "submit", "upload", "transfer", "purchase", "payment", "reply", "unsubscribe")
}
