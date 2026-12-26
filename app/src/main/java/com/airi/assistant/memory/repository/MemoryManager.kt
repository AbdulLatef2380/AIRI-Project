package com.airi.assistant.memory.repository

import android.content.Context
import androidx.room.withTransaction
import com.airi.assistant.ai.prompt.MemoryExtractor
import com.airi.assistant.ai.prompt.MemoryFactAdmissionPolicy
import com.airi.assistant.ai.prompt.MemoryStore
import com.airi.assistant.agent.memory.AgentMemoryDecision
import com.airi.core.memory.MemoryAdmissionPolicy
import com.airi.assistant.memory.AiriDatabase
import com.airi.assistant.memory.dao.ChatSessionSummary
import com.airi.assistant.memory.entity.MemorySyncMutationEntity
import com.airi.assistant.memory.embedding.EmbeddingService
import com.airi.assistant.memory.entity.ChatMessage
import com.airi.assistant.memory.entity.ChatMessagePartsCodec
import com.airi.assistant.memory.entity.TextMessagePart
import com.airi.assistant.memory.entity.ChatSession
import com.airi.assistant.memory.entity.UserPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import org.json.JSONArray

// AP-18: applicationScope injected from ServiceLocator so summarization tasks survive
// screen rotation without relying on a ViewModel lifecycle.
class MemoryManager(
    context: Context,
    private val applicationScope: CoroutineScope? = null,
    databaseOverride: AiriDatabase? = null,
) : RagMemorySource {
    data class SessionMessagePage(
        val messages: List<ChatMessage>,
        val totalCount: Int,
        val offset: Int,
    ) {
        val hasOlder: Boolean get() = offset > 0
    }

    data class ExplicitMemoryRequest(
        val content: String,
        val sessionId: String = "default",
        val projectId: String = "",
        val scope: MemoryScope = if (projectId.isBlank()) MemoryScope.SESSION else MemoryScope.PROJECT,
        val privacyLevel: Int = DEFAULT_PRIVACY_LEVEL,
        val provenance: String = "Explicit user memory request",
        val importance: Int = DEFAULT_EXPLICIT_IMPORTANCE,
        val expiresAtMs: Long = NO_EXPIRY
    )

    sealed class ExplicitMemoryResult {
        data class Stored(val memoryId: Long) : ExplicitMemoryResult()
        data object Duplicate : ExplicitMemoryResult()
        data class Rejected(val reason: String) : ExplicitMemoryResult()
    }

    data class MemoryExplanation(
        val memoryId: Long,
        val source: String,
        val provenance: String,
        val scope: String,
        val projectId: String,
        val confidence: Float,
        val importance: Int,
        val privacyLevel: Int,
        val expiresAtMs: Long
    )

    private val appContext = context.applicationContext
    private val db = databaseOverride ?: AiriDatabase.getDatabase(appContext)
    private val dao = db.memoryDao()
    private val syncDao = db.memorySyncDao()
    private val sessionDao = db.sessionDao()
    // SupervisorJob required: without it, a single child exception cancels the
    // entire scope and all subsequent scope.launch {} calls become no-ops —
    // silently losing all memory writes for the rest of the session.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    /**
     * Real semantic-memory backend (). The chat path calls
     * [recordChatMessage] which fires-and-forgets [embeddingService.embedAndStore]
     * on a supervisor scope so a failed embed cannot block the chat insert.
     * If no embedding model is loaded, the embed is a logged no-op.
     *
     * Exposed (`internal`) so [com.airi.assistant.ui.viewmodel.ChatViewModel]
     * can call the token-budget aware [EmbeddingService.formatContextWithBudget]
     * during prompt assembly without needing to duplicate the singleton lookup.
     */
    internal val embeddingService = EmbeddingService.getInstance(context)
    private val embedScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun canStoreImportantMemory(content: String): Boolean =
        content.trim().isNotBlank() && !MemoryAdmissionPolicy.containsSensitiveData(content)

    fun recordInteraction(role: String, content: String, emotion: String? = null) {
        recordImportantMemory(role, content, emotion, explicitlyRequested = false)
    }

    /**
     * Stores long-term memory only when the caller has an explicit user intent.
     * System, skill and sync callers must not silently promote arbitrary content.
     */
    fun recordImportantMemory(
        role: String,
        content: String,
        emotion: String? = null,
        explicitlyRequested: Boolean = false,
        sessionId: String = "default"
    ) {
        if (!explicitlyRequested) return
        scope.launch {
            storeExplicitMemory(
                ExplicitMemoryRequest(
                    content = content,
                    sessionId = sessionId,
                    provenance = "Explicit memory request via compatibility API"
                ),
                role = role,
                emotion = emotion
            )
        }
    }

    /**
     * Canonical long-term memory write path. The result is returned only after
     * policy validation, duplicate detection, Room persistence, and retention
     * pruning have completed.
     */
    suspend fun storeExplicitMemory(
        request: ExplicitMemoryRequest,
        role: String = "user",
        emotion: String? = null
    ): ExplicitMemoryResult {
        val normalized = request.content.trim()
        if (!canStoreImportantMemory(normalized)) {
            return ExplicitMemoryResult.Rejected("Content is empty or may contain sensitive data")
        }
        val normalizedScope = MemoryMetadataPolicy.normalizeScope(request.scope, request.projectId)
        val safePrivacy = MemoryMetadataPolicy.normalizePrivacyLevel(request.privacyLevel)
        val safeImportance = MemoryMetadataPolicy.normalizeImportance(request.importance)

        val now = System.currentTimeMillis()
        val id = dao.insertScopedLongTermMemoryIfAbsent(
            ChatMessage(
                sessionId = request.sessionId,
                role = role,
                content = normalized,
                timestamp = now,
                emotionState = emotion,
                isMemory = true,
                projectId = request.projectId.takeIf { normalizedScope == MemoryScope.PROJECT.name }.orEmpty(),
                memorySource = "USER_EXPLICIT",
                provenance = MemoryMetadataPolicy.sanitizeProvenance(request.provenance),
                confidence = 1f,
                importance = safeImportance,
                memoryScope = normalizedScope,
                privacyLevel = safePrivacy,
                expiresAtMs = request.expiresAtMs,
                updatedAtMs = now
            ),
            keepRecentPerScope = MAX_LONG_TERM_FACTS_PER_SESSION
        ) ?: return ExplicitMemoryResult.Duplicate
        enqueueSyncMutation(id, "UPSERT")
        if (normalizedScope != MemoryScope.USER.name) {
            cacheApprovedScratchpadFact(
                sessionId = request.sessionId,
                projectId = request.projectId.takeIf { normalizedScope == MemoryScope.PROJECT.name }.orEmpty(),
                privacyLevel = safePrivacy,
                memoryId = id,
                content = normalized,
                expiresAtMs = request.expiresAtMs,
            )
        }
        return ExplicitMemoryResult.Stored(id)
    }

    suspend fun recordChatMessage(
        sessionId: String,
        role: String,
        content: String,
        emotion: String? = null,
        attachmentJson: String? = null,
        projectId: String = "",
        taskId: String? = null,
        taskRunId: String? = null,
        partsJson: String? = null,
        turnMetadataJson: String? = null,
        partsJsonForMessageId: ((Long) -> String)? = null,
    ): ChatMessage {
        require(sessionId.isNotBlank()) { "Session id must not be blank" }
        val safePartsJson = partsJson?.takeIf { runCatching { ChatMessagePartsCodec.decode(it) }.isSuccess }
            ?: ChatMessagePartsCodec.encode(
                listOf(TextMessagePart(id = "text-${UUID.randomUUID()}", order = 0, text = content))
            )
        val draft = ChatMessage(
            sessionId = sessionId,
            role = role,
            content = content,
            emotionState = emotion,
            isMemory = false,
            attachmentJson = attachmentJson,
            taskId = taskId,
            taskRunId = taskRunId,
            partsJson = safePartsJson,
            turnMetadataJson = turnMetadataJson,
            projectId = projectId,
            memorySource = "CHAT_CONTEXT",
            provenance = "Conversation context",
            memoryScope = if (projectId.isBlank()) MemoryScope.SESSION.name else MemoryScope.PROJECT.name
        )
        // A transient ViewModel draft becomes durable in the same Room
        // transaction as its first message, so process death cannot leave an
        // empty chat_sessions row behind.
        val (messageId, persistedPartsJson) = db.withTransaction {
            if (sessionDao.getSession(sessionId) == null) {
                sessionDao.insertSession(ChatSession(id = sessionId, title = "New Chat"))
            }
            val insertedId = dao.insertMessage(draft)
            val resolvedPartsJson = partsJsonForMessageId?.invoke(insertedId) ?: safePartsJson
            // Validate before committing the row. A failed factory or invalid projection
            // rolls back the whole insert instead of persisting a dangling source id.
            ChatMessagePartsCodec.decode(resolvedPartsJson)
            if (partsJsonForMessageId != null) {
                check(dao.updateChatMessageParts(insertedId, resolvedPartsJson) == 1) {
                    "Could not persist chat message parts"
                }
            }
            insertedId to resolvedPartsJson
        }
        val stored = draft.copy(id = messageId, partsJson = persistedPartsJson)
        sessionDao.touchSession(sessionId)

        val decision = MemoryAdmissionPolicy.decide(role, content)
        if (decision.shouldEmbed) {
            embedScope.launch {
                runCatching { embeddingService.embedAndStore(stored) }
                    .onFailure { android.util.Log.w("AIRI_MEMORY", "Embedding failed: ${it.javaClass.simpleName}") }
            }
        }

        // Keep a bounded session transcript. Long-term rows are separately
        // admitted below and never become an accidental replacement for history.
        val prunedAttachmentManifests = runCatching {
            db.withTransaction {
                val prunedRows = dao.getOldSessionMessagesToPrune(sessionId, MAX_MESSAGES_PER_SESSION)
                dao.pruneOldSessionMessages(sessionId, MAX_MESSAGES_PER_SESSION)
                prunedRows.mapNotNull { it.attachmentJson }
            }
        }.onFailure {
            android.util.Log.w("AIRI_MEMORY", "Session prune failed: ${it.javaClass.simpleName}")
        }.getOrDefault(emptyList())
        if (prunedAttachmentManifests.isNotEmpty()) {
            runCatching { withContext(Dispatchers.IO) { deleteAttachmentFiles(prunedAttachmentManifests) } }
                .onFailure { android.util.Log.w("AIRI_MEMORY", "Pruned attachment cleanup failed: ${it.javaClass.simpleName}") }
        }

        // Durable facts require an explicit memory request and then pass a
        // second allow-list. Identity, location, employer and credentials are
        // intentionally excluded from automatic long-term storage.
        if (decision.shouldExtractFacts && AgentMemoryDecision.shouldExtractFacts(role, content)) {
            val writeScope = applicationScope ?: scope
            writeScope.launch {
                runCatching {
                    MemoryExtractor.extract(content)
                        .filter(MemoryAdmissionPolicy::allowExtractedFact)
                        .distinct()
                        .take(MAX_LONG_TERM_FACTS_PER_TURN)
                        .forEach { fact ->
                            val storedFact = "[memory] $fact"
                            val now = System.currentTimeMillis()
                            val insertedId = dao.insertScopedLongTermMemoryIfAbsent(
                                ChatMessage(
                                    sessionId = sessionId,
                                    role = "system",
                                    content = storedFact,
                                    timestamp = now,
                                    isMemory = true,
                                    projectId = projectId,
                                    memorySource = "EXTRACTED_FACT",
                                    provenance = "Extracted from an explicit user memory request",
                                    confidence = 0.82f,
                                    importance = EXTRACTED_FACT_IMPORTANCE,
                                    memoryScope = if (projectId.isBlank()) MemoryScope.SESSION.name else MemoryScope.PROJECT.name,
                                    privacyLevel = DEFAULT_PRIVACY_LEVEL,
                                    updatedAtMs = now
                                ),
                                keepRecentPerScope = MAX_LONG_TERM_FACTS_PER_SESSION
                            )
                            if (insertedId != null) {
                                enqueueSyncMutation(insertedId, "UPSERT")
                                cacheApprovedScratchpadFact(
                                    sessionId = sessionId,
                                    projectId = projectId,
                                    privacyLevel = DEFAULT_PRIVACY_LEVEL,
                                    memoryId = insertedId,
                                    content = storedFact,
                                    expiresAtMs = NO_EXPIRY,
                                )
                            }
                        }
                }.onFailure { android.util.Log.w("AIRI_MEMORY", "Fact admission failed: ${it.javaClass.simpleName}") }
            }
        }

        return stored
    }

    fun updatePreference(key: String, value: String, category: String = "personal") {
        scope.launch {
            dao.savePreference(UserPreference(key = key, value = value, category = category))
        }
    }

    suspend fun createSession(title: String = "New Chat"): ChatSession {
        val session = ChatSession(id = UUID.randomUUID().toString(), title = title)
        sessionDao.insertSession(session)
        return session
    }

    suspend fun ensureDefaultSession(): ChatSession {
        val existing = sessionDao.getSession("default")
        if (existing != null) return existing
        val session = ChatSession(id = "default", title = "New Chat")
        sessionDao.insertSession(session)
        return session
    }

    suspend fun loadSession(sessionId: String): List<ChatMessage> {
        return sessionDao.getMessagesForSession(sessionId)
    }

    /** Loads a bounded page for the chat UI without changing full-history callers. */
    suspend fun loadSessionPage(sessionId: String, limit: Int, offset: Int): SessionMessagePage {
        val safeLimit = limit.coerceIn(1, 100)
        val total = dao.countSessionMessages(sessionId)
        val safeOffset = offset.coerceIn(0, total)
        return SessionMessagePage(
            messages = dao.getSessionMessagesPage(sessionId, safeLimit, safeOffset),
            totalCount = total,
            offset = safeOffset,
        )
    }

    suspend fun loadLatestSessionPage(sessionId: String, limit: Int): SessionMessagePage {
        val safeLimit = limit.coerceIn(1, 100)
        val total = dao.countSessionMessages(sessionId)
        val offset = (total - safeLimit).coerceAtLeast(0)
        return SessionMessagePage(
            messages = dao.getSessionMessagesPage(sessionId, safeLimit, offset),
            totalCount = total,
            offset = offset,
        )
    }

    suspend fun deleteSession(sessionId: String) {
        val attachments = sessionDao.getMessagesForSession(sessionId)
            .mapNotNull { it.attachmentJson }
        sessionDao.deleteSessionAndMessages(sessionId)
        MemoryStore.clear(appContext, sessionId)
        withContext(Dispatchers.IO) { deleteAttachmentFiles(attachments) }
    }

    suspend fun deleteMessage(messageId: Long): Boolean {
        val deleted = db.withTransaction {
            val message = dao.getMessageById(messageId) ?: return@withTransaction null
            dao.deleteMessageById(messageId)
            message
        } ?: return false
        if (deleted.isMemory) enqueueSyncMutation(deleted.id, "DELETE_TOMBSTONE")
        if (deleted.isMemory) removeScratchpadMirror(deleted)
        val attachmentJson = deleted.attachmentJson.orEmpty()

        if (attachmentJson.isNotBlank()) {
            withContext(Dispatchers.IO) { deleteAttachmentFiles(listOf(attachmentJson)) }
        }
        return true
    }

    private suspend fun deleteAttachmentFiles(metadataEntries: List<String>) {
        val attachmentDirectory = runCatching { File(appContext.filesDir, "attachments").canonicalFile }
            .getOrNull() ?: return
        metadataEntries.forEach { metadata ->
            val names = runCatching {
                val entries = JSONArray(metadata)
                buildList {
                    for (index in 0 until entries.length()) {
                        entries.optJSONObject(index)
                            ?.optString("file_name")
                            ?.takeIf { it.isNotBlank() }
                            ?.let(::add)
                    }
                }
            }.getOrDefault(emptyList())
            names.forEach { name ->
                val stillReferenced = runCatching {
                    dao.getAttachmentMetadataCandidates(name).any { candidateMetadata ->
                        val candidates = JSONArray(candidateMetadata)
                        (0 until candidates.length()).any { index ->
                            candidates.optJSONObject(index)?.optString("file_name") == name
                        }
                    }
                }.getOrDefault(true)
                if (stillReferenced) return@forEach
                val candidate = File(attachmentDirectory, name)
                val file = runCatching { candidate.canonicalFile }.getOrNull()
                val safe = file != null && file.parentFile == attachmentDirectory &&
                    file.name == name && !java.nio.file.Files.isSymbolicLink(candidate.toPath())
                if (safe && file!!.isFile && !file.delete()) {
                    android.util.Log.w("AIRI_MEMORY", "Attachment cleanup failed")
                }
            }
        }
    }

    suspend fun getAllSessions(): List<ChatSessionSummary> = sessionsByArchiveState(archived = false)

    suspend fun getArchivedSessions(): List<ChatSessionSummary> = sessionsByArchiveState(archived = true)

    private suspend fun sessionsByArchiveState(archived: Boolean): List<ChatSessionSummary> {
        val archivedIds = appContext.getSharedPreferences("airi_archived_sessions", Context.MODE_PRIVATE)
            .getStringSet("ids", emptySet()).orEmpty()
        return sessionDao.getAllSessions()
            .filter { com.airi.assistant.memory.SessionHistoryPolicy.isVisible(it.messageCount) }
            .filter { (it.id in archivedIds) == archived }
    }

    suspend fun findSessionIdsByContent(query: String): Set<String> {
        val escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return sessionDao.findSessionIdsByContent("%$escaped%").toSet()
    }

    suspend fun renameSession(sessionId: String, title: String) {
        sessionDao.updateSessionTitle(sessionId, title)
    }

    /** Automatic title write guarded by Room's conditional update (race-safe). */
    suspend fun renameSessionAutomatically(sessionId: String, title: String): Boolean =
        sessionDao.updateSessionTitleAutomatically(sessionId, title) == 1

    suspend fun setSessionPinned(sessionId: String, isPinned: Boolean) {
        sessionDao.setSessionPinned(sessionId, isPinned)
    }

    suspend fun setSessionArchived(sessionId: String, isArchived: Boolean) {
        val prefs = appContext.getSharedPreferences("airi_archived_sessions", Context.MODE_PRIVATE)
        val ids = prefs.getStringSet("ids", emptySet()).orEmpty().toMutableSet()
        if (isArchived) ids += sessionId else ids -= sessionId
        prefs.edit().putStringSet("ids", ids).apply()
    }

    suspend fun getConversationContext(sessionId: String, limit: Int = 10): String {
        val messages = dao.getRecentMessages(sessionId, limit).reversed()
        return messages.joinToString("\n") { "${it.role}: ${it.content}" }
    }

    override suspend fun getRecentMessages(sessionId: String, limit: Int): List<ChatMessage> {
        return dao.getRecentMessages(sessionId, limit)
    }

    suspend fun getSemanticMemories(limit: Int = 200): List<ChatMessage> {
        return dao.getRecentMemories(limit)
    }

    internal suspend fun getMemoryForSync(memoryId: Long): ChatMessage? = dao.getMessageById(memoryId)

    internal suspend fun pendingSyncMutations(limit: Int = 100): List<MemorySyncMutationEntity> =
        syncDao.pending(limit.coerceIn(1, 100))

    internal suspend fun acknowledgeSyncMutations(ids: List<Long>) {
        if (ids.isNotEmpty()) syncDao.remove(ids)
    }

    /** Applies a remote deletion only when it is not older than local state. */
    internal suspend fun removeSyncedMemory(memoryId: Long, remoteUpdatedAtMs: Long) {
        val local = dao.getMessageById(memoryId)
        if (local != null && local.updatedAtMs > remoteUpdatedAtMs) return
        dao.deleteLongTermMemory(memoryId)
        local?.let(::removeScratchpadMirror)
        syncDao.removeForMemoryUpTo(memoryId, remoteUpdatedAtMs)
    }

    /** Inserts a server-owned row with its stable local id; never creates an outbox echo. */
    internal suspend fun restoreSyncedMemory(message: ChatMessage) {
        if (!message.isMemory || message.content.isBlank()) return
        val local = dao.getMessageById(message.id)
        if (local == null || message.updatedAtMs >= local.updatedAtMs) {
            local?.let(::removeScratchpadMirror)
            dao.insertMessage(message)
            if (message.memoryScope != MemoryScope.USER.name) {
                cacheApprovedScratchpadFact(
                    sessionId = message.sessionId,
                    projectId = message.projectId,
                    privacyLevel = message.privacyLevel,
                    memoryId = message.id,
                    content = message.content,
                    expiresAtMs = message.expiresAtMs,
                )
            }
        }
    }

    private suspend fun enqueueSyncMutation(memoryId: Long, operation: String) {
        syncDao.enqueue(MemorySyncMutationEntity(memoryId = memoryId, operation = operation))
    }

    /** Mirror only facts that the core durable-memory allow-list already admits. */
    private fun cacheApprovedScratchpadFact(
        sessionId: String,
        projectId: String,
        privacyLevel: Int,
        memoryId: Long,
        content: String,
        expiresAtMs: Long,
    ) {
        val fact = MemoryFactAdmissionPolicy.sanitize(content.removePrefix("[memory] ")) ?: return
        MemoryStore.mergeFacts(
            ctx = appContext,
            sessionId = sessionId,
            newFacts = listOf(fact),
            projectId = projectId,
            privacyLevel = privacyLevel,
            sourceMemoryId = memoryId,
            expiresAtMs = expiresAtMs,
        )
    }

    private fun removeScratchpadMirror(memory: ChatMessage) {
        MemoryStore.removeSourceMemory(appContext, memory.sessionId, memory.id)
        MemoryStore.removeMatchingFact(
            ctx = appContext,
            sessionId = memory.sessionId,
            projectId = memory.projectId.takeIf { memory.memoryScope == MemoryScope.PROJECT.name }.orEmpty(),
            content = memory.content,
        )
    }

    suspend fun getLongTermMemories(sessionId: String, limit: Int = 20): List<ChatMessage> =
        dao.getRecentLongTermMemories(sessionId, limit)

    /**
     * Retrieves long-term memory only from scopes authorised for this task.
     * Project memory never crosses to a different project and expired rows are
     * not returned. A successful recall updates `lastAccessedAtMs` for audit.
     */
    override suspend fun getScopedLongTermMemories(
        sessionId: String,
        projectId: String,
        maxPrivacyLevel: Int,
        limit: Int,
    ): List<ChatMessage> {
        val safePrivacyLevel = MemoryMetadataPolicy.normalizePrivacyLevel(maxPrivacyLevel)
        val nowMs = System.currentTimeMillis()
        val memories = dao.getScopedLongTermMemories(
            sessionId = sessionId,
            projectId = projectId,
            maxPrivacyLevel = safePrivacyLevel,
            nowMs = nowMs,
            limit = limit.coerceIn(1, MAX_RETRIEVAL_LIMIT)
        ).filter { memory ->
            MemoryMetadataPolicy.isVisible(memory, sessionId, projectId, safePrivacyLevel, nowMs)
        }
        if (memories.isNotEmpty()) {
            dao.markMemoriesAccessed(memories.map(ChatMessage::id), System.currentTimeMillis())
        }
        return memories
    }

    override suspend fun isScopedMemoryVisible(
        memoryId: Long,
        sessionId: String,
        projectId: String,
        maxPrivacyLevel: Int,
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        val memory = dao.getMessageById(memoryId) ?: return false
        return MemoryMetadataPolicy.isVisible(
            memory = memory,
            sessionId = sessionId,
            projectId = projectId,
            maxPrivacyLevel = maxPrivacyLevel,
            nowMs = nowMs,
        )
    }

    suspend fun explainMemory(memoryId: Long): MemoryExplanation? = dao.getMessageById(memoryId)
        ?.takeIf { it.isMemory }
        ?.let { memory ->
            MemoryExplanation(
                memoryId = memory.id,
                source = memory.memorySource,
                provenance = memory.provenance,
                scope = memory.memoryScope,
                projectId = memory.projectId,
                confidence = memory.confidence,
                importance = memory.importance,
                privacyLevel = memory.privacyLevel,
                expiresAtMs = memory.expiresAtMs
            )
        }

    suspend fun forgetMemory(memoryId: Long): Boolean {
        val existing = dao.getMessageById(memoryId)?.takeIf { it.isMemory }
        val deleted = dao.deleteLongTermMemory(memoryId) > 0
        if (deleted && existing != null) {
            enqueueSyncMutation(memoryId, "DELETE_TOMBSTONE")
            removeScratchpadMirror(existing)
        }
        return deleted
    }

    /** Clears only durable memories attached to the supplied conversation. */
    suspend fun clearSessionMemories(sessionId: String): Int {
        require(sessionId.isNotBlank()) { "A non-empty owning session is required to clear memories" }
        val ids = dao.getRecentLongTermMemories(sessionId, 10_000).map { it.id }
        val deleted = dao.deleteLongTermMemoriesForSession(sessionId)
        ids.forEach { enqueueSyncMutation(it, "DELETE_TOMBSTONE") }
        MemoryStore.clearFacts(appContext, sessionId)
        return deleted
    }

    suspend fun editMemory(
        memoryId: Long,
        content: String,
        provenance: String,
        scope: MemoryScope,
        projectId: String,
        privacyLevel: Int,
        importance: Int,
        expiresAtMs: Long
    ): Boolean {
        val existing = dao.getMessageById(memoryId)?.takeIf { it.isMemory } ?: return false
        val normalized = content.trim()
        if (!canStoreImportantMemory(normalized)) return false
        val normalizedScope = MemoryMetadataPolicy.normalizeScope(scope, projectId)
        val updated = dao.updateLongTermMemory(
            memoryId = memoryId,
            content = normalized,
            provenance = MemoryMetadataPolicy.sanitizeProvenance(provenance),
            confidence = 1f,
            importance = MemoryMetadataPolicy.normalizeImportance(importance),
            projectId = projectId.takeIf { normalizedScope == MemoryScope.PROJECT.name }.orEmpty(),
            memoryScope = normalizedScope,
            privacyLevel = MemoryMetadataPolicy.normalizePrivacyLevel(privacyLevel),
            expiresAtMs = expiresAtMs,
            updatedAtMs = System.currentTimeMillis()
        ) > 0
        if (updated) {
            enqueueSyncMutation(memoryId, "UPSERT")
            removeScratchpadMirror(existing)
            if (normalizedScope != MemoryScope.USER.name) {
                cacheApprovedScratchpadFact(
                    sessionId = existing.sessionId,
                    projectId = projectId.takeIf { normalizedScope == MemoryScope.PROJECT.name }.orEmpty(),
                    privacyLevel = MemoryMetadataPolicy.normalizePrivacyLevel(privacyLevel),
                    memoryId = memoryId,
                    content = normalized,
                    expiresAtMs = expiresAtMs,
                )
            }
        }
        return updated
    }

    /** Updates only user-authored content while preserving durable memory metadata. */
    suspend fun editMemoryContent(memoryId: Long, content: String): Boolean {
        val existing = dao.getMessageById(memoryId)?.takeIf { it.isMemory } ?: return false
        return editMemory(
            memoryId = memoryId,
            content = content,
            provenance = existing.provenance,
            scope = runCatching { MemoryScope.valueOf(existing.memoryScope) }.getOrDefault(MemoryScope.SESSION),
            projectId = existing.projectId,
            privacyLevel = existing.privacyLevel,
            importance = existing.importance,
            expiresAtMs = existing.expiresAtMs
        )
    }

    /**
     * REAL semantic search (). Returns the top-k most similar
     * prior messages to [query] for [sessionId], ranked by cosine
     * similarity over L2-normalised vectors. Empty list if no embedding
     * model is loaded — caller can then fall back to chronological
     * recall via [getRecentMessages].
     *
     * Emits AIRI VECTOR_SEARCH_HIT (or _SKIPPED / _EMPTY).
     */
    override suspend fun semanticSearch(
        sessionId: String,
        query: String,
        k: Int,
        projectId: String,
        maxPrivacyLevel: Int,
    ): List<EmbeddingService.RankedMessage> = embeddingService.topKSimilar(
        sessionId = sessionId,
        query = query,
        k = k,
        projectId = projectId,
        maxPrivacyLevel = maxPrivacyLevel,
    )

    /**
     * Build a "Relevant prior context" block for splicing into a system
     * prompt. Returns "" if no hits — caller can append unconditionally.
     */
    suspend fun buildSemanticContext(sessionId: String, query: String, k: Int = 5): String {
        val hits = semanticSearch(sessionId, query, k)
        return embeddingService.formatContext(hits)
    }

    /** Whether the embedding backend is loaded and ready. */
    override fun isSemanticMemoryReady(): Boolean = embeddingService.isReady()

    /** Releases the native embedding model under critical memory pressure. */
    suspend fun releaseEmbeddingResources() {
        embeddingService.unload()
    }

    suspend fun getRecentMessages(limit: Int = 10): List<ChatMessage> {
        return getSemanticMemories(limit)
    }

    suspend fun getMessageCount(): Int {
        return dao.getMessageCount()
    }

    suspend fun getMemoryCount(): Int = dao.getMemoryCount()

    suspend fun clearAll() {
        db.withTransaction {
            val ids = dao.getAllLongTermMemoryIds()
            dao.clearSemanticMemories()
            ids.forEach { enqueueSyncMutation(it, "DELETE_TOMBSTONE") }
        }
        MemoryStore.clearAllFacts(appContext)
    }

    private companion object {
        // Per-session sliding window cap. 200 chat rows ≈ 100 user/assistant
        // turns ≈ 30-50 KB of text per session — well under any reasonable
        // SQLite ceiling. The in-memory KV window (LlamaManager.maxHistory)
        // is independently capped at 4 turns.
        const val MAX_MESSAGES_PER_SESSION = 200
        const val MAX_LONG_TERM_FACTS_PER_TURN = 2
        const val MAX_LONG_TERM_FACTS_PER_SESSION = 50
        const val MAX_RETRIEVAL_LIMIT = 50
        const val DEFAULT_PRIVACY_LEVEL = 1
        const val DEFAULT_EXPLICIT_IMPORTANCE = 80
        const val EXTRACTED_FACT_IMPORTANCE = 65
        const val NO_EXPIRY = -1L
    }
}
