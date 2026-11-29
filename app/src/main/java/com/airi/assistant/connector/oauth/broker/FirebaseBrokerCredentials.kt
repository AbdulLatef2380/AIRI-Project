package com.airi.assistant.connector.oauth.broker

import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await

/**
 * The two independent layers the Broker requires: Firebase Auth (WHO) and App Check (WHICH app on
 * WHAT device, via Play Integrity). Neither implies the other; the server rejects a call lacking either.
 */
class FirebaseBrokerCredentials : BrokerCredentialProvider {
    override suspend fun idToken(): String? =
        FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token

    override suspend fun appCheckToken(limitedUse: Boolean): String? {
        val appCheck = FirebaseAppCheck.getInstance()
        return if (limitedUse) appCheck.limitedUseAppCheckToken.await().token else appCheck.getAppCheckToken(false).await().token
    }

    override fun uid(): String? = FirebaseAuth.getInstance().currentUser?.uid

    companion object {
        /**
         * Installs Play Integrity as the App Check provider. Call once from Application.onCreate.
         * Debug builds need a debug provider registered in the Firebase console; until then Broker
         * calls from a debug build fail closed with `app_check_unavailable`.
         */
        fun installAppCheck() {
            runCatching { FirebaseAppCheck.getInstance().installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance()) }
        }
    }
}
