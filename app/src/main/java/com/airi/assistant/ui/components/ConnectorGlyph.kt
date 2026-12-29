package com.airi.assistant.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.ui.graphics.vector.ImageVector

/** A distinct glyph per connector, used when no official artwork is bundled. */
fun connectorGlyph(id: String): ImageVector = when (id) {
    "github" -> Icons.Outlined.Code
    "gitlab" -> Icons.Outlined.AccountTree
    "google" -> Icons.Outlined.Search
    "telegram" -> Icons.Outlined.Send
    "slack" -> Icons.Outlined.Forum
    "n8n" -> Icons.Outlined.Extension
    "airtable" -> Icons.Outlined.TableChart
    "asana" -> Icons.Outlined.CheckCircle
    "todoist" -> Icons.Outlined.Checklist
    "linear" -> Icons.Outlined.Timeline
    "box" -> Icons.Outlined.Inventory2
    "dropbox" -> Icons.Outlined.Folder
    "zoom" -> Icons.Outlined.Videocam
    "android_intent" -> Icons.Outlined.Android
    "clipboard" -> Icons.Outlined.ContentPaste
    "device_apps" -> Icons.Outlined.Apps
    "system_info" -> Icons.Outlined.PhoneAndroid
    "remote_llm" -> Icons.Outlined.Cloud
    "voice_mtmd" -> Icons.Outlined.Mic
    "notion", "notion_mcp" -> Icons.Outlined.Extension
    "discord" -> Icons.Outlined.Forum
    "trello" -> Icons.Outlined.Checklist
    "whatsapp_business" -> Icons.Outlined.Send
    "microsoft_graph", "microsoft_outlook" -> Icons.Outlined.Email
    "microsoft_onedrive" -> Icons.Outlined.Folder
    else -> Icons.Outlined.Security
}
