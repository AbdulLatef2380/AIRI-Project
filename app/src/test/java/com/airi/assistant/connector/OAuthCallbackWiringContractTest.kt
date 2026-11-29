package com.airi.assistant.connector

import com.airi.assistant.support.ProjectFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-level regression guards for the P0 authorization-loop fixes. They read
 * the real sources, so a revert of any wiring fails here even though these paths
 * need an Android runtime (and a device) to exercise end to end.
 */
class OAuthCallbackWiringContractTest {
    private val main = ProjectFiles.text("src/main/java/com/airi/assistant/MainActivity.kt")
    private val manifest = ProjectFiles.text("src/main/AndroidManifest.xml")
    private val integrationsScreen = ProjectFiles.text("src/main/java/com/airi/assistant/ui/screens/IntegrationsScreen.kt")
    private val detailsScreen = ProjectFiles.text("src/main/java/com/airi/assistant/ui/screens/ConnectorDetailsScreen.kt")
    private val connectorsVm = ProjectFiles.text("src/main/java/com/airi/assistant/ui/viewmodel/ConnectorsViewModel.kt")
    private val integrationsVm = ProjectFiles.text("src/main/java/com/airi/assistant/ui/viewmodel/IntegrationsViewModel.kt")

    private fun dispatchBody(): String {
        val start = main.indexOf("private fun dispatchOAuthCallback")
        val end = main.indexOf("private companion object")
        assertTrue(start > 0 && end > start)
        return main.substring(start, end)
    }

    @Test
    fun mainActivityIsSingleTop() {
        val activity = manifest.substringAfter("android:name=\".MainActivity\"").substringBefore(">")
        assertTrue("MainActivity must be singleTop so the redirect reuses the running instance", activity.contains("android:launchMode=\"singleTop\""))
    }

    @Test
    fun onNewIntentSetsIntentBeforeDispatching() {
        val body = main.substringAfter("override fun onNewIntent").substringBefore("private fun launchedFromHistory")
        assertTrue(body.indexOf("setIntent(intent)") in 0 until body.indexOf("dispatchOAuthCallback(intent)"))
    }

    @Test
    fun coldStartDoesNotReplayCallbackOnRecreation() {
        assertTrue(main.contains("savedInstanceState == null && !launchedFromHistory(intent)"))
    }

    @Test
    fun everyProviderReportsAnOutcomeAndNoResultIsDiscarded() {
        val body = dispatchBody()
        assertTrue(body.contains("OAuthCallbackOutcome"))
        assertTrue("completeOAuth result must be consumed", body.contains("when (val completion = ServiceLocator.connectorAuthorizationManager.completeOAuth(data))"))
        assertTrue(body.contains("AppEvent.OAuthCallbackCompleted(provider = provider, outcome = outcome)"))
    }

    @Test
    fun exchangeRunsOnProcessScopeSoRecreationCannotCancelIt() {
        val body = dispatchBody()
        assertTrue(body.contains("ServiceLocator.applicationScope.launch"))
        assertFalse(body.contains("lifecycleScope.launch"))
    }

    @Test
    fun callbackHandlerNeverLogsOrPublishesSecrets() {
        val body = dispatchBody()
        assertFalse("no logging in the callback path", Regex("""\b(Log|Timber|LoggingService)\.""").containsMatchIn(body))
        assertFalse("error_description must never be read", body.contains("error_description"))
        assertFalse(body.contains("println("))
        // the only values published are the connector id and the sanitized outcome
        assertFalse(Regex("""OAuthCallbackCompleted\([^)]*(state|authorizationCode|code\b)""").containsMatchIn(body.replace("OAuthCallbackCodes", "")))
    }

    @Test
    fun enteringAConnectorScreenDoesNotStartAuthorization() {
        assertFalse(integrationsScreen.contains("LaunchedEffect(initialConnectorId)"))
        assertFalse(
            "beginConnectorAuthorization must not be referenced from a LaunchedEffect",
            Regex("""LaunchedEffect\([^)]*\)\s*\{[^}]*beginConnectorAuthorization""").containsMatchIn(integrationsScreen),
        )
    }

    @Test
    fun resumeRefreshesAllConnectorsNotOnlyGithub() {
        assertTrue(integrationsScreen.contains("OnResumeEffect { vm.onScreenResumed() }"))
        assertFalse(integrationsScreen.contains("vm.refreshGithubProjectAuthorization()\n            }\n        }\n        lifecycleOwner"))
        assertTrue(detailsScreen.contains("OnResumeEffect { viewModel.onResume() }"))
    }

    @Test
    fun changingAccessProfileNeverDisconnects() {
        val body = connectorsVm.substringAfter("fun setAccessProfile").substringBefore("fun onResume")
        assertFalse(body.contains("disconnect"))
    }

    @Test
    fun nonGoogleFailuresAreNotReportedAsGoogleSignInFailures() {
        val body = integrationsVm.substringAfter("is ConnectorAuthorizationManager.StartResult.Failed ->").substringBefore("fun chooseAccessProfile")
        assertFalse(body.contains("else -> R.string.integration_google_sign_in_failed"))
        assertTrue(body.contains("ConnectorAuthFeedback.forCode(result.code)"))
    }

    @Test
    fun unavailableConnectorsOfferNoSetupAction() {
        assertTrue(detailsScreen.contains("needsSetupStep && (active || canStartAuthorization)"))
        assertTrue(detailsScreen.contains("!setupUnavailable"))
        assertTrue(integrationsScreen.contains("if (authorizationAvailable)"))
    }
}
