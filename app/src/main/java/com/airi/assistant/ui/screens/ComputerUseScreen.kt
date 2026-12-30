package com.airi.assistant.ui.screens

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import com.airi.assistant.ui.theme.AiriBg
import com.airi.assistant.ui.theme.AiriBorder
import com.airi.assistant.ui.theme.AiriCard
import com.airi.assistant.ui.theme.AiriLink
import com.airi.assistant.ui.theme.AiriLive
import com.airi.assistant.ui.theme.AiriText
import com.airi.assistant.ui.theme.AiriTextMuted
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.CosmicOnAccent
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.airi.assistant.assistant.ActiveModelRoute
import com.airi.assistant.R
import com.airi.assistant.computer.ComputerUsePlanner
import com.airi.assistant.computer.capture.ScreenCaptureService
import com.airi.assistant.computer.contracts.ComputerActionProposal
import com.airi.assistant.computer.contracts.ComputerSessionPhase
import com.airi.assistant.computer.execution.ComputerActionExecutor
import com.airi.assistant.computer.policy.UserControlledActionGate
import com.airi.assistant.computer.session.ComputerUseSession
import com.airi.assistant.computer.session.ComputerUseSessions
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.ui.viewmodel.ChatViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Observe, suggest, and let the person decide. Nothing here touches another app's UI. */
@Composable
fun ComputerUseScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = ComputerUseSessions.shared
    val state by session.state.collectAsState()
    val projecting by ScreenCaptureService.active.collectAsState()
    val preview by ScreenCaptureService.preview.collectAsState()
    var task by rememberSaveable { mutableStateOf("") }
    val busy = state.phase == ComputerSessionPhase.CAPTURING ||
        state.phase == ComputerSessionPhase.PLANNING ||
        state.phase == ComputerSessionPhase.EXECUTING

    // Sharing starts in one tap; a goal is optional and falls back to "explain this screen".
    val defaultTask = androidx.compose.ui.res.stringResource(R.string.computer_use_default_task)
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            session.start(task.ifBlank { defaultTask })
            ScreenCaptureService.start(context.applicationContext, result.resultCode, data)
            // Like a system assistant: step aside so the person sees the screen they are sharing.
            // Capture and Stop stay one swipe away in the ongoing notification.
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>().firstOrNull()?.moveTaskToBack(true)
        }
    }

    fun suggest() {
        val planning = session.beginPlanning() ?: return
        val observation = planning.observation ?: return
        scope.launch {
            val planner = ComputerUsePlanner { system, prompt ->
                val reply = StringBuilder()
                val target = ActiveModelRoute.target(context.applicationContext)
                viewModel.hybridOrchestrator.executeStream(
                    request = ExecutionRequest(
                        prompt = prompt,
                        systemPrompt = system,
                        maxTokens = 320,
                        temperature = 0.1f,
                        requiresStreaming = false,
                        requiresOffline = !ActiveModelRoute.cloudAllowed(),
                        requestedProviderId = target.providerId,
                        requestedModelId = target.modelId,
                        sessionTag = "computer_use",
                    ),
                    context = context.applicationContext,
                    onToken = { reply.append(it) },
                    onComplete = { text, _, _, _ ->
                        if (text.isNotBlank()) {
                            reply.clear()
                            reply.append(text)
                        }
                    },
                    onError = { _, _ -> },
                )
                reply.toString()
            }
            try {
                session.proposed(planning.sessionId, planner.propose(planning.task, observation, planning.history))
            } catch (cancelled: CancellationException) {
                session.failed(planning.sessionId, ComputerUseSession.ERROR_NO_PROPOSAL)
                throw cancelled
            } catch (error: Exception) {
                session.failed(planning.sessionId, ComputerUseSession.ERROR_NO_PROPOSAL)
            }
        }
    }

    fun approve(pendingId: String) {
        val sessionId = state.sessionId
        val approved = session.approve(pendingId) ?: return
        scope.launch {
            try {
                val outcome = ComputerActionExecutor(
                    context.applicationContext,
                    com.airi.assistant.agent.loop.tool.ToolDispatcher(
                        executionFirewall = ServiceLocator.executionFirewall,
                        deviceActionRuntime = ServiceLocator.deviceActionRuntime,
                    ),
                ).execute(sessionId, approved)
                if (outcome.handedOff) {
                    session.completed(sessionId, outcome.message)
                } else {
                    session.failed(sessionId, ERROR_EXECUTION)
                }
            } catch (cancelled: CancellationException) {
                session.failed(sessionId, ERROR_EXECUTION)
                throw cancelled
            } catch (error: Exception) {
                session.failed(sessionId, ERROR_EXECUTION)
            }
        }
    }

    val assistantName = remember {
        ComponentName(context, com.airi.assistant.assistant.AiriInteractionService::class.java)
    }
    var isDefault by remember { mutableStateOf(VoiceInteractionService.isActiveService(context, assistantName)) }
    // Checked again on return, so the screen shows what the person chose.
    val assistantSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = VoiceInteractionService.isActiveService(context, assistantName)
    }
    var showPrivacy by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize().background(AiriBg)) {
        val screenHeight = maxHeight
        CompositionLocalProvider(LocalContentColor provides AiriText) {
            // The controls rest at the bottom when there is room, and scroll when there is not.
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = screenHeight).padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_bar_back), stringResource(R.string.back))
                        }
                        Text(stringResource(R.string.computer_use_title), style = MaterialTheme.typography.titleLarge)
                    }
                    LivingAtom(active = busy || projecting)
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(AiriCard)) {
                        // The person chooses the assistant in system settings; AIRI cannot do it for them.
                        SettingRow(
                            R.drawable.ic_bar_mic,
                            stringResource(if (isDefault) R.string.assistant_is_default else R.string.assistant_bar_set_default),
                            stringResource(R.string.computer_use_set_default_hint),
                        ) {
                            runCatching { assistantSettings.launch(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                        }
                        HorizontalDivider(color = AiriBorder)
                        SettingRow(
                            R.drawable.ic_bar_globe,
                            stringResource(R.string.airi_browser_open),
                            stringResource(R.string.computer_use_browser_hint),
                        ) {
                            context.startActivity(Intent(context, com.airi.assistant.agent.browser.AiriBrowserActivity::class.java))
                        }
                        HorizontalDivider(color = AiriBorder)
                        SettingRow(R.drawable.ic_bar_screen, stringResource(R.string.computer_use_privacy_more)) {
                            showPrivacy = !showPrivacy
                        }
                        if (showPrivacy) {
                            Text(
                                stringResource(R.string.assistant_disclosure),
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = AiriTextMuted,
                            )
                        }
                    }
                    if (!projecting) {
                        OutlinedTextField(
                            value = task,
                            onValueChange = { task = it.take(1_000) },
                            label = { Text(stringResource(R.string.computer_use_task_hint)) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (busy) Text(stringResource(R.string.computer_use_thinking))
                    state.error?.let { Text(stringResource(errorText(it)), color = MaterialTheme.colorScheme.error) }

                    val observation = state.observation
                    val frame = preview
                    if (observation != null && frame != null) {
                        val highlightId = (state.pending?.proposal as? ComputerActionProposal.UserStep)?.elementId
                        val highlight = observation.elements.firstOrNull { it.id == highlightId && it.hasBounds }
                        val color = MaterialTheme.colorScheme.primary
                        Box(Modifier.fillMaxWidth().aspectRatio(observation.width.toFloat() / observation.height)) {
                            Image(
                                bitmap = frame.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (highlight != null) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val x = size.width / observation.width
                                    val y = size.height / observation.height
                                    drawRect(
                                        color = color,
                                        topLeft = Offset(highlight.left * x, highlight.top * y),
                                        size = Size((highlight.right - highlight.left) * x, (highlight.bottom - highlight.top) * y),
                                        style = Stroke(width = 4.dp.toPx()),
                                    )
                                }
                            }
                        }
                        if (observation.redactedCount > 0) {
                            Text(stringResource(R.string.computer_use_redacted, observation.redactedCount))
                        }
                    }

                    if (observation != null && frame == null && !busy) {
                        Text(stringResource(R.string.computer_use_frame_hidden))
                    }

                    val frameRevision by ScreenCaptureService.stepFrames.revision.collectAsState()
                    val stepShots = remember(frameRevision, state.sessionId) {
                        ScreenCaptureService.stepFrames.ofExecution(state.sessionId)
                    }
                    stepShots.forEach { shot ->
                        val image = shot.image
                        if (image == null) {
                            Text(stringResource(R.string.computer_use_frame_hidden), style = MaterialTheme.typography.bodySmall)
                        } else {
                            Image(
                                bitmap = image.asImageBitmap(),
                                contentDescription = stringResource(R.string.computer_use_frame_description),
                                modifier = Modifier.fillMaxWidth().height(220.dp),
                            )
                        }
                    }

                    if (state.phase == ComputerSessionPhase.OBSERVED) {
                        Button(onClick = { suggest() }) { Text(stringResource(R.string.computer_use_analyze)) }
                    }

                    state.pending?.let { pending ->
                        ProposalCard(
                            pending = pending,
                            nativeEnabled = ServiceLocator.deviceActionRuntimeEnabled,
                            onEdit = { session.edit(pending.id, it) },
                            onApprove = { approve(pending.id) },
                            onReject = { session.reject(pending.id) },
                        )
                    }

                    state.history.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val primary = ButtonDefaults.buttonColors(containerColor = CosmicAccent, contentColor = CosmicOnAccent)
                    val wide = Modifier.fillMaxWidth().height(52.dp)
                    if (!projecting) {
                        // Prominent disclosure, always visible before the system consent dialog.
                        Text(
                            stringResource(R.string.computer_use_disclosure) + " " +
                                stringResource(R.string.computer_use_follows_cloud),
                            style = MaterialTheme.typography.bodySmall,
                            color = AiriTextMuted,
                        )
                        Button(
                            onClick = {
                                val manager = context.getSystemService(MediaProjectionManager::class.java)
                                consent.launch(manager.createScreenCaptureIntent())
                            },
                            modifier = wide,
                            colors = primary,
                        ) { Text(stringResource(R.string.computer_use_start)) }
                    } else {
                        Text(stringResource(R.string.computer_use_capture_hint))
                        Button(
                            enabled = !busy,
                            onClick = { ScreenCaptureService.capture(context) },
                            modifier = wide,
                            colors = primary,
                        ) { Text(stringResource(R.string.computer_use_capture)) }
                        OutlinedButton(onClick = { ScreenCaptureService.stop(context) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.computer_use_stop))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProposalCard(
    pending: UserControlledActionGate.Pending,
    nativeEnabled: Boolean,
    onEdit: (ComputerActionProposal) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    val proposal = pending.proposal
    var recipient by remember(pending.id) {
        mutableStateOf((proposal as? ComputerActionProposal.PrepareMessage)?.recipient.orEmpty())
    }
    var text by remember(pending.id) {
        mutableStateOf(
            when (proposal) {
                is ComputerActionProposal.PrepareMessage -> proposal.body
                is ComputerActionProposal.OpenUrl -> proposal.url
                else -> ""
            },
        )
    }
    val edited: ComputerActionProposal? = when (proposal) {
        is ComputerActionProposal.PrepareMessage ->
            proposal.copy(recipient = recipient, body = text).takeIf { it != proposal }
        is ComputerActionProposal.OpenUrl -> proposal.copy(url = text).takeIf { it != proposal }
        else -> null
    }
    val native = proposal !is ComputerActionProposal.UserStep

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.computer_use_proposal), style = MaterialTheme.typography.titleMedium)
            when (proposal) {
                is ComputerActionProposal.OpenApp ->
                    Text(stringResource(R.string.computer_use_open_app, proposal.appName))
                is ComputerActionProposal.OpenUrl -> {
                    Text(stringResource(R.string.computer_use_open_url))
                    OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth())
                }
                is ComputerActionProposal.PrepareMessage -> {
                    Text(stringResource(R.string.computer_use_message))
                    OutlinedTextField(
                        value = recipient,
                        onValueChange = { recipient = it },
                        label = { Text(stringResource(R.string.computer_use_recipient)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.computer_use_body)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is ComputerActionProposal.UserStep -> Text(proposal.instruction)
                is ComputerActionProposal.Done -> Text(proposal.summary)
            }
            if (proposal.reason.isNotBlank()) Text(proposal.reason, style = MaterialTheme.typography.bodySmall)
            if (native && !nativeEnabled) Text(stringResource(R.string.computer_use_handoff_disabled))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (edited != null) {
                    // An edit must be saved (and revalidated) before it can be approved.
                    Button(onClick = { onEdit(edited) }) { Text(stringResource(R.string.computer_use_save_edit)) }
                } else {
                    Button(enabled = !native || nativeEnabled, onClick = onApprove) {
                        Text(
                            stringResource(
                                if (native) R.string.computer_use_approve else R.string.computer_use_done_step,
                            ),
                        )
                    }
                }
                OutlinedButton(onClick = onReject) { Text(stringResource(R.string.computer_use_reject)) }
            }
        }
    }
}

@Composable
private fun LivingAtom(active: Boolean) {
    val motion = rememberInfiniteTransition(label = "atom")
    val lift by motion.animateFloat(
        initialValue = 0f,
        targetValue = -10f,
        animationSpec = infiniteRepeatable(tween(2_000), RepeatMode.Reverse),
        label = "lift",
    )
    val wave by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_600)),
        label = "wave",
    )
    val ring = AiriLive
    Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
        if (active) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(ring.copy(alpha = 1f - wave), radius = (45 + 30 * wave).dp.toPx(), style = Stroke(2.dp.toPx()))
            }
        }
        Image(
            painter = painterResource(R.drawable.airi_atom),
            contentDescription = null,
            modifier = Modifier.size(135.dp).offset(y = lift.dp),
        )
    }
}

@Composable
private fun SettingRow(icon: Int, title: String, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = AiriLink)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AiriTextMuted)
        }
        Icon(painterResource(R.drawable.ic_bar_chevron), contentDescription = null, tint = AiriTextMuted)
    }
}

private const val ERROR_EXECUTION = "execution_failed"

private fun errorText(code: String): Int = when (code) {
    ScreenCaptureService.ERROR_NO_FRAME -> R.string.computer_use_error_no_frame
    ScreenCaptureService.ERROR_CAPTURE -> R.string.computer_use_error_capture
    ComputerUseSession.ERROR_EXPIRED -> R.string.computer_use_error_expired
    ComputerUseSession.ERROR_STEP_LIMIT -> R.string.computer_use_error_step_limit
    ERROR_EXECUTION -> R.string.computer_use_error_execution
    else -> R.string.computer_use_error_no_proposal
}
