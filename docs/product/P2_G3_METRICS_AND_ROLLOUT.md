# P2-G3 — anonymous metrics and staged rollout

**Scope:** local deterministic execution gating around `DurableTaskWorker` start. Configuration and metrics are persisted locally by an injected store; this is not remote configuration and does not change the durable task schema.

## Controls and conservative defaults

`TaskExecutionFlags` exposes only `executionEnabled` and `metricsEnabled`; the unsupported `replayEnabled` flag has been removed because this boundary has no replay-start operation to enforce it. Replay history remains subject to the existing 400-event contract; no replay gating behavior is claimed.

`RolloutStage` is an upper bound (OFF/CANARY/LIMITED/BROAD/GENERAL = 0/1/10/50/100%). A separately persisted percentage sets the active target, further capped by that stage. Each install receives an opaque random UUID stored locally; a stable FNV-1a hash maps it deterministically to one bucket from 0–99. Participation requires `bucket < min(target percentage, stage ceiling)`. Compatibility defaults are GENERAL/100% so existing execution is not silently disabled on upgrade; staged rollout is activated explicitly through the local configuration API. The cohort is not derived from any user, project, task, or account identifier.

Expansions in either stage or percentage are rejected unless error-rate and recovery-p95 values are finite and within configured thresholds and critical gate failures are zero. `null` health (unknown or measurement error) blocks all expansion. Contraction remains allowed without health data. These are caller-provided gates, not automatic SLO measurement.

## Durable store and Android integration

`TaskExecutionConfigMetricsStore` is the injectable interface (`load`/`save`) used by `TaskExecutionRollout`. `InMemoryTaskExecutionConfigMetricsStore` is suitable for isolated JVM use. `SharedPreferencesTaskExecutionConfigMetricsStore` persists execution/metrics flags, stage, kill switch, percentage, opaque install UUID, and exactly 20 bounded counters using synchronous local commit. It contains no export/network behavior.

Runtime composition should construct the adapter with a dedicated preferences file and inject it, for example:

```kotlin
val rolloutStore = SharedPreferencesTaskExecutionConfigMetricsStore(
    context.getSharedPreferences("task_execution_rollout", Context.MODE_PRIVATE)
)
val rollout = TaskExecutionRollout(store = rolloutStore)
```

`DurableTaskManager` now constructs this adapter from the dedicated preferences file and enforces `mayStartNewExecution()` before new runs, explicit continuation runs, and approved one-shot continuation claims. A disabled gate leaves the existing task row/checkpoint intact and prevents new side effects; worker retries remain subject to WorkManager policy. The manager exposes local setters for flags, kill switch, and staged percentage. There is no remote configuration or production admin UI in this change.

## Anonymous telemetry and privacy

Metrics accept only four closed enum values (`PAUSE`, `RECOVERY`, `REPLAY`, `UNKNOWN`) and a duration assigned to one of five fixed buckets. State is exactly 4 × 5 counters, with no caller-supplied labels, free text, IDs, prompts, keys, or exporter. Metrics can be disabled by flag. The install UUID is an opaque local rollout selector, never a metrics label. Counters saturate at `Long.MAX_VALUE`; malformed/out-of-range store data is normalized to fixed bounds.

The task replay contract remains at most 400 ordered `TaskTimelineEvent`s per task (see `docs/product/EXECUTION_AND_APPROVAL_CONTRACT.md`); this addition does not change or migrate that history. Existing timeline sanitisation and ownership remain authoritative.

## Rollback and restart behavior

The durable local kill switch prevents new starts and survives controller/app recreation. Rollback is the same disable-new-execution operation; it does not interrupt already-running execution or purge Room rows, checkpoints, replay, or WorkManager pending work. Queued tasks remain queued and may be retried after re-enable. This is not a remote emergency switch and does not guarantee interruption of in-flight work.

## Evidence and limits

JVM tests cover fake-store restart persistence, deterministic cohort selection and threshold boundaries, stage/percentage expansion and contraction rules, unknown/error health rejection, kill-switch persistence, fixed metrics aggregation/redaction/cardinality, and queued-task invariance. Runtime records only bounded transition categories and duration buckets locally. Tests use no secrets or network. Device-level SharedPreferences/WorkManager behavior and production SLO collection are not proven by these JVM tests.
