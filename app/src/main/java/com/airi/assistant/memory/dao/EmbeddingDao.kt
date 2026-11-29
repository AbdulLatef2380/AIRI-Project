package com.airi.assistant.memory.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.airi.assistant.memory.entity.ChatMessage
import com.airi.assistant.memory.entity.MessageEmbedding

/**
 * Persistence for semantic-memory vectors. Kept tiny on purpose: the
 * vector math (cosine similarity, top-k) lives in
 * [com.airi.assistant.memory.embedding.EmbeddingService] so this layer
 * only handles I/O.
 *
 * Top-k is implemented as `getAllForSession()` + an in-memory scan rather
 * than a clever SQL trick, because (a) we cannot run dot-products inside
 * SQLite without a custom function, and (b) at AIRI's per-session message
 * cap (200) the scan is sub-millisecond.
 */
@Dao
interface EmbeddingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(embedding: MessageEmbedding)

    /** Ownership/privacy is authoritative on episodic_memory, not the denormalized vector row. */
    @Query("""
        SELECT e.* FROM message_embedding e
        INNER JOIN episodic_memory m ON m.id = e.messageId
        WHERE e.sessionId = m.sessionId
          AND e.dim = :dim
          AND m.privacyLevel <= :maxPrivacyLevel
          AND (m.expiresAtMs < 0 OR m.expiresAtMs > :nowMs)
          AND (
              m.memoryScope = 'USER'
              OR (m.memoryScope = 'PROJECT' AND :projectId != '' AND m.projectId = :projectId)
              OR (m.memoryScope = 'SESSION' AND m.sessionId = :sessionId)
          )
        ORDER BY e.rowid DESC
        LIMIT :limit
    """)
    suspend fun getScopedCandidates(
        sessionId: String,
        projectId: String,
        maxPrivacyLevel: Int,
        nowMs: Long,
        dim: Int,
        /** Audit 8.7: USER/PROJECT scope spans every session, so the scan must be bounded (newest first). */
        limit: Int = MAX_SCAN_CANDIDATES,
    ): List<MessageEmbedding>

    @Query("SELECT * FROM message_embedding WHERE messageId = :messageId LIMIT 1")
    suspend fun getByMessage(messageId: Long): MessageEmbedding?

    @Query("DELETE FROM message_embedding WHERE messageId = :messageId")
    suspend fun deleteByMessage(messageId: Long)

    /** Used by the full user-data wipe; clearing saved memories preserves chat-history embeddings. */
    @Query("DELETE FROM message_embedding")
    suspend fun deleteAll()

    /** Bulk hydrate the underlying messages for the top-k IDs we picked. */
    @Query("SELECT * FROM episodic_memory WHERE id IN (:ids)")
    suspend fun loadMessagesByIds(ids: List<Long>): List<ChatMessage>

    /**
     * AP-51: Bounded retrieval for RAG cosine scan.
     * Returns the most recent [limit] embeddings (sorted newest-first) so
     * RagRetriever's in-memory cosine scan is capped at O(5 000) rather than
     * O(all-time rows). At 10 000 stored messages this keeps retrieval ≤ 250 ms.
     */
    @Query("SELECT * FROM message_embedding ORDER BY rowid DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 5000): List<MessageEmbedding>

    @Query("SELECT COUNT(*) FROM message_embedding")
    suspend fun count(): Int

    companion object {
        /** 3 000 x 384 floats is about 4.6 MB per query instead of the whole memory. */
        const val MAX_SCAN_CANDIDATES = 3_000
    }
}
