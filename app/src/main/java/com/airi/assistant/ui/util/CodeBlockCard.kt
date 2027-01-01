package com.airi.assistant.ui.util

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Code
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.BorderStroke
import android.content.Intent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import com.airi.assistant.R
import com.airi.assistant.ui.text.ContentTarget
import com.airi.assistant.ui.text.ContentUnitAction
import com.airi.assistant.ui.text.canPerform
import com.airi.assistant.ui.theme.AiriTheme
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CodeBlockCard(
    language: String,
    code: String,
    codeBack: Color,
    codeFore: Color,
    onCopyCode: ((String) -> Unit)?,
    onCopyCodeResult: ((String) -> Boolean)? = null,
    target: ContentTarget.Block? = null,
    onContentAction: ((ContentTarget, ContentUnitAction) -> Unit)? = null,
) {
    val context = LocalContext.current
    val syntaxPalette = remember(codeBack) { CodeSyntaxHighlighter.palette(codeBack) }
    val highlightedCode = remember(code, language, syntaxPalette) {
        CodeSyntaxHighlighter.highlight(code, language, syntaxPalette)
    }
    var copied by remember { mutableStateOf(false) }
    var copyFailed by remember { mutableStateOf(false) }

    LaunchedEffect(copied, copyFailed) {
        if (copied || copyFailed) {
            delay(1_500)
            copied = false
            copyFailed = false
        }
    }

    fun copy() {
        val scopedTarget = target
        val success = if (scopedTarget != null) {
            if (!scopedTarget.canPerform(ContentUnitAction.COPY)) {
                false
            } else if (onCopyCodeResult != null) {
                onCopyCodeResult.invoke(scopedTarget.copyPayload)
            } else {
                onContentAction?.invoke(scopedTarget, ContentUnitAction.COPY)
                true
            }
        } else {
            when {
                onCopyCodeResult != null -> onCopyCodeResult.invoke(code)
                onCopyCode != null -> runCatching { onCopyCode(code); true }.getOrDefault(false)
                else -> false
            }
        }
        copied = success
        copyFailed = !success
    }

    val kind = language.trim().lowercase()
    val (typeLabel, typeIcon) = when (kind) {
        "", "text", "txt", "plaintext" -> R.string.block_text to Icons.Outlined.Description
        "writing", "markdown", "md" -> R.string.block_writing to Icons.Outlined.EditNote
        "bash", "sh", "shell", "zsh", "powershell" -> R.string.block_command to Icons.Outlined.Terminal
        "json", "yaml", "yml", "xml", "csv", "toml" -> R.string.block_data to Icons.Outlined.DataObject
        else -> R.string.block_code to Icons.Outlined.Code
    }
    val prose = typeLabel == R.string.block_text || typeLabel == R.string.block_writing
    // The header follows the text inside for prose; code is always left to right.
    val rtl = prose && code.firstOrNull { it.isLetter() && it.code > 127 }?.let {
        Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC ||
            Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT
    } == true
    val canCopy = (target?.canPerform(ContentUnitAction.COPY) == true && (onContentAction != null || onCopyCodeResult != null)) ||
        (target == null && (onCopyCode != null || onCopyCodeResult != null))

    fun share() {
        if (target?.canPerform(ContentUnitAction.SHARE) == true && onContentAction != null) {
            onContentAction(target, ContentUnitAction.SHARE)
        } else {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, target?.copyPayload ?: code)
            runCatching { context.startActivity(Intent.createChooser(send, null)) }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = codeBack,
            border = BorderStroke(1.dp, codeFore.copy(alpha = 0.10f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(typeIcon, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(typeLabel) + if (prose) "" else " · $kind",
                        color = codeFore, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (canCopy) {
                        IconButton(onClick = ::copy, modifier = Modifier.size(40.dp)) {
                            Icon(
                                imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                contentDescription = context.getString(
                                    when {
                                        copied -> R.string.code_copied
                                        copyFailed -> R.string.artifact_copy_failed
                                        else -> R.string.copy_code
                                    },
                                ),
                                tint = when {
                                    copied -> AiriTheme.primary
                                    copyFailed -> AiriTheme.error
                                    else -> AiriTheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = ::share, modifier = Modifier.size(40.dp)) {
                            Icon(
                                Icons.Outlined.Share,
                                contentDescription = context.getString(R.string.artifact_share),
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                SelectionContainer {
                    Text(
                        text = if (prose) AnnotatedString(code) else highlightedCode,
                        style = TextStyle(
                            fontFamily = if (prose) FontFamily.Default else FontFamily.Monospace,
                            fontSize = if (prose) 15.sp else 13.sp,
                            lineHeight = if (prose) 25.sp else 20.sp,
                            color = codeFore,
                            textDirection = if (prose) TextDirection.Content else TextDirection.Ltr,
                            textAlign = TextAlign.Start,
                        ),
                        softWrap = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {},
                                onDoubleClick = {
                                    if (target?.canPerform(ContentUnitAction.FULLSCREEN) == true) {
                                        onContentAction?.invoke(target, ContentUnitAction.FULLSCREEN)
                                    }
                                },
                            )
                            .padding(top = 4.dp, end = 8.dp),
                    )
                }
            }
        }
    }
}

private fun languageExtension(language: String): String = when (language.trim().lowercase()) {
    "kotlin" -> "kt"
    "python", "py" -> "py"
    "javascript", "js" -> "js"
    "typescript", "ts" -> "ts"
    "json" -> "json"
    "yaml", "yml" -> "yaml"
    "xml" -> "xml"
    "sql" -> "sql"
    "bash", "sh", "shell" -> "sh"
    "html" -> "html"
    "css" -> "css"
    else -> "txt"
}
