package com.airi.assistant.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.*
import com.airi.assistant.analytics.AnalyticsService
import com.airi.assistant.domain.monetization.SubscriptionManager
import com.airi.assistant.domain.monetization.SubscriptionTier
import com.airi.assistant.domain.monetization.PricingConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class BillingManager(
    private val context: Context,
    private val subscriptionManager: SubscriptionManager,
    private val verifier: PlayPurchaseVerifier = PlayPurchaseVerifier()
) : PurchasesUpdatedListener {

    companion object {
        private const val TAG = "BillingManager"
        const val PRODUCT_PREMIUM_MONTHLY = "premium_monthly"
        const val PRODUCT_PRO_ANNUAL = "pro_annual"
    }

    sealed class BillingState {
        object Idle : BillingState()
        object Connecting : BillingState()
        object Connected : BillingState()
        data class PurchaseSuccess(val tier: SubscriptionTier) : BillingState()
        data class PurchasePending(val message: String) : BillingState()
        data class Error(val message: String) : BillingState()
    }

    private val _billingState = MutableStateFlow<BillingState>(BillingState.Idle)
    val billingState: StateFlow<BillingState> = _billingState

    private val _productDetails = MutableStateFlow<List<ProductDetails>>(emptyList())
    val productDetails: StateFlow<List<ProductDetails>> = _productDetails

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val billingClient: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    // ── Connect ───────────────────────────────────────────────────────────────

    fun connect() {
        if (!PricingConfig.BILLING_ENABLED) {
            _billingState.value = BillingState.Error("Pro billing is not enabled in this build yet.")
            return
        }
        if (billingClient.isReady) {
            scope.launch { queryProductDetails() }
            return
        }
        _billingState.value = BillingState.Connecting
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    Log.d(TAG, "BillingClient connected")
                    _billingState.value = BillingState.Connected
                    scope.launch {
                        queryProductDetails()
                        restorePurchases()
                    }
                } else {
                    Log.w(TAG, "BillingClient setup failed: ${result.debugMessage}")
                    _billingState.value = BillingState.Error("Billing unavailable: ${result.debugMessage}")
                }
            }

            override fun onBillingServiceDisconnected() {
                Log.w(TAG, "BillingClient disconnected — will retry on next launch")
                _billingState.value = BillingState.Idle
            }
        })
    }

    // ── Query product details ─────────────────────────────────────────────────

    private suspend fun queryProductDetails() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_PREMIUM_MONTHLY)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                    ,QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_PRO_ANNUAL)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()

        val result = billingClient.queryProductDetails(params)
        if (result.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            val details = result.productDetailsList.orEmpty()
            _productDetails.value = details
            Log.d(TAG, "Product details loaded: ${details.map { it.productId }}")
        } else {
            Log.w(TAG, "queryProductDetails failed: ${result.billingResult.debugMessage}")
        }
    }

    // ── Launch purchase flow ──────────────────────────────────────────────────

    fun launchPurchaseFlow(activity: Activity, annual: Boolean = false) {
        if (!PricingConfig.BILLING_ENABLED) {
            _billingState.value = BillingState.Error("Subscriptions are prepared for a future release.")
            return
        }
        val productId = if (annual) PRODUCT_PRO_ANNUAL else PRODUCT_PREMIUM_MONTHLY
        val details = _productDetails.value.firstOrNull { it.productId == productId }
        if (details == null) {
            _billingState.value = BillingState.Error("Selected subscription is not available. Check your connection.")
            return
        }

        val offerToken = details.subscriptionOfferDetails?.firstOrNull()?.offerToken ?: run {
            _billingState.value = BillingState.Error("No subscription offer available.")
            return
        }

        val productDetailsParamsList = listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(details)
                .setOfferToken(offerToken)
                .build()
        )

        val billingFlowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(productDetailsParamsList)
            .build()

        val result = billingClient.launchBillingFlow(activity, billingFlowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _billingState.value = BillingState.Error("Could not open billing: ${result.debugMessage}")
        }
    }

    // ── Purchase updates ──────────────────────────────────────────────────────

    override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { purchase -> processPurchase(purchase) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                Log.d(TAG, "Purchase cancelled by user")
                _billingState.value = BillingState.Idle
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                Log.d(TAG, "Item already owned — restoring")
                scope.launch { restorePurchases() }
            }
            else -> {
                Log.w(TAG, "Purchase error: ${result.responseCode} ${result.debugMessage}")
                AnalyticsService.purchaseFailed("code=${result.responseCode}")
                _billingState.value = BillingState.Error("Purchase failed: ${result.debugMessage}")
            }
        }
    }

    // ── Process & acknowledge purchase ────────────────────────────────────────

    private fun processPurchase(purchase: Purchase) {
        if (purchase.products.none { it == PRODUCT_PREMIUM_MONTHLY || it == PRODUCT_PRO_ANNUAL }) {
            Log.w(TAG, "Ignoring purchase with unknown product ids: ${purchase.products}")
            _billingState.value = BillingState.Error("Unsupported subscription product.")
            return
        }
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> scope.launch { verifyThenGrant(purchase) }
            Purchase.PurchaseState.PENDING -> {
                _billingState.value = BillingState.PurchasePending(
                    "Payment is pending. Premium will activate once payment is confirmed."
                )
            }
            else -> {
                Log.d(TAG, "Purchase state: ${purchase.purchaseState}")
            }
        }
    }

    /**
     * B2: Premium is granted only after the SERVER verified the purchaseToken with Google Play.
     * Acknowledgement happens after verification, so a rejected/forged purchase is never
     * confirmed. If verification is merely unavailable (offline, signed out) nothing is granted
     * and nothing is acknowledged; restorePurchases() retries on the next launch (Google gives
     * 3 days before an unacknowledged purchase is refunded).
     */
    private suspend fun verifyThenGrant(purchase: Purchase): Boolean {
        val productId = purchase.products.first { it == PRODUCT_PREMIUM_MONTHLY || it == PRODUCT_PRO_ANNUAL }
        return when (val v = verifier.verify(context.packageName, productId, purchase.purchaseToken)) {
            is PlayPurchaseVerifier.Result.Verified -> {
                if (!purchase.isAcknowledged && !acknowledgePurchase(purchase)) return false
                AnalyticsService.purchaseSuccess(productId)
                grantPremium(v.expiresAtMillis, v.verifiedAtMillis)
                true
            }
            is PlayPurchaseVerifier.Result.Rejected -> {
                Log.w(TAG, "Purchase rejected by server")
                AnalyticsService.purchaseFailed("server_rejected")
                if (subscriptionManager.isPremium()) subscriptionManager.setTier(SubscriptionTier.FREE)
                _billingState.value = BillingState.Error("This purchase could not be verified: ${v.reason}")
                false
            }
            is PlayPurchaseVerifier.Result.Unavailable -> {
                Log.w(TAG, "Verification unavailable: ${v.reason}")
                _billingState.value = BillingState.Error(
                    "${v.reason} Premium will activate as soon as the purchase is verified."
                )
                false
            }
        }
    }

    private suspend fun acknowledgePurchase(purchase: Purchase): Boolean {
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        val result = billingClient.acknowledgePurchase(params)
        return if (result.responseCode == BillingClient.BillingResponseCode.OK) {
            Log.d(TAG, "Purchase acknowledged")
            true
        } else {
            Log.w(TAG, "Acknowledge failed: ${result.debugMessage}")
            AnalyticsService.purchaseFailed("ack_failed: ${result.debugMessage}")
            _billingState.value = BillingState.Error("Purchase acknowledgement failed. Try restoring purchases.")
            false
        }
    }

    private fun grantPremium(serverExpiresAtMillis: Long, verifiedAtMillis: Long) {
        subscriptionManager.applyVerifiedEntitlement(SubscriptionTier.PREMIUM, serverExpiresAtMillis, verifiedAtMillis)
        _billingState.value = BillingState.PurchaseSuccess(SubscriptionTier.PREMIUM)
        Log.d(TAG, "Premium granted (server-verified)")
    }

    // ── Restore purchases ─────────────────────────────────────────────────────

    suspend fun restorePurchases() {
        if (!billingClient.isReady) {
            connect()
            return
        }

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        val result = billingClient.queryPurchasesAsync(params)
        // A failed query returns an empty list; that must not revoke a paid tier.
        if (result.billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            Log.w(TAG, "Purchase restore failed: ${result.billingResult.debugMessage}")
            return
        }
        val activePurchase = result.purchasesList.firstOrNull { purchase ->
            purchase.products.any { it == PRODUCT_PREMIUM_MONTHLY || it == PRODUCT_PRO_ANNUAL } &&
            purchase.purchaseState == Purchase.PurchaseState.PURCHASED
        }

        if (activePurchase != null) {
            // Restoring also goes through the server: it refreshes the signed entitlement.
            val granted = verifyThenGrant(activePurchase)
            AnalyticsService.restorePurchase(granted)
            Log.d(TAG, "Purchase restore finished granted=$granted")
        } else {
            // No active subscription — ensure tier is free
            AnalyticsService.restorePurchase(false)
            if (subscriptionManager.isPremium()) {
                subscriptionManager.setTier(SubscriptionTier.FREE)
                Log.d(TAG, "Subscription expired — reverted to FREE")
            }
        }
    }

    // ── Cleanup ───────────────────────────────────────────────────────────────

    fun destroy() {
        scope.cancel()
        if (billingClient.isReady) {
            billingClient.endConnection()
        }
    }
}
