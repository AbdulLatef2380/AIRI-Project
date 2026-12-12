package com.airi.assistant.sync

import android.util.Log
import com.airi.assistant.domain.logging.LoggingService
import com.airi.assistant.domain.auth.AccountDeletionGate
import com.airi.assistant.domain.auth.AccountDeletionSyncBarrier
import com.airi.assistant.agent.durable.ContinuityMergeResult
import com.airi.assistant.agent.durable.DurableTaskManager
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.TaskContinuitySnapshot
import com.airi.assistant.agent.durable.TaskStepStatus
import com.airi.assistant.memory.entity.ChatMessage
import com.airi.assistant.memory.repository.MemoryManager
import com.airi.assistant.profile.UserPreferences
import com.airi.assistant.profile.UserProfileRepository
import com.airi.assistant.system.LanguageSelectionPolicy
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/**
 * CloudSyncCoordinator — bidirectional sync of user profile, preferences,
 * and long-term memory with Firebase Firestore.
 *
 * ── SCHEMA ────────────────────────────────────────────────────────────────
 *
 *   users/{uid}/profile              — UserPreferences fields
 *   users/{uid}/sync_meta            — lastSyncMs, deviceId, appVersion
 *   users/{uid}/memory/{messageId}   — Long-term ChatMessage rows (isMemory=true)
 *                                      : incremental memory sync.
 *
 * ── SYNC STRATEGY ─────────────────────────────────────────────────────────
 *
 *   PUSH: writes to Firestore with SetOptions.merge() for safe concurrent writes.
 *
 *   PULL: fetches from Firestore and merges into local storage.
 *         Conflict resolution: remote wins for profile fields;
 *         newer timestamp wins for memory rows (last-write-wins).
 *
 * ── MEMORY SYNC RULES ─────────────────────────────────────────────────────
 *
 *   Only LONG_TERM memories (isMemory=true) are synced — episodic chat
 *   history (isMemory=false) stays local-only to preserve privacy.
 *   Memory sync is skipped if [UserPreferences.enableLongTermMemory] = false.
 *
 * ── CONSENT GATE ──────────────────────────────────────────────────────────
 *
 *   All sync operations are gated on [UserPreferences.cloudSyncEnabled].
 *
 * ── OFFLINE ───────────────────────────────────────────────────────────────
 *
 *   Firestore SDK queues writes internally during offline periods.
 *   Memory sync additionally tracks [lastMemorySyncMs] for incremental
 *   uploads — only memories newer than the last push are re-uploaded.
 */
