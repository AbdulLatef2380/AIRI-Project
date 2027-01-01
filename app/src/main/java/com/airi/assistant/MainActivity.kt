package com.airi.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.airi.assistant.ui.AiriApp
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.connector.app.github.GithubAuthorizationResult
import com.airi.assistant.connector.oauth.OAuthCallbackUriPolicy
import com.airi.assistant.connector.oauth.OAuthStateRegistry
import com.airi.assistant.domain.event.AppEvent
import com.airi.assistant.domain.event.EventBus
import com.airi.assistant.domain.event.OAuthCallbackCodes
import com.airi.assistant.domain.event.OAuthCallbackOutcome
import com.airi.assistant.domain.growth.ReferralManager
import com.airi.assistant.domain.permission.AccessibilityReadiness
import com.airi.assistant.system.LanguageManager
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.voice.HotwordService
import com.airi.assistant.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguageManager.applyLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (BuildConfig.DEBUG) {
            // Audit 5.11: debug-only JankStats; the class exists only in the debug source set.
            runCatching {
                Class.forName("com.airi.assistant.debug.JankMonitor")
                    .getMethod("install", android.app.Activity::class.java)
                    .invoke(null, this)
            }
        }
        ReferralManager.captureReferralIntent(intent)
        if (intent?.action == HotwordService.ACTION_WAKE_WORD_TRIGGERED ||
            intent?.action == Intent.ACTION_ASSIST ||
            intent?.action == Intent.ACTION_VOICE_COMMAND) {
            WakeWordDispatcher.fireTriggered()
        }
        // Resume the opt-in wake-word listener after process recreation.
        HotwordService.resumeIfEnabled(this)

        // , Start SystemHealthCoordinator so thermal + battery signals are
        // wired to the execution budget before the first inference request is made.
        // Lazy init handles the ThermalProfiler.start() call internally; accessing the
        // property here triggers the lazy chain: thermalProfiler → systemHealthCoordinator.
        runCatching { ServiceLocator.systemHealthCoordinator }
            .onFailure { Log.w(TAG, "SystemHealthCoordinator startup failed: ${it.message}") }

        // Cold-start OAuth callback — handles redirects that launch the app fresh.
        // Never replay the callback when the Activity is merely re-created
        // (rotation, locale change, restore from Recents): the one-use state was
        // already consumed, so a replay would overwrite a success with a bogus
        // "invalid state" failure.
        if (savedInstanceState == null && !launchedFromHistory(intent)) {
            intent?.let { dispatchOAuthCallback(it) }
            com.airi.assistant.core.SharedTextInbox.capture(intent)
            com.airi.assistant.ui.run.TaskResultDeepLink.offer(intent?.dataString)
        }
        com.airi.assistant.ui.run.AgentRunDeepLink.offer(intent?.dataString)

        setContent {
            AiriTheme {
                val prefs = remember { getSharedPreferences("airi_flags", Context.MODE_PRIVATE) }
                val isFirstLaunch = remember {
                    val first = !prefs.getBoolean("accessibility_shown", false)
                    if (first) prefs.edit().putBoolean("accessibility_shown", true).apply()
                    first
                }
                var showAccessDialog by remember {
                    mutableStateOf(
                        com.airi.assistant.core.DistributionProfile.accessibilityAutomationEnabled &&
                            isFirstLaunch && !AccessibilityReadiness.inspect(this@MainActivity).isReady
                    )
                }

                // App loads immediately — no blocking gate
                var intro by androidx.compose.runtime.saveable.rememberSaveable {
                    mutableStateOf(savedInstanceState == null && intent?.action == Intent.ACTION_MAIN)
                }
                androidx.compose.foundation.layout.Box {
                    com.airi.assistant.ui.screens.AppLockGate { AiriApp() }
                    if (intro) com.airi.assistant.ui.components.AiriSplash { intro = false }
                }

                // One dismissable
                if (showAccessDialog && !intro) {
                    AlertDialog(
                        onDismissRequest = { showAccessDialog = false },
                        shape = RoundedCornerShape(20.dp),
                        title = {
                            Text(stringResource(R.string.enable_accessibility_service), fontWeight = FontWeight.Bold)
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(R.string.accessibility_dialog_message)
                                )
                                Text(
                                    stringResource(R.string.accessibility_dialog_steps),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AiriTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = {
                                showAccessDialog = false
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }) {
                                Text(stringResource(R.string.open_settings))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAccessDialog = false }) {
                                Text(stringResource(R.string.later))
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ReferralManager.captureReferralIntent(intent)
        if (intent.action == HotwordService.ACTION_WAKE_WORD_TRIGGERED ||
            intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND) {
            WakeWordDispatcher.fireTriggered()
        }
        dispatchOAuthCallback(intent)
        com.airi.assistant.core.SharedTextInbox.capture(intent)
        com.airi.assistant.ui.run.AgentRunDeepLink.offer(intent.dataString)
        com.airi.assistant.ui.run.TaskResultDeepLink.offer(intent.dataString)
    }

    private fun launchedFromHistory(intent: Intent?): Boolean =
        intent != null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

    /**
     * Handle an OAuth redirect (airi://oauth/callback).
     *
     * Called from both [onNewIntent] (warm start, `singleTop`) and [onCreate]
     * (cold start) so the validation path is shared.
     *
     * CSRF and PKCE protection: the inbound `state` is consumed against
     * [OAuthStateRegistry]. Unknown, expired, or replayed states are dropped
     * before any token exchange is attempted.
     *
     * Every provider (not only GitHub) reports a non-sensitive
     * [OAuthCallbackOutcome] on the event bus: success, or a closed-vocabulary
     * failure code. Provider details are reduced to a closed vocabulary before
     * the result reaches the event bus.
     *
     * The exchange runs on the process scope, not the Activity lifecycle scope: an Activity
     * re-creation during the exchange must not cancel it after the one-use
     * state was already consumed.
     */
    private fun dispatchOAuthCallback(intent: Intent) {
        val data = intent.data ?: return
        if (!OAuthCallbackUriPolicy.accepts(data.scheme, data.host, data.path, data.fragment, BuildConfig.OAUTH_APP_LINK_HOST)) return
        // Read everything needed from the Uri synchronously; the coroutine below
        // must not depend on the Activity or on this Intent afterwards.
        val state = data.getQueryParameter("state").orEmpty()
        val hasProviderError = data.getQueryParameter("error") != null
        val authorizationCode = data.getQueryParameter("code").orEmpty()
        val providerErrorCode = if (hasProviderError) {
            OAuthCallbackCodes.fromProviderError(data.getQueryParameter("error"))
        } else null
        val pendingRoute = OAuthStateRegistry.pendingRoute(state)
        val provider = pendingRoute?.connectorId ?: UNKNOWN_PROVIDER
        // The callback has been read; drop it from the Intent so a later
        // re-delivery of the same Intent (re-creation) cannot dispatch it again.
        intent.data = null

        ServiceLocator.applicationScope.launch {
            val outcome = try {
                if (pendingRoute?.connectorId == "github") {
                    val coordinator = ServiceLocator.githubAuthorizationCoordinator
                    val projectId = pendingRoute.ownerBinding.orEmpty()
                    val result = when {
                        projectId.isBlank() -> coordinator.rejectCallback(projectId, state)
                        hasProviderError -> coordinator.rejectCallback(projectId, state)
                        else -> coordinator.completeCallback(
                            projectId = projectId,
                            state = state,
                            authorizationCode = authorizationCode,
                        )
                    }
                    when (result) {
                        is GithubAuthorizationResult.Success -> OAuthCallbackOutcome.Success
                        is GithubAuthorizationResult.Failure ->
                            OAuthCallbackOutcome.failure(providerErrorCode ?: result.failure.code.name)
                    }
                } else {
                    when (val completion = ServiceLocator.connectorAuthorizationManager.completeOAuth(data)) {
                        is com.airi.assistant.connector.ConnectorAuthorizationManager.CompletionResult.Ready ->
                            OAuthCallbackOutcome.Success
                        is com.airi.assistant.connector.ConnectorAuthorizationManager.CompletionResult.Failed ->
                            OAuthCallbackOutcome.failure(completion.code)
                        is com.airi.assistant.connector.ConnectorAuthorizationManager.CompletionResult.ConsentRequired ->
                            // Preserve the typed state so the integration UI can explain
                            // the next consent/access-profile action instead of UNKNOWN.
                            OAuthCallbackOutcome.failure(OAuthCallbackCodes.CONSENT_REQUIRED)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // No message: exception text can carry URLs or response fragments.
                OAuthCallbackOutcome.failure(OAuthCallbackCodes.UNKNOWN)
            }
            EventBus.emitSync(AppEvent.OAuthCallbackCompleted(provider = provider, outcome = outcome))
        }
    }

    private companion object {
        private const val TAG = "AIRI_MAIN"
        private const val UNKNOWN_PROVIDER = "unknown"
    }
}

/**
 * Process-scoped signal that the wake word or assist gesture fired. The chat
 * screen shows its action sheet while [pending] and then calls [consume], so
 * returning to chat later does not replay an old trigger.
 */
object WakeWordDispatcher {
    private val _pending = mutableStateOf(false)
    val pending: State<Boolean> get() = _pending
    fun fireTriggered() { _pending.value = true }
    fun consume() { _pending.value = false }
}
