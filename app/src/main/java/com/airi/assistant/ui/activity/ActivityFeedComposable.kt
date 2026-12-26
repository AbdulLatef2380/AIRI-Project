package com.airi.assistant.ui.activity

import com.airi.assistant.ui.theme.AiriTheme
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

@Composable
internal fun ActivityFeedCategoryIcon(category: ActivityCategory, modifier: Modifier = Modifier) {
    val image = when (category) {
        ActivityCategory.REASONING, ActivityCategory.ORCHESTRATION -> Icons.Outlined.TaskAlt
        ActivityCategory.TOOL -> Icons.Outlined.Build
        ActivityCategory.CONNECTOR, ActivityCategory.VOICE -> Icons.Outlined.Language
        ActivityCategory.ROUTING -> Icons.Outlined.Folder
        ActivityCategory.MEMORY, ActivityCategory.MODEL -> Icons.Outlined.Memory
        ActivityCategory.SANDBOX -> Icons.Outlined.Terminal
        ActivityCategory.ACCESSIBILITY -> Icons.Outlined.Search
        ActivityCategory.SYSTEM -> Icons.Outlined.Description
        ActivityCategory.CONTEXT_RESET -> Icons.Outlined.ErrorOutline
    }
    Icon(
        imageVector = image,
        contentDescription = null,
        tint = AiriTheme.onSurface.copy(alpha = 0.58f),
        modifier = modifier,
    )
}
