package com.airi.assistant.ai.agent.trace

import java.util.concurrent.ConcurrentHashMap

/**
 * Source of truth for per-model price rates used by [CostRecord.estimate].
 *
 * The cost path used to hard-code `rate = null`, so no run could ever show an amount. The registry holds
 * rates that the app (remote config, settings, a bundled price file) registers explicitly. There are
 * deliberately NO built-in prices: a made-up rate would present an invented amount as a cost. Without a
 * registered rate the turn stays "rate_unavailable", exactly as before.
 */
object ModelCostRateRegistry {
    private val rates = ConcurrentHashMap<String, ModelCostRate>()

    private fun key(providerId: String, modelId: String) = "${providerId.trim().lowercase()}|${modelId.trim().lowercase()}"

    fun register(rate: ModelCostRate) {
        if (rate.providerId.isBlank() || rate.modelId.isBlank()) return
        rates[key(rate.providerId, rate.modelId)] = rate
    }

    fun registerAll(items: Collection<ModelCostRate>) = items.forEach(::register)

    fun lookup(providerId: String, modelId: String): ModelCostRate? = rates[key(providerId, modelId)]

    fun clear() = rates.clear()
}
