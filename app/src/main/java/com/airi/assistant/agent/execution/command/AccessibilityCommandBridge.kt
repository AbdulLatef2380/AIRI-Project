package com.airi.assistant.agent.execution.command

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import com.airi.assistant.accessibility.service.ScreenContextHolder
import com.airi.assistant.accessibility.security.AccessibilityActionGateway
import com.airi.assistant.accessibility.security.AppAllowlist
import com.airi.assistant.accessibility.security.SensitiveFieldPolicy
import com.airi.assistant.agent.execution.context.ContextProvider
import com.airi.assistant.agent.execution.node.NodeActionExecutor
import com.airi.assistant.agent.execution.node.NodeScanner
import com.airi.assistant.agent.execution.validation.TemporalValidator

object AccessibilityCommandBridge {

    /** Must be called before obtaining or traversing the active node tree. */
    private fun gate(action: String, target: String = "", userApproved: Boolean = false): CommandResult? {
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")
        val pkg = try { service.rootInActiveWindow?.packageName?.toString().orEmpty() }
        catch (_: Exception) { "" }
        return gatePackage(pkg, action, target, userApproved)
    }

    /**
     * [userApproved] is a ONE-SHOT approval for exactly this call: it lifts only the
     * "needs confirmation" decision. Denied packages / unknown packages stay refused.
     */
    private fun gatePackage(
        packageName: String,
        action: String,
        target: String = "",
        userApproved: Boolean = false
    ): CommandResult? =
        when (val decision = AccessibilityActionGateway.authorize(packageName, action, target)) {
            AccessibilityActionGateway.Decision.Allowed -> null
            is AccessibilityActionGateway.Decision.Denied -> CommandResult(false, decision.reason)
            is AccessibilityActionGateway.Decision.NeedsConfirmation ->
                if (userApproved) null
                else CommandResult(
                    success = false,
                    message = decision.reason,
                    needsConfirmation = true,
                    confirmationLabel = target.ifBlank { action }
                )
        }

    /**
     * Computes a non-reversible binding to the exact screen target for a durable
     * device-action approval. No label or argument is returned or persisted by
     * this method; callers store only the SHA-256 fingerprint.
     */
    fun targetFingerprint(
        toolName: String,
        arguments: Map<String, String>,
        fallbackPackageName: String,
    ): Pair<String, String>? {
        val service = ScreenContextHolder.serviceInstance
        val root = runCatching { service?.rootInActiveWindow }.getOrNull()
        val packageName = root?.packageName?.toString()?.takeIf { it.isNotBlank() }
            ?: fallbackPackageName.takeIf { it.isNotBlank() }
            ?: return null
        val targetNode = when (toolName) {
            "tap" -> {
                val target = arguments["target"]?.takeIf { it.isNotBlank() } ?: return null
                val picked = LabelMatcher.pick(
                    NodeScanner.collectAllNodes(root ?: return null).map { node ->
                        LabelMatcher.Candidate(
                            node,
                            listOf(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty()),
                        )
                    },
                    target,
                )
                (picked as? LabelMatcher.Pick.One)?.item ?: return null
            }
            "type_text" -> {
                val activeRoot = root ?: return null
                val editable = runCatching {
                    activeRoot.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
                }.getOrNull()?.takeIf { it.isEditable }
                    ?: NodeScanner.collectAllNodes(activeRoot).firstOrNull { it.isEditable }
                    ?: return null
                if (editable.isPassword || SensitiveFieldPolicy.isSensitive(
                        listOfNotNull(editable.hintText?.toString(), editable.contentDescription?.toString(), editable.viewIdResourceName)
                            .joinToString(" "),
                    )) return null
                editable
            }
            "scroll_down" -> NodeScanner.collectAllNodes(root ?: return null).firstOrNull { it.isScrollable } ?: return null
            else -> null
        }
        val fingerprint = if (targetNode != null) {
            NodeApprovalBinding.fingerprint(
                packageName = packageName,
                viewId = targetNode.viewIdResourceName,
                text = targetNode.text?.toString(),
                description = targetNode.contentDescription?.toString(),
                className = targetNode.className?.toString(),
            )
        } else {
            NodeApprovalBinding.fingerprint(
                packageName = packageName,
                viewId = toolName,
                text = arguments.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" },
                description = "device-action-target",
                className = "android.app.Action",
            )
        }
        return packageName to fingerprint
    }

