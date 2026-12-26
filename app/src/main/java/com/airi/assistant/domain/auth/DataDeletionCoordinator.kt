package com.airi.assistant.domain.auth

import android.content.Context
import android.util.Log
import androidx.work.WorkManager
import com.airi.assistant.auth.SecureStorage
import com.airi.assistant.memory.entity.AuditLogEntity
import com.airi.assistant.memory.repository.AuditRepository
import com.airi.assistant.memory.repository.StorageRepository
import com.airi.assistant.settings.PreferenceCoordinator
import com.airi.assistant.workspace.ArtifactManager
import com.airi.assistant.workspace.ProjectFileManager
import com.airi.assistant.knowledge.ProjectKnowledgeManager
import com.airi.assistant.connector.ConnectorAccessProfileStore
import com.airi.assistant.ai.agent.trace.AgentTraceManager
import com.airi.assistant.core.ExecutionTraceArchive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import kotlin.coroutines.resume

/**
 * DataDeletionCoordinator — orchestrates the full GDPR account-deletion workflow.
 *
 * ── Why a dedicated coordinator? ──────────────────────────────────────────────
 * Account deletion touches seven distinct data stores across two layers
 * (server-side and local). Without a coordinator:
 *   - UI code (PrivacyDataSettingsScreen) would accumulate deletion knowledge
 *     across every subsystem — a violation of single-responsibility.
 *   - Partial failures would leave the device in an undefined state with no
 *     clear owner for recovery.
 *   - New data stores added in the future require changes only here, not in
 *     every UI surface that can trigger deletion.
 *
 * ── Execution order ───────────────────────────────────────────────────────────
 *
 *   Step 1: STOP_BACKGROUND_WORK
 *     Cancel all WorkManager jobs BEFORE any deletion so no running worker can
 *     re-write data being wiped.
 *
 *   Step 2: REMOTE_DATA_WIPE  [terminal on failure]
 *     A trusted backend removes cloud data owned by the authenticated account.
 *     If no trusted deletion path confirms completion, Firebase Auth and local
 *     data remain intact so the product never reports a partial account deletion.
 *
 *   Step 3: FIREBASE_ACCOUNT_DELETION  [terminal on failure]
 *     Server-side token revocation and account removal via Firebase Auth.
 *     If this step fails, execution is aborted and NO local data is touched.
 *
 *   Step 4: ROOM_DATA_WIPE
 *     All 9 Room tables wiped in a single atomic Room transaction:
 *       episodic_memory, chat_sessions, message_embedding, context_cache,
 *       usage_stats, behavior_stats, audit_log, workspace_artifact.
 *
 *   Step 5: FILESYSTEM_WIPE
 *     - Artifact files under <filesDir>/workspace/artifacts/ (in-memory map
 *       cleared; disk directory deleted recursively).
 *     - Accepted attachment payloads and account-scoped profile photos under
 *       <filesDir>/attachments/ and <filesDir>/profile/.
 *     - Pending composer attachment cache under cacheDir/chat_attachments/.
 *     - Multimodal projection model cache cacheDir/mmproj_active.gguf.
 *
 *   Step 6: CREDENTIAL_WIPE
 *     All entries in EncryptedSharedPreferences cleared atomically via
 *     SecureStorage.clearAll(). Covers OAuth tokens (GitHub, Telegram, Google),
 *     LLM provider API keys, device fingerprint, install UUID, and all
 *     integration PATs (Notion, etc.).
 *
 *   Step 7: PREFERENCE_RESET
 *     PreferenceCoordinator.resetAllToDefaults() covers execution mode, voice,
 *     and theme stores. Additionally, every SharedPreferences file in the app's
 *     data directory is deleted — this covers agent learning state, adaptation
 *     state, reinforcement memory, UI memory, snapshot store, onboarding state,
 *     experiment flags, and any future stores not yet registered with
 *     PreferenceCoordinator. Safe to do after account deletion: all stores are
 *     re-initialised to factory defaults on the next cold start.
 *
 *   Step 8: CACHE_WIPE
 *     system cacheDir deleted recursively, then recreated as an empty directory
 *     (the OS expects cacheDir to exist; deletion alone may cause crashes on
 *     some devices).
 *
 *   Step 9: LOCAL_SIGN_OUT
 *     Clears the in-process Firebase credential state. This is done last so
 *     the audit repository remains writable throughout steps 3–7.
 *
 * ── Idempotency ───────────────────────────────────────────────────────────────
 * All local cleanup steps are idempotent: deleteAll() on an empty Room table,
 * and deleteRecursively() on a nonexistent directory, are both safe no-ops.
 * The coordinator can be re-invoked after a PartialSuccess without risk.
 *
 * ── Failure handling ──────────────────────────────────────────────────────────
 * Remote data deletion and Firebase Auth deletion are terminal. Local cleanup
 * steps are best-effort: each [Throwable] is captured in
 * [DeletionResult.PartialSuccess.failures] and logged to the audit
 * repository, but execution continues so the maximum amount of data is removed
 * even if a single step encounters an unexpected error.
 *
 * ── Architecture constraint ───────────────────────────────────────────────────
 * [StorageRepository] holds no [Context] reference by design. This coordinator
 * owns all Context-dependent operations (WorkManager, filesystem, SharedPrefs
 * enumeration) while repositories remain pure Room facades. No new Context
 * dependency is introduced into any repository.
 */
