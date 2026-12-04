package com.airi.assistant.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.airi.assistant.memory.entity.BehaviorStatsEntity
import com.airi.assistant.memory.entity.ChatMessage
import com.airi.assistant.memory.entity.ContextCacheEntity
import com.airi.assistant.memory.entity.UsageStatEntity
import com.airi.assistant.memory.entity.UserPreference

@Dao
interface MemoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessage): Long

    @Query("UPDATE episodic_memory SET partsJson = :partsJson WHERE id = :messageId AND isMemory = 0")
    suspend fun updateChatMessageParts(messageId: Long, partsJson: String): Int

    /**
     * Returns only explicitly stored long-term memories. Ordinary conversation
     * rows stay in the chat-history projection and must never appear in the
     * user-facing Memory screen or be removed by a memory-clear action.
     */
    @Query("SELECT * FROM episodic_memory WHERE isMemory = 1 ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getRecentMemories(limit: Int): List<ChatMessage>

    /** Recent conversation rows across sessions, explicitly excluding saved memories. */
    @Query("SELECT * FROM episodic_memory WHERE isMemory = 0 ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getRecentChatMessages(limit: Int): List<ChatMessage>

    @Query("SELECT * FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 0 ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessages(sessionId: String, limit: Int): List<ChatMessage>

    /** Durable execution messages are recovered by task identity, not UI state. */
    @Query("SELECT * FROM episodic_memory WHERE taskId = :taskId AND isMemory = 0 ORDER BY timestamp ASC, id ASC")
    suspend fun getMessagesForTask(taskId: String): List<ChatMessage>

    @Query("SELECT * FROM episodic_memory WHERE taskId = :taskId AND taskRunId = :taskRunId AND isMemory = 0 ORDER BY timestamp ASC, id ASC")
    suspend fun getMessagesForTaskRun(taskId: String, taskRunId: String): List<ChatMessage>

    /** Explicitly accepted long-term memories for a single session. */
    @Query("SELECT * FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 1 ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getRecentLongTermMemories(sessionId: String, limit: Int): List<ChatMessage>

    @Query("SELECT id FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 1 AND content = :content LIMIT 1")
    suspend fun findLongTermMemoryId(sessionId: String, content: String): Long?

    /** Scope-aware exact-content lookup used inside the transactional insert path. */
    @Query("""
        SELECT id FROM episodic_memory
        WHERE isMemory = 1 AND content = :content
          AND (
              (:memoryScope = 'USER' AND memoryScope = 'USER')
              OR (:memoryScope = 'PROJECT' AND memoryScope = 'PROJECT' AND projectId = :projectId)
              OR (:memoryScope = 'SESSION' AND memoryScope = 'SESSION' AND sessionId = :sessionId)
          )
        ORDER BY id ASC
        LIMIT 1
    """)
    suspend fun findScopedLongTermMemoryId(
        memoryScope: String,
        sessionId: String,
        projectId: String,
        content: String
    ): Long?

    /**
     * Check, insert, and prune in one Room transaction so simultaneous explicit
     * memory writes cannot race past duplicate detection or exceed scope quotas.
     * USER scope is installation-global because AIRI's local memory has one owner.
     */
    @Transaction
    suspend fun insertScopedLongTermMemoryIfAbsent(
        message: ChatMessage,
        keepRecentPerScope: Int
    ): Long? {
        require(message.isMemory) { "Only long-term memory rows may use scoped insertion" }
        require(message.memoryScope in setOf("SESSION", "PROJECT", "USER")) {
            "Unsupported long-term memory scope"
        }
        val existing = findScopedLongTermMemoryId(
            memoryScope = message.memoryScope,
            sessionId = message.sessionId,
            projectId = message.projectId,
            content = message.content
        )
        if (existing != null) return null

        val insertedId = insertMessage(message)
        when (message.memoryScope) {
            "USER" -> pruneUserLongTermMemories(keepRecentPerScope)
            "PROJECT" -> pruneProjectLongTermMemories(message.projectId, keepRecentPerScope)
            "SESSION" -> pruneSessionLongTermMemories(message.sessionId, keepRecentPerScope)
            else -> error("Unsupported long-term memory scope")
        }
        return insertedId
    }

    @Query("""
        SELECT * FROM episodic_memory
        WHERE isMemory = 1
          AND privacyLevel <= :maxPrivacyLevel
          AND (expiresAtMs < 0 OR expiresAtMs > :nowMs)
          AND (
              memoryScope = 'USER'
              OR (memoryScope = 'PROJECT' AND :projectId != '' AND projectId = :projectId)
              OR (memoryScope = 'SESSION' AND sessionId = :sessionId)
          )
        ORDER BY importance DESC, timestamp DESC, id DESC
        LIMIT :limit
    """)
    suspend fun getScopedLongTermMemories(
        sessionId: String,
        projectId: String,
        maxPrivacyLevel: Int,
        nowMs: Long,
        limit: Int
    ): List<ChatMessage>

    @Query("""
        SELECT EXISTS(
            SELECT 1 FROM episodic_memory
            WHERE id = :memoryId
              AND isMemory = 1
              AND privacyLevel <= :maxPrivacyLevel
              AND (expiresAtMs < 0 OR expiresAtMs > :nowMs)
              AND (
                  memoryScope = 'USER'
                  OR
                  (memoryScope = 'SESSION' AND sessionId = :sessionId)
                  OR (memoryScope = 'PROJECT' AND :projectId != '' AND projectId = :projectId)
              )
        )
    """)
    suspend fun isScopedLongTermMemoryVisible(
        memoryId: Long,
        sessionId: String,
        projectId: String,
        maxPrivacyLevel: Int,
        nowMs: Long,
    ): Boolean

    @Query("UPDATE episodic_memory SET lastAccessedAtMs = :nowMs WHERE id IN (:memoryIds)")
    suspend fun markMemoriesAccessed(memoryIds: List<Long>, nowMs: Long)

    @Query("DELETE FROM episodic_memory WHERE id = :memoryId AND isMemory = 1")
    suspend fun deleteLongTermMemory(memoryId: Long): Int

    @Query("SELECT id FROM episodic_memory WHERE isMemory = 1 ORDER BY id")
    suspend fun getAllLongTermMemoryIds(): List<Long>

    /** Delete session-owned long-term records without erasing project/user memories. */
    @Query("DELETE FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 1 AND memoryScope = 'SESSION'")
    suspend fun deleteLongTermMemoriesForSession(sessionId: String): Int

    @Query("""
        UPDATE episodic_memory
        SET content = :content,
            provenance = :provenance,
            confidence = :confidence,
            importance = :importance,
            projectId = :projectId,
            memoryScope = :memoryScope,
            privacyLevel = :privacyLevel,
            expiresAtMs = :expiresAtMs,
            updatedAtMs = :updatedAtMs
        WHERE id = :memoryId AND isMemory = 1
    """)
    suspend fun updateLongTermMemory(
        memoryId: Long,
        content: String,
        provenance: String,
        confidence: Float,
        importance: Int,
        projectId: String,
        memoryScope: String,
        privacyLevel: Int,
        expiresAtMs: Long,
        updatedAtMs: Long
    ): Int

    @Query("""
        DELETE FROM episodic_memory
        WHERE sessionId = :sessionId
          AND isMemory = 1
          AND memoryScope = 'SESSION'
          AND id NOT IN (
              SELECT id FROM episodic_memory
              WHERE sessionId = :sessionId AND isMemory = 1 AND memoryScope = 'SESSION'
              ORDER BY timestamp DESC, id DESC
              LIMIT :keepRecent
          )
    """)
    suspend fun pruneLongTermMemories(sessionId: String, keepRecent: Int)

    @Query("""
        DELETE FROM episodic_memory
        WHERE memoryScope = 'SESSION' AND sessionId = :sessionId AND isMemory = 1
          AND id NOT IN (
              SELECT id FROM episodic_memory
              WHERE memoryScope = 'SESSION' AND sessionId = :sessionId AND isMemory = 1
              ORDER BY timestamp DESC, id DESC
              LIMIT :keepRecent
          )
    """)
    suspend fun pruneSessionLongTermMemories(sessionId: String, keepRecent: Int)

    @Query("""
        DELETE FROM episodic_memory
        WHERE memoryScope = 'PROJECT' AND projectId = :projectId AND isMemory = 1
          AND id NOT IN (
              SELECT id FROM episodic_memory
              WHERE memoryScope = 'PROJECT' AND projectId = :projectId AND isMemory = 1
              ORDER BY timestamp DESC, id DESC
              LIMIT :keepRecent
          )
    """)
    suspend fun pruneProjectLongTermMemories(projectId: String, keepRecent: Int)

    @Query("""
        DELETE FROM episodic_memory
        WHERE memoryScope = 'USER' AND isMemory = 1
          AND id NOT IN (
              SELECT id FROM episodic_memory
              WHERE memoryScope = 'USER' AND isMemory = 1
              ORDER BY timestamp DESC, id DESC
              LIMIT :keepRecent
          )
    """)
    suspend fun pruneUserLongTermMemories(keepRecent: Int)

    @Query("SELECT * FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 0 ORDER BY timestamp ASC")
    suspend fun getSessionMessages(sessionId: String): List<ChatMessage>

    /** Bounded chronological page used by the chat history viewport. */
    @Query("""
        SELECT * FROM episodic_memory
        WHERE sessionId = :sessionId AND isMemory = 0
        ORDER BY timestamp ASC, id ASC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun getSessionMessagesPage(sessionId: String, limit: Int, offset: Int): List<ChatMessage>

    /** Number of saved long-term memories represented in the Memory screen. */
    @Query("SELECT COUNT(*) FROM episodic_memory WHERE isMemory = 1")
    suspend fun getMemoryCount(): Int

    /** How many non-memory chat rows belong to this session. */
    @Query("SELECT COUNT(*) FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 0")
    suspend fun countSessionMessages(sessionId: String): Int

    /**
     * Sliding-window pruning. Deletes the OLDEST non-memory rows of [sessionId]
     * when the session has more than [keepRecent] entries. We never delete
     * rows tagged isMemory = 1 (long-term memories surfaced by the Memory
     * screen) so the user's important interactions are preserved.
     *
     * Implemented as: keep the IDs of the most recent [keepRecent] rows in a
     * subquery, then delete everything else for this session.
     */
    @Query("""
        SELECT * FROM episodic_memory
        WHERE sessionId = :sessionId
          AND isMemory = 0
          AND id NOT IN (
              SELECT id FROM episodic_memory
              WHERE sessionId = :sessionId AND isMemory = 0
              ORDER BY timestamp DESC, id DESC
              LIMIT :keepRecent
          )
    """)
    suspend fun getOldSessionMessagesToPrune(sessionId: String, keepRecent: Int): List<ChatMessage>

    @Query("""
        SELECT attachmentJson FROM episodic_memory
        WHERE isMemory = 0 AND attachmentJson IS NOT NULL
          AND attachmentJson LIKE '%' || :fileName || '%'
    """)
    suspend fun getAttachmentMetadataCandidates(fileName: String): List<String>

    @Query("""
        DELETE FROM episodic_memory
        WHERE sessionId = :sessionId
          AND isMemory = 0
          AND id NOT IN (
              SELECT id FROM episodic_memory
              WHERE sessionId = :sessionId AND isMemory = 0
              ORDER BY timestamp DESC, id DESC
              LIMIT :keepRecent
          )
    """)
    suspend fun pruneOldSessionMessages(sessionId: String, keepRecent: Int)

    /**
     * All messages for a session ordered chronologically. Alias that matches
     * the name StorageRepository delegates through — SessionDao previously held
     * this under the same name; ownership was consolidated here since MemoryDao
     * is the canonical owner of the episodic_memory table.
     */
    @Query("SELECT * FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 0 ORDER BY timestamp ASC")
    suspend fun getMessagesForSession(sessionId: String): List<ChatMessage>

    @Query("SELECT * FROM episodic_memory WHERE id = :messageId LIMIT 1")
    suspend fun getMessageById(messageId: Long): ChatMessage?

    @Query("DELETE FROM episodic_memory WHERE id = :messageId")
    suspend fun deleteMessageById(messageId: Long)

    /**
     * Delete all non-memory rows for a session. Mirrors the method in SessionDao
     * that was used as a cross-table helper; MemoryDao owns the table so the
     * authoritative delete lives here.
     */
    @Query("DELETE FROM episodic_memory WHERE sessionId = :sessionId AND isMemory = 0")
    suspend fun deleteMessagesForSession(sessionId: String)

    /**
     * Total non-memory message count across all sessions.
     * Alias matching the name StorageRepository exposes (getMessageCount).
     * Long-term memory rows are intentionally excluded from this chat-history count.
     */
    @Query("SELECT COUNT(*) FROM episodic_memory WHERE isMemory = 0")
    suspend fun getMessageCount(): Int

    /** Persist thumbs up/down feedback for a message (1=like, -1=dislike, 0=none). */
    @Query("UPDATE episodic_memory SET feedback = :feedback WHERE id = :id")
    suspend fun updateMessageFeedback(id: Long, feedback: Int)

    /** Retrieve feedback for a specific message. */
    @Query("SELECT feedback FROM episodic_memory WHERE id = :id LIMIT 1")
    suspend fun getMessageFeedback(id: Long): Int?

    /** Wipe only durable memory rows; persisted conversations remain untouched. */
    @Query("DELETE FROM episodic_memory WHERE isMemory = 1")
    suspend fun clearSemanticMemories()

    /** Full table wipe used by the GDPR deletion flow via StorageRepository.deleteAllData(). */
    @Query("DELETE FROM episodic_memory")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePreference(preference: UserPreference)

    @Query("SELECT * FROM semantic_memory WHERE `key` = :key LIMIT 1")
    suspend fun getPreference(key: String): UserPreference?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBehaviorStats(stats: BehaviorStatsEntity)

    @Query("SELECT * FROM behavior_stats")
    suspend fun getAllBehaviorStats(): List<BehaviorStatsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContext(context: ContextCacheEntity)

    @Query("SELECT * FROM context_cache")
    suspend fun getAllContexts(): List<ContextCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsageStat(stat: UsageStatEntity)

    @Query("SELECT * FROM usage_stats")
    suspend fun getAllUsageStats(): List<UsageStatEntity>
}
