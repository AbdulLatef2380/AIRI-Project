package com.airi.assistant.agent.durable

import android.content.SharedPreferences
import java.util.UUID

/**
 * Android persistence adapter injected by DurableTaskManager from the application context.
 * Stores bounded local policy/metric state only; it has no network/export behavior.
 */
class SharedPreferencesTaskExecutionConfigMetricsStore(
    private val preferences: SharedPreferences,
) : TaskExecutionConfigMetricsStore {
    override fun load(): PersistedTaskExecutionState {
        val counts = List(20) { index -> preferences.getLong(metricKey(index), 0L).coerceAtLeast(0L) }
        val stage = runCatching { RolloutStage.valueOf(preferences.getString(KEY_STAGE, null) ?: "GENERAL") }
            .getOrDefault(RolloutStage.GENERAL)
        return PersistedTaskExecutionState(
            flags = TaskExecutionFlags(
                executionEnabled = preferences.getBoolean(KEY_EXECUTION, true),
                metricsEnabled = preferences.getBoolean(KEY_METRICS, true),
            ),
            stage = stage,
            killSwitchActive = preferences.getBoolean(KEY_KILL, false),
            rolloutPercent = preferences.getInt(KEY_PERCENT, 100).coerceIn(0, 100),
            installCohort = preferences.getString(KEY_COHORT, null)?.takeIf { it.matches(COHORT_PATTERN) }
                ?: UUID.randomUUID().toString(),
            metricCounts = counts,
        )
    }

    override fun save(state: PersistedTaskExecutionState) {
        val safeCounts = List(20) { state.metricCounts.getOrNull(it)?.coerceAtLeast(0L) ?: 0L }
        preferences.edit()
            .putBoolean(KEY_EXECUTION, state.flags.executionEnabled)
            .putBoolean(KEY_METRICS, state.flags.metricsEnabled)
            .putString(KEY_STAGE, state.stage.name)
            .putBoolean(KEY_KILL, state.killSwitchActive)
            .putInt(KEY_PERCENT, state.rolloutPercent.coerceIn(0, 100))
            .putString(KEY_COHORT, state.installCohort.takeIf { it.matches(COHORT_PATTERN) } ?: UUID.randomUUID().toString())
            .also { editor -> safeCounts.forEachIndexed { index, value -> editor.putLong(metricKey(index), value) } }
            .let { editor -> check(editor.commit()) { "Unable to persist task execution rollout state" } }
    }

    private fun metricKey(index: Int): String = "metric_${index.coerceIn(0, 19)}"

    companion object {
        private const val KEY_EXECUTION = "execution_enabled"
        private const val KEY_METRICS = "metrics_enabled"
        private const val KEY_STAGE = "rollout_stage"
        private const val KEY_KILL = "kill_switch_active"
        private const val KEY_PERCENT = "rollout_percent"
        private const val KEY_COHORT = "install_cohort_uuid"
        private val COHORT_PATTERN = Regex("[0-9a-fA-F-]{36}")
    }
}
