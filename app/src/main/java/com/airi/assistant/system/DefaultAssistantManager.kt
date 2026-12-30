package com.airi.assistant.system

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import com.airi.assistant.assistant.AiriInteractionService
import com.airi.assistant.domain.logging.LoggingService

object DefaultAssistantManager {

    private const val TAG               = "DefaultAssistantManager"
    const val REQUEST_ROLE_CODE         = 1001

    fun isDefaultAssistant(context: Context): Boolean {
        // Some phones bind the assistant service without reporting the role.
        if (VoiceInteractionService.isActiveService(context, ComponentName(context, AiriInteractionService::class.java))) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            return roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        }
        return false
    }

    fun isAssistantRoleAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            return roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
        }
        return false
    }

    /**
     * Android does not let an app request ROLE_ASSISTANT: that dialog closes at once without
     * showing anything. The person has to choose the assistant in system settings.
     */
    fun requestDefaultAssistant(activity: Activity) = openAssistantSettings(activity)

    /** For phones whose voice-input page has no assistant choice. */
    fun openDefaultApps(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { openAssistantSettings(context) }
    }

    fun openAssistantSettings(context: Context) {
        val intents = listOf(
            Intent("android.settings.VOICE_INPUT_SETTINGS"),
            Intent("com.android.settings.VOICE_INPUT_SETTINGS"),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        // Last resort: open main settings
        context.startActivity(
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /**
     * Opens the MIUI/HyperOS autostart settings for this app.
     *
     * Xiaomi/Redmi devices running MIUI 12+ or HyperOS restrict background
     * execution by default. The foreground services (LiveVoiceService,
     * HotwordService, ModelDownloadService) require the app to be whitelisted
     * in MIUI's autostart manager, otherwise they are killed on screen-off.
     *
     * Falls back gracefully if the intent is not available (non-Xiaomi devices).
     */
    fun openMiuiAutostartSettings(context: Context) {
        if (Build.MANUFACTURER.lowercase() != "xiaomi") return
        val intents = listOf(
            // MIUI 12 / HyperOS
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            },
            // MIUI 10/11
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                putExtra("extra_pkgname", context.packageName)
            },
            // Generic battery optimization (works on most OEMs)
            Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
            }
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(intent); return } catch (_: Exception) {}
        }
    }

    /**
     * Returns true if this device is a Xiaomi/Redmi/POCO device running MIUI or HyperOS.
     * Use this to conditionally show MIUI-specific onboarding prompts.
     */
    /**
     * Returns true for Xiaomi/Redmi/POCO devices running MIUI or HyperOS.
     * Checks MANUFACTURER, BRAND, and system properties so HyperOS devices
     * (which may report brand "Redmi" or "POCO") are covered correctly.
     */
    fun isMiuiDevice(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        val b = Build.BRAND.lowercase()
        if (m == "xiaomi" || b == "redmi" || b == "poco") return true
        return try {
            val prop    = Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java, String::class.java)
            val miui    = prop.invoke(null, "ro.miui.ui.version.name", "") as String
            val hyperOs = prop.invoke(null, "ro.mi.os.version.name",   "") as String
            miui.isNotBlank() || hyperOs.isNotBlank()
        } catch (_: Exception) { false }
    }

    /** True on HyperOS (MIUI 14+, Xiaomi 14 series onwards). */
    fun isHyperOsDevice(): Boolean = try {
        val prop    = Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java, String::class.java)
        val hyperOs = prop.invoke(null, "ro.mi.os.version.name", "") as String
        hyperOs.isNotBlank()
    } catch (_: Exception) { false }
}
