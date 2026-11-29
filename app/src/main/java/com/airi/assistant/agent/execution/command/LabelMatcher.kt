package com.airi.assistant.agent.execution.command

import com.airi.assistant.ai.skills.ArabicTextNormalizer

/**
 * Ranked label matching for UI nodes and app names (audit 10.3, 10.4).
 *
 * Order: exact, then starts-with, then whole word, then substring. A match is only returned when it
 * is unambiguous at the best tier, so "ok" can no longer hit the first node that merely contains
 * those letters (for example "Facebook").
 */
object LabelMatcher {

    enum class Tier { EXACT, PREFIX, WORD, SUBSTRING }

    class Candidate<T>(val item: T, val labels: List<String>)

    sealed class Pick<out T> {
        data class One<T>(val item: T, val tier: Tier) : Pick<T>()
        data class Ambiguous<T>(val items: List<T>) : Pick<T>()
        data object None : Pick<Nothing>()
    }

    /**
     * @param minSubstringLength shortest query allowed to match by substring only.
     * @param preferShortestOnTie for app names: among equally good matches take the shortest label
     *        instead of reporting ambiguity.
     */
    fun <T> pick(
        candidates: List<Candidate<T>>,
        query: String,
        minSubstringLength: Int = 3,
        preferShortestOnTie: Boolean = false,
    ): Pick<T> {
        val q = ArabicTextNormalizer.normalize(query).trim()
        if (q.isEmpty()) return Pick.None

        data class Hit(val item: T, val tier: Tier, val labelLength: Int)
        val hits = ArrayList<Hit>()
        for (c in candidates) {
            var best: Tier? = null
            var bestLen = Int.MAX_VALUE
            for (raw in c.labels) {
                val label = ArabicTextNormalizer.normalize(raw).trim()
                if (label.isEmpty()) continue
                val tier = tierOf(label, q, minSubstringLength) ?: continue
                if (best == null || tier < best) { best = tier; bestLen = label.length }
            }
            if (best != null) hits += Hit(c.item, best, bestLen)
        }
        if (hits.isEmpty()) return Pick.None
        val bestTier = hits.minOf { it.tier }
        val top = hits.filter { it.tier == bestTier }
        if (top.size == 1) return Pick.One(top[0].item, bestTier)
        if (preferShortestOnTie) {
            val shortest = top.minOf { it.labelLength }
            val shortestHits = top.filter { it.labelLength == shortest }
            if (shortestHits.size == 1) return Pick.One(shortestHits[0].item, bestTier)
        }
        return Pick.Ambiguous(top.map { it.item })
    }

    private fun tierOf(label: String, q: String, minSubstringLength: Int): Tier? = when {
        label == q -> Tier.EXACT
        label.startsWith(q) -> Tier.PREFIX
        ArabicTextNormalizer.containsAtWordBoundary(label, q) -> Tier.WORD
        q.length >= minSubstringLength && label.contains(q) -> Tier.SUBSTRING
        else -> null
    }
}
