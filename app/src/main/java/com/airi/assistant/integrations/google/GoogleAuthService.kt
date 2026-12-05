package com.airi.assistant.integrations.google

import android.content.Context
import android.content.Intent
import android.util.Log
import com.airi.assistant.auth.SecureStorage
import com.airi.assistant.connector.ConnectorState
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Google identity is shared, but user-data grants and short-lived access tokens are isolated per product surface.
 * Only granted scope names are persisted in SecureStorage; access tokens remain memory-only and are reacquired
 * through Google Identity Services, which owns refresh-token handling and token expiry.
 */
class GoogleAuthService(
    private val context: Context,
    private val secureStorage: SecureStorage,
) {
    private data class SurfaceSession(val accessToken: String, val scopes: Set<String>)

    private val sessions = ConcurrentHashMap<String, SurfaceSession>()
    private val pendingScopes = ConcurrentHashMap<String, Set<String>>()
    private val surfaceStates = ConcurrentHashMap<String, kotlinx.coroutines.flow.MutableStateFlow<ConnectorState>>()

    private val credentialManagerClient = GoogleCredentialManagerClient(context)

    suspend fun requestIdentity(presentationContext: Context = context): Result<GoogleIdentityCredential> =
        credentialManagerClient.signIn(presentationContext).onFailure { error ->
            Log.w(
                "GoogleAuthService",
                "Credential Manager identity request failed type=${error.javaClass.simpleName} " +
                    "reason=${GoogleSignInFailureClassifier.classify(error).name}"
            )
        }

    fun handleSignInSuccess(identity: GoogleIdentityCredential) {
        val email = identity.email
        if (email.isBlank()) return
        val previousEmail = secureStorage.getGoogleEmail()
        if (!previousEmail.isNullOrBlank() && !previousEmail.equals(email, ignoreCase = true)) {
            secureStorage.clearGoogleSurfaceGrants()
            sessions.clear()
            pendingScopes.clear()
            GoogleDataScopes.surfaceIds.forEach { setSurfaceState(it, disconnectedState()) }
        }
        secureStorage.saveGoogleConnected(true, email)
        // ID tokens authenticate identity; they never authorize Google APIs. Clear tokens retained by old versions.
        secureStorage.clearGoogleIdToken()
    }

    /** Global identity disconnect. Surface-specific disconnects must use [disconnectSurface]. */
    suspend fun disconnect(): Boolean {
        sessions.clear()
        pendingScopes.clear()
        GoogleDataScopes.surfaceIds.forEach { setSurfaceState(it, disconnectedState()) }
        runCatching {
            androidx.credentials.CredentialManager.create(context)
                .clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
        }
        return secureStorage.disconnect("google")
    }

    /** Disconnect one Google product without signing the shared Google identity out. */
    fun disconnectSurface(surfaceId: String): Boolean {
        if (surfaceId !in GoogleDataScopes.surfaceIds) return false
        sessions.remove(surfaceId)
        pendingScopes.remove(surfaceId)
        val cleared = secureStorage.clearGoogleSurfaceGrant(surfaceId)
        setSurfaceState(surfaceId, disconnectedState())
        return cleared
    }

    fun getLastSignedInEmail(): String? = secureStorage.getGoogleEmail()

    fun stateForSurface(surfaceId: String): kotlinx.coroutines.flow.StateFlow<ConnectorState> =
        mutableStateForSurface(surfaceId)

    fun getDataAccessToken(surfaceId: String): String? = sessions[surfaceId]?.accessToken

    /** A cached token is valid only for the exact action scope set requested. */
    fun getDataAccessToken(surfaceId: String, scopes: Set<String>): String? {
        val dataAccessScopes = sessions[surfaceId]?.scopes.orEmpty()
        return sessions[surfaceId]?.accessToken?.takeIf { dataAccessScopes == scopes }
    }

    fun hasAuthorizedDataScopes(surfaceId: String, requiredScopes: Set<String>): Boolean {
        val dataAccessScopes = sessions[surfaceId]?.scopes.orEmpty()
        return requiredScopes.isNotEmpty() && dataAccessScopes == requiredScopes
    }

    /** True only when at least one complete Google product-surface grant is active. */
    fun hasAnyAuthorizedDataAccess(): Boolean = GoogleDataScopes.surfaceIds.any { surfaceId ->
        hasAuthorizedDataScopes(surfaceId, GoogleDataScopes.scopesForSurface(surfaceId))
    }

    /** Convenience overload that accepts one complete catalog surface grant. */
    fun authorizeDataAccess(requestedScopes: Set<String>): Task<GoogleDataAuthorization> {
        val surfaceId = GoogleDataScopes.surfaceIds.singleOrNull {
            GoogleDataScopes.scopesForSurface(it) == requestedScopes
        } ?: return Tasks.forResult(
            GoogleDataAuthorization.Failed(GoogleSignInFailureReason.FIREBASE_CONFIGURATION)
        )
        return authorizeDataAccess(surfaceId, requestedScopes, context)
    }

    /** Requests scopes for exactly one catalog surface; cross-surface scopes are rejected. */
    fun authorizeDataAccess(
        surfaceId: String,
        requestedScopes: Set<String>,
        presentationContext: Context = context,
    ): Task<GoogleDataAuthorization> {
        if (!secureStorage.isEncrypted) return Tasks.forResult(
            GoogleDataAuthorization.Failed(GoogleSignInFailureReason.SECURE_STORAGE_UNAVAILABLE)
        )
        if (!GooglePresentationContextPolicy.hasActivity(presentationContext)) return Tasks.forResult(
            GoogleDataAuthorization.Failed(GoogleSignInFailureReason.ACTIVITY_CONTEXT_REQUIRED)
        )
        val scopes = requestedScopes.filter(String::isNotBlank).toSet()
        if (!GoogleDataScopes.isValidSurfaceRequest(surfaceId, scopes)) {
            return Tasks.forResult(GoogleDataAuthorization.Failed(GoogleSignInFailureReason.FIREBASE_CONFIGURATION))
        }
        pendingScopes[surfaceId] = scopes
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(GoogleDataScopes.fromActionScopes(scopes))
            .build()
        // Google may need to launch a consent resolution; use the Activity-backed context
        // supplied by the UI rather than the application context.
        return try {
            Identity.getAuthorizationClient(presentationContext).authorize(request).continueWith { task ->
                if (!task.isSuccessful) {
                    pendingScopes.remove(surfaceId)
                    markNeedsAuthorization(surfaceId, "Google authorization could not be refreshed")
                    return@continueWith GoogleDataAuthorization.Failed(
                        task.exception?.let(GoogleSignInFailureClassifier::classify)
                            ?: GoogleSignInFailureReason.UNKNOWN
                    )
                }
                authorizationFromResult(surfaceId, task.result, scopes)
            }
        } catch (error: Exception) {
            pendingScopes.remove(surfaceId)
            markNeedsAuthorization(surfaceId, "Google authorization client could not be started")
            Tasks.forResult(GoogleDataAuthorization.Failed(GoogleSignInFailureClassifier.classify(error)))
        }
    }

    /** Rehydrates previously granted scopes after process restart without launching a consent UI. */
    suspend fun restorePreviouslyGrantedAccess() = withContext(Dispatchers.IO) {
        if (!secureStorage.isEncrypted) {
            GoogleDataScopes.surfaceIds.forEach { setSurfaceState(it, disconnectedState()) }
            return@withContext
        }
        if (getLastSignedInEmail().isNullOrBlank()) {
            secureStorage.getGoogleSurfaceGrants().keys.forEach {
                markNeedsAuthorization(it, "Sign in to the Google account used for this connector")
            }
            return@withContext
        }
        secureStorage.getGoogleSurfaceGrants().forEach { (surfaceId, scopes) ->
            if (!GoogleDataScopes.isValidSurfaceRequest(surfaceId, scopes)) {
                secureStorage.clearGoogleSurfaceGrant(surfaceId)
                setSurfaceState(surfaceId, disconnectedState())
                return@forEach
            }
            // Snapshot before touching anything: authorizationFromResult marks the
            // surface "needs authorization" on any non-success, which would downgrade
            // a healthy surface during a mere background restoration.
            val before = surfaceStates[surfaceId]?.value
            val keepHealthy = GoogleRestorePolicy.shouldKeepHealthyState(
                wasConnected = before?.connected == true,
                wasHealthy = before?.healthy == true,
                liveSessionScopes = sessions[surfaceId]?.scopes,
                grantedScopes = scopes,
            )
            try {
                val request = AuthorizationRequest.builder()
                    .setRequestedScopes(GoogleDataScopes.fromActionScopes(scopes))
                    .build()
                val result = Tasks.await(Identity.getAuthorizationClient(context).authorize(request))
                when (authorizationFromResult(surfaceId, result, scopes)) {
                    GoogleDataAuthorization.Authorized -> Unit
                    is GoogleDataAuthorization.ConsentRequired -> {
                        // State is marked; UI may launch it on explicit request.
                        if (keepHealthy && before != null) setSurfaceState(surfaceId, before)
                    }
                    GoogleDataAuthorization.Cancelled,
                    GoogleDataAuthorization.Unavailable,
                    is GoogleDataAuthorization.Failed -> {
                        if (keepHealthy && before != null) setSurfaceState(surfaceId, before)
                        else markNeedsAuthorization(surfaceId, "Google authorization needs attention")
                    }
                }
            } catch (_: Exception) {
                if (keepHealthy && before != null) setSurfaceState(surfaceId, before)
                else markNeedsAuthorization(surfaceId, "Google authorization could not be restored")
            }
        }
    }

    /** Completes the UI-owned consent resolution for the same surface and unchanged scope set. */
    fun completeDataAuthorization(
        resultIntent: Intent?,
        surfaceId: String,
        requestedScopes: Set<String>,
    ): GoogleDataAuthorization {
        if (!secureStorage.isEncrypted) {
            pendingScopes.remove(surfaceId)
            return GoogleDataAuthorization.Failed(GoogleSignInFailureReason.SECURE_STORAGE_UNAVAILABLE)
        }
        val pending = pendingScopes[surfaceId]
        if (pending.isNullOrEmpty() || requestedScopes != pending ||
            !GoogleDataScopes.isValidSurfaceRequest(surfaceId, requestedScopes)
        ) {
            pendingScopes.remove(surfaceId)
            return GoogleDataAuthorization.Failed(GoogleSignInFailureReason.FIREBASE_CONFIGURATION)
        }
        if (resultIntent == null) {
            pendingScopes.remove(surfaceId)
            markNeedsAuthorization(surfaceId, "Google consent was cancelled")
            return GoogleDataAuthorization.Cancelled
        }
        return try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(resultIntent)
            authorizationFromResult(surfaceId, result, requestedScopes)
        } catch (error: ApiException) {
            pendingScopes.remove(surfaceId)
            val reason = GoogleSignInFailureClassifier.classify(error)
            if (reason == GoogleSignInFailureReason.CANCELLED) {
                markNeedsAuthorization(surfaceId, "Google consent was cancelled")
                GoogleDataAuthorization.Cancelled
            } else {
                markNeedsAuthorization(surfaceId, "Google authorization result could not be verified")
                GoogleDataAuthorization.Failed(reason)
            }
        } catch (error: Exception) {
            pendingScopes.remove(surfaceId)
            markNeedsAuthorization(surfaceId, "Google authorization result could not be verified")
            GoogleDataAuthorization.Failed(GoogleSignInFailureClassifier.classify(error))
        }
    }

    /** Clears one expired in-memory token while retaining the encrypted grant record for reauthorization. */
    fun clearDataAccessToken(surfaceId: String) {
        sessions.remove(surfaceId)
        pendingScopes.remove(surfaceId)
        markNeedsAuthorization(surfaceId, "Google authorization expired")
    }

    private fun authorizationFromResult(
        surfaceId: String,
        result: com.google.android.gms.auth.api.identity.AuthorizationResult,
        requestedScopes: Set<String>,
    ): GoogleDataAuthorization {
        if (!GoogleDataScopes.isValidSurfaceRequest(surfaceId, requestedScopes)) {
            pendingScopes.remove(surfaceId)
            markNeedsAuthorization(surfaceId, "Google authorization scope was rejected")
            return GoogleDataAuthorization.Failed(GoogleSignInFailureReason.FIREBASE_CONFIGURATION)
        }
        if (result.hasResolution()) {
            val pendingIntent = result.pendingIntent ?: run {
                pendingScopes.remove(surfaceId)
                markNeedsAuthorization(surfaceId, "Google consent is unavailable")
                return GoogleDataAuthorization.Failed(GoogleSignInFailureReason.CREDENTIAL_PROVIDER_UNAVAILABLE)
            }
            markNeedsAuthorization(surfaceId, "Google consent required")
            return GoogleDataAuthorization.ConsentRequired(pendingIntent)
        }
        val token = result.accessToken
        if (token.isNullOrBlank()) {
            pendingScopes.remove(surfaceId)
            markNeedsAuthorization(surfaceId, "Google did not issue an access token")
            return GoogleDataAuthorization.Failed(GoogleSignInFailureReason.NO_ID_TOKEN)
        }
        if (!secureStorage.saveGoogleSurfaceScopes(surfaceId, requestedScopes)) {
            pendingScopes.remove(surfaceId)
            markNeedsAuthorization(surfaceId, "Encrypted storage is unavailable; Google access was not retained")
            return GoogleDataAuthorization.Failed(GoogleSignInFailureReason.SECURE_STORAGE_UNAVAILABLE)
        }
        sessions[surfaceId] = SurfaceSession(token, requestedScopes.toSet())
        pendingScopes.remove(surfaceId)
        setSurfaceState(
            surfaceId,
            ConnectorState(
                connected = true,
                healthy = true,
                statusLine = "Google access authorized",
                lastUpdatedMs = System.currentTimeMillis(),
                grantedScopes = requestedScopes,
            ),
        )
        return GoogleDataAuthorization.Authorized
    }

    private fun markNeedsAuthorization(surfaceId: String, message: String) {
        if (surfaceId !in GoogleDataScopes.surfaceIds) return
        val hasSavedGrant = secureStorage.getGoogleSurfaceScopes(surfaceId).isNotEmpty()
        setSurfaceState(
            surfaceId,
            ConnectorState(
                connected = hasSavedGrant,
                healthy = false,
                statusLine = message,
                errorMessage = message,
                grantedScopes = secureStorage.getGoogleSurfaceScopes(surfaceId).takeIf { it.isNotEmpty() },
            ),
        )
    }

    private fun mutableStateForSurface(surfaceId: String) = surfaceStates.getOrPut(surfaceId) {
        val hasSavedGrant = secureStorage.getGoogleSurfaceScopes(surfaceId).isNotEmpty()
        kotlinx.coroutines.flow.MutableStateFlow(
            if (hasSavedGrant) {
                ConnectorState(
                    connected = true,
                    healthy = false,
                    statusLine = "Restoring Google authorization",
                    errorMessage = "Google access token is being renewed",
                    grantedScopes = secureStorage.getGoogleSurfaceScopes(surfaceId).takeIf { it.isNotEmpty() },
                )
            } else disconnectedState()
        )
    }

    private fun setSurfaceState(surfaceId: String, state: ConnectorState) {
        mutableStateForSurface(surfaceId).value = state
    }

    private fun disconnectedState() = ConnectorState(
        connected = false,
        healthy = false,
        statusLine = "Not connected",
    )
}
