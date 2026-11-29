package com.airi.assistant.accessibility.security

import kotlinx.coroutines.CancellationException

/**
 * First-use approval for an app that is not on the allowlist (audit 10.5).
 *
 * The UI registers [approver] while a chat is on screen; it asks the person whether AIRI may work
 * in that app. An approval is stored permanently in [AppAllowlist.store] and can be revoked from
 * Settings. With no approver (background work, no screen) nothing is approved: fail-closed.
 * Protected apps ([SensitiveApps]) and apps the user blocked are never offered for approval.
 */
object AppAccessConsent {

    @Volatile
    var approver: (suspend (packageName: String) -> Boolean)? = null

    /** True when [packageName] is allowed once this call returns (already allowed or just approved). */
    suspend fun ensure(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty() || pkg == "unknown") return false
        if (SensitiveApps.isReadDenied(pkg) || SensitiveApps.isActionDenied(pkg)) return false
        when (AppAllowlist.verdictFor(pkg)) {
            AppAllowlist.Verdict.ALLOWED -> return true
            AppAllowlist.Verdict.BLOCKED -> return false
            AppAllowlist.Verdict.UNKNOWN -> Unit
        }
        val ask = approver ?: return false
        val approved = try {
            ask(pkg)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (approved) AppAllowlist.store?.allow(pkg)
        return approved
    }
}
