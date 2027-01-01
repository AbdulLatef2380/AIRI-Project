package com.airi.assistant.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences

/**
 * Shows the cloud notice once: before the first cloud key or remote server is saved,
 * or before the first cloud message when it has not been accepted yet.
 * Returns a gate: it runs the action at once when the notice was already accepted.
 * Declining drops the action, so nothing is saved.
 */
@Composable
fun rememberCloudNoticeGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val consent = remember { AttachmentCloudConsentPreferences(context) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    pending?.let { action ->
        CloudNoticeDialog(
            onAccept = {
                consent.acceptTerms()
                pending = null
                action()
            },
            onDismiss = { pending = null },
        )
    }
    return { action -> if (consent.termsAccepted()) action() else pending = action }
}

@Composable
fun CloudNoticeDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cloud_terms_title)) },
        text = {
            val uriHandler = LocalUriHandler.current
            val privacyUrl = stringResource(R.string.about_privacy_url)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.cloud_terms_body))
                TextButton(onClick = { runCatching { uriHandler.openUri(privacyUrl) } }) {
                    Text(stringResource(R.string.about_privacy))
                }
            }
        },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(R.string.cloud_terms_accept)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cloud_terms_later)) } },
    )
}
