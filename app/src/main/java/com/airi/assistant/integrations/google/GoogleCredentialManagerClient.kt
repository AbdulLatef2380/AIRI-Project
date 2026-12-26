package com.airi.assistant.integrations.google

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialInterruptedException
import com.airi.assistant.R
import com.airi.assistant.BuildConfig
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlin.coroutines.cancellation.CancellationException

/**
 * App-identity authentication through Android Credential Manager.
 *
 * This class deliberately handles authentication only. Google Workspace data
 * access remains in [GoogleAuthService] through AuthorizationClient and is
 * requested per connector surface after identity succeeds.
 */
class GoogleCredentialManagerClient(
    private val context: Context,
) {
    private val credentialManager: CredentialManager by lazy {
        CredentialManager.create(context)
    }

    suspend fun signIn(presentationContext: Context = context): Result<GoogleIdentityCredential> {
        if (!GooglePresentationContextPolicy.hasActivity(presentationContext)) {
            return Result.failure(
                GoogleSignInFailureException(GoogleSignInFailureReason.ACTIVITY_CONTEXT_REQUIRED)
            )
        }
        val serverClientId = runCatching { context.getString(R.string.default_web_client_id).trim() }
            .getOrNull()
            ?.takeUnless { it.isBlank() || it.startsWith("REPLACE_WITH_") }
            ?: return Result.failure(
                GoogleSignInFailureException(GoogleSignInFailureReason.CLIENT_ID_MISSING)
            )
        if (!GoogleWebClientIdPolicy.isValid(serverClientId)) {
            return Result.failure(
                GoogleSignInFailureException(GoogleSignInFailureReason.CLIENT_ID_MISSING)
            )
        }

        // Sign in with Google *button* flow. The bottom-sheet option (GetGoogleIdOption) is
        // suppressed after the user dismisses it and can report "no credential" or a reauth
        // failure even though an account exists, which showed up as intermittent failures.
        var result = retrieve(presentationContext, serverClientId)
        if (result.exceptionOrNull() is GetCredentialInterruptedException) {
            result = retrieve(presentationContext, serverClientId)
        }
        val error = result.exceptionOrNull() ?: return result

        // The bundled SHA-1 list can be older than the Firebase console, so it never blocks an
        // attempt. It only explains a failure.
        val installed = signingCertificateSha1s(presentationContext)
        val registered = BuildConfig.GOOGLE_ANDROID_OAUTH_CERT_SHA1S
        return if (installed.isNotEmpty() &&
            installed.none { GoogleSigningCertificatePolicy.isRegistered(it, registered) } &&
            GoogleSignInFailureClassifier.classify(error) != GoogleSignInFailureReason.NETWORK
        ) {
            Result.failure(
                GoogleSignInFailureException(
                    GoogleSignInFailureReason.SIGNING_CERTIFICATE_NOT_REGISTERED,
                    cause = error,
                )
            )
        } else result
    }

    /** SHA-1 of the certificate that signed the installed app, as Firebase expects it. */
    fun installedFingerprints(presentationContext: Context): List<String> =
        signingCertificateSha1s(presentationContext).map { it.chunked(2).joinToString(":").uppercase() }

    private suspend fun retrieve(presentationContext: Context, serverClientId: String): Result<GoogleIdentityCredential> =
        try {
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId).build())
                .build()
            // Credential Manager may need an Activity-backed context to launch
            // account selection. The old Application context caused generic
            // provider failures on devices where no credential was cached.
            val result = credentialManager.getCredential(presentationContext, request)
            val credential = result.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                throw GoogleSignInFailureException(GoogleSignInFailureReason.INVALID_CREDENTIAL)
            }
            val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val email = googleCredential.id.trim()
            val idToken = googleCredential.idToken.trim()
            if (email.isBlank() || idToken.isBlank()) {
                throw GoogleSignInFailureException(GoogleSignInFailureReason.NO_ID_TOKEN)
            }
            Result.success(GoogleIdentityCredential(email = email, idToken = idToken))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }

    @Suppress("DEPRECATION")
    private fun signingCertificateSha1s(presentationContext: Context): Set<String> = runCatching {
        val packageManager = presentationContext.packageManager
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageManager.getPackageInfo(
                presentationContext.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            packageManager.getPackageInfo(presentationContext.packageName, PackageManager.GET_SIGNATURES)
        }
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners.orEmpty()
        } else {
            packageInfo.signatures.orEmpty()
        }
        signatures.map { signature ->
            java.security.MessageDigest.getInstance("SHA-1")
                .digest(signature.toByteArray())
                .joinToString(separator = "") { byte -> "%02x".format(byte) }
        }.toSet()
    }.getOrDefault(emptySet())
}

data class GoogleIdentityCredential(
    val email: String,
    val idToken: String,
)

object GoogleWebClientIdPolicy {
    private val clientIdPattern = Regex("^[0-9]+-[A-Za-z0-9-]+\\.apps\\.googleusercontent\\.com$")

    fun isValid(clientId: String): Boolean = clientIdPattern.matches(clientId.trim())
}
