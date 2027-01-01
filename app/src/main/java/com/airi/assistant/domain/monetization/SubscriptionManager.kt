package com.airi.assistant.domain.monetization

import android.content.Context
import com.airi.assistant.domain.event.AppEvent
import com.airi.assistant.domain.event.EventBus
import com.airi.assistant.domain.logging.LoggingService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SubscriptionManager(
    context: Context,
    private val signer: EntitlementSigner = KeystoreEntitlementSigner(),
    private val clock: () -> Long = System::currentTimeMillis
) {

    private val prefs = context.getSharedPreferences("airi_subscription", Context.MODE_PRIVATE)

    companion object {
        private const val TAG                      = "SubscriptionManager"
        private const val KEY_TIER                 = "subscription_tier"
        // B1: server-verified entitlement. PREMIUM is honoured only with a valid signature
        // and an unexpired server-provided expiry.
        private const val KEY_ENT_EXPIRES          = "entitlement_expires_at"
        private const val KEY_ENT_VERIFIED_AT      = "entitlement_verified_at"
        private const val KEY_ENT_SIG              = "entitlement_sig"
        /** Even if the store says "valid for a year", re-verify with the server at least this often. */
        const val MAX_OFFLINE_ENTITLEMENT_MS       = 3L * 24 * 60 * 60 * 1000
        private const val KEY_MESSAGES             = "daily_messages"
        private const val KEY_AGENTS               = "daily_agents"
        private const val KEY_SKILLS               = "daily_skills"
        private const val KEY_DATE                 = "usage_date"
        private const val KEY_CONSECUTIVE_SUCCESSES = "consecutive_successes"
        private const val DATE_FORMAT              = "yyyy-MM-dd"
    }

    // ── Tier management ───────────────────────────────────────────────────────

    /**
     * Effective tier. PREMIUM requires a signed, unexpired, server-verified entitlement;
     * anything else (legacy unsigned value, tampered prefs, expired, Keystore failure) is FREE.
     */
    fun getCurrentTier(): SubscriptionTier {
        val saved = prefs.getString(KEY_TIER, SubscriptionTier.FREE.name) ?: SubscriptionTier.FREE.name
        val tier = runCatching { SubscriptionTier.valueOf(saved) }.getOrDefault(SubscriptionTier.FREE)
        if (tier == SubscriptionTier.FREE) return SubscriptionTier.FREE

        val expiresAt  = prefs.getLong(KEY_ENT_EXPIRES, 0L)
        val verifiedAt = prefs.getLong(KEY_ENT_VERIFIED_AT, 0L)
        val sig        = prefs.getString(KEY_ENT_SIG, null)
        val now        = clock()
        val valid = sig != null &&
            expiresAt > now &&
            verifiedAt in 1..now + 5 * 60_000L &&               // not from the future (clock skew tolerance)
            now - verifiedAt <= MAX_OFFLINE_ENTITLEMENT_MS &&   // must have been re-verified recently
            signer.verify(payload(tier, expiresAt, verifiedAt), sig)
        return if (valid) tier else SubscriptionTier.FREE
    }

    /**
     * ONLY entry point that can grant a paid tier. Call it exclusively with values returned
     * by the server after it verified the purchase (see PlayPurchaseVerifier / StripeManager).
     */
    fun applyVerifiedEntitlement(tier: SubscriptionTier, serverExpiresAtMillis: Long, verifiedAtMillis: Long = clock()) {
        if (tier == SubscriptionTier.FREE) { setTier(SubscriptionTier.FREE); return }
        prefs.edit()
            .putString(KEY_TIER, tier.name)
            .putLong(KEY_ENT_EXPIRES, serverExpiresAtMillis)
            .putLong(KEY_ENT_VERIFIED_AT, verifiedAtMillis)
            .putString(KEY_ENT_SIG, signer.sign(payload(tier, serverExpiresAtMillis, verifiedAtMillis)))
            .apply()
        LoggingService.info(TAG, "Verified entitlement applied: ${tier.displayName}")
    }

    /**
     * Downgrade only. Granting a paid tier through this method is refused: it would bypass
     * server verification (B1/B4).
     */
    fun setTier(tier: SubscriptionTier) {
        if (tier != SubscriptionTier.FREE) {
            LoggingService.info(TAG, "setTier(${tier.displayName}) refused — use applyVerifiedEntitlement")
            return
        }
        prefs.edit()
            .putString(KEY_TIER, SubscriptionTier.FREE.name)
            .remove(KEY_ENT_EXPIRES).remove(KEY_ENT_VERIFIED_AT).remove(KEY_ENT_SIG)
            .apply()
        LoggingService.info(TAG, "Subscription set to: ${SubscriptionTier.FREE.displayName}")
    }

    private fun payload(tier: SubscriptionTier, expiresAt: Long, verifiedAt: Long) =
        "v1|${tier.name}|$expiresAt|$verifiedAt"

    fun isPremium(): Boolean = getCurrentTier() == SubscriptionTier.PREMIUM

    /** User-facing name for the new commercial plan. */
    fun isPro(): Boolean = isPremium()

    fun currentPlanName(): String = if (isPro()) "Pro" else "Free"

    // ── Daily usage tracking ──────────────────────────────────────────────────

    private fun today(): String = SimpleDateFormat(DATE_FORMAT, Locale.getDefault()).format(Date())

    private fun resetIfNewDay() {
        val savedDate = prefs.getString(KEY_DATE, "") ?: ""
        if (savedDate != today()) {
            prefs.edit()
                .putString(KEY_DATE, today())
                .putInt(KEY_MESSAGES, 0)
                .putInt(KEY_AGENTS, 0)
                .putInt(KEY_SKILLS, 0)
                .apply()
        }
    }

    // ── Message quota ─────────────────────────────────────────────────────────

    fun canSendMessage(): Boolean {
        resetIfNewDay()
        if (!PricingConfig.LIMITS_ENFORCED || isPremium()) return true
        val count   = prefs.getInt(KEY_MESSAGES, 0)
        val allowed = count < PricingConfig.FREE_DAILY_MESSAGES
        EventBus.emitSync(AppEvent.SubscriptionChecked(getCurrentTier().name, allowed, "message"))
        if (!allowed) EventBus.emitSync(
            AppEvent.UsageLimitReached("daily_messages", count, PricingConfig.FREE_DAILY_MESSAGES)
        )
        return allowed
    }

    fun recordMessage() {
        resetIfNewDay()
        prefs.edit().putInt(KEY_MESSAGES, prefs.getInt(KEY_MESSAGES, 0) + 1).apply()
    }

    /**
     * Gives back one message recorded by [recordMessage] when the request ended
     * without any answer for the user (timeout, provider failure, empty reply).
     * Never goes below zero and never crosses a day boundary: if the day rolled
     * over in between, the new day's counter is left alone.
     */
    fun refundMessage() {
        val dayBefore = prefs.getString(KEY_DATE, null)
        resetIfNewDay()
        val count = prefs.getInt(KEY_MESSAGES, 0)
        if (count > 0 && dayBefore == prefs.getString(KEY_DATE, null)) {
            prefs.edit().putInt(KEY_MESSAGES, count - 1).apply()
        }
    }

    // ── Agent quota ───────────────────────────────────────────────────────────

    fun canExecuteAgent(): Boolean {
        resetIfNewDay()
        if (!PricingConfig.LIMITS_ENFORCED || isPremium()) return true
        // Free chat is available, but autonomous Agent execution is Pro-only.
        val count   = prefs.getInt(KEY_AGENTS, 0)
        val allowed = false
        EventBus.emitSync(AppEvent.SubscriptionChecked(getCurrentTier().name, allowed, "agent"))
        if (!allowed) EventBus.emitSync(
            AppEvent.UsageLimitReached("daily_agents", count, PricingConfig.FREE_DAILY_AGENT_EXECUTIONS)
        )
        return allowed
    }

    fun recordAgentExecution() {
        resetIfNewDay()
        prefs.edit().putInt(KEY_AGENTS, prefs.getInt(KEY_AGENTS, 0) + 1).apply()
    }

    // ── Skill quota ───────────────────────────────────────────────────────────

    fun canUseSkill(): Boolean {
        resetIfNewDay()
        if (!PricingConfig.LIMITS_ENFORCED || isPremium()) return true
        val count   = prefs.getInt(KEY_SKILLS, 0)
        val allowed = count < PricingConfig.FREE_DAILY_SKILL_USES
        EventBus.emitSync(AppEvent.SubscriptionChecked(getCurrentTier().name, allowed, "skill"))
        if (!allowed) EventBus.emitSync(
            AppEvent.UsageLimitReached("daily_skills", count, PricingConfig.FREE_DAILY_SKILL_USES)
        )
        return allowed
    }

    fun recordSkillUse() {
        resetIfNewDay()
        prefs.edit().putInt(KEY_SKILLS, prefs.getInt(KEY_SKILLS, 0) + 1).apply()
    }

    // ── Feature gate ──────────────────────────────────────────────────────────

    fun isPremiumFeature(featureName: String): Boolean =
        featureName in PricingConfig.PREMIUM_FEATURES

    fun canAccessFeature(featureName: String): Boolean {
        val requiresPremium = isPremiumFeature(featureName)
        val allowed         = !PricingConfig.LIMITS_ENFORCED || !requiresPremium || isPremium()
        if (!allowed) EventBus.emitSync(AppEvent.PremiumRequired(featureName))
        return allowed
    }

    // ── Soft limit phase (0=normal, 1=hint, 2=warning, 3=hard block) ─────────

    fun getSoftLimitPhase(): Int {
        if (!PricingConfig.LIMITS_ENFORCED || isPremium()) return 0
        resetIfNewDay()
        val used = prefs.getInt(KEY_MESSAGES, 0)
        return when {
            used >= PricingConfig.FREE_DAILY_MESSAGES  -> 3
            used >= PricingConfig.FREE_NEAR_LIMIT      -> 2
            used >= PricingConfig.FREE_SOFT_LIMIT_START -> 1
            else                                       -> 0
        }
    }

    // ── AI Power Level (1.0 = full; decreases with free usage) ───────────────

    fun getPowerLevel(): Float {
        if (!PricingConfig.LIMITS_ENFORCED || isPremium()) return 1.0f
        resetIfNewDay()
        val used  = prefs.getInt(KEY_MESSAGES, 0)
        val limit = PricingConfig.FREE_DAILY_MESSAGES
        val ratio = used.toFloat() / limit.toFloat()
        return (1.0f - ratio * 0.55f).coerceAtLeast(PricingConfig.POWER_MIN)
    }

    // ── Consecutive success tracking (for success_moment trigger) ─────────────

    fun recordConsecutiveSuccess() {
        val n = prefs.getInt(KEY_CONSECUTIVE_SUCCESSES, 0) + 1
        prefs.edit().putInt(KEY_CONSECUTIVE_SUCCESSES, n).apply()
    }

    fun resetConsecutiveSuccesses() {
        prefs.edit().putInt(KEY_CONSECUTIVE_SUCCESSES, 0).apply()
    }

    fun getConsecutiveSuccesses(): Int = prefs.getInt(KEY_CONSECUTIVE_SUCCESSES, 0)

    // ── Remaining fast responses display ─────────────────────────────────────

    fun getRemainingFastResponses(): Int {
        if (!PricingConfig.LIMITS_ENFORCED || isPremium()) return Int.MAX_VALUE
        resetIfNewDay()
        val used = prefs.getInt(KEY_MESSAGES, 0)
        return (PricingConfig.FREE_DAILY_MESSAGES - used).coerceAtLeast(0)
    }

    // ── Summary ───────────────────────────────────────────────────────────────

    fun getUsageSummary(): UsageSummary {
        resetIfNewDay()
        val premium = isPremium()
        return UsageSummary(
            tier          = getCurrentTier(),
            messagesUsed  = prefs.getInt(KEY_MESSAGES, 0),
            messagesLimit = if (premium) PricingConfig.PREMIUM_DAILY_MESSAGES else PricingConfig.FREE_DAILY_MESSAGES,
            agentsUsed    = prefs.getInt(KEY_AGENTS,   0),
            agentsLimit   = if (premium) PricingConfig.PREMIUM_DAILY_AGENT_EXECUTIONS else PricingConfig.FREE_DAILY_AGENT_EXECUTIONS,
            skillsUsed    = prefs.getInt(KEY_SKILLS,   0),
            skillsLimit   = if (premium) PricingConfig.PREMIUM_DAILY_SKILL_USES else PricingConfig.FREE_DAILY_SKILL_USES
        )
    }

    data class UsageSummary(
        val tier: SubscriptionTier,
        val messagesUsed: Int,
        val messagesLimit: Int,
        val agentsUsed: Int,
        val agentsLimit: Int,
        val skillsUsed: Int,
        val skillsLimit: Int
    )
}