class CloudSyncCoordinator(
    private val profileRepo: UserProfileRepository,
    private val deletionGate: AccountDeletionGate,
) : AccountDeletionSyncBarrier {

    private val TAG   = "CloudSyncCoordinator"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operationMutex = Mutex()
    private val auth  = FirebaseAuth.getInstance()

    private val db: FirebaseFirestore? = runCatching {
        FirebaseFirestore.getInstance()
    }.getOrNull()

    enum class SyncStatus { IDLE, SYNCING, SUCCESS, FAILED, DISABLED }

    /** Result returned to WorkManager so a swallowed backend failure cannot be reported as success. */
    enum class SyncResult { SUCCESS, SKIPPED, FAILED }

    private val _syncStatus = MutableStateFlow(SyncStatus.IDLE)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _lastSyncMs = MutableStateFlow(0L)
    val lastSyncMs: StateFlow<Long> = _lastSyncMs.asStateFlow()

    init {
        observeRemote()
        scope.launch {
            profileRepo.profile.collect { prefs ->
                if (prefs.cloudSyncEnabled) {
                    push(prefs)
                }
            }
        }
    }

    /**
     * Push the current local profile to Firestore.
     * No-op if sync is disabled, user is signed out, or Firestore unavailable.
     */
    suspend fun push(prefs: UserPreferences = profileRepo.current): SyncResult {
        if (deletionGate.isBlocked) return SyncResult.SKIPPED
        if (!prefs.cloudSyncEnabled) {
            _syncStatus.value = SyncStatus.DISABLED
            return SyncResult.SKIPPED
        }
        val uid = auth.currentUser?.uid ?: return SyncResult.SKIPPED
        val db  = db ?: return SyncResult.SKIPPED

        _syncStatus.value = SyncStatus.SYNCING

        return runCatching {
            val logicalOperationId = CloudSyncOperationId.profile(uid, prefs.lastUpdatedAtMs)
            val marker = operationMarker(db, uid, logicalOperationId)
            if (marker.get().await().exists()) {
                _lastSyncMs.value = System.currentTimeMillis()
                _syncStatus.value = SyncStatus.SUCCESS
                return@runCatching SyncResult.SUCCESS
            }
            val doc = prefsToDocument(prefs)
            db.collection("users").document(uid)
                .collection("profile").document("preferences")
                .set(doc, SetOptions.merge())
                .await()

            db.collection("users").document(uid)
                .collection("sync_meta").document("device")
                .set(mapOf(
                    "lastSyncMs" to System.currentTimeMillis(),
                    "appVersion" to "1.0",
                    "logicalOperationId" to logicalOperationId,
                ), SetOptions.merge())
                .await()
            check(commitAndVerifyMarker(marker, logicalOperationId, "profile")) {
                "profile operation acknowledgement could not be verified"
            }

            _lastSyncMs.value = System.currentTimeMillis()
            _syncStatus.value = SyncStatus.SUCCESS
            LoggingService.info(TAG, "AIRI CLOUD_SYNC_PUSH_OK uid=${uid.take(8)}…")
            SyncResult.SUCCESS
        }.onFailure { e ->
            _syncStatus.value = SyncStatus.FAILED
            LoggingService.warn(TAG, "AIRI CLOUD_SYNC_PUSH_FAILED type=${e.javaClass.simpleName}")
        }.getOrElse { SyncResult.FAILED }
    }

    /**
     * Pull remote profile and merge into local.
     */
    suspend fun pull(): SyncResult {
        if (deletionGate.isBlocked) return SyncResult.SKIPPED
        val prefs = profileRepo.current
        if (!prefs.cloudSyncEnabled) return SyncResult.SKIPPED
        val uid = auth.currentUser?.uid ?: return SyncResult.SKIPPED
        val db  = db ?: return SyncResult.SKIPPED

        _syncStatus.value = SyncStatus.SYNCING

        return runCatching {
            val snap = db.collection("users").document(uid)
                .collection("profile").document("preferences")
                .get().await()

            if (!snap.exists()) {
                _syncStatus.value = SyncStatus.SUCCESS
                return@runCatching SyncResult.SUCCESS
            }

            val remote = documentToPrefs(snap.data ?: emptyMap(), prefs)
            profileRepo.merge(remote)
            _lastSyncMs.value = System.currentTimeMillis()
            _syncStatus.value  = SyncStatus.SUCCESS
            LoggingService.info(TAG, "AIRI CLOUD_SYNC_PULL_OK uid=${uid.take(8)}…")
            SyncResult.SUCCESS
        }.onFailure { e ->
            _syncStatus.value = SyncStatus.FAILED
            LoggingService.warn(TAG, "AIRI CLOUD_SYNC_PULL_FAILED type=${e.javaClass.simpleName}")
        }.getOrElse { SyncResult.FAILED }
    }

    // ── Memory Sync: opt-in, durable outbox, idempotent tombstones ─────────

    /**
     * Uploads durable-memory mutations in bounded Firestore batches. The local
     * outbox is acknowledged only after commit succeeds, so offline/restarted
     * workers retry safely. Episodic chat rows never enter this path.
     */
    suspend fun pushMemories(memoryManager: MemoryManager): SyncResult {
        if (deletionGate.isBlocked) return SyncResult.SKIPPED
        val prefs = profileRepo.current
        if (!prefs.cloudSyncEnabled || !prefs.enableLongTermMemory) return SyncResult.SKIPPED
        val uid = auth.currentUser?.uid ?: return SyncResult.SKIPPED
        val firestore = db ?: return SyncResult.SKIPPED
        _syncStatus.value = SyncStatus.SYNCING
        return runCatching {
            var total = 0
            while (true) {
                val pending = memoryManager.pendingSyncMutations(MAX_MEMORY_BATCH)
                if (pending.isEmpty()) break
                val logicalOperationId = CloudSyncOperationId.memoryBatch(uid, pending)
                val marker = operationMarker(firestore, uid, logicalOperationId)
                val markerAlreadyApplied = marker.get().await().exists()
                var maxUpdated = 0L
                if (!markerAlreadyApplied) {
                    val batch = firestore.batch()
                    pending.forEach { mutation ->
                        val ref = firestore.collection("users").document(uid)
                            .collection("memory").document(mutation.memoryId.toString())
                        val memory = memoryManager.getMemoryForSync(mutation.memoryId)
                        val document = if (mutation.operation == "DELETE_TOMBSTONE" || memory == null) {
                            // Audit 8.6: SetOptions.merge() would otherwise leave the old text in
                            // the cloud document; explicitly delete the content-bearing fields.
                            mapOf("memoryId" to mutation.memoryId, "deleted" to true,
                                "updatedAtMs" to mutation.updatedAtMs,
                                "content" to FieldValue.delete(),
                                "provenance" to FieldValue.delete())
                        } else {
                            maxUpdated = maxOf(maxUpdated, memory.updatedAtMs)
                            memoryToDocument(memory) + mapOf("deleted" to false)
                        }
                        batch.set(ref, document, SetOptions.merge())
                    }
                    batch.commit().await()
                    check(commitAndVerifyMarker(marker, logicalOperationId, "memory")) {
                        "memory operation acknowledgement could not be verified"
                    }
                }
                memoryManager.acknowledgeSyncMutations(pending.map { it.id })
                total += pending.size
                if (maxUpdated > 0L) _lastMemorySyncMs.value = maxUpdated
                LoggingService.info(TAG, "AIRI MEMORY_BATCH_COMMITTED operation=$logicalOperationId rows=${pending.size}")
            }
            firestore.collection("users").document(uid).collection("sync_meta").document("memory")
                .set(mapOf("cursorUpdatedAtMs" to _lastMemorySyncMs.value,
                    "lastSyncMs" to System.currentTimeMillis()), SetOptions.merge()).await()
            _syncStatus.value = SyncStatus.SUCCESS
            LoggingService.info(TAG, "AIRI MEMORY_PUSH_OK uid=${uid.take(8)}… rows=$total")
            SyncResult.SUCCESS
        }.onFailure { e ->
            _syncStatus.value = SyncStatus.FAILED
            LoggingService.warn(TAG, "AIRI MEMORY_PUSH_FAILED type=${e.javaClass.simpleName}")
        }.getOrElse { SyncResult.FAILED }
    }

    /** Pulls owner-scoped memory documents and applies last-write-wins locally. */
    suspend fun pullMemories(memoryManager: MemoryManager): SyncResult {
        if (deletionGate.isBlocked) return SyncResult.SKIPPED
        val prefs = profileRepo.current
        if (!prefs.cloudSyncEnabled || !prefs.enableLongTermMemory) return SyncResult.SKIPPED
        val uid = auth.currentUser?.uid ?: return SyncResult.SKIPPED
        val firestore = db ?: return SyncResult.SKIPPED
        _syncStatus.value = SyncStatus.SYNCING
        return runCatching {
            val snap = firestore.collection("users").document(uid).collection("memory")
                .limit(MAX_MEMORY_PULL.toLong()).get().await()
            var restored = 0
            snap.documents.forEach { document ->
                val data = document.data ?: return@forEach
                val memoryId = (data["memoryId"] as? Long)
                    ?: document.id.toLongOrNull() ?: return@forEach
                if (data["deleted"] == true) {
                    memoryManager.removeSyncedMemory(
                        memoryId = memoryId,
                        remoteUpdatedAtMs = (data["updatedAtMs"] as? Long) ?: 0L,
                    )
                } else {
                    documentToMemory(data)?.let {
                        memoryManager.restoreSyncedMemory(it)
                        restored++
                    }
                }
            }
            firestore.collection("users").document(uid).collection("sync_meta").document("memory")
                .get().await().getLong("cursorUpdatedAtMs")?.let { _lastMemorySyncMs.value = it }
            _syncStatus.value = SyncStatus.SUCCESS
            LoggingService.info(TAG, "AIRI MEMORY_PULL_OK uid=${uid.take(8)}… restored=$restored total=${snap.size()}")
            SyncResult.SUCCESS
        }.onFailure { e ->
            _syncStatus.value = SyncStatus.FAILED
            LoggingService.warn(TAG, "AIRI MEMORY_PULL_FAILED type=${e.javaClass.simpleName}")
        }.getOrElse { SyncResult.FAILED }
    }

    /**
     * Pushes content-free durable task progress metadata when the user has
     * explicitly opted in to continuity. This is a state handoff signal, not
     * a remote execution protocol: task input, result, checkpoints, approvals,
     * diagnostics, timeline text, artifacts, and secrets are never uploaded.
     */
    suspend fun pushTaskContinuity(taskManager: DurableTaskManager): SyncResult {
        if (deletionGate.isBlocked) return SyncResult.SKIPPED
        val prefs = profileRepo.current
        if (!prefs.cloudSyncEnabled || !prefs.taskContinuitySyncEnabled) return SyncResult.SKIPPED
        val uid = auth.currentUser?.uid ?: return SyncResult.SKIPPED
        val db = db ?: return SyncResult.SKIPPED
        val snapshots = taskManager.continuitySnapshots()
        if (snapshots.isEmpty()) return SyncResult.SKIPPED

        _syncStatus.value = SyncStatus.SYNCING
        return runCatching {
            val batch = db.batch()
            val logicalOperationId = CloudSyncOperationId.taskContinuity(
                uid,
                snapshots.map { "${it.taskId}:${it.updatedAtMs}:${it.status.name}" },
            )
            val marker = operationMarker(db, uid, logicalOperationId)
            if (marker.get().await().exists()) {
                _syncStatus.value = SyncStatus.SUCCESS
                return@runCatching SyncResult.SUCCESS
            }
            snapshots.forEach { snapshot ->
                batch.set(
                    db.collection("users").document(uid)
                        .collection("task_continuity").document(snapshot.taskId),
                    continuityToDocument(snapshot),
                    SetOptions.merge()
                )
            }
            batch.commit().await()
            check(commitAndVerifyMarker(marker, logicalOperationId, "task_continuity")) {
                "task continuity operation acknowledgement could not be verified"
            }
            _syncStatus.value = SyncStatus.SUCCESS
            LoggingService.info(TAG, "AIRI TASK_CONTINUITY_PUSH_OK operation=$logicalOperationId count=${snapshots.size}")
            SyncResult.SUCCESS
        }.onFailure { error ->
            _syncStatus.value = SyncStatus.FAILED
            LoggingService.warn(TAG, "AIRI TASK_CONTINUITY_PUSH_FAILED type=${error.javaClass.simpleName}")
        }.getOrElse { SyncResult.FAILED }
    }

    /**
     * Pulls newer content-free progress snapshots for tasks already known on
     * this device. Unknown tasks are deliberately ignored: continuity sync
     * cannot materialise a task without its local user-approved specification.
     */
    suspend fun pullTaskContinuity(taskManager: DurableTaskManager): SyncResult {
        if (deletionGate.isBlocked) return SyncResult.SKIPPED
        val prefs = profileRepo.current
        if (!prefs.cloudSyncEnabled || !prefs.taskContinuitySyncEnabled) return SyncResult.SKIPPED
        val uid = auth.currentUser?.uid ?: return SyncResult.SKIPPED
        val db = db ?: return SyncResult.SKIPPED

        _syncStatus.value = SyncStatus.SYNCING
        return runCatching {
            val documents = db.collection("users").document(uid)
                .collection("task_continuity")
                .limit(MAX_TASK_CONTINUITY_PULL.toLong())
                .get()
                .await()
            var merged = 0
            var ignored = 0
            documents.forEach { document ->
                val snapshot = documentToContinuity(document.data ?: return@forEach)
                when (snapshot?.let(taskManager::mergeContinuitySnapshot)) {
                    is ContinuityMergeResult.Merged -> merged++
                    else -> ignored++
                }
            }
            _syncStatus.value = SyncStatus.SUCCESS
            LoggingService.info(TAG, "AIRI TASK_CONTINUITY_PULL_OK merged=$merged ignored=$ignored")
            SyncResult.SUCCESS
        }.onFailure { error ->
            _syncStatus.value = SyncStatus.FAILED
            LoggingService.warn(TAG, "AIRI TASK_CONTINUITY_PULL_FAILED type=${error.javaClass.simpleName}")
        }.getOrElse { SyncResult.FAILED }
    }

    override val isBlocked: Boolean
        get() = deletionGate.isBlocked

    /** Set the durable local fence before cancelling work; no new sync call may pass it. */
    override suspend fun beginAndQuiesce() {
        deletionGate.begin()
        scope.cancel()
        db?.disableNetwork()?.await()
    }

    /** Keep the fence and clear Firestore's local queue after server confirmation. */
    override suspend fun finalizeRemoteDeletion() {
        db?.disableNetwork()?.await()
        runCatching { db?.terminate()?.await() }
        runCatching { db?.clearPersistence()?.await() }
        deletionGate.markRemoteConfirmed()
    }

    override fun markCompleted() {
        deletionGate.markCompleted()
    }

    private fun continuityToDocument(snapshot: TaskContinuitySnapshot): Map<String, Any?> = mapOf(
        "schemaVersion" to snapshot.schemaVersion,
        "taskId" to snapshot.taskId,
        "projectId" to snapshot.projectId,
        "status" to snapshot.status.name,
        "updatedAtMs" to snapshot.updatedAtMs,
        "currentRunId" to snapshot.currentRunId,
        "currentStepId" to snapshot.currentStepId,
        "progressPercent" to snapshot.progressPercent,
        "plan" to snapshot.plan.map { step ->
            mapOf(
                "id" to step.id,
                "status" to step.status.name,
                "startedAtMs" to step.startedAtMs,
                "completedAtMs" to step.completedAtMs
            )
        }
    )

    @Suppress("UNCHECKED_CAST")
    private fun documentToContinuity(document: Map<String, Any?>): TaskContinuitySnapshot? {
        val taskId = document["taskId"] as? String ?: return null
        val status = runCatching {
            DurableTaskStatus.valueOf(document["status"] as? String ?: return null)
        }.getOrNull() ?: return null
        val updatedAtMs = document["updatedAtMs"] as? Long ?: return null
        val rawPlan = document["plan"] as? List<Map<String, Any?>> ?: emptyList()
        val plan = rawPlan.mapNotNull { rawStep ->
            val id = rawStep["id"] as? String ?: return@mapNotNull null
            val stepStatus = runCatching {
                TaskStepStatus.valueOf(rawStep["status"] as? String ?: return@mapNotNull null)
            }.getOrNull() ?: return@mapNotNull null
            TaskContinuitySnapshot.StepState(
                id = id,
                status = stepStatus,
                startedAtMs = rawStep["startedAtMs"] as? Long ?: -1L,
                completedAtMs = rawStep["completedAtMs"] as? Long ?: -1L
            )
        }
        return TaskContinuitySnapshot(
            schemaVersion = (document["schemaVersion"] as? Long)?.toInt() ?: 0,
            taskId = taskId,
            projectId = document["projectId"] as? String,
            status = status,
            updatedAtMs = updatedAtMs,
            currentRunId = document["currentRunId"] as? String,
            currentStepId = document["currentStepId"] as? String,
            progressPercent = (document["progressPercent"] as? Long)?.toInt() ?: -1,
            executionNode = null,
            plan = plan
        )
    }

    private val _lastMemorySyncMs = MutableStateFlow(0L)
    val lastMemorySyncMs: StateFlow<Long> = _lastMemorySyncMs.asStateFlow()

    /**
     * Durable operation ledger. A marker is written only after the data write
     * succeeds and is read back before local state is acknowledged. If the
     * process dies between those steps, the next attempt can reconcile safely.
     */
    private fun operationMarker(
        firestore: FirebaseFirestore,
        uid: String,
        operationId: String,
    ) = firestore.collection("users").document(uid)
        .collection("sync_meta").document("operations")
        .collection("entries").document(markerKey(operationId))

    private fun markerKey(operationId: String): String = MessageDigest
        .getInstance("SHA-256")
        .digest(operationId.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    private suspend fun commitAndVerifyMarker(
        marker: com.google.firebase.firestore.DocumentReference,
        operationId: String,
        kind: String,
    ): Boolean {
        marker.set(
            mapOf(
                "operationId" to operationId,
                "kind" to kind,
                "committedAtMs" to System.currentTimeMillis(),
            ),
            SetOptions.merge(),
        ).await()
        val snapshot = marker.get().await()
        return snapshot.exists() && snapshot.getString("operationId") == operationId
    }

    private fun memoryToDocument(msg: ChatMessage): Map<String, Any?> = mapOf(
        "memoryId"     to msg.id,
        "role"         to msg.role,
        "content"      to msg.content.take(MAX_MEMORY_CONTENT_CHARS),
        "emotionState" to msg.emotionState,
        "sessionId"    to msg.sessionId,
        "timestamp"    to msg.timestamp,
        "isMemory"     to true,
        "projectId"    to msg.projectId,
        "memorySource" to msg.memorySource,
        "provenance"   to msg.provenance.take(500),
        "confidence"   to msg.confidence,
        "importance"   to msg.importance,
        "memoryScope"  to msg.memoryScope,
        "privacyLevel" to msg.privacyLevel,
        "expiresAtMs"  to msg.expiresAtMs,
        "updatedAtMs"  to msg.updatedAtMs
    )

    private fun documentToMemory(doc: Map<String, Any?>): ChatMessage? {
        val role    = (doc["role"]    as? String) ?: return null
        val content = (doc["content"] as? String) ?: return null
        return ChatMessage(
            id           = (doc["memoryId"] as? Long) ?: (doc["id"] as? Long) ?: 0L,
            role         = role,
            content      = content,
            emotionState = doc["emotionState"] as? String,
            sessionId    = (doc["sessionId"] as? String) ?: "",
            timestamp    = (doc["timestamp"]    as? Long) ?: 0L,
            isMemory     = true,
            projectId    = (doc["projectId"] as? String).orEmpty(),
            memorySource = (doc["memorySource"] as? String) ?: "SYNCED_MEMORY",
            provenance   = (doc["provenance"] as? String).orEmpty(),
            confidence   = (doc["confidence"] as? Double)?.toFloat() ?: 0f,
            importance   = (doc["importance"] as? Long)?.toInt() ?: 0,
            memoryScope  = (doc["memoryScope"] as? String) ?: "SESSION",
            privacyLevel = (doc["privacyLevel"] as? Long)?.toInt() ?: 1,
            expiresAtMs  = (doc["expiresAtMs"] as? Long) ?: -1L,
            updatedAtMs  = (doc["updatedAtMs"] as? Long) ?: ((doc["timestamp"] as? Long) ?: 0L)
        )
    }

    private companion object {
        const val MAX_MEMORY_BATCH         = 100   // rows per push call
        const val MAX_MEMORY_PULL          = 500   // rows per pull call
        const val MAX_MEMORY_CONTENT_CHARS = 2_000 // hard cap per memory row
        const val MAX_TASK_CONTINUITY_PULL  = 250
    }

    private fun observeRemote() {
        auth.addAuthStateListener { fa ->
            val uid = fa.currentUser?.uid ?: return@addAuthStateListener
            val db  = db ?: return@addAuthStateListener
            if (!profileRepo.current.cloudSyncEnabled) return@addAuthStateListener

            db.collection("users").document(uid)
                .collection("profile").document("preferences")
                .addSnapshotListener { snap, error ->
                    if (deletionGate.isBlocked || error != null || snap == null || !snap.exists()) return@addSnapshotListener
                    scope.launch {
                        val remote = documentToPrefs(snap.data ?: emptyMap(), profileRepo.current)
                        profileRepo.merge(remote)
                        LoggingService.info(TAG, "AIRI CLOUD_SYNC_REMOTE_UPDATE")
                    }
                }
        }
    }

    private fun prefsToDocument(p: UserPreferences): Map<String, Any?> = mapOf(
        "displayName"           to p.displayName,
        "username"              to p.username,
        "avatarUrl"             to p.avatarUrl,
        "preferredLanguage"     to p.preferredLanguage,
        "airiPersonaName"       to p.airiPersonaName,
        "airiPersonaTone"       to p.airiPersonaTone.name,
        "airiResponseLength"    to p.airiResponseLength.name,
        "airiCreativityLevel"   to p.airiCreativityLevel,
        "preferredRemoteProvider" to p.preferredRemoteProvider,
        "preferLocalModel"      to p.preferLocalModel,
        "enableEpisodicMemory"  to p.enableEpisodicMemory,
        "enableSemanticMemory"  to p.enableSemanticMemory,
        "enableLongTermMemory"  to p.enableLongTermMemory,
        "memoryRetentionDays"   to p.memoryRetentionDays,
        "analyticsOptIn"        to p.analyticsOptIn,
        "crashReportingOptIn"   to p.crashReportingOptIn,
        "sendAgentTelemetry"    to p.sendAgentTelemetry,
        "cloudSyncEnabled"      to p.cloudSyncEnabled,
        "taskContinuitySyncEnabled" to p.taskContinuitySyncEnabled,
        "darkMode"              to p.darkMode.name,
        "lastUpdatedAtMs"       to p.lastUpdatedAtMs
    )

    private fun documentToPrefs(doc: Map<String, Any?>, base: UserPreferences): UserPreferences {
        fun str(key: String, default: String) = (doc[key] as? String)?.ifBlank { default } ?: default
        fun bool(key: String, default: Boolean) = (doc[key] as? Boolean) ?: default
        fun int(key: String, default: Int) = (doc[key] as? Long)?.toInt() ?: default
        fun float(key: String, default: Float) = (doc[key] as? Double)?.toFloat() ?: default

        return base.copy(
            displayName              = str("displayName", base.displayName),
            username                 = str("username", base.username),
            avatarUrl                = str("avatarUrl", base.avatarUrl),
            preferredLanguage        = LanguageSelectionPolicy.sanitize(
                str("preferredLanguage", base.preferredLanguage)
            ),
            airiPersonaName          = str("airiPersonaName", base.airiPersonaName),
            airiPersonaTone          = runCatching { UserPreferences.Tone.valueOf(str("airiPersonaTone", base.airiPersonaTone.name)) }.getOrDefault(base.airiPersonaTone),
            airiResponseLength       = runCatching { UserPreferences.Length.valueOf(str("airiResponseLength", base.airiResponseLength.name)) }.getOrDefault(base.airiResponseLength),
            airiCreativityLevel      = float("airiCreativityLevel", base.airiCreativityLevel),
            preferredRemoteProvider  = str("preferredRemoteProvider", base.preferredRemoteProvider),
            preferLocalModel         = bool("preferLocalModel", base.preferLocalModel),
            enableEpisodicMemory     = bool("enableEpisodicMemory", base.enableEpisodicMemory),
            enableSemanticMemory     = bool("enableSemanticMemory", base.enableSemanticMemory),
            enableLongTermMemory     = bool("enableLongTermMemory", base.enableLongTermMemory),
            memoryRetentionDays      = int("memoryRetentionDays", base.memoryRetentionDays),
            analyticsOptIn           = bool("analyticsOptIn", base.analyticsOptIn),
            crashReportingOptIn      = bool("crashReportingOptIn", base.crashReportingOptIn),
            sendAgentTelemetry       = bool("sendAgentTelemetry", base.sendAgentTelemetry),
            cloudSyncEnabled         = bool("cloudSyncEnabled", base.cloudSyncEnabled),
            taskContinuitySyncEnabled = bool("taskContinuitySyncEnabled", base.taskContinuitySyncEnabled),
            darkMode                 = runCatching { UserPreferences.DarkMode.valueOf(str("darkMode", base.darkMode.name)) }.getOrDefault(base.darkMode),
            lastUpdatedAtMs          = (doc["lastUpdatedAtMs"] as? Long) ?: base.lastUpdatedAtMs
        )
    }
}

// Extension: — placeholder until full conversation sync schema is approved
// These are called by CloudSyncWorker but default to no-op in current build.
// Actual implementation requires Firestore security rules + privacy review.
