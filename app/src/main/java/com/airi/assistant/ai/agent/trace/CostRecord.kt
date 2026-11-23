package com.airi.assistant.ai.agent.trace

import java.math.BigDecimal
import java.math.RoundingMode

data class ExecutionCostSummary(
    val billedByCurrency: Map<String, String>,
    val estimatedByCurrency: Map<String, String>,
    val unavailableTurns: Int,
    val historyTruncated: Boolean = false,
) {
    val costUnavailable: Boolean get() = historyTruncated || unavailableTurns > 0 || (billedByCurrency.isEmpty() && estimatedByCurrency.isEmpty())
    val unavailableReason: String? get() = when {
        historyTruncated -> "model_turn_history_truncated"
        unavailableTurns > 0 -> "one_or_more_turn_costs_unavailable"
        billedByCurrency.isEmpty() && estimatedByCurrency.isEmpty() -> "no_cost_records"
        else -> null
    }
}

fun aggregateExecutionCosts(records: List<ModelTurnRecord>, historyTruncated: Boolean = false): ExecutionCostSummary {
    fun sum(state: CostState): Map<String, String> = records.asSequence()
        .map { it.cost }.filter { it.state == state && !it.currency.isNullOrBlank() && it.amount != null }
        .groupBy { it.currency!! }
        .mapValues { (_, items) -> items.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.amount!!.toBigDecimal()) }.stripTrailingZeros().toPlainString() }
    return ExecutionCostSummary(
        billedByCurrency = sum(CostState.BILLED),
        estimatedByCurrency = sum(CostState.ESTIMATED),
        unavailableTurns = records.count { it.cost.state == CostState.UNAVAILABLE },
        historyTruncated = historyTruncated,
    )
}

/** Monetary provenance for one actual provider/model request. Never treat missing data as zero. */
enum class CostState { BILLED, ESTIMATED, UNAVAILABLE }

data class CostRecord(
    val state: CostState,
    /** Decimal amount, serialized as text to avoid floating-point currency errors. */
    val amount: String? = null,
    val currency: String? = null,
    val usageSource: String,
    val rateSource: String? = null,
    val rateVersion: String? = null,
    val reasonCode: String? = null,
) {
    init {
        require((state == CostState.UNAVAILABLE) == (amount == null))
        require(state != CostState.UNAVAILABLE || !reasonCode.isNullOrBlank())
        require(state == CostState.UNAVAILABLE || (!currency.isNullOrBlank() && amount!!.toBigDecimalOrNull() != null))
    }

    companion object {
        fun billed(amount: String?, currency: String?, usageSource: String, source: String?, version: String?): CostRecord {
            val value = amount?.toBigDecimalOrNull()
            if (value == null || value.signum() < 0 || currency.isNullOrBlank() ||
                source.isNullOrBlank() || version.isNullOrBlank() || !currency.matches(Regex("[A-Za-z]{3,8}"))) {
                return unavailable("billed_amount_unavailable", usageSource)
            }
            return CostRecord(
                state = CostState.BILLED,
                amount = value.stripTrailingZeros().toPlainString(),
                currency = currency.uppercase(),
                usageSource = usageSource.take(40),
                rateSource = source.take(80),
                rateVersion = version.take(80),
            )
        }

        fun unavailable(reason: String, usageSource: String = "unavailable") = CostRecord(
            state = CostState.UNAVAILABLE,
            usageSource = usageSource.take(40),
            reasonCode = reason.takeIf { it.matches(Regex("[a-z0-9_.:-]{1,64}")) } ?: "unknown",
        )

        /** Rate amounts are per one million tokens and only produce an estimate, never a bill. */
        fun estimate(
            promptTokens: Int?,
            completionTokens: Int?,
            usageSource: String,
            rate: ModelCostRate?,
        ): CostRecord {
            if (promptTokens == null || completionTokens == null || promptTokens < 0 || completionTokens < 0) {
                return unavailable("usage_unavailable", usageSource)
            }
            if (rate == null) return unavailable("rate_unavailable", usageSource)
            if (!rate.currency.matches(Regex("[A-Za-z]{3,8}")) || rate.source.isBlank() || rate.version.isBlank() ||
                rate.providerId.isBlank() || rate.modelId.isBlank()) {
                return unavailable("rate_metadata_missing", usageSource)
            }
            val input = rate.inputPerMillion.toBigDecimalOrNull() ?: return unavailable("invalid_rate", usageSource)
            val output = rate.outputPerMillion.toBigDecimalOrNull() ?: return unavailable("invalid_rate", usageSource)
            if (input.signum() < 0 || output.signum() < 0) return unavailable("invalid_rate", usageSource)
            val total = input.multiply(BigDecimal.valueOf(promptTokens.toLong()))
                .add(output.multiply(BigDecimal.valueOf(completionTokens.toLong())))
                .divide(BigDecimal.valueOf(1_000_000L), 12, RoundingMode.HALF_EVEN)
                .stripTrailingZeros().toPlainString()
            return CostRecord(
                state = CostState.ESTIMATED,
                amount = total,
                currency = rate.currency.uppercase().take(8),
                usageSource = usageSource.take(40),
                rateSource = rate.source.take(80),
                rateVersion = rate.version.take(80),
            )
        }
    }
}

data class ModelCostRate(
    val providerId: String,
    val modelId: String,
    val currency: String,
    val inputPerMillion: String,
    val outputPerMillion: String,
    val source: String,
    val version: String,
)
