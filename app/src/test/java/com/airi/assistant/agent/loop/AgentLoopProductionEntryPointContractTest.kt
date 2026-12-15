package com.airi.assistant.agent.loop

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM-safe regression check for the actual foreground-chat entry point. The
 * Android-facing DurableTaskManager cannot be constructed in a plain JVM test,
 * so this verifies the production call site and its ownership inputs directly.
 */
class AgentLoopProductionEntryPointContractTest {
    @Test
    fun chatViewModelCreatesDurableContextFromTheProductionEntryPoint() {
        val source = File(repoRoot(), "app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt")
            .readText()
        val creation = source.indexOf("AgentLoopTaskRuntime(")
        assertTrue("ChatViewModel must instantiate the foreground task runtime", creation >= 0)
        val callSite = source.substring(creation, (creation + 1200).coerceAtMost(source.length))
        assertTrue("the task runtime must use ServiceLocator's durable manager", callSite.contains("ServiceLocator.durableTaskManager"))
        assertTrue("task scope must use the active project", callSite.contains("projectId = activeProjectId"))
        assertTrue("task ownership must retain the source session", callSite.contains("sourceSessionId = sessionId"))
        assertTrue("task ownership must retain the source message", callSite.contains("sourceMessageId = userMessage.id"))
        assertTrue("the entry point must create context for the requested tool", callSite.contains(".createFor(toolName)"))
    }

    @Test
    fun serviceLocatorKeepsGraphRuntimeOutsideProductionWiring() {
        val root = repoRoot()
        val source = File(root, "app/src/main/java/com/airi/assistant/core/ServiceLocator.kt").readText()
        assertTrue(source.contains("ExecutionGraphRuntime is not part of production wiring."))
        assertFalse("graph runtime must not be imported as production code", Regex("^import .*ExecutionGraphRuntime", RegexOption.MULTILINE).containsMatchIn(source))
        assertFalse("graph runtime must not be instantiated by ServiceLocator", Regex("(?:val|var)\\s+executionGraphRuntime\\b").containsMatchIn(source))
        assertFalse("the unused UCL engine must not ship in the production source set", File(root, "app/src/main/java/com/airi/assistant/core/UnifiedCognitiveLoop.kt").exists())
        assertFalse("the dead graph executor must not ship in the production source set", File(root, "app/src/main/java/com/airi/assistant/agent/execution/runtime/ExecutionGraphRuntime.kt").exists())
        assertFalse("the dead adaptive graph wrapper must not ship in the production source set", File(root, "app/src/main/java/com/airi/assistant/agent/execution/runtime/AdaptiveGraphEngine.kt").exists())
        assertFalse("its unattached watchdog must not ship in the production source set", File(root, "app/src/main/java/com/airi/assistant/crash/ExecutionWatchdog.kt").exists())
        assertFalse("the removed graph plan converter must not return", File(root, "app/src/main/java/com/airi/assistant/agent/planning/ActionPlanExtensions.kt").exists())

        val kotlinSources = File(repoRoot(), "app/src/main/java").walkTopDown().filter { it.extension == "kt" }
        assertFalse(
            "UnifiedCognitiveLoop is not an active production execution path",
            kotlinSources.any { file ->
                val text = file.readText()
                Regex("\\bUnifiedCognitiveLoop\\s*\\(").containsMatchIn(text) ||
                    Regex("\\bUnifiedCognitiveLoop\\.getInstance").containsMatchIn(text)
            },
        )
    }

    @Test
    fun periodicBackgroundWorkerIsNarrowAndUsesFirewallGatedToolExecutor() {
        val root = repoRoot()
        val worker = File(root, "app/src/main/java/com/airi/assistant/ai/agent/background/AgentWorker.kt").readText()
        val executor = File(root, "app/src/main/java/com/airi/assistant/ai/tools/ToolExecutor.kt").readText()
        assertTrue(worker.contains("ToolExecutor(appContext)"))
        assertTrue(worker.contains("ToolCall(\"github_get_user\""))
        assertTrue(worker.contains("ToolCall(\"gmail_list_emails\""))
        val gateIndex = executor.indexOf("firewall.guard(agentId, toolCall.toolName)")
        val dispatchIndex = executor.indexOf("registry.getToolByName(toolCall.toolName)")
        assertTrue("ToolExecutor must gate before resolving or dispatching a tool", gateIndex >= 0 && dispatchIndex > gateIndex)
    }

