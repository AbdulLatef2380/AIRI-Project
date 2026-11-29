package com.airi.assistant.connector

import com.airi.assistant.agent.loop.tool.ToolErrorCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorScopeCoverageTest {

    @Test fun noRequiredScopesIsAlwaysCovered() {
        assertEquals(ConnectorScopeCoverage.Covered, ConnectorScopeCoverage.evaluate(emptySet(), null))
        assertEquals(ConnectorScopeCoverage.Covered, ConnectorScopeCoverage.evaluate(setOf(" "), emptySet()))
    }

    @Test fun unreportedGrantIsUnknownNotDenied() {
        assertEquals(ConnectorScopeCoverage.Unknown, ConnectorScopeCoverage.evaluate(setOf("files.content.read"), null))
    }

    @Test fun exactGrantIsCovered() {
        assertEquals(
            ConnectorScopeCoverage.Covered,
            ConnectorScopeCoverage.evaluate(setOf("files.content.read"), setOf("files.content.read", "account_info.read")),
        )
    }

    @Test fun missingWriteScopeIsReportedByName() {
        val result = ConnectorScopeCoverage.evaluate(
            setOf("files.content.read", "files.content.write"),
            setOf("files.content.read"),
        )
        assertEquals(ConnectorScopeCoverage.Missing(setOf("files.content.write")), result)
    }

    @Test fun readOnlyGrantDoesNotCoverWriteEvenWithEmptyGrantSet() {
        assertTrue(ConnectorScopeCoverage.evaluate(setOf("Mail.ReadWrite"), emptySet()) is ConnectorScopeCoverage.Missing)
    }

    @Test fun microsoftReadWriteCoversReadAndReadBasic() {
        val granted = setOf("Mail.ReadWrite", "User.Read")
        assertEquals(ConnectorScopeCoverage.Covered, ConnectorScopeCoverage.evaluate(setOf("Mail.Read"), granted))
        assertEquals(ConnectorScopeCoverage.Covered, ConnectorScopeCoverage.evaluate(setOf("Mail.ReadBasic"), granted))
    }

    @Test fun readDoesNotCoverReadWrite() {
        assertTrue(ConnectorScopeCoverage.evaluate(setOf("Mail.ReadWrite"), setOf("Mail.Read")) is ConnectorScopeCoverage.Missing)
    }

    @Test fun comparisonIgnoresCaseAndGraphPrefix() {
        assertEquals(
            ConnectorScopeCoverage.Covered,
            ConnectorScopeCoverage.evaluate(setOf("Calendars.Read"), setOf("https://graph.microsoft.com/calendars.read")),
        )
    }

    @Test fun userActionCodesAreNeverRetryableEvenIfConnectorSaysSo() {
        for (code in listOf("auth_required", "not_connected", "permission_denied", "approval_required")) {
            assertTrue(ToolErrorCodes.isUserActionRequired(code))
            assertFalse(ToolErrorCodes.isRetryable(code, connectorSaidRetryable = true))
        }
        assertTrue(ToolErrorCodes.isRetryable("connector_failed", connectorSaidRetryable = true))
        assertFalse(ToolErrorCodes.isRetryable("connector_failed", connectorSaidRetryable = false))
    }

    @Test fun connectorAuthorizationRequiredMapsToNonRetryableAuthCode() {
        val mapped = ToolErrorCodes.fromConnector("authorization_required")
        assertEquals(ToolErrorCodes.AUTH_REQUIRED, mapped)
        assertFalse(ToolErrorCodes.isRetryable(mapped, true))
    }
}
