package com.airi.assistant.migration

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest

/** The only data classes that cross the local/cloud migration boundary. */
enum class MigrationKind { FILE, TASK, MEMORY }

data class LocalMigrationItem(
    val kind: MigrationKind,
    val id: String,
    val payload: Map<String, Any?>,
    val updatedAtMs: Long,
    val sourceId: String = id,
) {
    val contentHash: String get() = sha256(canonicalJson(payload))
}

data class MigrationManifestItem(
    val kind: String,
    val id: String,
    val contentHash: String,
    val updatedAtMs: Long,
)

data class MigrationPayload(
    val kind: String,
    val id: String,
    val contentHash: String,
    val updatedAtMs: Long,
    val sourceScope: String,
    val provenance: Map<String, String>,
    val payload: Map<String, Any?>,
)

data class MigrationLink(val linkId: String, val serverProjectId: String, val localWorkspaceId: String)
data class MigrationSession(val migrationId: String, val snapshotHash: String, val nextCursor: Int, val totalItems: Int)
data class MigrationPushResult(val migrationId: String, val nextCursor: Int)
data class MigrationCompletion(val migrationId: String, val state: String, val snapshotHash: String)

interface WorkspaceMigrationRemote {
    suspend fun claimLink(localWorkspaceId: String, serverProjectId: String, idempotencyKey: String): MigrationLink
    suspend fun begin(
        localWorkspaceId: String,
        serverProjectId: String,
        idempotencyKey: String,
        snapshotHash: String,
        manifest: List<MigrationManifestItem>,
    ): MigrationSession
    suspend fun push(migrationId: String, cursor: Int, batchId: String, items: List<MigrationPayload>): MigrationPushResult
    suspend fun complete(migrationId: String): MigrationCompletion
}

/**
 * Local deletion is deliberately an explicit side effect supplied by the caller.
 * The coordinator calls it only after the server confirms the exact snapshot hash.
 */
fun interface LocalMigrationStore {
    suspend fun deleteAfterServerConfirmation(serverProjectId: String, migrationId: String)
}

sealed interface MigrationResult {
    data class Completed(val migrationId: String, val snapshotHash: String, val migratedItems: Int) : MigrationResult
    data class Conflict(val migrationId: String, val reason: String) : MigrationResult
}

class WorkspaceMigrationCoordinator(
    private val remote: WorkspaceMigrationRemote,
    private val localStore: LocalMigrationStore,
    private val batchSize: Int = 50,
    private val gson: Gson = Gson(),
) {
    init { require(batchSize in 1..100) }

    suspend fun migrate(
        localWorkspaceId: String,
        serverProjectId: String,
        items: List<LocalMigrationItem>,
        idempotencyKey: String,
    ): MigrationResult {
        require(localWorkspaceId.isSafeId())
        require(serverProjectId.isSafeId())
        require(idempotencyKey.isSafeId())
        val manifest = items.map { MigrationManifestItem(it.kind.name, it.id, it.contentHash, it.updatedAtMs) }
        val snapshotHash = sha256(canonicalJson(manifest, gson))
        remote.claimLink(localWorkspaceId, serverProjectId, "link-$idempotencyKey")
        val session = remote.begin(localWorkspaceId, serverProjectId, idempotencyKey, snapshotHash, manifest)
        var cursor = session.nextCursor
        while (cursor < items.size) {
            val end = minOf(cursor + batchSize, items.size)
            val batch = items.subList(cursor, end).map { item ->
                MigrationPayload(
                    kind = item.kind.name,
                    id = item.id,
                    contentHash = item.contentHash,
                    updatedAtMs = item.updatedAtMs,
                    sourceScope = "LOCAL_WORKSPACE",
                    provenance = mapOf("source" to "LOCAL_WORKSPACE", "sourceId" to item.sourceId),
                    payload = item.payload,
                )
            }
            val pushed = remote.push(session.migrationId, cursor, "${session.migrationId}-$cursor", batch)
            require(pushed.nextCursor > cursor && pushed.nextCursor <= items.size)
            cursor = pushed.nextCursor
        }
        val completion = remote.complete(session.migrationId)
        if (completion.state != "COMPLETED" || completion.snapshotHash != snapshotHash) {
            return MigrationResult.Conflict(session.migrationId, "server_snapshot_confirmation_mismatch")
        }
        // This is the first and only place where local deletion is permitted.
        localStore.deleteAfterServerConfirmation(serverProjectId, session.migrationId)
        return MigrationResult.Completed(session.migrationId, snapshotHash, items.size)
    }
}

private fun String.isSafeId(): Boolean = length in 1..160 && matches(Regex("^[A-Za-z0-9_.:-]+$"))

private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { byte -> "%02x".format(byte) }

/** Matches the server's sorted-object-key JSON canonicalization. Array order is preserved. */
private fun canonicalJson(value: Any?, serializer: Gson = Gson()): String =
    canonicalElement(JsonParser.parseString(serializer.toJson(value))).toString()

private fun canonicalElement(element: JsonElement): JsonElement = when {
    element.isJsonArray -> JsonArray().also { out ->
        element.asJsonArray.forEach { out.add(canonicalElement(it)) }
    }
    element.isJsonObject -> JsonObject().also { out ->
        element.asJsonObject.entrySet().sortedBy { it.key }.forEach { (key, child) ->
            out.add(key, canonicalElement(child))
        }
    }
    else -> element
}