    @Test
    fun reachableAgentSurfacesUseNamedEntrypointsAndTheSharedToolAdmissionBoundary() {
        val root = repoRoot()
        val locator = File(root, "app/src/main/java/com/airi/assistant/core/ServiceLocator.kt").readText()
        val chat = File(root, "app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt").readText()
        val scheduled = File(root, "app/src/main/java/com/airi/assistant/agent/scheduler/ScheduledAgentWorker.kt").readText()
        val voice = File(root, "app/src/main/java/com/airi/assistant/voice/LiveVoiceService.kt").readText()
        val agentLoop = File(root, "app/src/main/java/com/airi/assistant/agent/loop/AgentLoop.kt").readText()
        val executor = File(root, "app/src/main/java/com/airi/assistant/ai/tools/ToolExecutor.kt").readText()
        val skillService = File(root, "app/src/main/java/com/airi/assistant/domain/skill/SkillService.kt").readText()
        val worker = File(root, "app/src/main/java/com/airi/assistant/ai/agent/background/AgentWorker.kt").readText()

        assertTrue("ServiceLocator owns one production orchestrator", locator.contains("val productionOrchestrator: ProductionAgentOrchestrator by lazy"))
        assertTrue("scheduled work must use the shared production orchestrator", scheduled.contains("ServiceLocator.productionOrchestrator"))
        assertTrue("voice execution must use the shared production orchestrator", voice.contains("ServiceLocator.productionOrchestrator"))
        assertTrue("foreground chat must enter through AgentLoop", chat.contains("AgentLoop(\n"))
        assertTrue("foreground chat must inject the shared sandbox", chat.contains("agentSandbox          = com.airi.assistant.core.ServiceLocator.agentSandbox"))
        assertTrue(
            "the deterministic current-time shortcut must pass the same sandbox guard before dispatch",
            Regex("ctx.guardTool\\(\\\"current_time\\\"\\)\\s*dispatcher.execute\\(\\s*\\\"current_time\\\"").containsMatchIn(agentLoop),
        )
        val nativeStart = agentLoop.indexOf("if (toolName in NATIVE_DEVICE_RUNTIME_TOOLS)")
        val nativeGuard = agentLoop.indexOf("ctx.guardTool(toolName)", nativeStart)
        val nativeDispatch = agentLoop.indexOf("dispatcher.execute(", nativeStart)
        assertTrue("approved native device dispatch must re-check permission before execution", nativeStart >= 0 && nativeGuard > nativeStart && nativeDispatch > nativeGuard)
        assertTrue("all legacy/background ToolExecutor callers share ServiceLocator's firewall", executor.contains("private val firewall = ServiceLocator.executionFirewall"))
        assertTrue("skill execution must use the firewall-gated ToolExecutor", skillService.contains("ToolExecutor(context)"))
        assertTrue("legacy skill execution must publish a canonical tool request", skillService.contains("ExecutionStatusBus.onToolRequested"))
        assertTrue("legacy skill execution must publish a canonical tool terminal", skillService.contains("ExecutionStatusBus.onToolCompleted"))
        assertTrue("AgentLoop graph traces must retain the caller-owned message identity", agentLoop.contains("messageId = messageId.toLongOrNull()"))
        assertTrue("periodic background execution must use the firewall-gated ToolExecutor", worker.contains("ToolExecutor(appContext)"))
    }

