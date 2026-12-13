package com.airi.assistant.agent.loop.tool

import com.airi.assistant.ai.CapabilityIntentDetector
import com.airi.assistant.core.DistributionProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeToolCatalogTest {
    private val connectorSchema = ToolSchema(
        name = "connector_google_gmail_read",
        description = "Read Gmail",
        category = ToolSchema.Category.EXTERNAL,
    )

    @Test
    fun unavailableConnectorIsHiddenWhenRequestDoesNotNeedConnector() {
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.CURRENT_TIME),
            skills = emptyList(),
            connectors = listOf(RuntimeToolContract.connector(connectorSchema, available = false)),
            intent = CapabilityIntentDetector.Intent(),
        )

        assertTrue(result.schemas.any { it.name == "current_time" })
        assertFalse(result.schemas.any { it.name == connectorSchema.name })
        assertEquals(RuntimeToolCatalog.Reason.CONNECTOR_NOT_REQUESTED, result.filtered.single().reason)
    }

    @Test
    fun readyConnectorIsStillHiddenUnlessThisRequestSelectsIt() {
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = emptyList(),
            connectors = listOf(RuntimeToolContract.connector(connectorSchema, available = true)),
            intent = CapabilityIntentDetector.Intent(),
        )

        assertTrue(result.schemas.isEmpty())
        assertEquals(RuntimeToolCatalog.Reason.CONNECTOR_NOT_REQUESTED, result.filtered.single().reason)
    }

    @Test
    fun requestedReadyConnectorIsPrioritizedAheadOfUnrelatedTools() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_READ),
            connectorIds = setOf("google"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.CURRENT_TIME),
            skills = listOf(ToolSchema("skill_generic", "Generic skill")),
            connectors = listOf(
                RuntimeToolContract.connector(connectorSchema, available = true),
                RuntimeToolContract.connector(
                    connectorSchema.copy(name = "connector_github_list_repos"),
                    available = true,
                ),
            ),
            intent = intent,
        )

        assertEquals(connectorSchema.name, result.schemas.first().name)
        assertTrue(result.schemas.any { it.name == "current_time" })
        assertTrue(result.schemas.any { it.name == "skill_generic" })
        assertEquals("connector_github_list_repos", result.filtered.single().toolName)
    }

    @Test
    fun requestedWriteConnectorIsStillExposedToDispatcherGates() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_WRITE),
            connectorIds = setOf("google"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = emptyList(),
            connectors = listOf(RuntimeToolContract.connector(connectorSchema, available = true)),
            intent = intent,
        )

        assertEquals(listOf(connectorSchema.name), result.schemas.map { it.name })
    }

    @Test
    fun requestedUnavailableConnectorIsNotExposedAsExecutable() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_READ),
            connectorIds = setOf("google"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = emptyList(),
            connectors = listOf(RuntimeToolContract.connector(connectorSchema, available = false)),
            intent = intent,
        )

        assertTrue(result.schemas.isEmpty())
        assertEquals(RuntimeToolCatalog.Reason.NOT_READY, result.filtered.single().reason)
        assertEquals(connectorSchema.name, result.filtered.single().toolName)
    }

    @Test
    fun connectorOAuthScopeOverrideKeepsRegisteredActionOutOfExecutableSchemas() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_READ),
            connectorIds = setOf("google"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = emptyList(),
            connectors = listOf(RuntimeToolContract.connector(connectorSchema, available = true)),
            intent = intent,
            statusOverrides = mapOf(
                connectorSchema.name to RuntimeToolCatalog.StatusOverride(
                    RuntimeToolContract.Readiness.REQUIRES_AUTH,
                    "Google data scope is missing",
                ),
            ),
        )

        assertTrue(result.schemas.isEmpty())
        assertEquals(RuntimeToolContract.Readiness.REQUIRES_AUTH, result.candidates.single().readiness)
        assertEquals(RuntimeToolCatalog.Reason.NOT_READY, result.filtered.single().reason)
        assertEquals(RuntimeToolContract.Readiness.REQUIRES_AUTH, result.filtered.single().readiness)
        assertEquals("Google data scope is missing", result.filtered.single().detail)
        val inventory = RuntimeCapabilityInventory.from(result, emptySet())
        assertEquals(RuntimeCapabilityInventory.Availability.AUTH_REQUIRED, inventory.entries.single().availability)
    }

    @Test
    fun duplicateToolNamesAreExposedOnce() {
        val same = ToolSchema("same_tool", "builtin")
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(same),
            skills = listOf(same),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.Intent(),
        )
        assertEquals(1, result.schemas.count { it.name == "same_tool" })
    }

    @Test
    fun skillReadinessMarkerIsAdmissionStateNotJustPromptText() {
        val unavailable = ToolSchema(
            name = "skill_google_gmail",
            description = "[Skill] Gmail [READINESS=requires_connector_unhealthy: Google authorization required]",
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = listOf(unavailable),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.Intent(),
        )

        assertTrue(result.schemas.isEmpty())
        assertEquals(RuntimeToolContract.Readiness.REQUIRES_AUTH, result.candidates.single().readiness)
        assertEquals(RuntimeToolCatalog.Reason.NOT_READY, result.filtered.single().reason)
        assertEquals(RuntimeToolContract.Readiness.REQUIRES_AUTH, result.filtered.single().readiness)
        assertEquals("Google authorization required", result.filtered.single().detail)
    }

    @Test
    fun skillStatusOverrideSurvivesCatalogAndInventoryProjection() {
        val skill = ToolSchema(
            name = "skill_github_reader",
            description = "Read repository files",
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = listOf(skill),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.Intent(),
            statusOverrides = mapOf(
                skill.name to RuntimeToolCatalog.StatusOverride(
                    RuntimeToolContract.Readiness.REQUIRES_AUTH,
                    "GitHub authorization required",
                ),
            ),
        )

        assertTrue(result.schemas.isEmpty())
        assertEquals(RuntimeToolContract.Readiness.REQUIRES_AUTH, result.candidates.single().readiness)
        val inventory = RuntimeCapabilityInventory.from(result, emptySet())
        val entry = inventory.entries.single()
        assertEquals(RuntimeCapabilityInventory.Availability.AUTH_REQUIRED, entry.availability)
        assertFalse(entry.admittedToDispatcher)
        assertEquals("SkillToolBridge", entry.dispatcherRoute)
    }

    @Test
    fun inventorySeparatesRegistrationIntentSelectionExposureAndDispatchAdmission() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_READ),
            connectorIds = setOf("google"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.CURRENT_TIME),
            skills = emptyList(),
            connectors = listOf(RuntimeToolContract.connector(connectorSchema, available = false)),
            intent = intent,
        )
        val inventory = RuntimeCapabilityInventory.from(
            catalog = result,
            dispatcherAdmittedNames = setOf("current_time"),
        )

        val builtin = inventory.entries.single { it.id == "current_time" }
        assertTrue(builtin.registered)
        assertTrue(builtin.inRequestCatalog)
        assertTrue(builtin.exposedToAgent)
        assertTrue(builtin.admittedToDispatcher)

        val connector = inventory.entries.single { it.id == connectorSchema.name }
        assertTrue(connector.registered)
        assertFalse(connector.inRequestCatalog)
        assertFalse(connector.exposedToAgent)
        assertFalse(connector.admittedToDispatcher)
        assertTrue(inventory.promptBlock("Tell me about Gmail").contains("not proof that a provider"))
        assertEquals("ToolDispatcher", builtin.dispatcherRoute)
        assertEquals("ConnectorToolBridge", connector.dispatcherRoute)
    }

    @Test
    fun terminalIsCatalogedAndAgentLoopOwnsDurableContextAdmission() {
        val terminal = ToolSchema("terminal_execute", "Run a shell command")
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(terminal),
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.Intent(),
        )
        val inventory = RuntimeCapabilityInventory.from(result, emptySet())
        val terminalEntry = inventory.entries.single()

        assertTrue(result.schemas.any { it.name == "terminal_execute" })
        assertEquals(RuntimeCapabilityInventory.Availability.UNKNOWN, terminalEntry.availability)
        assertFalse(terminalEntry.exposedToAgent)
        assertTrue(inventory.promptBlock("Can you use the terminal?").contains("terminal_execute"))
    }

    @Test
    fun requestedTerminalIsPrioritizedAheadOfUnrelatedBuiltins() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.TERMINAL_EXECUTE),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.CURRENT_TIME, BuiltinTools.TERMINAL_EXECUTE, BuiltinTools.WEB_SEARCH),
            skills = emptyList(),
            connectors = emptyList(),
            intent = intent,
            requestText = "نفذ ls في terminal",
        )
        assertEquals("terminal_execute", result.schemas.first().name)
    }

    @Test
    fun requestedConnectorActionIsPrioritizedAheadOfSiblingActions() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_READ),
            connectorIds = setOf("github"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = emptyList(),
            connectors = listOf(
                RuntimeToolContract.connector(
                    ToolSchema("connector_github_list_repos", "List repositories"), available = true,
                ),
                RuntimeToolContract.connector(
                    ToolSchema("connector_github_get_file", "Read a repository file"), available = true,
                ),
            ),
            intent = intent,
            requestText = "اقرأ ملف من GitHub",
        )

        assertEquals("connector_github_get_file", result.schemas.first().name)
    }

    @Test
    fun ArabicLatestGmailRequestPrioritizesReadBeforeSiblingListAction() {
        val intent = CapabilityIntentDetector.Intent(
            capabilities = setOf(CapabilityIntentDetector.Capability.CONNECTOR_READ),
            connectorIds = setOf("google"),
        )
        val result = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = emptyList(),
            connectors = listOf(
                RuntimeToolContract.connector(
                    ToolSchema("connector_google_gmail_list", "List Gmail messages"), available = true,
                ),
                RuntimeToolContract.connector(
                    ToolSchema("connector_google_gmail_read", "Read a Gmail message"), available = true,
                ),
            ),
            intent = intent,
            requestText = "لخص آخر رسائل Gmail غير المقروءة",
        )

        assertEquals("connector_google_gmail_read", result.schemas.first().name)
        assertEquals(
            setOf("connector_google_gmail_list", "connector_google_gmail_read"),
            result.schemas.map { it.name }.toSet(),
        )
    }

    @Test
    fun GmailListAndReadRemainAvailableWithinACompactToolBudget() {
        val tools = listOf(
            ToolSchema("connector_google_gmail_list", "List Gmail messages"),
            ToolSchema("connector_google_gmail_read", "Read a Gmail message"),
        )

        val selection = ToolSchemaPromptBudget.select(tools, maxChars = 180)

        assertEquals(tools.map { it.name }, selection.tools.map { it.name })
        assertEquals(0, selection.omittedCount)
    }

    @Test
    fun sideEffectsWithoutTypedTaskRouteAreNotAdvertisedAsExecutable() {
        val result = RuntimeToolCatalog.assemble(
            builtins = BuiltinTools.ALL,
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.Intent(),
        )
        val exposed = result.schemas.mapTo(mutableSetOf()) { it.name }
        val blocked = setOf("calendar_create", "create_note", "set_alarm", "open_app", "tap", "type_text", "scroll_down", "go_back", "flashlight")

        assertTrue(exposed.intersect(blocked).isEmpty())
        assertTrue(blocked.all { name -> result.filtered.any { it.toolName == name } })
        assertFalse(exposed.contains("calendar_create"))
    }

    @Test
    fun codeTaskMakesWriteFileARequiredTool() {
        val request = "قم بإنشاء كود لآلة حاسبة كاملة بلغة python"
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.CURRENT_TIME, BuiltinTools.WRITE_FILE, BuiltinTools.WEB_SEARCH),
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.detect(request),
            requestText = request,
        )
        assertTrue(result.requiredToolNames.contains("write_file"))
    }

    @Test
    fun websiteAndAppGenerationAreExposedOnlyForTheirExplicitIntent() {
        val website = "create a website for a bakery"
        val websiteResult = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.GENERATE_WEBSITE, BuiltinTools.GENERATE_APP),
            skills = emptyList(), connectors = emptyList(),
            intent = CapabilityIntentDetector.detect(website), requestText = website,
        )
        assertTrue(websiteResult.schemas.any { it.name == "generate_website" })
        assertFalse("unexpected tools=${websiteResult.schemas.map { it.name }}", websiteResult.schemas.any { it.name == "generate_app" })
        assertTrue(websiteResult.requiredToolNames.contains("generate_website"))

        val app = "انشئ تطبيق جوال لإدارة المصروفات"
        val appResult = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.GENERATE_WEBSITE, BuiltinTools.GENERATE_APP),
            skills = emptyList(), connectors = emptyList(),
            intent = CapabilityIntentDetector.detect(app), requestText = app,
        )
        assertTrue(appResult.schemas.any { it.name == "generate_app" })
        assertFalse(appResult.schemas.any { it.name == "generate_website" })
        assertTrue(appResult.requiredToolNames.contains("generate_app"))
    }

    @Test
    fun ArabicCompoundGenerationRequestExposesEveryRequestedArtifactTool() {
        val request = "أريد إنشاء صورة وفيديو وموسيقى وعرض تقديمي وموقع وتطبيق لهذا المشروع"
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(
                BuiltinTools.GENERATE_IMAGE_FROM_PROMPT,
                BuiltinTools.GENERATE_VIDEO_FROM_PROMPT,
                BuiltinTools.GENERATE_MUSIC_FROM_PROMPT,
                BuiltinTools.GENERATE_PRESENTATION,
                BuiltinTools.GENERATE_WEBSITE,
                BuiltinTools.GENERATE_APP,
            ),
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.detect(request),
            requestText = request,
        )

        assertEquals(
            setOf(
                "generate_image_from_prompt",
                "generate_video_from_prompt",
                "generate_music_from_prompt",
                "generate_presentation",
                "generate_website",
                "generate_app",
            ),
            result.schemas.map { it.name }.toSet(),
        )
        assertTrue(result.requiredToolNames.containsAll(result.schemas.map { it.name }))
    }

    @Test
    fun plainChatDoesNotRequireWriteFile() {
        val result = RuntimeToolCatalog.assemble(
            builtins = listOf(BuiltinTools.WRITE_FILE),
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.detect("مرحبا كيف حالك"),
            requestText = "مرحبا كيف حالك",
        )
        assertFalse(result.requiredToolNames.contains("write_file"))
    }

    @Test
    fun memorySaveSkillIsCatalogedOnlyForAnExplicitMemoryWriteRequest() {
        val memorySave = ToolSchema(
            name = ToolSchema.MEMORY_SAVE_TOOL_NAME,
            description = "Save a user-requested fact to long-term memory",
            sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_EXPLICIT_REQUEST,
        )
        val ordinary = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = listOf(memorySave),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.detect("مرحبا"),
            requestText = "مرحبا",
        )
        assertFalse(ordinary.schemas.any { it.name == ToolSchema.MEMORY_SAVE_TOOL_NAME })
        assertFalse(ordinary.requiredToolNames.contains(ToolSchema.MEMORY_SAVE_TOOL_NAME))
        assertEquals(RuntimeToolCatalog.Reason.NOT_REQUESTED, ordinary.filtered.single().reason)

        val request = "احفظ هذا الرابط في الذاكرة: https://github.com/owner/repo"
        val explicit = RuntimeToolCatalog.assemble(
            builtins = emptyList(),
            skills = listOf(memorySave),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.detect(request),
            requestText = request,
        )
        assertEquals(listOf(ToolSchema.MEMORY_SAVE_TOOL_NAME), explicit.schemas.map { it.name })
        assertTrue(explicit.requiredToolNames.contains(ToolSchema.MEMORY_SAVE_TOOL_NAME))
    }

    @Test
    fun deviceToolsAreRegisteredButNotExposedForPlainChat() {
        val result = RuntimeToolCatalog.assemble(
            builtins = BuiltinTools.ALL,
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.Intent(),
        )
        assertFalse(result.schemas.any { it.name == "tap" })
        assertTrue(result.filtered.any { it.toolName == "tap" })
    }

    @Test
    fun deviceActionIntentExposesOnlyTheBoundedDeviceSurface() {
        val request = "اضغط على زر تسجيل الدخول"
        val result = RuntimeToolCatalog.assemble(
            builtins = BuiltinTools.ALL,
            skills = emptyList(),
            connectors = emptyList(),
            intent = CapabilityIntentDetector.detect(request),
            requestText = request,
        )
        if (DistributionProfile.accessibilityAutomationEnabled) {
            assertTrue(result.schemas.any { it.name == "tap" })
            assertTrue(result.requiredToolNames.contains("tap"))
        } else {
            assertFalse(result.schemas.any { it.name == "tap" })
            assertTrue(result.filtered.any { it.toolName == "tap" })
        }
        assertFalse(result.schemas.any { it.name == "create_note" })
    }
}
