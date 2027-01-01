package com.airi.assistant.agent.scheduler

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.airi.assistant.domain.event.AppEvent
import com.airi.assistant.domain.event.EventBus
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * ScheduledJobOrchestrator — durable scheduled agent task management.
 *
 * REAL EXECUTION:
 *   - Persists scheduled jobs to SharedPreferences (JSON) so they survive
 *     app restarts and process death.
 *   - Uses WorkManager for reliable background scheduling:
 *       - ONE_TIME: fires once at [delayMs] from now.
 *       - PERIODIC: fires every [intervalMinutes] (min 15 min — WorkManager floor).
 *   - Each job carries a [ScheduledJob.agentId] and [ScheduledJob.payload]
 *     that the [ScheduledAgentWorker] dispatches to the sub-agent routing layer.
 *   - Jobs can be cancelled, listed, and queried by id or agentId.
 *
 * WIRING:
 *   - [ServiceLocator.scheduledJobOrchestrator] holds the singleton.
 *   - [ProductionAgentOrchestrator] calls [schedule] when a plan step has
 *     type "SCHEDULE" (e.g., "remind me in 30 minutes to call John").
 *   - The UI can expose [listJobs] for a scheduled-task management screen.
 */
class ScheduledJobOrchestrator(private val context: Context) {

    companion object {
        private const val TAG          = "ScheduledJobOrchestrator"
        private const val PREFS_NAME   = "airi_scheduled_jobs"
        private const val MAX_RESULT_CHARS = 4_000
        private const val KEY_JOBS     = "jobs_v1"
        private const val MIN_PERIODIC_MINUTES = 15L
        private val STORE_LOCK = Any()
    }

    private val prefs      = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val workManager = WorkManager.getInstance(context)

    // ── Public API ─────────────────────────────────────────────────────────────

    /**
     * Schedule a one-time agent job to fire after [delayMs] milliseconds.
     *
     * @return The [ScheduledJob] descriptor (persisted immediately).
     */
    fun scheduleOnce(
        agentId:     String,
        payload:     String,
        label:       String,
        delayMs:     Long,
        requiresNet: Boolean = false,
        projectId:   String? = null,
        ownerId:     String = "scheduled",
        privacyLevel: Int = 1,
        recurrence: ScheduleRecurrence = ScheduleRecurrence.ONCE,
        timeOfDay: String? = null,
        approvalMode: ApprovalMode = ApprovalMode.CONFIRM,
        connectorId: String? = null,
        modelId: String? = null
    ): ScheduledJob {
        ScheduledJobInputPolicy.requireValid(agentId, payload, label)
        val safeDelayMs = delayMs.coerceAtLeast(0L)
        val job = ScheduledJob(
            id          = UUID.randomUUID().toString(),
            agentId     = agentId,
            payload     = payload,
            label       = label,
            type        = ScheduleType.ONE_TIME,
            triggerAtMs = System.currentTimeMillis() + safeDelayMs,
            intervalMs  = null,
            requiresNetwork = requiresNet,
            projectId = projectId,
            ownerId = ownerId,
            privacyLevel = privacyLevel.coerceIn(0, 2),
            recurrence = recurrence, timeOfDay = timeOfDay, approvalMode = approvalMode,
            connectorId = connectorId, modelId = modelId
        )

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (requiresNet) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val data = Data.Builder()
            .putString("job_id",   job.id)
            .putString("agent_id", agentId)
            .putString("payload",  payload)
            .putString("label",    label)
            .putString("project_id", projectId)
            .putString("owner_id", ownerId)
            .putInt("privacy_level", privacyLevel.coerceIn(0, 2))
            .putString(ScheduledAgentWorker.KEY_CONNECTOR_ID, connectorId)
            .putString(ScheduledAgentWorker.KEY_MODEL_ID, modelId)
            .putString(ScheduledAgentWorker.KEY_APPROVAL_MODE, approvalMode.name)
            .build()
        val request = OneTimeWorkRequestBuilder<ScheduledAgentWorker>()
            .setInputData(data)
            .setConstraints(constraints)
            .setInitialDelay(safeDelayMs, TimeUnit.MILLISECONDS)
            .addTag("airi_job_${job.id}")
            .addTag("airi_agent_$agentId")
            .build()

        val persistedJob = job.copy(workRequestId = request.id.toString())
        persistJob(persistedJob)
        workManager.enqueueUniqueWork(uniqueWorkName(job.id), ExistingWorkPolicy.KEEP, request)
        Log.i(TAG, "Scheduled job queued id=${job.id} agent=$agentId delayMs=$safeDelayMs")
        EventBus.emitSync(AppEvent.GenericInfo("ScheduledJob queued: $label"))
        return persistedJob
    }

