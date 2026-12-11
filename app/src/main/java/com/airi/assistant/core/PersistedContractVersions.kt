package com.airi.assistant.core

/**
 * Phase 1 §1.5. One place that says, for every persisted contract of the agent lifecycle, how it is
 * versioned, which version is written now and which versions are still readable.
 *
 * It documents and tests the rules; it does not migrate anything. The rules:
 *  - Migrations are additive only (new column/table/field). No DROP, no destructive rebuild of governing data.
 *  - A reader of an older record keeps the original values and records what it could not recover.
 *  - A record from a newer version is never rewritten by an older app.
 *  - `fallbackToDestructiveMigration` is forbidden for every store in [Contract.governing]; the one
 *    store that still has it ([AGENT_RUN_PROJECTION_DB]) is a derived read model, see its note.
 *
 * A source-level test (`PersistedContractVersionsTest`) fails when one of the numbers below drifts from
 * the declaration it mirrors.
 */
object PersistedContractVersions {

    enum class Versioning {
        /** Room `@Database(version = N)`; the migration chain is the reader. */
        ROOM_DATABASE_VERSION,

        /** One `schemaVersion` on an envelope around many records. */
        JSON_ENVELOPE_FIELD,

        /** A `schemaVersion` on each record, so records of mixed versions can coexist in one file. */
        JSON_RECORD_FIELD,

        /** No version marker exists. Left untouched on purpose; see the note. */
        UNVERSIONED,
    }

    data class Contract(
        val name: String,
        val store: String,
        val versioning: Versioning,
        val currentVersion: Int,
        val oldestReadableVersion: Int,
        /** True when losing the store loses information that exists nowhere else. */
        val governing: Boolean,
        val note: String,
    )

    const val AIRI_DATABASE = "AiriDatabase"
    const val AGENT_RUN_PROJECTION_DB = "AgentRunDatabase"

    val ALL: List<Contract> = listOf(
        Contract(
            name = AIRI_DATABASE,
            store = "Room airi database (durable_tasks, durable_task_events, durable_task_outbox, durable_operations, ...)",
            versioning = Versioning.ROOM_DATABASE_VERSION,
            currentVersion = 20,
            oldestReadableVersion = 1,
            governing = true,
            note = "Governing store. exportSchema = true; schemas are exported to app/schemas (the checked-in copy currently stops at 14.json, see PHASE1 inventory). " +
                "No fallbackToDestructiveMigration.",
        ),
        Contract(
            name = AGENT_RUN_PROJECTION_DB,
            store = "Room airi_agent_runs.db (agent_run, agent_run_event)",
            versioning = Versioning.ROOM_DATABASE_VERSION,
            currentVersion = 3,
            oldestReadableVersion = 1,
            governing = false,
            note = "Read model. It still has fallbackToDestructiveMigration(true) because until phase 2 " +
                "(rebuild from canonical events) it is also the only copy of non-durable run history; the " +
                "flag may be removed only after AgentRunRebuilder can rebuild it from durable_task_events. " +
                "Its rows carry NO taskId/taskRunId and its runId column is a trace header id.",
        ),
        Contract(
            name = "DurableTaskFileDocument",
            store = "durable_tasks.json import source (DurableTaskJsonCodec)",
            versioning = Versioning.JSON_ENVELOPE_FIELD,
            currentVersion = 1,
            oldestReadableVersion = 0,
            governing = true,
            note = "Root arrays and unversioned envelopes (version 0) stay readable. The Room importer never " +
                "writes to or deletes the source file.",
        ),
        Contract(
            name = "DurableTask.checkpoint",
            store = "DurableTask.checkpointSchemaVersion inside payloadJson",
            versioning = Versioning.JSON_RECORD_FIELD,
            currentVersion = 1,
            oldestReadableVersion = 1,
            governing = true,
            note = "A checkpoint of another schema version is rejected by DurableTask validation, never reinterpreted.",
        ),
        Contract(
            name = "TaskContinuitySnapshot",
            store = "cross-device progress metadata",
            versioning = Versioning.JSON_RECORD_FIELD,
            currentVersion = 1,
            oldestReadableVersion = 1,
            governing = false,
            note = "An unsupported snapshot merges to ContinuityMergeResult.UnsupportedSchema.",
        ),
        Contract(
            name = "AgentTrace",
            store = "agent_traces.json (AgentTraceStore)",
            versioning = Versioning.JSON_RECORD_FIELD,
            currentVersion = 2,
            oldestReadableVersion = 1,
            governing = false,
            note = "Missing schemaVersion reads as 1.",
        ),
        Contract(
            name = "ExecutionTraceArchive.event",
            store = "execution_trace_archive.json (per message id)",
            versioning = Versioning.JSON_RECORD_FIELD,
            currentVersion = ARCHIVE_EVENT_SCHEMA_VERSION,
            oldestReadableVersion = 1,
            governing = false,
            note = "Version 1 = records written before this field existed (no schemaVersion). Version 2 adds " +
                "only the schemaVersion field; every v1 field is kept with the same meaning, so an older app " +
                "still reads a v2 file. The reader never rejects a newer version: the file is a bounded cache " +
                "with a .bak, and dropping unknown newer records on a downgrade would be data loss.",
        ),
        Contract(
            name = "CanonicalTaskEvent",
            store = "durable_task_events (phase 2) / CanonicalTaskEventCodec JSON",
            versioning = Versioning.JSON_RECORD_FIELD,
            currentVersion = CanonicalTaskEvent.CURRENT_SCHEMA_VERSION,
            oldestReadableVersion = CanonicalTaskEvent.MIN_READABLE_SCHEMA_VERSION,
            governing = true,
            note = "Not written to Room yet (phase 2). Newer versions decode to UnsupportedVersion.",
        ),
        Contract(
            name = "ExecutionAuditLog",
            store = "execution_audit_log.jsonl (HMAC chain)",
            versioning = Versioning.UNVERSIONED,
            currentVersion = 1,
            oldestReadableVersion = 1,
            governing = true,
            note = "Deliberately untouched in phase 1: records are covered by an authenticated hash chain, so " +
                "adding a field would change what existing signatures cover. Any change needs its own " +
                "chain-versioning design.",
        ),
    )

    /** Current event-record version written by ExecutionTraceArchive. */
    const val ARCHIVE_EVENT_SCHEMA_VERSION = 2

    /** What an absent `schemaVersion` means in ExecutionTraceArchive. */
    const val ARCHIVE_EVENT_LEGACY_SCHEMA_VERSION = 1

    fun byName(name: String): Contract? = ALL.firstOrNull { it.name == name }
}
