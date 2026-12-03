package com.airi.assistant.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.workspace.ArtifactManager

/** Artifact references in assistant messages use the same projection as Workspace artifacts. */
@Composable
fun ArtifactReferenceCards(
    artifacts: List<ArtifactManager.Artifact>,
    onPreview: (String) -> Unit,
    unresolvedReferenceCount: Int = 0,
    modifier: Modifier = Modifier,
) {
    if (artifacts.isEmpty() && unresolvedReferenceCount == 0) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (unresolvedReferenceCount > 0) {
            val loadFailedDescription = stringResource(R.string.artifact_load_failed)
            Text(
                text = loadFailedDescription,
                color = com.airi.assistant.ui.theme.AiriTheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = loadFailedDescription },
            )
        }
        artifacts.forEach { artifact ->
            UnifiedAttachmentItemCard(
                item = artifact.toAttachmentPresentationItem().let { item ->
                    item.copy(capabilities = AttachmentPresentationCapabilities(open = true, play = item.capabilities.play))
                },
                modifier = Modifier.fillMaxWidth(),
                onOpen = { onPreview(artifact.id) },
            )
        }
    }
}
