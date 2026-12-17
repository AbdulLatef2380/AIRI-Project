package com.airi.assistant.security

internal object ToolPermissionPolicy {
    private val declaredPermissions = mapOf(
        "current_time" to ScopedPermissionRegistry.AgentPermission.READ_DEVICE_INFO,
        "render_ui" to ScopedPermissionRegistry.AgentPermission.RENDER_UI,
        "ask_confirmation" to ScopedPermissionRegistry.AgentPermission.RENDER_UI,
        "create_skill_proposal" to ScopedPermissionRegistry.AgentPermission.MANAGE_SKILLS,
        "import_skill_proposal" to ScopedPermissionRegistry.AgentPermission.MANAGE_SKILLS,
        "read_screen" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "open_app" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        // Native message draft opens a user-visible composer; it does not send.
        "prepare_message" to ScopedPermissionRegistry.AgentPermission.TRIGGER_INTENT,
        "tap" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "type_text" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "scroll_down" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "go_back" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "calendar_read" to ScopedPermissionRegistry.AgentPermission.READ_CALENDAR,
        "calendar_create" to ScopedPermissionRegistry.AgentPermission.WRITE_CALENDAR,
        "calendar_update" to ScopedPermissionRegistry.AgentPermission.WRITE_CALENDAR,
        "calendar_delete" to ScopedPermissionRegistry.AgentPermission.WRITE_CALENDAR,
        "set_alarm" to ScopedPermissionRegistry.AgentPermission.SET_ALARM,
        "alarm_cancel" to ScopedPermissionRegistry.AgentPermission.SET_ALARM,
        "flashlight" to ScopedPermissionRegistry.AgentPermission.CONTROL_TORCH,
        "notification_post" to ScopedPermissionRegistry.AgentPermission.POST_NOTIFICATIONS,
        "search_web" to ScopedPermissionRegistry.AgentPermission.SEARCH_WEB,
        "web_search" to ScopedPermissionRegistry.AgentPermission.SEARCH_WEB,
        "fetch_url" to ScopedPermissionRegistry.AgentPermission.SEARCH_WEB,
        "browser_open" to ScopedPermissionRegistry.AgentPermission.OPEN_BROWSER,
        "notes_create" to ScopedPermissionRegistry.AgentPermission.WRITE_NOTES,
        "notes_read" to ScopedPermissionRegistry.AgentPermission.READ_FILES,
        "create_note" to ScopedPermissionRegistry.AgentPermission.WRITE_NOTES,
        "file_read" to ScopedPermissionRegistry.AgentPermission.READ_FILES,
        "write_file" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "file_write" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_presentation" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_website" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_app" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_document" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_text_artifact" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_spreadsheet" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_pdf" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "compress_files" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "process_image" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_image" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_image_from_prompt" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "process_audio" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_audio" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_music_from_prompt" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "process_video" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_video" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "generate_video_from_prompt" to ScopedPermissionRegistry.AgentPermission.WRITE_FILES,
        "terminal_execute" to ScopedPermissionRegistry.AgentPermission.EXECUTE_TERMINAL,
        "load_skill" to ScopedPermissionRegistry.AgentPermission.MANAGE_SKILLS,
        "memory_read" to ScopedPermissionRegistry.AgentPermission.READ_MEMORY,
        "memory_recall" to ScopedPermissionRegistry.AgentPermission.READ_MEMORY,
        "memory_write" to ScopedPermissionRegistry.AgentPermission.WRITE_MEMORY,
        "llm_call" to ScopedPermissionRegistry.AgentPermission.CALL_REMOTE_LLM,
        "remote_llm" to ScopedPermissionRegistry.AgentPermission.CALL_REMOTE_LLM,
        "github_api" to ScopedPermissionRegistry.AgentPermission.CALL_GITHUB_API,
        "telegram_send" to ScopedPermissionRegistry.AgentPermission.CALL_TELEGRAM_API,
        "accessibility_tap" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "accessibility_type" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "accessibility_scroll" to ScopedPermissionRegistry.AgentPermission.ACCESSIBILITY_ACTIONS,
        "intent_launch" to ScopedPermissionRegistry.AgentPermission.TRIGGER_INTENT,
        "spawn_subagent" to ScopedPermissionRegistry.AgentPermission.SPAWN_SUBAGENT,
        "cloud_sync" to ScopedPermissionRegistry.AgentPermission.CLOUD_SYNC,
        "github_get_user" to ScopedPermissionRegistry.AgentPermission.CALL_GITHUB_API,
        "github_get_repos" to ScopedPermissionRegistry.AgentPermission.CALL_GITHUB_API,
        "github_get_file" to ScopedPermissionRegistry.AgentPermission.CALL_GITHUB_API,
        "telegram_send_message" to ScopedPermissionRegistry.AgentPermission.CALL_TELEGRAM_API,
        "gmail_list_emails" to ScopedPermissionRegistry.AgentPermission.READ_EMAIL,
        "drive_search_file" to ScopedPermissionRegistry.AgentPermission.READ_DRIVE,
        "calendar_next_events" to ScopedPermissionRegistry.AgentPermission.READ_CALENDAR
    )

    // Construct the canonical builtin portion from the dispatcher catalog;
    // declared entries remain the least-privilege policy labels, while additions
    // to BuiltinTools cannot be silently omitted from the gate.
    private val permissions: Map<String, ScopedPermissionRegistry.AgentPermission> by lazy {
        val catalog = com.airi.assistant.agent.loop.tool.BuiltinTools.ALL
        val catalogNames = catalog.mapTo(linkedSetOf()) { it.name }
        catalog.mapNotNull { tool -> declaredPermissions[tool.name]?.let { tool.name to it } }
            .toMap() + declaredPermissions.filterKeys { it !in catalogNames }
    }

    /** Canonical builtin tool names; tests enforce that none silently lacks a permission mapping. */
    fun mappedToolNames(): Set<String> = permissions.keys

    fun unmappedBuiltinToolNames(): Set<String> =
        com.airi.assistant.agent.loop.tool.BuiltinTools.ALL.mapTo(linkedSetOf()) { it.name } - permissions.keys

    fun permissionFor(toolName: String): ScopedPermissionRegistry.AgentPermission? {
        val normalized = toolName.trim().lowercase()
        // ConnectorRuntimeManager performs the provider/profile/scope check;
        // this is the outer agent-loop firewall gate for dynamic connector tools.
        if (normalized.startsWith("connector_")) {
            return ScopedPermissionRegistry.AgentPermission.CALL_CONNECTOR_API
        }
        // SkillToolBridge performs manifest and capability checks after this
        // common firewall gate. Without this mapping every registered skill is
        // rejected as an unknown tool before reaching its bridge.
        if (normalized.startsWith("custom_skill_") || normalized.startsWith("skill_")) {
            return ScopedPermissionRegistry.AgentPermission.INVOKE_SKILL
        }
        return permissions[normalized]
    }
}
