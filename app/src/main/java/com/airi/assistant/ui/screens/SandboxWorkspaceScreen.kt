package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.agent.loop.AgentLoopExecutionContext
import com.airi.assistant.agent.sandbox.SandboxLogEntry
import com.airi.assistant.agent.sandbox.SandboxSession
import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.security.CommandRedactor
import com.airi.assistant.ui.activity.ActivityCategory
import com.airi.assistant.ui.activity.ActivitySeverity
import com.airi.assistant.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.*

private val SandboxTermBg: Color get() = AiriBg
private val SandboxLogBg: Color get() = AiriSurfaceColor
private val SandboxBorder: Color get() = AiriBorder
private val SandboxSuccessText: Color get() = SemanticSuccess
private val SandboxErrorText: Color get() = SemanticError
private val SandboxWarnText: Color get() = SemanticWarn
private val SandboxInfoText: Color get() = AiriText.copy(alpha = 0.75f)
private val SandboxTimeColor: Color get() = AiriTextMuted
private val SandboxTagColor: Color get() = CosmicAccentAlt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SandboxWorkspaceScreen(onBack: () -> Unit) {
    val context         = LocalContext.current
    val sandboxManager  = ServiceLocator.sandboxManager
    val executionGateway = ServiceLocator.terminalExecutionGateway
    val activeSessions  by sandboxManager.activeSessions.collectAsStateWithLifecycle()
    var selectedSession by remember { mutableStateOf<SandboxSession?>(null) }
    var commandInput    by remember { mutableStateOf("") }
    var isExecuting     by remember { mutableStateOf(false) }
    val scope           = rememberCoroutineScope()
    // Track the active execution job so the cancel button can terminate it
    var execJob         by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val logState        = rememberLazyListState()
    val snackbar        = remember { SnackbarHostState() }

    val session = selectedSession ?: activeSessions.firstOrNull()

    // Poll logs every 250 ms so the list stays live without Flow wiring in SandboxSession
    var logs by remember { mutableStateOf(session?.execLog ?: emptyList<SandboxLogEntry>()) }
    LaunchedEffect(session?.sessionId) {
        while (isActive) {
            logs = session?.execLog ?: emptyList()
            delay(250)
        }
    }

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            scope.launch { logState.animateScrollToItem(logs.size - 1) }
        }
    }

    Scaffold(
        containerColor = SandboxTermBg,
        snackbarHost   = { SnackbarHost(snackbar) },
        topBar = {
            Surface(color = AiriSurfaceColor, shadowElevation = 0.dp) {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriSurfaceColor),
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = AiriTheme.onSurfaceVariant)
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.Terminal, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                Text(
                                    stringResource(R.string.sandbox_title),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFamily = FontFamily.Monospace,
                                    color = AiriText
                                )
                                if (activeSessions.isNotEmpty()) {
                                    Surface(shape = RoundedCornerShape(topStart = 4.dp, topEnd = 6.dp, bottomStart = 6.dp, bottomEnd = 6.dp), color = CosmicAccent.copy(0.18f)) {
                                        Text(
                                            "${activeSessions.size}",
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = CosmicAccent,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        },
                        actions = {
                            // Restart session
                            if (session != null) {
                                IconButton(onClick = {
                                    scope.launch {
                                        sandboxManager.closeSession(session.sessionId)
                                        sandboxManager.createSession(session.label)
                                        selectedSession = null
                                    }
                                }) {
                                    Icon(Icons.Outlined.Refresh, stringResource(R.string.sandbox_restart_cd), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                            }
                            // New session
                            IconButton(onClick = { scope.launch { sandboxManager.createSession("Session ${activeSessions.size + 1}") } }) {
                                Icon(Icons.Outlined.Add, stringResource(R.string.sandbox_new_session_cd), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    )

                    // Session selector tab bar
                    if (activeSessions.isNotEmpty()) {
                        SessionTabBar(
                            sessions = activeSessions,
                            selected = session,
                            onSelect = { selectedSession = it },
                            onClose  = { sandboxManager.closeSession(it.sessionId); if (selectedSession?.sessionId == it.sessionId) selectedSession = null }
                        )
                    }

                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(SandboxBorder))
                }
            }
        }
    ) { padding ->
        if (activeSessions.isEmpty()) {
            SandboxEmptyState(onCreate = { scope.launch { sandboxManager.createSession("Workspace 1") } })
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(padding).background(SandboxTermBg)) {
                // Session info strip
                session?.let { sess ->
                    SandboxInfoStrip(session = sess, isExecuting = isExecuting)
                }

                // Execution log
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 0.dp)
                ) {
                    if (logs.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Outlined.Terminal, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                                Text(stringResource(R.string.sandbox_no_executions), fontSize = 12.sp, color = SandboxTimeColor, fontFamily = FontFamily.Monospace)
                            }
                        }
                    } else {
                        LazyColumn(
                            state = logState,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            items(logs, key = { "${it.timestampMs}_${it.message.take(12)}" }) { entry ->
                                SandboxLogRow(entry = entry)
                            }
                            if (isExecuting) {
                                item(key = "running") {
                                    Row(
                                        modifier = Modifier.padding(top = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = SandboxSuccessText,
                                            modifier = Modifier.size(9.dp),
                                            strokeWidth = 1.5.dp
                                        )
                                        Text(
                                            "Executing…",
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = SandboxSuccessText.copy(0.65f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Command input
                Box(modifier = Modifier.fillMaxWidth().background(AiriSurfaceColor)) {
                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(SandboxBorder))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "$",
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (isExecuting) SandboxWarnText else SandboxTagColor
                        )
                        androidx.compose.foundation.text.BasicTextField(
                            value = commandInput,
                            onValueChange = { commandInput = it },
                            enabled = !isExecuting,
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = androidx.compose.ui.text.TextStyle(
                                color = CosmicAccentAlt,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace
                            ),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(CosmicAccent),
                            decorationBox = { inner ->
                                if (commandInput.isEmpty()) {
                                    Text(stringResource(R.string.sandbox_command_placeholder), fontSize = 13.sp, color = SandboxTimeColor, fontFamily = FontFamily.Monospace)
                                }
                                inner()
                            }
                        )
                        // Cancel / Run button
                        if (isExecuting) {
                            Surface(
                                onClick = {
                                    execJob?.cancel()
                                    execJob     = null
                                    isExecuting = false
                                    scope.launch { snackbar.showSnackbar(context.getString(R.string.sandbox_cancel_confirm)) }
                                },
                                shape = AIRIShapes.xs,
                                color = SandboxErrorText.copy(0.15f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = SandboxErrorText,
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp
                                    )
                                    Text(stringResource(R.string.sandbox_cancel_execution), fontSize = 12.sp, color = SandboxErrorText)
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(AIRIShapes.xs)
                                    .background(
                                        if (commandInput.isNotBlank()) CosmicAccent.copy(0.22f) else SandboxBorder
                                    )
                                    .clickable(enabled = commandInput.isNotBlank()) {
                                        val cmd = commandInput.trim()
                                        val target = session ?: return@clickable
                                        commandInput = ""
                                        isExecuting  = true
                                        val executionId = "sandbox-ui-${UUID.randomUUID().toString().take(8)}"
                                        val actionId = "sandbox-command"
                                        ExecutionTraceGateway.emitExecution(
                                            executionId = executionId,
                                            actionId = actionId,
                                            phase = "started",
                                            message = context.getString(R.string.sandbox_started),
                                            category = ActivityCategory.SANDBOX,
                                        )
                                        execJob = scope.launch {
                                            try {
                                                val result = executionGateway.execute(
                                                    target,
                                                    com.airi.assistant.terminal.TerminalExecutionRequest(
                                                        command = cmd,
                                                        context = AgentLoopExecutionContext(
                                                            taskId = "sandbox-ui",
                                                            missionId = "sandbox-ui",
                                                            projectId = null,
                                                            runId = executionId,
                                                            stepId = actionId,
                                                            agentId = "sandbox-ui",
                                                            sourceSessionId = target.sessionId
                                                        ),
                                                        executionId = executionId,
                                                        actionId = actionId,
                                                        traceId = executionId,
                                                        messageId = actionId
                                                    )
                                                )
                                                val message = when (result) {
                                                    is com.airi.assistant.terminal.TerminalExecutionGateway.Result.Disabled -> result.reason
                                                    is com.airi.assistant.terminal.TerminalExecutionGateway.Result.Denied -> "Denied: ${result.reason}"
                                                    is com.airi.assistant.terminal.TerminalExecutionGateway.Result.Completed -> "Completed: ${result.result}"
                                                }
                                                target.appendLog(SandboxLogEntry(message = CommandRedactor.redact(message)))
                                                val success = result is com.airi.assistant.terminal.TerminalExecutionGateway.Result.Completed &&
                                                    result.result is com.airi.assistant.agent.sandbox.SandboxExecutor.ExecutionResult.Success
                                                ExecutionTraceGateway.emitExecution(
                                                    executionId = executionId,
                                                    actionId = actionId,
                                                    phase = if (success) "completed" else "failed",
                                                    message = context.getString(if (success) R.string.sandbox_completed else R.string.sandbox_failed),
                                                    category = ActivityCategory.SANDBOX,
                                                    severity = if (success) ActivitySeverity.INFO else ActivitySeverity.ERROR,
                                                )
                                            } catch (_: kotlinx.coroutines.CancellationException) {
                                                target.appendLog(SandboxLogEntry(level = "WARN", message = context.getString(R.string.sandbox_cancelled_by_user)))
                                                ExecutionTraceGateway.emitExecution(
                                                    executionId = executionId,
                                                    actionId = actionId,
                                                    phase = "cancelled",
                                                    message = context.getString(R.string.sandbox_cancelled),
                                                    category = ActivityCategory.SANDBOX,
                                                    severity = ActivitySeverity.WARN,
                                                )
                                                throw kotlinx.coroutines.CancellationException("Sandbox command cancelled")
                                            } finally {
                                                isExecuting = false
                                                execJob     = null
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.PlayArrow,
                                    stringResource(R.string.sandbox_run_cd),
                                    tint = AiriTheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionTabBar(
    sessions: List<SandboxSession>,
    selected: SandboxSession?,
    onSelect: (SandboxSession) -> Unit,
    onClose:  (SandboxSession) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        sessions.forEach { sess ->
            val isSelected = sess.sessionId == selected?.sessionId
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(AIRIShapes.xs)
                    .background(if (isSelected) CosmicAccent.copy(0.18f) else AiriSurfaceColor)
                    .border(0.5.dp, if (isSelected) CosmicAccent.copy(0.4f) else SandboxBorder, AIRIShapes.xs)
                    .clickable { onSelect(sess) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Box(
                    modifier = Modifier.size(6.dp).clip(CircleShape)
                        .background(if (isSelected) SandboxSuccessText else SandboxTimeColor)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    sess.label.take(20),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (isSelected) CosmicAccent else SandboxInfoText
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Outlined.Close, null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(11.dp).clickable { onClose(sess) }
                )
            }
        }
    }
}

@Composable
private fun SandboxInfoStrip(session: SandboxSession, isExecuting: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().background(AiriSurfaceColor).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.FolderOpen, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
        Text(
            session.workspaceDir.absolutePath,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = SandboxTimeColor,
            modifier = Modifier.weight(1f)
        )
        val age = (System.currentTimeMillis() - session.createdAtMs) / 1000
        Text(
            "${age}s",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = SandboxTimeColor
        )
    }
}

@Composable
private fun SandboxLogRow(entry: SandboxLogEntry) {
    val (levelColor, prefix) = when (entry.level) {
        "ERROR" -> SandboxErrorText   to ""
        "WARN"  -> SandboxWarnText    to ""
        "OK",
        "SUCCESS" -> SandboxSuccessText to ""
        else    -> SandboxInfoText    to "›"
    }
    val time = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(vertical = 1.dp)
    ) {
        Text(time,   fontSize = 12.sp,  color = SandboxTimeColor, fontFamily = FontFamily.Monospace, modifier = Modifier.width(60.dp))
        Text(prefix, fontSize = 12.sp, color = levelColor, fontFamily = FontFamily.Monospace, modifier = Modifier.width(12.dp))
        Text(entry.message, fontSize = 12.sp, color = SandboxInfoText, fontFamily = FontFamily.Monospace, lineHeight = 15.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SandboxEmptyState(onCreate: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                modifier = Modifier.size(64.dp).clip(AIRIShapes.md).background(CosmicAccent.copy(0.10f))
                    .border(0.5.dp, CosmicAccent.copy(0.25f), AIRIShapes.md),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Terminal, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(30.dp))
            }
            Text(stringResource(R.string.sandbox_no_sessions), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AiriText.copy(0.8f))
            Text(stringResource(R.string.sandbox_no_sessions_desc), fontSize = 12.sp, color = SandboxTimeColor, fontFamily = FontFamily.Monospace)
            Button(
                onClick = onCreate,
                shape   = AIRIShapes.sm,
                colors  = ButtonDefaults.buttonColors(containerColor = CosmicAccent.copy(0.85f)),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.sandbox_new_session_button), fontFamily = FontFamily.Monospace)
            }
        }
    }
}