    @Test
    fun chatCompositionAndRemoteRegistryStartupHaveExplicitBoundaries() {
        val root = repoRoot()
        val chat = File(root, "app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt").readText()
        val app = File(root, "app/src/main/java/com/airi/assistant/app/AIRIApplication.kt").readText()
        val registry = File(root, "app/src/main/java/com/airi/assistant/ai/remote/RemoteModelRegistry.kt").readText()
        assertTrue("ChatViewModel must own the active dispatcher", chat.contains("ToolDispatcher("))
        assertTrue("the active dispatcher must be injected into AgentLoop", Regex("dispatcher\\s*=\\s*toolDispatcher").containsMatchIn(chat))
        assertTrue("the active dispatcher must receive the skill bridge", chat.contains("skillToolBridge = skillToolBridge"))
        assertTrue("the active dispatcher must receive the connector bridge", chat.contains("connectorToolBridge = connectorToolBridge"))
        assertTrue("the active AgentLoop must use the shared sandbox", chat.contains("agentSandbox          = com.airi.assistant.core.ServiceLocator.agentSandbox"))
        assertFalse("an unused alternate graph factory must not be claimed as the production entry", chat.contains("ChatExecutionGraphFactory"))
        assertFalse("chat must not eagerly construct its unused secondary orchestrator", chat.contains("ServiceLocator.productionOrchestrator"))
        assertFalse("chat documentation must not claim the deleted cognitive loop is wired", chat.contains("UnifiedCognitiveLoop"))
        val locator = File(root, "app/src/main/java/com/airi/assistant/core/ServiceLocator.kt").readText()
        assertFalse("ServiceLocator must not wire the orphaned planner adapter", locator.contains("val plannerAdaptationEngine:"))
        assertFalse("ServiceLocator must not expose an unused graph planner", locator.contains("val planGenerator:"))
        assertFalse("remote registry migration must not run synchronously in Application.onCreate", app.contains("RemoteModelRegistry.init(this)"))
        assertTrue(app.contains("RemoteModelRegistry.init(applicationContext)"))
        assertTrue(registry.contains("initializationState: StateFlow<InitializationState>"))
        assertTrue(registry.contains("if (!isReady) return emptyList()"))
        assertTrue(app.contains("data class DeferredStartupStatus("))
        assertTrue(app.contains("Phase.DEGRADED"))
        assertTrue(app.contains("runDeferredStage(\"remote_model_registry\")"))
        assertTrue(app.contains("runDeferredStage(\"rag\")"))
        assertTrue(app.contains("runDeferredStage(\"approval_recovery\")"))
        val durableRecoveryBarrier = app.indexOf("Durable task recovery barrier complete")
        val globalAgentFeed = app.indexOf("GlobalAgentEventDispatcher.start()")
        assertTrue("durable task recovery must be forced during startup", app.contains("ServiceLocator.durableTaskManager"))
        assertTrue(
            "durable recovery must complete before global/deferred work can open new tasks",
            durableRecoveryBarrier >= 0 && globalAgentFeed > durableRecoveryBarrier,
        )
        val deferredStart = app.indexOf("// ── : Non-critical startup")
        val asyncInitializer = app.indexOf("applicationScope.launch {", deferredStart)
        assertTrue("noncritical initialization must start in the application IO scope", deferredStart >= 0 && asyncInitializer > deferredStart)
        val deferredBody = app.substring(asyncInitializer)
        listOf(
            "runDeferredStage(\"growth_managers\")",
            "runDeferredStage(\"runtime_health_monitor\")",
            "runDeferredStage(\"subagent_system\")",
            "runDeferredStage(\"permission_governance\")",
        ).forEach { stage -> assertTrue("$stage must remain independently failure-isolated", deferredBody.contains(stage)) }
        assertTrue("runtime health polling must not start synchronously on the main thread", app.indexOf("ServiceLocator.runtimeHealthMonitor.start()") > asyncInitializer)
        assertTrue("sub-agent graph construction must not run synchronously on the main thread", app.indexOf("ServiceLocator.initSubAgentSystem()") > asyncInitializer)
        assertTrue("permission graph construction must not run synchronously on the main thread", app.indexOf("ServiceLocator.permissionGovernanceLayer", asyncInitializer) > asyncInitializer)
    }

    @Test
    fun confirmationProtocolUsesTypedCallbackAndHasNoLegacyMarkerParsing() {
        val loop = File(repoRoot(), "app/src/main/java/com/airi/assistant/agent/loop/AgentLoop.kt").readText()
        val dispatcher = File(repoRoot(), "app/src/main/java/com/airi/assistant/agent/loop/tool/ToolDispatcher.kt").readText()
        val chat = File(repoRoot(), "app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt").readText()
        assertTrue("AgentLoop must expose typed approval requests", loop.contains("onApprovalRequested: suspend (ConfirmationRequest)"))
        assertTrue("ToolDispatcher consent must carry a typed payload", dispatcher.contains("confirmationRequest = ToolConfirmationRequest("))
        val legacyMarker = "CONFIRMATION_" + "REQUIRED|"
        assertFalse("AgentLoop must not emit the old marker", loop.contains(legacyMarker))
        assertFalse("ChatViewModel must not parse the old marker", chat.contains(legacyMarker))
        assertFalse("approval decisions must not be inferred from user-facing text", loop.contains("startsWith(\"User confirmed\")"))
    }

    @Test
    fun externalContentApprovalKeepsTerminalAndFileWriteKindsDistinct() {
        val loop = File(repoRoot(), "app/src/main/java/com/airi/assistant/agent/loop/AgentLoop.kt").readText()
        val mappingStart = loop.indexOf("kind = when (toolName)")
        assertTrue("external-content approval must use an explicit typed kind mapping", mappingStart >= 0)
        val mapping = loop.substring(mappingStart, (mappingStart + 420).coerceAtMost(loop.length))
        assertTrue("terminal_execute must remain a terminal approval", mapping.contains("\"terminal_execute\" ->"))
        assertTrue("write_file must use the project-file approval domain", mapping.contains("\"write_file\" ->"))
        assertTrue("write_file must not be represented as a terminal approval", !mapping.contains("\"write_file\" -> com.airi.assistant.agent.loop.tool.ApprovalKind.TERMINAL"))
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            if (dir != null && File(dir, "app").isDirectory && File(dir, "gradlew").isFile) return dir!!
            dir = dir?.parentFile
        }
        error("Repository root with app/ and gradlew not found from ${System.getProperty("user.dir")}")
    }
}
