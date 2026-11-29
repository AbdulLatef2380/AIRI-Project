package com.airi.assistant.connector.oauth.broker

import com.airi.assistant.connector.oauth.engine.OAuthRedirectResolver
import com.airi.assistant.connector.oauth.engine.RedirectRequirement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokerProviderSpecsTest {
    @Test fun rollout_order_activates_only_box_asana_todoist_and_never_zapier_or_figma() {
        assertEquals(listOf("box", "asana", "todoist"), BrokerProviderSpecs.all.map { it.connectorId })
        assertNull(BrokerProviderSpecs.get("zapier"))
        assertNull(BrokerProviderSpecs.get("figma"))
    }

    @Test fun every_broker_provider_needs_a_verified_https_app_link_never_a_custom_scheme() {
        BrokerProviderSpecs.all.forEach { assertEquals(RedirectRequirement.HTTPS_APP_LINK, it.redirect) }
        val none = OAuthRedirectResolver.resolve(RedirectRequirement.HTTPS_APP_LINK, "", allowUnverifiedCustomScheme = true)
        assertEquals(OAuthRedirectResolver.Resolution.AppLinkHostRequired, none)
    }

    @Test fun configured_for_build_requires_broker_url_client_id_and_host() {
        val box = BrokerProviderSpecs.box
        val id = { _: String -> "client" }
        assertTrue(BrokerAuthorization.isConfiguredForBuild(box, id, "airi.web.app", "https://r-p.cloudfunctions.net"))
        assertFalse(BrokerAuthorization.isConfiguredForBuild(box, id, "airi.web.app", ""))
        assertFalse(BrokerAuthorization.isConfiguredForBuild(box, id, "airi.web.app", "http://insecure.example"))
        assertFalse(BrokerAuthorization.isConfiguredForBuild(box, { "" }, "airi.web.app", "https://r-p.cloudfunctions.net"))
        assertFalse(BrokerAuthorization.isConfiguredForBuild(box, id, "", "https://r-p.cloudfunctions.net"))
    }

    @Test fun authorize_url_is_percent_encoded_and_carries_no_secret() {
        val url = BrokerAuthorization.buildUrl("https://p.test/authorize", linkedMapOf("client_id" to "c", "redirect_uri" to "https://h/oauth/callback", "scope" to "a b"))
        assertEquals("https://p.test/authorize?client_id=c&redirect_uri=https%3A%2F%2Fh%2Foauth%2Fcallback&scope=a%20b", url)
        assertFalse(url.contains("secret", ignoreCase = true))
    }
}
