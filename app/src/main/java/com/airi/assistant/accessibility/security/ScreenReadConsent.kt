package com.airi.assistant.accessibility.security

import kotlinx.coroutines.CancellationException

/**
 * P4 — explicit approval before the `read_screen` tool reads another app's screen.
 *
 * What the tool reads becomes part of the model context and, with a cloud model, is sent to the
 * AI provider. The UI registers [approver] while a chat is on screen; it shows what will be read
 * and returns the user's decision. With no approver (background work, no screen) the read is
 * refused — fail-closed. An approval covers that single read only.
 */
object ScreenReadConsent {

    enum class ModelExposure { LOCAL_ONLY, POSSIBLY_CLOUD }
    enum class Sensitivity { UNKNOWN, NON_SENSITIVE, SENSITIVE }
    enum class ConsentReason {
        EXTERNAL_APP_SCREEN,
        CLOUD_MODEL_TRANSFER,
        SENSITIVE_CONTENT_MAY_BE_PRESENT,
        SENSITIVE_CONTENT_DETECTED,
    }

    data class Evaluation(
        val allowed: Boolean,
        val requiresPrivacyConsent: Boolean,
        val reasons: Set<ConsentReason> = emptySet(),
        val denialReason: String? = null,
    )

    data class Request(
        val packageName: String,
        val taskId: String = "",
        val runId: String = "",
        val stepId: String = "",
        val actionId: String = "",
        val sessionId: String = "",
        val firstPartyPackage: String = "",
        val modelExposure: ModelExposure = ModelExposure.POSSIBLY_CLOUD,
        val sensitivity: Sensitivity = Sensitivity.UNKNOWN,
        /** Filled by [request] for the UI; never persisted. */
        val consentReasons: Set<ConsentReason> = emptySet(),
    )

    @Volatile
    @Deprecated("Use typedApprover; retained only for legacy foreground UI migration")
    var approver: (suspend (packageName: String) -> Boolean)? = null

    @Volatile
    var typedApprover: (suspend (request: Request) -> Boolean)? = null

    /** Pure classification so policy boundaries can be covered by JVM tests. */
    fun evaluate(request: Request): Evaluation {
        val packageName = request.packageName.trim()
        if (packageName.isEmpty() || SensitiveApps.isReadDenied(packageName)) {
            return Evaluation(
                allowed = false,
                requiresPrivacyConsent = false,
                denialReason = "Screen reading is not allowed for this package.",
            )
        }

        val firstParty = request.firstPartyPackage.isNotBlank() &&
            packageName.equals(request.firstPartyPackage.trim(), ignoreCase = true)
        val safeFirstPartyLocalRead = firstParty &&
            request.modelExposure == ModelExposure.LOCAL_ONLY &&
            request.sensitivity == Sensitivity.NON_SENSITIVE
        if (safeFirstPartyLocalRead) {
            return Evaluation(allowed = true, requiresPrivacyConsent = false)
        }

        val reasons = linkedSetOf<ConsentReason>()
        if (!firstParty) reasons += ConsentReason.EXTERNAL_APP_SCREEN
        if (request.modelExposure == ModelExposure.POSSIBLY_CLOUD) {
            reasons += ConsentReason.CLOUD_MODEL_TRANSFER
        }
        when (request.sensitivity) {
            Sensitivity.SENSITIVE -> reasons += ConsentReason.SENSITIVE_CONTENT_DETECTED
            Sensitivity.UNKNOWN -> reasons += ConsentReason.SENSITIVE_CONTENT_MAY_BE_PRESENT
            Sensitivity.NON_SENSITIVE -> Unit
        }
        return Evaluation(
            allowed = true,
            requiresPrivacyConsent = reasons.isNotEmpty(),
            reasons = reasons,
        )
    }

    suspend fun request(request: Request): Boolean {
        val evaluation = evaluate(request)
        if (!evaluation.allowed) return false
        if (!evaluation.requiresPrivacyConsent) return true
        // Legacy callbacks only receive a package name and cannot bind consent to the read.
        val ask = typedApprover ?: return false
        return try {
            ask(request.copy(consentReasons = evaluation.reasons))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun request(
        packageName: String,
        taskId: String = "",
        runId: String = "",
        stepId: String = "",
        actionId: String = "",
        sessionId: String = "",
    ): Boolean = request(Request(packageName, taskId, runId, stepId, actionId, sessionId))
}
