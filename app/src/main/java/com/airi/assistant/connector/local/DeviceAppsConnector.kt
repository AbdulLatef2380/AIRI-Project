package com.airi.assistant.connector.local

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.airi.assistant.connector.Connector
import com.airi.assistant.connector.ConnectorAgentAction
import com.airi.assistant.connector.ConnectorAgentParameter
import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorMeta
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorPermissionLevel
import com.airi.assistant.connector.ConnectorState
import com.airi.assistant.connector.ConnectorType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * DeviceAppsConnector — list and launch installed Android apps.
 *
 * Actions:
 *  - list_apps  → returns installed launchable app names + packages (max 50)
 *  - find_app   → searches by name (params["query"])
 *  - open_app   → launches by package name (params["package"])
 *  - open_url   → opens URL in default browser (params["url"])
 *
 * Category: LOCAL — no internet, no auth.
 * Integration: registered in [ConnectorBootstrap.installDefaults].
 */
class DeviceAppsConnector(private val appContext: Context) : Connector {

    override val id          = "device_apps"
    override val name        = "Device Apps"
    override val description = "List and launch apps installed on this device."
    override val type        = ConnectorType.LOCAL

    private val _state = MutableStateFlow(
        ConnectorState(connected = true, healthy = true, statusLine = "Ready")
    )

    override fun meta() = ConnectorMeta(
        id = id, name = name, description = description, type = type,
        tags = listOf("apps", "launch", "open", "browser", "url")
    )

    override fun state(): StateFlow<ConnectorState> = _state.asStateFlow()

    override fun agentActions() = listOf(
        ConnectorAgentAction("list_apps", "List launchable apps installed on this device."),
        ConnectorAgentAction("find_app", "Find an installed app by name or package.", parameters = mapOf(
            "query" to ConnectorAgentParameter(required = true, maxLength = 128)
        )),
        ConnectorAgentAction("open_app", "Launch an installed app after confirmation.", permission = ConnectorPermissionLevel.WRITE, parameters = mapOf(
            "package" to ConnectorAgentParameter(required = true, maxLength = 255)
        )),
        ConnectorAgentAction("open_url", "Open an allowed URL after confirmation.", permission = ConnectorPermissionLevel.WRITE, parameters = mapOf(
            "url" to ConnectorAgentParameter(required = true, maxLength = 2_048)
        )),
    )
    override suspend fun connect()    = _state.value
    override suspend fun disconnect() {}

    override suspend fun execute(input: ConnectorInput): ConnectorOutput =
        withContext(Dispatchers.IO) {
            val pm = appContext.packageManager
            when (val decision = DeviceActionPolicy.evaluate(input.action, input.params["url"])) {
                DeviceActionPolicy.Decision.Allowed -> Unit
                is DeviceActionPolicy.Decision.RequiresUserTakeover -> {
                    return@withContext ConnectorOutput.Failure(
                        code = "user_takeover_required",
                        message = decision.reason,
                        retryable = false
                    )
                }
                is DeviceActionPolicy.Decision.Blocked -> {
                    return@withContext ConnectorOutput.Failure(
                        code = "blocked_by_policy",
                        message = decision.reason,
                        retryable = false
                    )
                }
            }
            when (input.action) {

                "list_apps" -> {
                    // Audit 10.4: launcher activities are visible through the manifest <queries> entry;
                    // getInstalledApplications() is filtered by package visibility since Android 11.
                    val apps = pm.queryIntentActivities(launcherIntent(), 0)
                        .map    { "${it.loadLabel(pm)} (${it.activityInfo.packageName})" }
                        .distinct()
                        .sorted()
                        .take(50)
                    ConnectorOutput.Success(
                        text = "Found ${apps.size} apps",
                        data = mapOf("count" to apps.size.toString(),
                                     "apps"  to apps.joinToString(", "))
                    )
                }

                "find_app" -> {
                    val query = input.params["query"]?.lowercase()
                        ?: return@withContext ConnectorOutput.Failure(
                            "missing_param", "Required param 'query' not provided")
                    val found = pm.queryIntentActivities(launcherIntent(), 0)
                        .filter {
                            val label = it.loadLabel(pm).toString().lowercase()
                            label.contains(query) || it.activityInfo.packageName.lowercase().contains(query)
                        }
                        .distinctBy { it.activityInfo.packageName }
                        .take(10)
                        .map { "${it.loadLabel(pm)} (${it.activityInfo.packageName})" }
                    ConnectorOutput.Success(
                        text = if (found.isEmpty()) "No apps found for '$query'"
                               else "Found ${found.size}: ${found.first()}",
                        data = mapOf("count" to found.size.toString(),
                                     "results" to found.joinToString(", "))
                    )
                }

                "open_app" -> {
                    val pkg = input.params["package"]
                        ?: return@withContext ConnectorOutput.Failure(
                            "missing_param", "Required param 'package' not provided")
                    val intent = pm.getLaunchIntentForPackage(pkg)
                        ?: return@withContext ConnectorOutput.Failure(
                            "not_found", "App '$pkg' not installed or has no launcher")
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(intent)
                    ConnectorOutput.Success(text = "Launched $pkg",
                        data = mapOf("launched" to "true", "package" to pkg))
                }

                "open_url" -> {
                    val url = input.params["url"]
                        ?: return@withContext ConnectorOutput.Failure(
                            "missing_param", "Required param 'url' not provided")
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(intent)
                    ConnectorOutput.Success(text = "Opened $url",
                        data = mapOf("opened" to "true", "url" to url))
                }

                else -> ConnectorOutput.Failure("unknown_action",
                    "Unknown action '${input.action}'. Valid: list_apps, find_app, open_app, open_url")
            }
        }

    private fun launcherIntent(): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
}
