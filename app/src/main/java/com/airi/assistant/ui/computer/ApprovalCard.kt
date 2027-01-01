package com.airi.assistant.ui.computer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.agent.durable.ApprovalGrantScope
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.SemanticWarnContainer

/** The run is blocked on the person: ask here instead of sending them to another screen. */
@Composable
internal fun ApprovalCard(executionId: String) {
    val governance = remember { runCatching { ServiceLocator.permissionGovernanceLayer }.getOrNull() } ?: return
    val pending by governance.pendingApprovals.collectAsStateWithLifecycle()
    val request = pending.firstOrNull { it.runId == executionId } ?: return
    // Calendar entries need their private review dialog, which lives in the tasks screen.
    val needsReview = remember(request.id) {
        runCatching { ServiceLocator.calendarCreateRuntime.privateReviewForApproval(request.id) != null }.getOrDefault(true)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(AIRIShapes.md).background(SemanticWarnContainer).padding(12.dp),
    ) {
        Text(stringResource(R.string.computer_approval_title), style = MaterialTheme.typography.titleSmall)
        Text(request.description, style = MaterialTheme.typography.bodySmall)
        if (needsReview) {
            Text(stringResource(R.string.computer_approval_in_tasks), style = MaterialTheme.typography.labelMedium)
        }
        Row {
            if (!needsReview) {
                Button(onClick = { ApprovalActions.approve(request.id, ApprovalGrantScope.ONCE) }) {
                    Text(stringResource(R.string.computer_approval_allow))
                }
            }
            TextButton(onClick = { ApprovalActions.deny(request.id) }) {
                Text(stringResource(R.string.computer_approval_deny))
            }
        }
    }
}