    /**
     * Schedule a repeating agent job every [intervalMinutes] minutes.
     * WorkManager enforces a 15-minute floor.
     */
    fun schedulePeriodic(
        agentId:         String,
        payload:         String,
        label:           String,
        intervalMinutes: Long,
        requiresNet:     Boolean = false,
        stableJobId:     String? = null,
        projectId:       String? = null,
        ownerId:         String = "scheduled",
        privacyLevel:    Int = 1,
        recurrence: ScheduleRecurrence = ScheduleRecurrence.DAILY,
        timeOfDay: String? = null,
        approvalMode: ApprovalMode = ApprovalMode.CONFIRM,
        connectorId: String? = null,
        modelId: String? = null,
        firstRunAtMs: Long? = null,
        endAtMs: Long? = null,
        /** Day of month a monthly task was asked for; may exceed the first run's day. */
        monthAnchorDay: Int? = null
    ): ScheduledJob {
        ScheduledJobInputPolicy.requireValid(agentId, payload, label)
        stableJobId?.let { id ->
            listJobs().firstOrNull { it.id == id }?.let { existing ->
                Log.i(TAG, "AIRI PERIODIC_JOB_REUSED id=$id agent=${existing.agentId}")
                return existing
            }
        }

        var safeInterval = intervalMinutes.coerceAtLeast(MIN_PERIODIC_MINUTES)
        val now = System.currentTimeMillis()
        // With a chosen time the first run waits for it; other callers keep the previous behaviour.
        val firstRunAt = firstRunAtMs ?: ScheduleTime.nextRunMs(timeOfDay, now)
        // A calendar month has no fixed length: wake daily and let the worker pick the day.
        val monthDay = firstRunAt?.takeIf { recurrence == ScheduleRecurrence.MONTHLY }
            ?.let { monthAnchorDay ?: ScheduleTime.dayOfMonth(it) } ?: 0
        if (monthDay > 0) safeInterval = 24L * 60
        val job = ScheduledJob(
            id          = stableJobId ?: UUID.randomUUID().toString(),
            agentId     = agentId,
            payload     = payload,
            label       = label,
            type        = ScheduleType.PERIODIC,
            triggerAtMs = firstRunAt ?: (now + safeInterval * 60_000L),
            endAtMs = endAtMs,
            monthDay = monthDay.takeIf { it > 0 },
            intervalMs  = safeInterval * 60_000L,
            requiresNetwork = requiresNet,
            projectId = projectId,
            ownerId = ownerId,
            privacyLevel = privacyLevel.coerceIn(0, 2),
            recurrence = recurrence, timeOfDay = timeOfDay, approvalMode = approvalMode,
            connectorId = connectorId, modelId = modelId
        )

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (requiresNet) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val data = Data.Builder()
            .putString("job_id",   job.id)
            .putString("agent_id", agentId)
            .putString("payload",  payload)
            .putString("label",    label)
            .putString("project_id", projectId)
            .putString("owner_id", ownerId)
            .putInt("privacy_level", privacyLevel.coerceIn(0, 2))
            .putString(ScheduledAgentWorker.KEY_CONNECTOR_ID, connectorId)
            .putString(ScheduledAgentWorker.KEY_MODEL_ID, modelId)
            .putString(ScheduledAgentWorker.KEY_APPROVAL_MODE, approvalMode.name)
            .putInt(ScheduledAgentWorker.KEY_MONTH_DAY, monthDay)
            .putLong(ScheduledAgentWorker.KEY_END_AT, endAtMs ?: 0L)
            .build()
        val request = PeriodicWorkRequestBuilder<ScheduledAgentWorker>(
            safeInterval, TimeUnit.MINUTES
        )
            .apply { firstRunAt?.let { setInitialDelay(it - now, TimeUnit.MILLISECONDS) } }
            .setInputData(data)
            .setConstraints(constraints)
            .addTag("airi_job_${job.id}")
            .addTag("airi_agent_$agentId")
            .build()

        val persistedJob = job.copy(workRequestId = request.id.toString())
        persistJob(persistedJob)
        workManager.enqueueUniquePeriodicWork(
            uniqueWorkName(job.id),
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
        Log.i(TAG, "AIRI PERIODIC_JOB_QUEUED id=${job.id} agent=$agentId intervalMin=$safeInterval")
        return persistedJob
    }

    /**
     * Queue one user-confirmed execution without replacing the stored schedule.
     * The run uses its own unique WorkManager name so a periodic cadence remains
     * intact. Only one manual execution may be enqueued for a job at a time.
     */
    fun runNow(jobId: String): ManualRunRequestResult {
        val job = listJobs().firstOrNull { it.id == jobId } ?: return ManualRunRequestResult.NOT_FOUND
        if (job.agentId == ScheduledJobInputPolicy.SYSTEM_AGENT_ID) return ManualRunRequestResult.NOT_ALLOWED
        val existingManualId = job.manualRunRequestId
        if (existingManualId != null && isWorkActive(existingManualId)) {
            return ManualRunRequestResult.ALREADY_ACTIVE
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (job.requiresNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val request = OneTimeWorkRequestBuilder<ScheduledAgentWorker>()
            .setInputData(buildWorkerData(job, manualRun = true))
            .setConstraints(constraints)
            .addTag("airi_job_${job.id}")
            .addTag("airi_agent_${job.agentId}")
            .addTag("airi_manual_run_${job.id}")
            .build()
        persistJob(job.copy(manualRunRequestId = request.id.toString()))
        workManager.enqueueUniqueWork(manualWorkName(job.id), ExistingWorkPolicy.KEEP, request)
        Log.i(TAG, "Manual scheduled-job run queued id=${job.id} agent=${job.agentId}")
        EventBus.emitSync(AppEvent.GenericInfo("Scheduled job manual run queued: ${job.label}"))
        return ManualRunRequestResult.QUEUED
    }

    /** Cancel a scheduled job by its [jobId]. */
    fun cancel(jobId: String): Boolean {
        workManager.cancelUniqueWork(uniqueWorkName(jobId))
        workManager.cancelUniqueWork(manualWorkName(jobId))
        val removed = removePersistedJob(jobId)
        Log.i(TAG, "Job cancelled id=$jobId removed=$removed")
        return removed
    }

    /** Cancel all jobs for a specific [agentId]. */
    fun cancelByAgent(agentId: String) {
        workManager.cancelAllWorkByTag("airi_agent_$agentId")
        val all     = listJobs()
        val keep    = all.filter { it.agentId != agentId }
        persistAllJobs(keep)
        Log.i(TAG, "Cancelled all jobs for agent=$agentId count=${all.size - keep.size}")
    }

    /**
     * Cancel all user-created jobs while preserving AIRI maintenance jobs.
     * System jobs use the reserved `system` agent id and must remain available
     * for sandbox, audit-log, and context-cache maintenance.
     */
    fun cancelAllUserJobs(): Int {
        val userJobs = listJobs().filter { it.agentId != ScheduledJobInputPolicy.SYSTEM_AGENT_ID }
        userJobs.forEach { job ->
            workManager.cancelUniqueWork(uniqueWorkName(job.id))
            workManager.cancelUniqueWork(manualWorkName(job.id))
        }
        if (userJobs.isNotEmpty()) {
            val cancelledIds = userJobs.mapTo(mutableSetOf()) { it.id }
            persistAllJobs(listJobs().filterNot { it.id in cancelledIds })
        }
        Log.i(TAG, "Cancelled user scheduled jobs count=${userJobs.size}")
        return userJobs.size
    }

    /** All currently scheduled jobs, sorted by trigger time. */
    fun listJobs(): List<ScheduledJob> {
        val raw = prefs.getString(KEY_JOBS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length())
                .mapNotNull { runCatching { parseJob(arr.getJSONObject(it)) }.getOrNull() }
                .sortedBy { it.triggerAtMs }
        }.getOrDefault(emptyList())
    }

    /** Jobs created by the user; internal maintenance jobs never belong in the UI. */
    fun listUserJobs(): List<ScheduledJob> = listJobs().filter {
        it.agentId != ScheduledJobInputPolicy.SYSTEM_AGENT_ID && it.ownerId != "system"
    }

    /** Persist the terminal result of an attempted job run for the task UI. */
    fun recordRunResult(
        jobId: String,
        outcome: ScheduledJobOutcome,
        durableTaskId: String? = null,
        completedManualRunRequestId: String? = null,
        result: String? = null
    ): Unit = synchronized(STORE_LOCK) {
        val current = listJobs().toMutableList()
        val index = current.indexOfFirst { it.id == jobId }
        if (index >= 0) {
            current[index] = current[index].copy(
                lastRunAtMs = System.currentTimeMillis(),
                lastOutcome = outcome,
                // A held (PENDING) run produced nothing, so the previous answer stays visible.
                lastResult = result?.trim()?.take(MAX_RESULT_CHARS)?.takeIf { it.isNotEmpty() }
                    ?: current[index].lastResult.takeIf { outcome == ScheduledJobOutcome.PENDING },
                lastDurableTaskId = durableTaskId ?: current[index].lastDurableTaskId,
                manualRunRequestId = if (
                    completedManualRunRequestId != null &&
                    current[index].manualRunRequestId == completedManualRunRequestId
                ) null else current[index].manualRunRequestId
            )
            persistAllJobs(current)
        }
    }

    /** Query the WorkManager status for a job. */
    fun getJobStatus(jobId: String): WorkInfo.State? {
        val job = listJobs().firstOrNull { it.id == jobId } ?: return null
        return runCatching {
            job.workRequestId?.let { requestId ->
                workManager.getWorkInfoById(UUID.fromString(requestId)).get()?.state
            } ?: workManager.getWorkInfosByTag("airi_job_$jobId")
                .get()
                .firstOrNull()
                ?.state
        }.getOrNull()
    }

    // ── Persistence ────────────────────────────────────────────────────────────

    private fun uniqueWorkName(jobId: String): String = "airi_job_$jobId"

    private fun manualWorkName(jobId: String): String = "airi_job_manual_$jobId"

    private fun isWorkActive(requestId: String): Boolean = runCatching {
        workManager.getWorkInfoById(UUID.fromString(requestId)).get()?.state in setOf(
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.RUNNING,
            WorkInfo.State.BLOCKED
        )
    }.getOrDefault(false)

    private fun buildWorkerData(job: ScheduledJob, manualRun: Boolean): Data = Data.Builder()
        .putString(ScheduledAgentWorker.KEY_JOB_ID, job.id)
        .putString(ScheduledAgentWorker.KEY_AGENT_ID, job.agentId)
        .putString(ScheduledAgentWorker.KEY_PAYLOAD, job.payload)
        .putString(ScheduledAgentWorker.KEY_LABEL, job.label)
        .putString(ScheduledAgentWorker.KEY_PROJECT_ID, job.projectId)
        .putString(ScheduledAgentWorker.KEY_OWNER_ID, job.ownerId)
        .putInt(ScheduledAgentWorker.KEY_PRIVACY_LEVEL, job.privacyLevel)
        .putString(ScheduledAgentWorker.KEY_CONNECTOR_ID, job.connectorId)
        .putString(ScheduledAgentWorker.KEY_MODEL_ID, job.modelId)
        .putString(ScheduledAgentWorker.KEY_APPROVAL_MODE, job.approvalMode.name)
        .putBoolean(ScheduledAgentWorker.KEY_MANUAL_RUN, manualRun)
        .build()

    private fun persistJob(job: ScheduledJob): Unit = synchronized(STORE_LOCK) {
        val current = listJobs().toMutableList()
        current.removeAll { it.id == job.id }
        current.add(job)
        persistAllJobs(current)
    }

    private fun removePersistedJob(jobId: String): Boolean = synchronized(STORE_LOCK) {
        val current = listJobs().toMutableList()
        val before  = current.size
        current.removeAll { it.id == jobId }
        persistAllJobs(current)
        current.size < before
    }

    private fun persistAllJobs(jobs: List<ScheduledJob>) {
        val arr = JSONArray()
        jobs.forEach { arr.put(jobToJson(it)) }
        prefs.edit().putString(KEY_JOBS, arr.toString()).apply()
    }

    private fun jobToJson(job: ScheduledJob): JSONObject = JSONObject().apply {
        put("id",           job.id)
        put("agent_id",     job.agentId)
        put("payload",      job.payload)
        put("label",        job.label)
        put("type",         job.type.name)
        put("trigger_at",   job.triggerAtMs)
        job.endAtMs?.let { put("end_at", it) }
        job.monthDay?.let { put("month_day", it) }
        put("interval_ms",  job.intervalMs ?: JSONObject.NULL)
        put("requires_network", job.requiresNetwork)
        put("work_request_id", job.workRequestId ?: JSONObject.NULL)
        put("last_run_at", job.lastRunAtMs ?: JSONObject.NULL)
        put("last_outcome", job.lastOutcome.name)
        put("last_durable_task_id", job.lastDurableTaskId ?: JSONObject.NULL)
        put("last_result", job.lastResult ?: JSONObject.NULL)
        put("manual_run_request_id", job.manualRunRequestId ?: JSONObject.NULL)
        put("project_id", job.projectId ?: JSONObject.NULL)
        put("owner_id", job.ownerId)
        put("privacy_level", job.privacyLevel)
        put("recurrence", job.recurrence.name)
        put("time_of_day", job.timeOfDay ?: JSONObject.NULL)
        put("approval_mode", job.approvalMode.name)
        put("connector_id", job.connectorId ?: JSONObject.NULL)
        put("model_id", job.modelId ?: JSONObject.NULL)
    }

    private fun parseJob(json: JSONObject) = ScheduledJob(
        id          = json.getString("id"),
        agentId     = json.getString("agent_id"),
        payload     = json.getString("payload"),
        label       = json.getString("label"),
        type        = ScheduleType.valueOf(json.getString("type")),
        triggerAtMs = json.getLong("trigger_at"),
        endAtMs = json.optLong("end_at").takeIf { it > 0 },
        monthDay = json.optInt("month_day").takeIf { it > 0 },
        intervalMs  = if (json.isNull("interval_ms")) null else json.getLong("interval_ms"),
        requiresNetwork = json.optBoolean("requires_network", false),
        workRequestId = json.optString("work_request_id").takeUnless { it.isBlank() || it == "null" },
        lastRunAtMs = if (json.isNull("last_run_at")) null else json.optLong("last_run_at").takeIf { it > 0L },
        lastOutcome = runCatching { ScheduledJobOutcome.valueOf(json.optString("last_outcome", "PENDING")) }
            .getOrDefault(ScheduledJobOutcome.PENDING),
        lastDurableTaskId = json.optString("last_durable_task_id")
            .takeUnless { it.isBlank() || it == "null" },
        lastResult = if (json.isNull("last_result")) null else json.optString("last_result").takeIf { it.isNotBlank() },
        manualRunRequestId = json.optString("manual_run_request_id")
            .takeUnless { it.isBlank() || it == "null" },
        projectId = json.optString("project_id").takeUnless { it.isBlank() || it == "null" },
        ownerId = json.optString("owner_id", "scheduled").ifBlank { "scheduled" },
        privacyLevel = json.optInt("privacy_level", 1).coerceIn(0, 2),
        recurrence = runCatching { ScheduleRecurrence.valueOf(json.optString("recurrence", "ONCE")) }.getOrDefault(ScheduleRecurrence.ONCE),
        timeOfDay = json.optString("time_of_day").takeUnless { it.isBlank() || it == "null" },
        approvalMode = runCatching { ApprovalMode.valueOf(json.optString("approval_mode", "CONFIRM")) }.getOrDefault(ApprovalMode.CONFIRM),
        connectorId = json.optString("connector_id").takeUnless { it.isBlank() || it == "null" },
        modelId = json.optString("model_id").takeUnless { it.isBlank() || it == "null" }
    )
}

// ── Domain types ───────────────────────────────────────────────────────────────

data class ScheduledJob(
    val id:          String,
    val agentId:     String,
    val payload:     String,
    val label:       String,
    val type:        ScheduleType,
    val triggerAtMs: Long,
    val intervalMs:  Long?,
    val requiresNetwork: Boolean = false,
    val workRequestId: String? = null,
    val lastRunAtMs: Long? = null,
    val lastOutcome: ScheduledJobOutcome = ScheduledJobOutcome.PENDING,
    /** Durable task created for the latest agent run; absent for maintenance jobs. */
    val lastDurableTaskId: String? = null,
    /** One active explicit user-triggered run; separate from the scheduled cadence. */
    val manualRunRequestId: String? = null,
    val projectId: String? = null,
    val ownerId: String = "scheduled",
    val privacyLevel: Int = 1,
    val recurrence: ScheduleRecurrence = if (type == ScheduleType.PERIODIC) ScheduleRecurrence.DAILY else ScheduleRecurrence.ONCE,
    val timeOfDay: String? = null,
    val approvalMode: ApprovalMode = ApprovalMode.CONFIRM,
    val connectorId: String? = null,
    val modelId: String? = null,
    /** Periodic jobs stop after this moment; null means they never end. */
    val endAtMs: Long? = null,
    /** Anchor day of a monthly task. */
    val monthDay: Int? = null,
    /** Answer (or failure reason) of the latest run, shown on the task card. */
    val lastResult: String? = null
)

enum class ScheduleType { ONE_TIME, PERIODIC }
enum class ScheduleRecurrence { ONCE, DAILY, WEEKLY, MONTHLY }
enum class ApprovalMode { CONFIRM, SKIP }
enum class ScheduledJobOutcome { PENDING, RETRYING, COMPLETED, FAILED }
enum class ManualRunRequestResult { QUEUED, ALREADY_ACTIVE, NOT_FOUND, NOT_ALLOWED }
