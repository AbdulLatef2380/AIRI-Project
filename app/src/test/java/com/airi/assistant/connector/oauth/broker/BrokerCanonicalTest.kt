package com.airi.assistant.connector.oauth.broker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BrokerCanonicalTest {
    /** The SAME string is pinned in functions/test/hpke.test.js: client and server must agree byte for byte. */
    @Test fun info_matches_the_server_vector() {
        val info = BrokerCanonical.sealInfo(
            kind = "refresh", uid = "u1", serverProjectId = "server-project-1", provider = "box", connectionId = "box",
            operationId = "123e4567-e89b-42d3-a456-426614174000", fingerprint = "ab12",
        )
        assertEquals(
            "AIRI-BROKER-RESULT-v2|7:refresh|2:u1|16:server-project-1|3:box|3:box|36:123e4567-e89b-42d3-a456-426614174000|4:ab12",
            String(info, Charsets.UTF_8),
        )
    }

    @Test fun delimiters_and_empty_fields_are_rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BrokerCanonical.sealInfo("a|b", "u", "project", "p", "c", "o", "f")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BrokerCanonical.sealInfo("refresh", "", "project", "p", "c", "o", "f")
        }
    }

    @Test fun fingerprint_is_sha256_hex() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", BrokerCanonical.fingerprint("abc"))
    }
}