    fun launchApp(appName: String, userApproved: Boolean = false): CommandResult {
        gate("launch_app", appName, userApproved)?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        return try {
            val context = ContextProvider.getAppContext(service)
            val packageManager = context.packageManager

            // Audit 10.4: query launchable activities (covered by <queries> in the manifest) instead of
            // getInstalledApplications(), which only returns a small subset since Android 11.
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchables = packageManager.queryIntentActivities(launcherIntent, 0)
            val picked = LabelMatcher.pick(
                launchables.map { info ->
                    LabelMatcher.Candidate(info, listOf(info.loadLabel(packageManager).toString()))
                },
                appName,
                preferShortestOnTie = true,
            )
            val targetApp = (picked as? LabelMatcher.Pick.One)?.item?.activityInfo?.applicationInfo
            if (picked is LabelMatcher.Pick.Ambiguous) {
                return CommandResult(false, "More than one app matches '$appName'; say the exact app name.")
            }
            if (targetApp != null) {
                // Audit 10.5: the app about to be opened must be allowed too, not only the current one.
                val verdict = AppAllowlist.verdictFor(targetApp.packageName)
                if (verdict != AppAllowlist.Verdict.ALLOWED) {
                    return CommandResult(
                        success = false,
                        message = AppAllowlist.denialReason(targetApp.packageName, verdict),
                        appAccessPackage = targetApp.packageName.takeIf { verdict == AppAllowlist.Verdict.UNKNOWN },
                    )
                }
                val launchIntent = packageManager.getLaunchIntentForPackage(targetApp.packageName)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                    CommandResult(true, "Launched ${targetApp.packageName}")
                } else {
                    CommandResult(false, "No launch intent for $appName")
                }
            } else {
                CommandResult(false, "App not found: $appName")
            }
        } catch (e: Exception) {
            CommandResult(false, "Failed to launch app: ${e.message}")
        }
    }

    fun search(query: String): CommandResult {
        gate("search", query)?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        return try {
            val context = ContextProvider.getAppContext(service)
            val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra("query", query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(searchIntent)
            CommandResult(true, "Search initiated: $query")
        } catch (e: Exception) {
            CommandResult(false, "Search failed: ${e.message}")
        }
    }

    /**
     * [userApproved]: set ONLY by a caller that has just obtained explicit user approval for
     * this exact click (see AccessibilityExecutionEngine.actionApprover). Default is fail-closed.
     */
    suspend fun click(target: String, userApproved: Boolean = false): CommandResult {
        gate("click", target, userApproved)?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        val root = service.rootInActiveWindow
            ?: return CommandResult(false, "No active window")
        gatePackage(root.packageName?.toString().orEmpty(), "click", target, userApproved)?.let { return it }

        val nodes = NodeScanner.collectAllNodes(root)

        // Audit 10.3: ranked match (exact, prefix, whole word, substring) and no guessing when
        // several nodes fit equally well.
        val picked = LabelMatcher.pick(
            nodes.map { node ->
                LabelMatcher.Candidate(
                    node,
                    listOf(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty())
                )
            },
            target,
        )
        if (picked is LabelMatcher.Pick.Ambiguous) {
            return CommandResult(false, "More than one element matches '$target'; be more specific.")
        }
        val targetNode = (picked as? LabelMatcher.Pick.One)?.item

        // V1: judge the element that will ACTUALLY be clicked (its own text / description /
        // view id), not only the planner's target string or the user's wording.
        // Audit 10.3: an approval is for one specific element, not for "whatever matches the text now".
        if (targetNode != null) {
            val label = listOfNotNull(
                targetNode.text?.toString(),
                targetNode.contentDescription?.toString(),
                targetNode.viewIdResourceName
            ).joinToString(" ")
            if (AccessibilityActionGateway.labelRequiresConfirmation(label)) {
                val fingerprint = NodeApprovalBinding.fingerprint(
                    packageName = root.packageName?.toString(),
                    viewId = targetNode.viewIdResourceName,
                    text = targetNode.text?.toString(),
                    description = targetNode.contentDescription?.toString(),
                    className = targetNode.className?.toString(),
                )
                if (!userApproved) {
                    NodeApprovalBinding.remember(fingerprint)
                    return CommandResult(
                        success = false,
                        message = "Explicit, request-bound user approval is required for this action.",
                        needsConfirmation = true,
                        confirmationLabel = label.take(80)
                    )
                }
                if (NodeApprovalBinding.verify(fingerprint) == NodeApprovalBinding.Verdict.MISMATCH) {
                    NodeApprovalBinding.remember(fingerprint)
                    return CommandResult(
                        success = false,
                        message = "The screen changed after approval; the element to click is different. Approval is required again.",
                        needsConfirmation = true,
                        confirmationLabel = label.take(80)
                    )
                }
            }
        }

        return if (targetNode != null) {
            val success = NodeActionExecutor.click(targetNode)
            if (success) {
                val confirmed = TemporalValidator.validateAction(service)
                CommandResult(confirmed, if (confirmed) "Clicked $target" else "Click executed but no UI change")
            } else {
                CommandResult(false, "Failed to click $target")
            }
        } else {
            CommandResult(false, "Element not found: $target")
        }
    }

    suspend fun typeText(text: String, userApproved: Boolean = false): CommandResult {
        gate("type_text", userApproved = userApproved)?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        val root = service.rootInActiveWindow
            ?: return CommandResult(false, "No active window")
        gatePackage(root.packageName?.toString().orEmpty(), "type_text", userApproved = userApproved)?.let { return it }

        // Audit 10.6: target the field that actually has input focus; only fall back to the
        // first editable field when nothing is focused.
        val focused = runCatching { root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) }
            .getOrNull()?.takeIf { it.isEditable }
        val editable = focused
            ?: NodeScanner.collectAllNodes(root).find { it.isEditable }
            ?: return CommandResult(false, "No editable field found")

        if (editable.isPassword) {
            return CommandResult(false, "Refused: the agent never fills password fields.")
        }
        val fieldLabel = listOfNotNull(
            editable.hintText?.toString(),
            editable.contentDescription?.toString(),
            editable.viewIdResourceName,
        ).joinToString(" ")
        if (!userApproved && SensitiveFieldPolicy.isSensitive(fieldLabel)) {
            return CommandResult(
                success = false,
                message = "Explicit, request-bound user approval is required to type into this field.",
                needsConfirmation = true,
                confirmationLabel = fieldLabel.take(80),
            )
        }

        val success = NodeActionExecutor.typeText(editable, text)
        // The typed text is deliberately NOT echoed: tool results enter the model context and logs.
        return CommandResult(success, if (success) "Typed ${text.length} characters" else "Failed to type text")
    }

    fun performBack(userApproved: Boolean = false): CommandResult {
        gate("go_back", userApproved = userApproved)?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        return try {
            val success = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            CommandResult(success)
        } catch (e: Exception) {
            CommandResult(false, e.message)
        }
    }

    fun performHome(): CommandResult {
        gate("go_home")?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        return try {
            val success = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            CommandResult(success, "Navigated home")
        } catch (e: Exception) {
            CommandResult(false, e.message)
        }
    }

    fun performRecents(): CommandResult {
        gate("open_recents")?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        return try {
            val success = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            CommandResult(success, "Opened recents")
        } catch (e: Exception) {
            CommandResult(false, e.message)
        }
    }

    fun scrollUp(): CommandResult = performScroll("up")
    fun scrollDown(userApproved: Boolean = false): CommandResult = performScroll("down", userApproved)
    fun scrollLeft(): CommandResult = performScroll("left")
    fun scrollRight(): CommandResult = performScroll("right")

    private fun performScroll(direction: String, userApproved: Boolean = false): CommandResult {
        gate("scroll_$direction", userApproved = userApproved)?.let { return it }
        val service = ScreenContextHolder.serviceInstance
            ?: return CommandResult(false, "Accessibility not connected")

        val root = service.rootInActiveWindow
            ?: return CommandResult(false, "No active window")
        gatePackage(root.packageName?.toString().orEmpty(), "scroll_$direction", userApproved = userApproved)?.let { return it }

        val nodes = NodeScanner.collectAllNodes(root)
        val scrollable = nodes.find { it.isScrollable }
            ?: return CommandResult(false, "No scrollable element found")

        val action = when (direction) {
            "up" -> android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            "down" -> android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            "left" -> android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            "right" -> android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else -> return CommandResult(false, "Unknown scroll direction: $direction")
        }

        return try {
            val success = scrollable.performAction(action)
            CommandResult(success, if (success) "Scrolled $direction" else "Scroll failed")
        } catch (e: Exception) {
            CommandResult(false, "Scroll failed: ${e.message}")
        }
    }
}
