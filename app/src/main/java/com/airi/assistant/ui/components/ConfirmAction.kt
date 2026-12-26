package com.airi.assistant.ui.components

import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

private class PendingAction(@StringRes val title: Int, @StringRes val body: Int, val run: () -> Unit)

/**
 * Shared confirmation step for destructive actions. Call the returned function
 * with a title, a consequence text and the action; the action runs only after
 * the user confirms.
 */
@Composable
fun rememberConfirmAction(): (Int, Int, () -> Unit) -> Unit {
    var pending by remember { mutableStateOf<PendingAction?>(null) }
    pending?.let { request ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(request.title)) },
            text = { Text(stringResource(request.body)) },
            confirmButton = {
                TextButton(onClick = { pending = null; request.run() }) {
                    Text(stringResource(R.string.confirm_action), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    return { title, body, run -> pending = PendingAction(title, body, run) }
}
