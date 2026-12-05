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

    data class Request(
        val packageName: String,
        val taskId: String = "",
        val runId: String = "",
        val stepId: String = "",
        val actionId: String = "",
        val sessionId: String = "",
    )

    @Volatile
    @Deprecated("Use typedApprover; retained only for legacy foreground UI migration")
    var approver: (suspend (packageName: String) -> Boolean)? = null

    @Volatile
    var typedApprover: (suspend (request: Request) -> Boolean)? = null

    suspend fun request(
        packageName: String,
        taskId: String = "",
        runId: String = "",
        stepId: String = "",
        actionId: String = "",
        sessionId: String = "",
    ): Boolean {
        val request = Request(packageName, taskId, runId, stepId, actionId, sessionId)
        val typedAsk = typedApprover
        val legacyAsk = approver
        return try {
            typedAsk?.invoke(request) ?: legacyAsk?.invoke(packageName) ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}
