package com.airi.assistant.ui.components

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.airi.assistant.assistant.ActiveModelRoute
import com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences
import com.airi.assistant.ui.theme.AiriTheme

/**
 * Shows the cloud notice for callers that have no Compose screen of their own: the assistant bar
 * over another app and the voice service. The person repeats the action after agreeing.
 */
class CloudConsentActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AiriTheme {
                CloudNoticeDialog(
                    onAccept = {
                        AttachmentCloudConsentPreferences(this).acceptTerms()
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    companion object {
        /** True when the cloud is allowed by the settings but the notice was never accepted. */
        fun needed(context: Context): Boolean =
            ActiveModelRoute.cloudAllowed() && !AttachmentCloudConsentPreferences(context).termsAccepted()

        fun open(context: Context) {
            context.startActivity(
                Intent(context, CloudConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
