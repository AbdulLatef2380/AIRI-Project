package com.airi.assistant.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.*

import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.agent.durable.ApprovalGrantScope
import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.TaskControlCommand
import com.airi.assistant.agent.durable.TaskControlCommandResult
import com.airi.assistant.agent.durable.TaskControlRejection
import com.airi.assistant.agent.durable.TaskApproval
import com.airi.assistant.agent.durable.TaskTimelineEvent
import com.airi.assistant.agent.scheduler.ManualRunRequestResult
import com.airi.assistant.agent.scheduler.ScheduledJob
import com.airi.assistant.agent.scheduler.ScheduledJobOrchestrator
import com.airi.assistant.agent.scheduler.ScheduleType
import com.airi.assistant.agent.scheduler.ScheduleRecurrence
import com.airi.assistant.agent.scheduler.ApprovalMode
import com.airi.assistant.agent.scheduler.ScheduledJobOutcome
import com.airi.assistant.agent.scheduler.ScheduledJobInputPolicy
import com.airi.assistant.R
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.CosmicBlack
import com.airi.assistant.ui.theme.AiriTheme.surface
import com.airi.assistant.ui.activity.TaskTrackingCard
import java.text.DateFormat
import java.util.Date

/**
 * Scheduled tasks screen — wired to the real [ScheduledJobOrchestrator].
 *
 * WHAT IS REAL:
 *  - [ScheduledJobOrchestrator.listJobs] reads from SharedPreferences
 *    (JSON) — survives app restarts.
 *  - [ScheduledJobOrchestrator.scheduleOnce] enqueues a WorkManager
 *    OneTimeWorkRequest with a real delay.
 *  - [ScheduledJobOrchestrator.cancel] cancels the WorkManager job.
 *  - [ScheduledAgentWorker] routes the saved payload to a registered
 *    sub-agent or the production orchestrator and records the outcome.
 *
 * The editor currently accepts a delay in minutes. Calendar-style recurring
 * expressions require a dedicated scheduling contract before they are exposed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentTasksScreen(
    onBack: () -> Unit,
    onNavigateToAgentControl: () -> Unit = {}
) {
    val askConfirm = rememberConfirmAction()
    val context = LocalContext.current
    val approvalResumeScope = rememberCoroutineScope()
    val orchestrator = remember { ServiceLocator.scheduledJobOrchestrator }
    val durableTaskManager = remember { ServiceLocator.durableTaskManager }
    val activeWorkStopController = remember { ServiceLocator.activeWorkStopController }
    val permissionGovernance = remember { ServiceLocator.permissionGovernanceLayer }
    val durableTasks by durableTaskManager.tasks.collectAsState()
    val liveApprovals by permissionGovernance.pendingApprovals.collectAsState()
    val taskApprovals = remember(durableTasks) {
        durableTasks.flatMap { task ->
            task.approvals.map { approval -> task to approval }
        }.filter { (_, approval) -> approval.status.name == "PENDING" }
    }

    val taskApprovalIds = remember(taskApprovals) { taskApprovals.mapTo(mutableSetOf()) { (_, approval) -> approval.id } }
    val unboundLiveApprovals = remember(liveApprovals, taskApprovalIds) {
        liveApprovals.filterNot { it.id in taskApprovalIds }
    }
    val trustRequestCount = taskApprovals.size + unboundLiveApprovals.size

    var selectedTab    by remember { mutableStateOf(0) }
    var showAddDialog  by remember { mutableStateOf(false) }
    var editingJob by remember { mutableStateOf<ScheduledJob?>(null) }
    var showStopConfirmation by remember { mutableStateOf(false) }
    var focusedExecutionId by remember { mutableStateOf<String?>(null) }
    var runNowCandidate by remember { mutableStateOf<ScheduledJob?>(null) }
    var jobs           by remember { mutableStateOf(orchestrator.listUserJobs()) }
    var errorMessage   by remember { mutableStateOf<String?>(null) }
    var calendarReviewCandidate by remember {
        mutableStateOf<Pair<String, Pair<ApprovalGrantScope, com.airi.assistant.agent.calendar.CalendarCreateRuntime.PrivateReview>>?>(null)
    }

    fun reload() { jobs = orchestrator.listUserJobs() }

    fun approveAndResume(approvalId: String, approvalScope: ApprovalGrantScope) {
        val liveApproval = liveApprovals.firstOrNull { it.id == approvalId }
        if (liveApproval?.action?.startsWith("skill:") == true) {
            // Skill tool approvals are always single-use, regardless of the
            // broader scope selected for other durable task approvals.
            ServiceLocator.skillApprovalGate.approveFromTrustedUi(approvalId)
            return
        }
        if (!permissionGovernance.approveAction(approvalId, approvalScope)) {
            ServiceLocator.calendarCreateRuntime.reconcileExpiredApprovals()
            ServiceLocator.calendarCreateRuntime.reconcileApproval(approvalId)
            return
        }
        if (liveApproval?.action == "terminal_expanded_session") {
            ServiceLocator.terminalExecutionGateway.grantExpandedSession(
                sourceSessionId = liveApproval.sourceSessionId.orEmpty(),
                taskId = liveApproval.taskId.orEmpty(),
                runId = liveApproval.runId.orEmpty(),
            )
        }
        approvalResumeScope.launch {
            val connectorResult = ServiceLocator.approvalContinuationRuntime.resume(approvalId)
            if (connectorResult == null) {
                val fileResult = ServiceLocator.projectFileEditRuntime.resume(approvalId)
                if (fileResult == null) {
                    ServiceLocator.calendarCreateRuntime.resume(approvalId)
                }
            }
        }
    }

    fun denyAndReconcile(approvalId: String) {
        val liveApproval = liveApprovals.firstOrNull { it.id == approvalId }
        if (liveApproval?.action?.startsWith("skill:") == true) {
            ServiceLocator.skillApprovalGate.denyFromTrustedUi(approvalId)
            return
        }
        if (!permissionGovernance.denyAction(approvalId)) return
        ServiceLocator.projectFileEditRuntime.reconcileApproval(approvalId)
        ServiceLocator.calendarCreateRuntime.reconcileApproval(approvalId)
    }

    // Keep the screen connected to persisted metadata and WorkManager outcomes.
    // The loop is cancelled automatically when this screen leaves composition.
    LaunchedEffect(selectedTab) {
        if (selectedTab == 0) {
            while (true) {
                reload()
                delay(2_500L)
            }
        }
    }

    Scaffold(
        containerColor = AiriTheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.92f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Text(
                        text = stringResource(R.string.agent_tasks),
                        color = AiriTheme.onBackground,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                },
                actions = {
                    IconButton(onClick = { reload() }) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.scheduled_task_refresh),
                            tint = AiriTheme.onBackground
                        )
                    }
                    IconButton(onClick = { showStopConfirmation = true }) {
                        Icon(
                            Icons.Outlined.Cancel,
                            contentDescription = stringResource(R.string.active_work_stop_title),
                            tint = AiriTheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editingJob = null; showAddDialog = true }) {
                        Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.cd_add_task), tint = AiriTheme.onSurfaceVariant)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            errorMessage?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SemanticError.copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Warning, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Text(msg, color = SemanticError, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { errorMessage = null }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Outlined.Close, null, tint = AiriTheme.onSurfaceVariant)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .clip(AIRIShapes.md)
                    .background(AiriTheme.surface),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TaskTab(label = stringResource(R.string.agent_task_tab_scheduled, jobs.size), isSelected = selectedTab == 0,
                    modifier = Modifier.weight(1f)) { selectedTab = 0 }
                TaskTab(label = stringResource(R.string.execution_center_tab_runs, durableTasks.size), isSelected = selectedTab == 1,
                    modifier = Modifier.weight(1f)) {
                        focusedExecutionId = null
                        selectedTab = 1
                    }
                TaskTab(label = stringResource(R.string.trust_center_tab, trustRequestCount), isSelected = selectedTab == 2,
                    modifier = Modifier.weight(1f)) { selectedTab = 2 }
            }

            when (selectedTab) {
                0 -> ScheduledTasksContent(
                    jobs = jobs,
                    onCancel = { jobId ->
                        askConfirm(R.string.confirm_cancel_task_title, R.string.confirm_cancel_task_body) {
                            orchestrator.cancel(jobId)
                            reload()
                        }
                    },
                    onOpenExecution = { taskId ->
                        focusedExecutionId = taskId
                        selectedTab = 1
                    },
                    onRunNow = { job -> runNowCandidate = job },
                    onEdit = { job -> editingJob = job; showAddDialog = true }
                )
                1 -> DurableExecutionContent(
                    tasks = durableTasks,
                    focusedTaskId = focusedExecutionId,
                    onClearFocus = { focusedExecutionId = null },
                    onCommand = { command ->
                        when (val result = durableTaskManager.executeTaskControlCommand(command)) {
                            TaskControlCommandResult.Applied -> errorMessage = null
                            is TaskControlCommandResult.Rejected -> {
                                errorMessage = context.getString(
                                    if (result.reason == TaskControlRejection.STALE_STATE_VERSION) {
                                        R.string.task_tracking_control_stale
                                    } else R.string.task_tracking_control_unavailable
                                )
                            }
                            TaskControlCommandResult.PersistenceFailed -> {
                                errorMessage = context.getString(R.string.task_tracking_control_unavailable)
                            }
                        }
                    },
                    onPriorityChange = { taskId, priority -> durableTaskManager.updatePriority(taskId, priority) }
                )
                else -> TrustCenterContent(
                    taskApprovals = taskApprovals,
                    unboundLiveApprovals = unboundLiveApprovals,
                    onDecision = { approvalId, approvalScope, approved ->
                        if (approved) {
                            val calendarReview = ServiceLocator.calendarCreateRuntime
                                .privateReviewForApproval(approvalId)
                            if (calendarReview != null) {
                                calendarReviewCandidate = approvalId to (approvalScope to calendarReview)
                            } else {
                                approveAndResume(approvalId, approvalScope)
                            }
                        } else {
                            denyAndReconcile(approvalId)
                        }
                    }
                )
            }
        }
    }

    calendarReviewCandidate?.let { (approvalId, scopedReview) ->
        CalendarCreateApprovalDialog(
            review = scopedReview.second,
            onDismiss = { calendarReviewCandidate = null },
            onConfirm = {
                calendarReviewCandidate = null
                approveAndResume(approvalId, scopedReview.first)
            }
        )
    }

    if (showStopConfirmation) {
        ActiveWorkStopDialog(
            onDismiss = { showStopConfirmation = false },
            onConfirm = {
                val report = activeWorkStopController.stopActiveUserWork()
                reload()
                errorMessage = context.getString(
                    R.string.active_work_stop_summary,
                    report.cancelledDurableTaskCount,
                    report.cancelledScheduledJobCount,
                    if (report.terminalCommandCancelled) 1 else 0
                )
                showStopConfirmation = false
            }
        )
    }

    runNowCandidate?.let { job ->
        AlertDialog(
            onDismissRequest = { runNowCandidate = null },
            title = { Text(stringResource(R.string.scheduled_task_run_now_title)) },
            text = { Text(stringResource(R.string.scheduled_task_run_now_message, job.label)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (orchestrator.runNow(job.id)) {
                            ManualRunRequestResult.QUEUED -> {
                                reload()
                                runNowCandidate = null
                            }
                            ManualRunRequestResult.ALREADY_ACTIVE -> {
                                errorMessage = context.getString(R.string.scheduled_task_run_now_active)
                                runNowCandidate = null
                            }
                            ManualRunRequestResult.NOT_FOUND,
                            ManualRunRequestResult.NOT_ALLOWED -> {
                                errorMessage = context.getString(R.string.scheduled_task_run_now_unavailable)
                                runNowCandidate = null
                            }
                        }
                    }
                ) { Text(stringResource(R.string.scheduled_task_run_now)) }
            },
            dismissButton = {
                TextButton(onClick = { runNowCandidate = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showAddDialog) {
        AddTaskDialog(
            initial = editingJob,
            onDismiss = { showAddDialog = false; editingJob = null },
            onAdd = { label, prompt, recurrence, time, requiresNetwork, approvalMode, connector, model, project, startAt, endAt, monthAnchorDay ->
                if (label.isBlank() || prompt.isBlank()) {
                    errorMessage = context.getString(R.string.agent_task_name_required)
                    return@AddTaskDialog
                }
                runCatching {
                    val replaced = editingJob
                    val periodic = recurrence != ScheduleRecurrence.ONCE
                    val interval = when (recurrence) {
                        ScheduleRecurrence.DAILY -> 24L * 60
                        ScheduleRecurrence.WEEKLY -> 7L * 24 * 60
                        ScheduleRecurrence.MONTHLY -> 30L * 24 * 60
                        ScheduleRecurrence.ONCE -> 1L
                    }
                    if (periodic) {
                        orchestrator.schedulePeriodic(
                            agentId = "productivity", payload = prompt, label = label,
                            intervalMinutes = interval, requiresNet = requiresNetwork,
                            recurrence = recurrence, timeOfDay = time, approvalMode = approvalMode,
                            connectorId = connector, modelId = model, projectId = project,
                            firstRunAtMs = startAt, endAtMs = endAt,
                            monthAnchorDay = monthAnchorDay
                        )
                    } else {
                        orchestrator.scheduleOnce(
                            agentId = "productivity", payload = prompt, label = label,
                            delayMs = startAt?.minus(System.currentTimeMillis()) ?: 60_000L,
                            requiresNet = requiresNetwork,
                            recurrence = recurrence, timeOfDay = time, approvalMode = approvalMode,
                            connectorId = connector, modelId = model, projectId = project
                        )
                    }
                    replaced?.let { orchestrator.cancel(it.id) }
                }.onSuccess { reload(); showAddDialog = false; editingJob = null }
                    .onFailure { errorMessage = context.getString(R.string.agent_task_schedule_failed, it.message ?: "") }
            }
        )
    }
}

@Composable
private fun CalendarCreateApprovalDialog(
    review: com.airi.assistant.agent.calendar.CalendarCreateRuntime.PrivateReview,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val formattedStart = remember(review.startMs) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(review.startMs))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.calendar_approval_review_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.calendar_approval_review_message))
                Text(review.title, color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.calendar_approval_review_start, formattedStart))
                Text(
                    stringResource(
                        R.string.calendar_approval_review_duration,
                        review.durationMinutes
                    )
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.calendar_approval_review_confirm), color = CosmicAccent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun ActiveWorkStopDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.active_work_stop_title)) },
        text = { Text(stringResource(R.string.active_work_stop_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.active_work_stop_confirm), color = Color(0xFFFF6B6B))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun ScheduledTasksContent(
    jobs: List<ScheduledJob>,
    onCancel: (String) -> Unit,
    onOpenExecution: (String) -> Unit,
    onRunNow: (ScheduledJob) -> Unit,
    onEdit: (ScheduledJob) -> Unit = {}
) {
    if (jobs.isEmpty()) {
        EmptyCenterState(
            icon = Icons.Outlined.Schedule,
            message = stringResource(R.string.agent_task_no_scheduled)
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp)
    ) {
        items(jobs, key = { it.id }) { job ->
            RealTaskItem(
                job = job,
                onCancel = { onCancel(job.id) },
                onOpenExecution = onOpenExecution,
                onEdit = { onEdit(job) },
                onRunNow = if (job.agentId != ScheduledJobInputPolicy.SYSTEM_AGENT_ID) ({ onRunNow(job) }) else null
            )
        }
    }
}

@Composable
private fun DurableExecutionContent(
    tasks: List<DurableTask>,
    focusedTaskId: String?,
    onClearFocus: () -> Unit,
    onCommand: (TaskControlCommand) -> Unit,
    onPriorityChange: (String, Int) -> Unit,
) {
    val focusedTask = focusedTaskId?.let { id -> tasks.firstOrNull { it.id == id } }
    if (focusedTaskId != null && focusedTask == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                stringResource(R.string.execution_center_linked_run_missing),
                color = AiriTheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            TextButton(onClick = onClearFocus) {
                Text(stringResource(R.string.execution_center_show_all_runs))
            }
        }
        return
    }
    val displayedTasks = focusedTask?.let(::listOf) ?: tasks
    if (displayedTasks.isEmpty()) {
        EmptyCenterState(
            icon = Icons.Outlined.Timeline,
            message = stringResource(R.string.execution_center_no_runs)
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp)
    ) {
        if (focusedTask != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.execution_center_linked_run),
                        color = CosmicAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClearFocus) {
                        Text(stringResource(R.string.execution_center_show_all_runs), fontSize = 12.sp)
                    }
                }
            }
        }
        items(displayedTasks, key = { it.id }) { task ->
            DurableExecutionCard(task = task, onCommand = onCommand, onPriorityChange = onPriorityChange)
        }
    }
}

@Composable
private fun DurableExecutionCard(
    task: DurableTask,
    onCommand: (TaskControlCommand) -> Unit,
    onPriorityChange: (String, Int) -> Unit,
) {
    TaskTrackingCard(task = task, onCommand = onCommand, onPriorityChange = { priority -> onPriorityChange(task.id, priority) })
}

@Composable
private fun TrustCenterContent(
    taskApprovals: List<Pair<DurableTask, TaskApproval>>,
    unboundLiveApprovals: List<com.airi.assistant.security.PermissionGovernanceLayer.PendingApproval>,
    onDecision: (String, ApprovalGrantScope, Boolean) -> Unit
) {
    if (taskApprovals.isEmpty() && unboundLiveApprovals.isEmpty()) {
        EmptyCenterState(
            icon = Icons.Outlined.VerifiedUser,
            message = stringResource(R.string.trust_center_no_requests)
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp)
    ) {
        item {
            TrustCenterHeader(requestCount = taskApprovals.size + unboundLiveApprovals.size)
        }
        if (taskApprovals.isNotEmpty()) {
            item { TrustSectionLabel(stringResource(R.string.trust_center_mission_requests)) }
            items(taskApprovals, key = { (_, approval) -> approval.id }) { (task, approval) ->
                TrustRequestCard(
                    title = task.title,
                    action = approval.action,
                    description = approval.description,
                    riskLevel = approval.riskLevel,
                    runId = approval.runId,
                    stepId = approval.stepId,
                    approvalId = approval.id,
                    onDecision = onDecision
                )
            }
        }
        if (unboundLiveApprovals.isNotEmpty()) {
            item { TrustSectionLabel(stringResource(R.string.trust_center_runtime_requests)) }
            items(unboundLiveApprovals, key = { it.id }) { approval ->
                TrustRequestCard(
                    title = stringResource(R.string.trust_center_unscoped_request),
                    action = approval.action,
                    description = approval.description,
                    riskLevel = approval.riskLevel.name,
                    runId = approval.runId,
                    stepId = approval.stepId,
                    approvalId = approval.id,
                    onDecision = onDecision
                )
            }
        }
    }
}

@Composable
private fun TrustCenterHeader(requestCount: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AIRIShapes.md,
        color = AiriTheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, CosmicAccent.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.trust_center_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.trust_center_summary, requestCount),
                color = AiriTheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun TrustSectionLabel(text: String) {
    Text(
        text = text,
        color = CosmicAccent,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun TrustRequestCard(
    title: String,
    action: String,
    description: String,
    riskLevel: String,
    runId: String?,
    stepId: String?,
    approvalId: String,
    onDecision: (String, ApprovalGrantScope, Boolean) -> Unit
) {
    val riskColor = when (riskLevel.uppercase()) {
        "CRITICAL" -> SemanticError
        "HIGH" -> Color(0xFFFF8A65)
        "MEDIUM" -> Color(0xFFFFB74D)
        else -> SemanticSuccess
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AIRIShapes.md,
        color = AiriTheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, riskColor.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = AiriTheme.onBackground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.trust_center_action, action),
                color = AiriTheme.onSurfaceVariant,
                fontSize = 12.sp
            )
            Text(description, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            Text(
                stringResource(R.string.execution_center_approval_risk, riskLevel.lowercase()),
                color = riskColor,
                fontSize = 11.sp
            )
            if (runId != null || stepId != null) {
                Text(
                    stringResource(R.string.trust_center_execution_scope, runId ?: "—", stepId ?: "—"),
                    color = AiriTheme.onSurfaceVariant.copy(alpha = 0.82f),
                    fontSize = 11.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onDecision(approvalId, ApprovalGrantScope.ONCE, true) }) {
                    Text(stringResource(R.string.execution_center_approve_once), color = CosmicAccent)
                }
                TextButton(onClick = { onDecision(approvalId, ApprovalGrantScope.TASK, true) }) {
                    Text(stringResource(R.string.execution_center_approve_task), color = CosmicAccent)
                }
                TextButton(onClick = { onDecision(approvalId, ApprovalGrantScope.ONCE, false) }) {
                    Text(stringResource(R.string.execution_center_deny), color = Color(0xFFFF6B6B))
                }
            }
        }
    }
}

@Composable
private fun EmptyCenterState(icon: androidx.compose.ui.graphics.vector.ImageVector, message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = AiriTheme.onBackground.copy(0.25f), modifier = Modifier.size(52.dp))
            Text(message, color = AiriTheme.onBackground.copy(0.35f), fontSize = 15.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TaskTab(label: String, isSelected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .padding(4.dp)
            .clip(AIRIShapes.sm)
            .background(if (isSelected) CosmicAccent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text       = label,
            color      = if (isSelected) CosmicOnAccent else AiriTheme.onSurface.copy(0.50f),
            fontSize   = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun RealTaskItem(
    job: ScheduledJob,
    onCancel: () -> Unit,
    onOpenExecution: (String) -> Unit,
    onRunNow: (() -> Unit)?,
    onEdit: () -> Unit = {}
) {
    val triggerDate = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        .format(Date(job.triggerAtMs))
    val typeLabel = when (job.type) {
        ScheduleType.ONE_TIME -> stringResource(R.string.agent_task_type_once)
        ScheduleType.PERIODIC -> when (job.recurrence) {
            ScheduleRecurrence.MONTHLY -> stringResource(R.string.task_every_month)
            else -> stringResource(R.string.agent_task_type_periodic, (job.intervalMs ?: 0) / 60_000)
        }
    }
    val isCancellable = job.type == ScheduleType.PERIODIC ||
        job.lastOutcome == ScheduledJobOutcome.PENDING ||
        job.lastOutcome == ScheduledJobOutcome.RETRYING
    val statusLabel = when (job.lastOutcome) {
        ScheduledJobOutcome.PENDING -> stringResource(R.string.agent_task_status_pending)
        ScheduledJobOutcome.RETRYING -> stringResource(R.string.agent_task_status_retrying)
        ScheduledJobOutcome.COMPLETED -> stringResource(R.string.agent_task_status_completed)
        ScheduledJobOutcome.FAILED -> stringResource(R.string.agent_task_status_failed)
    }
    val statusIcon = when (job.lastOutcome) {
        ScheduledJobOutcome.PENDING, ScheduledJobOutcome.RETRYING -> Icons.Outlined.Schedule
        ScheduledJobOutcome.COMPLETED -> Icons.Outlined.CheckCircle
        ScheduledJobOutcome.FAILED -> Icons.Outlined.ErrorOutline
    }
    val statusTint = when (job.lastOutcome) {
        ScheduledJobOutcome.PENDING -> CosmicAccent
        ScheduledJobOutcome.RETRYING -> SemanticWarn
        ScheduledJobOutcome.COMPLETED -> SemanticSuccess
        ScheduledJobOutcome.FAILED -> SemanticError
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(AiriTheme.surface)
            .border(
                1.dp,
                if (isCancellable) CosmicAccent.copy(0.15f) else AiriTheme.onSurface.copy(0.06f),
                AIRIShapes.md
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        if (isCancellable) {
            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.cancel),
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(AiriTheme.onSurface.copy(alpha = 0.25f))
            )
        }

        Spacer(Modifier.width(8.dp))

        Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
            Text(job.label, color = AiriTheme.onBackground, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(triggerDate, color = CosmicAccent.copy(0.8f), fontSize = 12.sp)
            Text(typeLabel, color = AiriTheme.onBackground.copy(0.45f), fontSize = 11.sp)
            Text(statusLabel, color = statusTint.copy(0.85f), fontSize = 11.sp)
            if (job.manualRunRequestId != null) {
                Text(
                    stringResource(R.string.scheduled_task_run_now_queued),
                    color = CosmicAccent,
                    fontSize = 11.sp
                )
            }
            if (onRunNow != null) {
                TextButton(
                    onClick = onRunNow,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                ) {
                    Text(
                        stringResource(R.string.scheduled_task_run_now),
                        color = CosmicAccent,
                        fontSize = 11.sp
                    )
                }
            }
            if (job.lastDurableTaskId != null) {
                TextButton(
                    onClick = { onOpenExecution(job.lastDurableTaskId) },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                ) {
                    Text(
                        stringResource(R.string.scheduled_task_view_execution),
                        color = CosmicAccent,
                        fontSize = 11.sp
                    )
                }
            }
        }

        IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Edit, "Edit", tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))

        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(AIRIShapes.sm)
                .background(CosmicAccent.copy(0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                statusIcon,
                contentDescription = null,
                tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTaskDialog(
    initial: ScheduledJob? = null,
    onDismiss: () -> Unit,
    onAdd: (label: String, prompt: String, recurrence: ScheduleRecurrence, time: String,
            requiresNetwork: Boolean, approvalMode: ApprovalMode, connector: String?, model: String?, project: String?, startAt: Long?, endAt: Long?, monthAnchorDay: Int) -> Unit
) {
    var title by remember(initial) { mutableStateOf(initial?.label ?: "") }
    var prompt by remember(initial) { mutableStateOf(initial?.payload ?: "") }
    var recurrence by remember(initial) { mutableStateOf(initial?.recurrence ?: ScheduleRecurrence.ONCE) }
    var time by remember(initial) { mutableStateOf(initial?.timeOfDay ?: "09:00") }
    var startDay by remember(initial) {
        val now = System.currentTimeMillis()
        mutableStateOf(initial?.let { com.airi.assistant.agent.scheduler.ScheduleTime.rollForward(it.triggerAtMs, it.recurrence, now) } ?: now)
    }
    // A saved monthly task keeps its own day until another date is picked.
    var dayPicked by remember(initial) { mutableStateOf(false) }
    val monthAnchorDay = initial?.monthDay?.takeIf { !dayPicked }
        ?: com.airi.assistant.agent.scheduler.ScheduleTime.dayOfMonth(startDay)
    // The first chosen time on or after the chosen day, never in the past.
    val startAt = com.airi.assistant.agent.scheduler.ScheduleTime.firstRunMs(
        startDay, time, recurrence, System.currentTimeMillis(), monthAnchorDay,
    )
    var endDay by remember(initial) { mutableStateOf(initial?.endAtMs) }
    // An end that falls before the first run would delete the task unrun, so it is ignored.
    val endAt = endDay?.takeIf { startAt != null && it >= startAt }
    var requiresNetwork by remember(initial) { mutableStateOf(initial?.requiresNetwork ?: false) }
    var approval by remember(initial) { mutableStateOf(initial?.approvalMode ?: ApprovalMode.CONFIRM) }
    var connector by remember(initial) { mutableStateOf(initial?.connectorId.orEmpty()) }
    var model by remember(initial) { mutableStateOf(initial?.modelId.orEmpty()) }
    var project by remember(initial) { mutableStateOf(initial?.projectId.orEmpty()) }
    var advanced by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AiriTheme.surface,
        titleContentColor = AiriTheme.onSurface,
        textContentColor = AiriTheme.onSurface,
        shape = AIRIShapes.xl,
        title = { Text(stringResource(R.string.task_new_title), fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(stringResource(R.string.task_title)) },
                    placeholder = { Text(stringResource(R.string.task_title_hint)) }, modifier = Modifier.fillMaxWidth(), minLines = 1)
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text(stringResource(R.string.task_prompt)) },
                    placeholder = { Text(stringResource(R.string.task_prompt_hint)) }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 5)
                Text(stringResource(R.string.task_scheduling), fontWeight = FontWeight.SemiBold, color = AiriTheme.onSurface)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    listOf(ScheduleRecurrence.ONCE to stringResource(R.string.task_repeat_once), ScheduleRecurrence.DAILY to stringResource(R.string.task_repeat_daily), ScheduleRecurrence.WEEKLY to stringResource(R.string.task_repeat_weekly), ScheduleRecurrence.MONTHLY to stringResource(R.string.task_repeat_monthly)).forEach { (value, label) ->
                        FilterChip(selected = recurrence == value, onClick = { recurrence = value }, label = { Text(label, fontSize = 11.sp) })
                    }
                }
                val context = LocalContext.current
                OutlinedButton(
                    onClick = {
                        val parts = time.split(':').mapNotNull(String::toIntOrNull)
                        android.app.TimePickerDialog(
                            context,
                            { _, hour, minute -> time = String.format(java.util.Locale.US, "%02d:%02d", hour, minute) },
                            parts.getOrElse(0) { 9 }, parts.getOrElse(1) { 0 },
                            android.text.format.DateFormat.is24HourFormat(context),
                        ).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("${stringResource(R.string.task_time_24h)}: $time") }
                OutlinedButton(
                    onClick = {
                        val day = java.util.Calendar.getInstance().apply { timeInMillis = startDay }
                        android.app.DatePickerDialog(
                            context,
                            { _, year, month, date -> startDay = java.util.Calendar.getInstance().apply { set(year, month, date) }.timeInMillis; dayPicked = true },
                            day.get(java.util.Calendar.YEAR), day.get(java.util.Calendar.MONTH), day.get(java.util.Calendar.DAY_OF_MONTH),
                        ).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("${stringResource(R.string.task_start_date)}: ${DateFormat.getDateInstance(DateFormat.FULL).format(Date(startDay))}") }
                if (recurrence != ScheduleRecurrence.ONCE) {
                    OutlinedButton(
                        onClick = {
                            val day = java.util.Calendar.getInstance().apply { timeInMillis = endDay ?: startDay }
                            android.app.DatePickerDialog(
                                context,
                                { _, year, month, date ->
                                    endDay = java.util.Calendar.getInstance().apply { set(year, month, date, 23, 59, 59) }.timeInMillis
                                },
                                day.get(java.util.Calendar.YEAR), day.get(java.util.Calendar.MONTH), day.get(java.util.Calendar.DAY_OF_MONTH),
                            ).apply { datePicker.minDate = startDay - 1000 }.show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            endAt?.let { "${stringResource(R.string.task_end_date)}: ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))}" }
                                ?: stringResource(R.string.task_never_ends),
                        )
                    }
                    if (endDay != null) TextButton(onClick = { endDay = null }) { Text(stringResource(R.string.task_never_ends)) }
                }
                // Says exactly when it will first run, before anything is saved.
                startAt?.let {
                    Text(
                        stringResource(R.string.task_first_run, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))),
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.task_approvals), color = AiriTheme.onSurface)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (approval == ApprovalMode.CONFIRM) R.string.task_approval_confirm else R.string.task_approval_skip), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
                        Switch(checked = approval == ApprovalMode.CONFIRM, onCheckedChange = { approval = if (it) ApprovalMode.CONFIRM else ApprovalMode.SKIP })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.task_requires_network), color = AiriTheme.onSurface)
                    Switch(checked = requiresNetwork, onCheckedChange = { requiresNetwork = it })
                }
                TextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (advanced) R.string.task_advanced_hide else R.string.task_advanced_show))
                }
                if (advanced) {
                    OutlinedTextField(value = project, onValueChange = { project = it }, label = { Text(stringResource(R.string.task_project_optional)) }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.task_context_saved), fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(enabled = title.isNotBlank() && prompt.isNotBlank(), onClick = {
                onAdd(title.trim(), prompt.trim(), recurrence, time.trim(), requiresNetwork, approval,
                    connector.trim().takeIf { it.isNotBlank() }, model.trim().takeIf { it.isNotBlank() }, project.trim().takeIf { it.isNotBlank() }, startAt, endAt, monthAnchorDay)
            }, colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent), shape = AIRIShapes.md) { Text(stringResource(R.string.task_save_schedule)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant) } }
    )
}
