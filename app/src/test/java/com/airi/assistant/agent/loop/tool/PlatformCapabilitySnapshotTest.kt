package com.airi.assistant.agent.loop.tool

import com.airi.assistant.ai.context.ContextBudget
import com.airi.assistant.execution.Capability
import com.airi.assistant.execution.CapabilityConfidence
import com.airi.assistant.execution.CapabilityStatus
import com.airi.assistant.execution.ModelAvailability
import com.airi.assistant.execution.ModelCapabilityDescriptor
import com.airi.assistant.execution.ModelFeasibility
import com.airi.assistant.execution.ModelReadiness
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformCapabilitySnapshotTest {
    private fun modelDescriptor(
        imageStatus: CapabilityStatus = CapabilityStatus.UNKNOWN,
        readiness: ModelReadiness = ModelReadiness(),
    ) = ModelCapabilityDescriptor(
        modelId = "gemma-2-2b-it-Q4_K_M.gguf",
        displayName = "Local Gemma",
        providerId = "local",
        runtimeId = "llama.cpp",
        declared = mapOf(Capability.IMAGE_UNDERSTANDING to imageStatus),
        runtime = mapOf(Capability.IMAGE_UNDERSTANDING to imageStatus),
        confidence = CapabilityConfidence.VERIFIED,
        readiness = readiness,
    )

    @Test
    fun assemblyPreservesProducerProvenanceInsteadOfInventingFreshness() {
        val snapshot = PlatformCapabilitySnapshot.from(
            RuntimeCapabilityInventory(
                listOf(
                    RuntimeCapabilityInventory.Entry(
                        id = "connector_google",
                        family = RuntimeCapabilityInventory.Family.CONNECTOR,
                        registered = true,
                        availability = RuntimeCapabilityInventory.Availability.READY,
                        inRequestCatalog = true,
                        exposedToAgent = true,
                        admittedToDispatcher = true,
                        source = "GoogleAuthService",
                        verifiedAtEpochMs = 123L,
                    ),
                ),
            ),
            generatedAtEpochMs = 999L,
        )

        assertEquals("GoogleAuthService", snapshot.entries.single().source)
        assertEquals(123L, snapshot.entries.single().verifiedAtEpochMs)
        assertEquals(PlatformCapabilitySnapshot.FactFreshness.UNKNOWN, snapshot.entries.single().freshness)
    }

    @Test
    fun promptContainsAllRuntimeFamiliesAndKeepsOmittedStateDistinct() {
        val inventory = RuntimeCapabilityInventory(
            listOf(
                RuntimeCapabilityInventory.Entry(
                    id = "connector_google_gmail_read",
                    family = RuntimeCapabilityInventory.Family.CONNECTOR,
                    registered = true,
                    availability = RuntimeCapabilityInventory.Availability.AUTH_REQUIRED,
                    inRequestCatalog = true,
                    exposedToAgent = false,
                    admittedToDispatcher = false,
                    detail = "OAuth scope is missing",
                ),
                RuntimeCapabilityInventory.Entry(
                    id = "skill:research_agent",
                    family = RuntimeCapabilityInventory.Family.SKILL,
                    registered = true,
                    availability = RuntimeCapabilityInventory.Availability.READY,
                    inRequestCatalog = false,
                    exposedToAgent = false,
                    admittedToDispatcher = false,
                    detail = "Omitted by context budget",
                ),
            ),
        )
        val snapshot = PlatformCapabilitySnapshot.from(
            inventory = inventory,
            activeModelId = "local-model",
            activeProviderId = "local",
            contextBudget = ContextBudget.UNLOADED,
            agentEntries = listOf(
                PlatformCapabilitySnapshot.Entry("research_agent", PlatformCapabilitySnapshot.Family.AGENT, "registered", true, false, false)
            ),
            memoryEntries = listOf(
                PlatformCapabilitySnapshot.Entry("memory.semantic_retrieval", PlatformCapabilitySnapshot.Family.MEMORY, "not_ready", true, true, true)
            ),
        )
        val prompt = snapshot.promptBlock()
        assertTrue(prompt.contains("connector_google_gmail_read"))
        assertTrue(prompt.contains("auth_required"))
        assertTrue(prompt.contains("skill:research_agent"))
        assertTrue(prompt.contains("research_agent"))
        assertTrue(prompt.contains("memory.semantic_retrieval"))
        assertTrue(prompt.contains("exposed=false"))
        assertTrue(prompt.contains("OAuth scope is missing"))
    }

    @Test
    fun promptRedactsCredentialLikeValues() {
        val snapshot = PlatformCapabilitySnapshot(
            entries = listOf(
                PlatformCapabilitySnapshot.Entry(
                    id = "connector_github",
                    family = PlatformCapabilitySnapshot.Family.CONNECTOR,
                    status = "ready",
                    registered = true,
                    exposed = true,
                    admitted = true,
                    detail = "authorization=ghp_example_secret token=do-not-show",
                ),
            ),
        )
        val prompt = snapshot.promptBlock()
        assertFalse(prompt.contains("ghp_example_secret"))
        assertFalse(prompt.contains("do-not-show"))
        assertTrue(prompt.contains("[redacted]"))
    }

    @Test
    fun identityViewIsBroadButOrdinaryViewIsTaskRelevant() {
        val snapshot = PlatformCapabilitySnapshot(
            entries = listOf(
                PlatformCapabilitySnapshot.Entry("terminal_execute", PlatformCapabilitySnapshot.Family.BUILTIN, "blocked", true, false, false),
                PlatformCapabilitySnapshot.Entry("connector_github_read", PlatformCapabilitySnapshot.Family.CONNECTOR, "ready", true, true, true),
            ),
        )

        val identity = snapshot.identityPromptBlock()
        val ordinary = snapshot.promptBlock("اكتب ملخصًا عن هذا النص")
        assertTrue(identity.contains("terminal_execute"))
        assertTrue(identity.contains("connector_github_read"))
        assertTrue(ordinary.contains("connector_github_read"))
        assertFalse(ordinary.contains("terminal_execute"))
    }

    @Test
    fun contextOmittedIsNotConfusedWithUnavailableOrUnregistered() {
        val inventory = RuntimeCapabilityInventory(
            listOf(
                RuntimeCapabilityInventory.Entry(
                    id = "connector_github_list_repos",
                    family = RuntimeCapabilityInventory.Family.CONNECTOR,
                    registered = true,
                    availability = RuntimeCapabilityInventory.Availability.CONTEXT_OMITTED,
                    inRequestCatalog = true,
                    exposedToAgent = false,
                    admittedToDispatcher = false,
                ),
            ),
        )
        val prompt = PlatformCapabilitySnapshot.from(inventory).promptBlock()
        assertTrue(prompt.contains("status=context_omitted"))
        assertTrue(prompt.contains("context_omitted=selected candidate removed"))
        assertTrue(prompt.contains("registered=true"))
        assertTrue(prompt.contains("exposed=false"))
    }

    @Test
    fun turnExposureSnapshotDistinguishesReadyBlockedAndContextOmitted() {
        val block = PlatformCapabilitySnapshot(emptyList()).turnExposureBlock(
            candidateToolNames = listOf("write_file", "terminal_execute", "connector_github_read"),
            permittedToolNames = listOf("write_file", "connector_github_read"),
            exposedToolNames = listOf("write_file"),
            omittedToolNames = listOf("connector_github_read"),
        )

        assertTrue(block.contains("write_file: registered=true; ready=true; exposed=true"))
        assertTrue(block.contains("terminal_execute: registered=true; ready=false; exposed=false"))
        assertTrue(block.contains("status=blocked_by_policy"))
        assertTrue(block.contains("connector_github_read: registered=true; ready=true; exposed=false"))
        assertTrue(block.contains("status=context_omitted"))
        assertTrue(block.contains("next_action=shorten_request_or_use_larger_context"))
    }

    @Test
    fun turnExposureSnapshotIsPresentWithoutPrebuiltPlatformSnapshot() {
        val block = PlatformCapabilitySnapshot(emptyList()).turnExposureBlock(
            candidateToolNames = listOf("write_file"),
            permittedToolNames = emptyList(),
            exposedToolNames = emptyList(),
            omittedToolNames = emptyList(),
        )

        assertTrue(block.startsWith("AIRI TURN TOOL EXPOSURE SNAPSHOT"))
        assertTrue(block.contains("registered=true"))
        assertTrue(block.contains("exposed=false"))
        assertTrue(block.contains("blocked_reason="))
    }

    @Test
    fun modelFactsDistinguishRegisteredButUnloadedFromReady() {
        val snapshot = PlatformCapabilitySnapshot.from(
            inventory = RuntimeCapabilityInventory(emptyList()),
            modelFacts = PlatformCapabilitySnapshot.ModelFacts.from(
                modelDescriptor(
                    readiness = ModelReadiness(
                        availability = ModelAvailability.UNAVAILABLE,
                        feasibility = ModelFeasibility.INSUFFICIENT_RESOURCES,
                    ),
                ),
            ),
        )

        val prompt = snapshot.promptBlock("استخدم النموذج المحلي")
        assertTrue(prompt.contains("readiness=unavailable"))
        assertTrue(prompt.contains("feasibility=insufficient_resources"))
        assertTrue(prompt.contains("gemma-2-2b-it-Q4_K_M.gguf"))
    }

    @Test
    fun declaredImageSupportWithUnavailableRuntimeIsNotAdvertisedAsReady() {
        val snapshot = PlatformCapabilitySnapshot.from(
            inventory = RuntimeCapabilityInventory(emptyList()),
            modelFacts = PlatformCapabilitySnapshot.ModelFacts.from(
                modelDescriptor(CapabilityStatus.TEMPORARILY_UNAVAILABLE),
            ),
        )

        val prompt = snapshot.promptBlock("حلل الصورة")
        assertTrue(prompt.contains("image_understanding=temporarily_unavailable"))
        assertTrue(prompt.contains("Never claim execution"))
    }

    @Test
    fun connectorPermissionAndTerminalPolicyRemainDistinctFromConnection() {
        val inventory = RuntimeCapabilityInventory(
            listOf(
                RuntimeCapabilityInventory.Entry(
                    id = "connector_github_read",
                    family = RuntimeCapabilityInventory.Family.CONNECTOR,
                    registered = true,
                    availability = RuntimeCapabilityInventory.Availability.READY,
                    inRequestCatalog = true,
                    exposedToAgent = true,
                    admittedToDispatcher = true,
                ),
                RuntimeCapabilityInventory.Entry(
                    id = "connector_github_write",
                    family = RuntimeCapabilityInventory.Family.CONNECTOR,
                    registered = true,
                    availability = RuntimeCapabilityInventory.Availability.PERMISSION_REQUIRED,
                    inRequestCatalog = true,
                    exposedToAgent = false,
                    admittedToDispatcher = false,
                    detail = "Write scope revoked",
                ),
                RuntimeCapabilityInventory.Entry(
                    id = "terminal_execute",
                    family = RuntimeCapabilityInventory.Family.BUILTIN,
                    registered = true,
                    availability = RuntimeCapabilityInventory.Availability.BLOCKED,
                    inRequestCatalog = true,
                    exposedToAgent = false,
                    admittedToDispatcher = false,
                    detail = "Sandbox execution policy blocks this action",
                ),
            ),
        )

        val prompt = PlatformCapabilitySnapshot.from(inventory).promptBlock(
            "نفذ connector_github_write و terminal_execute",
        )
        assertTrue(prompt.contains("connector_github_read"))
        assertTrue(prompt.contains("connector_github_write"))
        assertTrue(prompt.contains("status=permission_required"))
        assertTrue(prompt.contains("terminal_execute"))
        assertTrue(prompt.contains("status=blocked"))
        assertTrue(prompt.contains("permitted=false"))
    }

    @Test
    fun oauthScopesRemainTypedAndMissingGrantIsNotReady() {
        val snapshot = PlatformCapabilitySnapshot.from(
            RuntimeCapabilityInventory(
                listOf(
                    RuntimeCapabilityInventory.Entry(
                        id = "connector_github_write",
                        family = RuntimeCapabilityInventory.Family.CONNECTOR,
                        registered = true,
                        availability = RuntimeCapabilityInventory.Availability.AUTH_REQUIRED,
                        inRequestCatalog = true,
                        exposedToAgent = false,
                        admittedToDispatcher = false,
                        requiredOAuthScopes = setOf("repo"),
                        grantedOAuthScopes = emptySet(),
                    ),
                ),
            ),
        )

        val prompt = snapshot.promptBlock("اكتب إلى GitHub")
        assertTrue(prompt.contains("required_oauth_scopes=repo"))
        assertTrue(prompt.contains("granted_oauth_scopes="))
        assertTrue(prompt.contains("status=auth_required"))
        assertTrue(!prompt.contains("ghp_"))
        assertTrue(!prompt.contains("api_key"))
    }
}
