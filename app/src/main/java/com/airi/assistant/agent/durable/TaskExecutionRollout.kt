package com.airi.assistant.agent.durable

import java.util.UUID

/** Only closed, bounded values are persisted; no task/user/project identifiers or free text. */
data class TaskExecutionFlags(
    val executionEnabled: Boolean = true,
    val metricsEnabled: Boolean = true,
) {
    companion object { val SAFE_DEFAULT = TaskExecutionFlags() }
}

enum class RolloutStage(val maxPercent: Int) { OFF(0), CANARY(1), LIMITED(10), BROAD(50), GENERAL(100) }
enum class RolloutSignal { PAUSE, RECOVERY, REPLAY, UNKNOWN }

data class RolloutHealth(
    val errorRate: Double,
    val recoveryP95Ms: Long,
    val criticalGateFailures: Int,
    val maxErrorRate: Double = 0.05,
    val maxRecoveryP95Ms: Long = 120_000,
) {
    fun allowsExpansion(): Boolean = errorRate.isFinite() && maxErrorRate.isFinite() &&
        maxErrorRate >= 0 && errorRate in 0.0..maxErrorRate && recoveryP95Ms in 0..maxRecoveryP95Ms &&
        criticalGateFailures == 0
}

/** Fixed shape: exactly 4 signals x 5 duration buckets. */
data class PersistedTaskExecutionState(
    val flags: TaskExecutionFlags = TaskExecutionFlags.SAFE_DEFAULT,
    // Preserve existing production behavior on first install; staged rollout is operator-controlled.
    val stage: RolloutStage = RolloutStage.GENERAL,
    val killSwitchActive: Boolean = false,
    val rolloutPercent: Int = 100,
    val installCohort: String = UUID.randomUUID().toString(),
    val metricCounts: List<Long> = List(20) { 0L },
)

/** Implementations must store only this bounded local state. */
interface TaskExecutionConfigMetricsStore {
    fun load(): PersistedTaskExecutionState
    fun save(state: PersistedTaskExecutionState)
}

/** In-memory default supports JVM use; Android integration should inject SharedPreferences adapter. */
class InMemoryTaskExecutionConfigMetricsStore : TaskExecutionConfigMetricsStore {
    @Volatile private var state = PersistedTaskExecutionState()
    @Synchronized override fun load() = state.copy(metricCounts = state.metricCounts.toList())
    @Synchronized override fun save(state: PersistedTaskExecutionState) {
        this.state = state.copy(rolloutPercent = state.rolloutPercent.coerceIn(0, 100), metricCounts = sanitizeCounts(state.metricCounts))
    }
}

class AnonymousTaskMetrics(private val enabled: () -> Boolean = { true }) {
    data class Snapshot(val signal: RolloutSignal, val count: Long, val durationBuckets: Map<String, Long>)
    private val names = listOf("invalid", "lt_1s", "1s_10s", "10s_60s", "gte_60s")
    private val counts = Array(RolloutSignal.values().size) { LongArray(5) }

    @Synchronized fun record(signal: RolloutSignal, durationMs: Long) {
        if (!enabled()) return
        val bucket = when { durationMs < 0 -> 0; durationMs < 1_000 -> 1; durationMs < 10_000 -> 2; durationMs < 60_000 -> 3; else -> 4 }
        val row = counts[signal.ordinal]
        if (row[bucket] < Long.MAX_VALUE) row[bucket]++
    }
    @Synchronized fun snapshot(): List<Snapshot> = RolloutSignal.values().map { signal ->
        val row = counts[signal.ordinal]
        Snapshot(signal, row.sum(), names.indices.associate { names[it] to row[it] })
    }
    @Synchronized internal fun restore(flat: List<Long>) {
        if (flat.size != 20) return
        for (i in counts.indices) for (j in 0..4) counts[i][j] = flat[i * 5 + j].coerceAtLeast(0)
    }
    @Synchronized internal fun flattened(): List<Long> = counts.flatMap { it.toList() }
}

/** Durable local rollout policy. Kill switch and contraction affect new starts only. */
class TaskExecutionRollout(
    private val store: TaskExecutionConfigMetricsStore = InMemoryTaskExecutionConfigMetricsStore(),
    private val metrics: AnonymousTaskMetrics? = null,
) {
    private var state = sanitizeState(store.load())
    private val metricsRecorder = metrics ?: AnonymousTaskMetrics { flags().metricsEnabled }
    init {
        metricsRecorder.restore(state.metricCounts)
        // Persist a newly generated opaque cohort immediately, before any task can be gated.
        store.save(state)
    }

    @Synchronized fun flags(): TaskExecutionFlags = state.flags
    @Synchronized fun stage(): RolloutStage = state.stage
    @Synchronized fun rolloutPercent(): Int = state.rolloutPercent
    @Synchronized fun installCohort(): String = state.installCohort
    @Synchronized fun setFlags(value: TaskExecutionFlags) = persist(state.copy(flags = value))
    @Synchronized fun setKillSwitch(active: Boolean) = persist(state.copy(killSwitchActive = active))
    @Synchronized fun isKillSwitchActive(): Boolean = state.killSwitchActive

    /** Stable hash bucket in [0,99]; only local opaque install UUID participates. */
    fun cohortBucket(): Int {
        val bytes = installCohort().toByteArray(Charsets.UTF_8)
        var hash = 0x811c9dc5.toInt()
        for (byte in bytes) hash = (hash xor (byte.toInt() and 0xff)) * 0x01000193
        return (hash.toLong() and 0xffffffffL).rem(100).toInt()
    }

    @Synchronized fun isInRollout(): Boolean = state.stage != RolloutStage.OFF &&
        cohortBucket() < minOf(state.rolloutPercent, state.stage.maxPercent)
    @Synchronized fun mayStartNewExecution(): Boolean = state.flags.executionEnabled && !state.killSwitchActive && isInRollout()
    @Synchronized fun record(signal: RolloutSignal, durationMs: Long) {
        metricsRecorder.record(signal, durationMs)
        persist(state.copy(metricCounts = metricsRecorder.flattened()))
    }
    @Synchronized fun metricsSnapshot(): List<AnonymousTaskMetrics.Snapshot> = metricsRecorder.snapshot()

    /** No automatic expansion: null represents unknown/error health and always blocks it. */
    @Synchronized fun configureStage(target: RolloutStage, percent: Int, health: RolloutHealth?): Boolean {
        val bounded = percent.coerceIn(0, 100)
        val expanding = target.maxPercent > state.stage.maxPercent || bounded > state.rolloutPercent
        if (expanding && (health == null || !health.allowsExpansion())) return false
        persist(state.copy(stage = target, rolloutPercent = bounded))
        return true
    }
    @Synchronized fun configureStage(target: RolloutStage, health: RolloutHealth?): Boolean =
        configureStage(target, minOf(state.rolloutPercent, target.maxPercent), health)

    fun rollbackToDisabled() { setKillSwitch(true) }
    private fun persist(next: PersistedTaskExecutionState) {
        val safe = sanitizeState(next)
        store.save(safe)
        state = safe
    }
    companion object { const val MAX_REPLAY_EVENTS_PER_TASK = 400 }
}

private fun sanitizeCounts(input: List<Long>): List<Long> = List(20) { i -> input.getOrNull(i)?.coerceAtLeast(0) ?: 0L }
private fun sanitizeState(input: PersistedTaskExecutionState) = input.copy(
    rolloutPercent = input.rolloutPercent.coerceIn(0, 100),
    metricCounts = sanitizeCounts(input.metricCounts),
    installCohort = input.installCohort.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) } ?: UUID.randomUUID().toString(),
)
