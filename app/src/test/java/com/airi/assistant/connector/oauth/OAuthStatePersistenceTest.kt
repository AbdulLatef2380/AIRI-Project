package com.airi.assistant.connector.oauth

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OAuthStatePersistenceTest {

    private class FakeStore : OAuthPendingStateStore {
        var blob: String? = null
        var writes = 0
        override fun read(): String? = blob
        override fun write(blob: String): Boolean { this.blob = blob; writes++; return true }
        override fun clear() { blob = null }
    }

    private lateinit var store: FakeStore

    @Before fun setUp() {
        OAuthStateRegistry.resetForTesting()
        store = FakeStore()
        OAuthStateRegistry.install(store)
    }

    @After fun tearDown() { OAuthStateRegistry.resetForTesting() }

    @Test
    fun pendingPkceRequestSurvivesProcessDeath() {
        val auth = OAuthStateRegistry.issuePkce("dropbox", setOf("files.content.read", "account_info.read"), ownerBinding = "p1")
        OAuthStateRegistry.simulateProcessDeathForTesting()
        assertNull(OAuthStateRegistry.pendingRoute(auth.state))

        OAuthStateRegistry.install(store) // new process rehydrates

        assertEquals(OAuthStateRegistry.PendingRoute("dropbox", "p1"), OAuthStateRegistry.pendingRoute(auth.state))
        assertNotNull(OAuthStateRegistry.consumeRequest(auth.state))
        assertNull(OAuthStateRegistry.consumeRequest(auth.state))
    }

    @Test
    fun restoredRequestKeepsVerifierScopesAndOwner() {
        val auth = OAuthStateRegistry.issuePkce("github", setOf("a b", "c,d"), ownerBinding = "proj|1")
        OAuthStateRegistry.simulateProcessDeathForTesting()
        OAuthStateRegistry.install(store)

        val consumed = requireNotNull(OAuthStateRegistry.consumeRequest(auth.state))
        assertEquals("github", consumed.connectorId)
        assertEquals(setOf("a b", "c,d"), consumed.requestedScopes)
        assertEquals("proj|1", consumed.ownerBinding)
        assertTrue(requireNotNull(consumed.codeVerifier).length in 43..128)
    }

    @Test
    fun consumedStateCannotBeRedeemedAfterProcessDeath() {
        val auth = OAuthStateRegistry.issuePkce("airtable")
        assertNotNull(OAuthStateRegistry.consumeRequest(auth.state))
        OAuthStateRegistry.simulateProcessDeathForTesting()
        OAuthStateRegistry.install(store)

        assertNull(OAuthStateRegistry.consumeRequest(auth.state))
        assertFalse(OAuthStateRegistry.isPending(auth.state))
    }

    @Test
    fun expiredEntriesAreDroppedOnRehydration() {
        val old = PersistedOAuthEntry("old-state", "slack", "v", emptySet(), null, System.currentTimeMillis() - 10 * 60_000L)
        val fresh = PersistedOAuthEntry("fresh-state", "slack", null, setOf("x"), null, System.currentTimeMillis())
        store.blob = OAuthPendingStateCodec.encode(listOf(old, fresh))
        OAuthStateRegistry.install(store)

        assertNull(OAuthStateRegistry.consumeRequest("old-state"))
        assertEquals("slack", OAuthStateRegistry.consumeRequest("fresh-state")?.connectorId)
    }

    @Test
    fun corruptBlobNeverThrowsAndYieldsEmptyRegistry() {
        store.blob = "garbage\nv1|!!!|x\nv1|a|b|c|d|e|notanumber"
        OAuthStateRegistry.install(store)
        assertNull(OAuthStateRegistry.consumeRequest("garbage"))
    }

    @Test
    fun storeIsClearedWhenNoPendingEntriesRemain() {
        val s = OAuthStateRegistry.issue("box")
        assertNotNull(store.blob)
        OAuthStateRegistry.consume(s)
        assertNull(store.blob)
    }

    @Test
    fun codecRoundTripsAwkwardValues() {
        val entries = listOf(
            PersistedOAuthEntry("s1", "c1", null, emptySet(), null, 1L),
            PersistedOAuthEntry("s2", "c2", "ver_ifier-~", setOf("a|b", "ç,é"), "", 2L),
        )
        assertEquals(entries, OAuthPendingStateCodec.decode(OAuthPendingStateCodec.encode(entries)))
    }
}