class DataDeletionCoordinator(
    private val context:               Context,
    private val authService:           AuthService,
    private val storageRepository:     StorageRepository,
    private val artifactManager:       ArtifactManager,
    private val projectFileManager:    ProjectFileManager,
    private val projectKnowledgeManager: ProjectKnowledgeManager,
    private val preferenceCoordinator: PreferenceCoordinator,
    private val secureStorage:         SecureStorage,
    private val auditRepository:       AuditRepository,
    private val remoteAccountDataDeletion: RemoteAccountDataDeletion = UnavailableRemoteAccountDataDeletion,
    private val connectorAccessProfileStore: ConnectorAccessProfileStore? = null,
    private val syncBarrier: AccountDeletionSyncBarrier = NoopAccountDeletionSyncBarrier,
    private val deletionGate: AccountDeletionGate? = null,
) {

    enum class DeletionPhase { IDLE, RUNNING, WAITING_FOR_NETWORK, REAUTH_REQUIRED, PARTIAL_FAILURE, COMPLETED }

    data class DeletionProgress(
        val phase: DeletionPhase = DeletionPhase.IDLE,
        val completed: Set<Step> = emptySet(),
        val active: Step? = null,
        val message: String? = null,
    )

    private val _progress = MutableStateFlow(DeletionProgress())
    val progress: StateFlow<DeletionProgress> = _progress.asStateFlow()

    // ── Public result type ────────────────────────────────────────────────────

    sealed class DeletionResult {

        /** All deletion steps completed without error. */
        object Success : DeletionResult()

        /**
         * Remote data could not be deleted, so Firebase Auth and local stores
         * were intentionally left untouched.
         */
        data class RemoteDataDeletionUnavailable(val message: String) : DeletionResult()

        /**
         * The configured remote deletion service rejected or failed the request.
         * Firebase Auth and local stores remain intact for a safe retry.
         */
        data class RemoteDataDeletionFailed(val message: String) : DeletionResult()

        /**
         * Firebase account deletion failed before any local data was touched.
         *
         * The account still exists on the server. Callers should prompt
         * re-authentication if [requiresReauth] is true (Firebase returns a
         * FirebaseAuthRecentLoginRequiredException in this case).
         */
        data class FirebaseAuthFailed(
            val message:       String,
            val requiresReauth: Boolean = false
        ) : DeletionResult()

        /**
         * Firebase deletion succeeded, but one or more local-cleanup steps
         * failed. The account is gone server-side; some local data may remain.
         *
         * Callers should surface this to the user and suggest reinstalling the
         * app or retrying. The coordinator is idempotent — a retry is safe.
         */
        data class PartialSuccess(
            val completedSteps: List<Step>,
            val failures:       List<StepFailure>
        ) : DeletionResult()
    }

    /** Ordered enumeration of each deletion step. */
    enum class Step {
        STOP_BACKGROUND_WORK,
        REMOTE_DATA_WIPE,
        FIREBASE_ACCOUNT_DELETION,
        ROOM_DATA_WIPE,
        FILESYSTEM_WIPE,
        CREDENTIAL_WIPE,
        PREFERENCE_RESET,
        CACHE_WIPE,
        LOCAL_SIGN_OUT
    }

    /** A record of which step failed and why. */
    data class StepFailure(val step: Step, val cause: Throwable)

    // ── Public entry point ────────────────────────────────────────────────────

    /**
     * Execute the full account-deletion workflow.
     *
     * Must be called from a coroutine. IO-bound steps dispatch to
     * [Dispatchers.IO] internally; callers may invoke from any dispatcher.
     *
     * @return [DeletionResult] describing the outcome. The caller is
     *   responsible for navigating to the login screen on [DeletionResult.Success]
     *   or [DeletionResult.PartialSuccess], and for prompting the user on
     *   [DeletionResult.FirebaseAuthFailed].
     */
    suspend fun deleteAccount(): DeletionResult {
        val failures  = mutableListOf<StepFailure>()
        val completed = mutableListOf<Step>()

        _progress.value = DeletionProgress(DeletionPhase.RUNNING)

        Log.i(TAG, "AIRI GDPR_DELETE_INITIATED")
        auditRepository.log("GDPR", "GDPR_DELETE_INITIATED", AuditLogEntity.Level.WARN)

        // Set the persistent fence before cancelling WorkManager. This closes the
        // restart/race window in which profile or memory sync could enqueue a write.
        try {
            syncBarrier.beginAndQuiesce()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _progress.value = DeletionProgress(DeletionPhase.PARTIAL_FAILURE, message = "Synchronization could not be stopped safely.")
            auditRepository.error("GDPR", "GDPR_DELETE_SYNC_QUIESCE_FAILED type=${e.javaClass.simpleName}")
            return DeletionResult.RemoteDataDeletionFailed("Synchronization could not be stopped safely. Try again.")
        }

        // ── Step 1: Stop background workers ──────────────────────────────────
        // Must be first — prevents any running WorkManager worker from writing
        // new data into the stores we are about to wipe.
        runStep(Step.STOP_BACKGROUND_WORK, failures, completed) {
            WorkManager.getInstance(context.applicationContext).cancelAllWork()
        }

        // ── Step 2: Remote data deletion — TERMINAL ───────────────────────────
        // Firebase Auth is not removed until a trusted backend confirms that all
        // cloud data owned by this account has been removed.
        val ownerId = authService.currentUserId
            ?: return DeletionResult.FirebaseAuthFailed("Sign in is required before deleting an account.")
        val remoteResult = try {
            remoteAccountDataDeletion.deleteOwnedData(ownerId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { auditRepository.error("GDPR", "GDPR_DELETE_REMOTE_DATA_EXCEPTION type=${e.javaClass.simpleName}") }
            return DeletionResult.RemoteDataDeletionFailed("Remote account data deletion failed before completion.")
        }
        when (remoteResult) {
            RemoteAccountDataDeletionResult.Deleted -> {
                completed += Step.REMOTE_DATA_WIPE
                try {
                    syncBarrier.finalizeRemoteDeletion()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    auditRepository.error("GDPR", "GDPR_DELETE_FIRESTORE_FINALIZE_FAILED type=${e.javaClass.simpleName}")
                    return DeletionResult.RemoteDataDeletionFailed("Cloud deletion was confirmed, but local sync could not be sealed safely.")
                }
                auditRepository.log("GDPR", "GDPR_DELETE_REMOTE_DATA_SUCCESS", AuditLogEntity.Level.WARN)
            }
            is RemoteAccountDataDeletionResult.Unavailable -> {
                _progress.value = DeletionProgress(DeletionPhase.WAITING_FOR_NETWORK, completed.toSet(), message = remoteResult.message)
                auditRepository.warn("GDPR", "GDPR_DELETE_REMOTE_DATA_UNAVAILABLE")
                return DeletionResult.RemoteDataDeletionUnavailable(remoteResult.message)
            }
            is RemoteAccountDataDeletionResult.Failed -> {
                _progress.value = DeletionProgress(DeletionPhase.PARTIAL_FAILURE, completed.toSet(), message = remoteResult.message)
                auditRepository.error("GDPR", "GDPR_DELETE_REMOTE_DATA_FAILED")
                return DeletionResult.RemoteDataDeletionFailed(remoteResult.message)
            }
        }

        // ── Step 3: Firebase account deletion — TERMINAL ──────────────────────
        // If Firebase fails we return immediately without touching local data.
        val authError = deleteFirebaseAccount()
        if (authError != null) {
            val needsReauth = authError.contains("requires recent", ignoreCase = true) ||
                              authError.contains("RecentLoginRequired",  ignoreCase = true)
            Log.w(TAG, "AIRI GDPR_DELETE_FIREBASE_FAILED requiresReauth=$needsReauth errorChars=${authError.length}")
            auditRepository.error("GDPR",
                "GDPR_DELETE_FIREBASE_FAILED requiresReauth=$needsReauth errorChars=${authError.length}")
            _progress.value = DeletionProgress(
                if (needsReauth) DeletionPhase.REAUTH_REQUIRED else DeletionPhase.PARTIAL_FAILURE,
                completed.toSet(),
                message = authError,
            )
            return DeletionResult.FirebaseAuthFailed(authError, needsReauth)
        }
        completed += Step.FIREBASE_ACCOUNT_DELETION
        Log.i(TAG, "AIRI GDPR_DELETE_FIREBASE_SUCCESS")
        auditRepository.log("GDPR", "GDPR_DELETE_FIREBASE_SUCCESS", AuditLogEntity.Level.WARN)

        // ── Remaining local cleanup: best-effort ───────────────────────────────
        // Each step is independent. A failure in one does not skip the others.

        // Step 3 — Room: all 9 tables in a single atomic transaction.
        runStep(Step.ROOM_DATA_WIPE, failures, completed) {
            storageRepository.deleteAllData()
        }

        // Step 4 — Filesystem:
        //   a) ArtifactManager clears its in-memory map and deletes the entire
        //      on-disk artifact directory. The Room metadata for workspace_artifact
        //      was already wiped in Step 3; this handles the disk layer only.
        //   b) Chat attachment cache written by ChatViewModel image-picker.
        //   c) Active multimodal projection model symlink / copy.
        runStep(Step.FILESYSTEM_WIPE, failures, completed) {
            withContext(Dispatchers.IO) {
                wipeTraceStores()
                artifactManager.deleteAll()
                projectFileManager.deleteAll()
                projectKnowledgeManager.deleteAll()
                SensitiveLocalFileCleaner(context.filesDir).clear()
                File(context.cacheDir, "chat_attachments").deleteRecursively()
                File(context.cacheDir, "mmproj_active.gguf").delete()
            }
        }

        // Step 5 — Credentials: atomically clears the entire
        // EncryptedSharedPreferences store via a single clear().apply() call.
        runStep(Step.CREDENTIAL_WIPE, failures, completed) {
            secureStorage.clearAll()
        }

        // Step 6 — Preferences:
        //   a) Resets execution-mode, voice, and theme stores via the coordinator.
        //   b) Deletes every SharedPreferences file in the app's data directory.
        //      This covers stores not managed by PreferenceCoordinator: agent
        //      learning state, adaptation records, reinforcement memory, UI memory,
        //      execution-graph snapshots, onboarding flags, experiment assignments,
        //      and any future stores not yet registered.
        runStep(Step.PREFERENCE_RESET, failures, completed) {
            preferenceCoordinator.resetAllToDefaults()
            connectorAccessProfileStore?.clear()
            withContext(Dispatchers.IO) {
                val sharedPrefsDir = File(
                    context.filesDir.parent ?: return@withContext,
                    "shared_prefs"
                )
                sharedPrefsDir.listFiles()?.forEach { it.delete() }
            }
        }

        // Step 7 — Cache: wipe the OS cache directory, then recreate it.
        // Some devices / Compose internals expect cacheDir to exist; plain
        // deleteRecursively() without mkdirs() can cause NPEs on cold start.
        runStep(Step.CACHE_WIPE, failures, completed) {
            withContext(Dispatchers.IO) {
                context.cacheDir.deleteRecursively()
                context.cacheDir.mkdirs()
            }
        }

        // Step 8 — Local sign-out: clear in-process Firebase state last so the
        // audit repository stays writable throughout steps 3–7.
        runStep(Step.LOCAL_SIGN_OUT, failures, completed) {
            com.airi.assistant.crash.FirebaseCrashReporter.clearUserData()   // P5
            authService.signOut()
        }

        return if (failures.isEmpty()) {
            syncBarrier.markCompleted()
            deletionGate?.markCompleted()
            _progress.value = DeletionProgress(DeletionPhase.COMPLETED, completed.toSet())
            Log.i(TAG, "AIRI GDPR_DELETE_SUCCESS steps=${completed.size}")
            auditRepository.log("GDPR", "GDPR_DELETE_SUCCESS steps=${completed.size}",
                AuditLogEntity.Level.WARN)
            DeletionResult.Success
        } else {
            val failedNames  = failures.joinToString { it.step.name }
            val successCount = completed.size
            Log.w(TAG, "AIRI GDPR_DELETE_PARTIAL succeeded=$successCount failed=${failures.size} steps=$failedNames")
            auditRepository.warn("GDPR",
                "GDPR_DELETE_PARTIAL succeeded=$successCount failed=${failures.size} failedSteps=$failedNames")
            _progress.value = DeletionProgress(DeletionPhase.PARTIAL_FAILURE, completed.toSet(), message = failedNames)
            DeletionResult.PartialSuccess(completed, failures)
        }
    }

    /**
     * Erases only device-owned AIRI data. It deliberately does not call the remote
     * account-data service or Firebase account deletion, so a user can recover
     * local privacy even while offline or when a remote deletion endpoint is absent.
     */
    suspend fun eraseLocalData(): DeletionResult {
        val failures = mutableListOf<StepFailure>()
        val completed = mutableListOf<Step>()
        auditRepository.log("GDPR", "LOCAL_DATA_ERASE_INITIATED", AuditLogEntity.Level.WARN)

        runStep(Step.STOP_BACKGROUND_WORK, failures, completed) {
            WorkManager.getInstance(context.applicationContext).cancelAllWork()
        }
        runStep(Step.ROOM_DATA_WIPE, failures, completed) { storageRepository.deleteAllData() }
        runStep(Step.FILESYSTEM_WIPE, failures, completed) {
            withContext(Dispatchers.IO) {
                wipeTraceStores()
                artifactManager.deleteAll()
                projectFileManager.deleteAll()
                projectKnowledgeManager.deleteAll()
                SensitiveLocalFileCleaner(context.filesDir).clear()
                File(context.cacheDir, "chat_attachments").deleteRecursively()
                File(context.cacheDir, "mmproj_active.gguf").delete()
            }
        }
        runStep(Step.CREDENTIAL_WIPE, failures, completed) { secureStorage.clearAll() }
        runStep(Step.PREFERENCE_RESET, failures, completed) {
            preferenceCoordinator.resetAllToDefaults()
            connectorAccessProfileStore?.clear()
            withContext(Dispatchers.IO) {
                val sharedPrefsDir = File(context.filesDir.parent ?: return@withContext, "shared_prefs")
                sharedPrefsDir.listFiles()?.forEach { it.delete() }
            }
        }
        runStep(Step.CACHE_WIPE, failures, completed) {
            withContext(Dispatchers.IO) {
                context.cacheDir.deleteRecursively()
                context.cacheDir.mkdirs()
            }
        }
        runStep(Step.LOCAL_SIGN_OUT, failures, completed) {
            com.airi.assistant.crash.FirebaseCrashReporter.clearUserData()   // P5
            authService.signOut()
        }

        return if (failures.isEmpty()) {
            auditRepository.log("GDPR", "LOCAL_DATA_ERASE_SUCCESS", AuditLogEntity.Level.WARN)
            DeletionResult.Success
        } else {
            auditRepository.warn("GDPR", "LOCAL_DATA_ERASE_PARTIAL failedSteps=${failures.joinToString { it.step.name }}")
            DeletionResult.PartialSuccess(completed, failures)
        }
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /**
     * Explicit, awaited wipe of every agent-trace store. The Room run store used to be cleared only through
     * a fire-and-forget callback whose failure was swallowed, so the coordinator could report success while
     * run history survived. Every failure here propagates and marks FILESYSTEM_WIPE as failed.
     */
    private suspend fun wipeTraceStores() {
        com.airi.assistant.computer.capture.ScreenCaptureService.shutdown()
        com.airi.assistant.core.LiveStepStore.clear()
        AgentTraceManager.instance.clearAllTraces()
        ExecutionTraceArchive.clear()
        // Derived Room read model (airi_agent_runs.db): awaited, not left to the removal callback.
        com.airi.assistant.data.run.AgentRunStore.clearIfReady()
        if (!com.airi.assistant.core.ExecutionAuditLog.wipeForAccountDeletion()) {
            throw java.io.IOException("Execution audit log could not be removed")
        }
    }

    /**
     * Bridge [AuthService.deleteAccount] (callback-based API) to a suspend
     * function via [suspendCancellableCoroutine].
     *
     * @return null on success; the error message string on failure.
     */
    private suspend fun deleteFirebaseAccount(): String? =
        suspendCancellableCoroutine { cont ->
            authService.deleteAccount { success, errorMsg ->
                if (cont.isActive) {
                    cont.resume(
                        if (success) null
                        else errorMsg ?: "Firebase account deletion failed"
                    )
                }
            }
        }

    /**
     * Execute [block] and record the outcome.
     *
     * On success: appends [step] to [completed] and logs at INFO.
     * On failure: appends a [StepFailure] to [failures], logs at ERROR with
     *   stack trace, and writes to the audit repository. Execution continues —
     *   the exception is never re-thrown.
     */
    private suspend fun runStep(
        step:      Step,
        failures:  MutableList<StepFailure>,
        completed: MutableList<Step>,
        block:     suspend () -> Unit
    ) {
        Log.d(TAG, "GDPR_STEP_START step=${step.name}")
        _progress.value = DeletionProgress(DeletionPhase.RUNNING, completed.toSet(), active = step)
        try {
            block()
            completed += step
            _progress.value = DeletionProgress(DeletionPhase.RUNNING, completed.toSet())
            Log.i(TAG, "GDPR_STEP_DONE step=${step.name}")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Exception) {
            failures += StepFailure(step, t)
            Log.e(TAG, "GDPR_STEP_FAILED step=${step.name} type=${t.javaClass.simpleName}")
            runCatching {
                auditRepository.error("GDPR", "GDPR_STEP_FAILED step=${step.name} type=${t.javaClass.simpleName}")
            }
        }
    }

    private companion object {
        const val TAG = "AIRI_DataDeletion"
    }
}
