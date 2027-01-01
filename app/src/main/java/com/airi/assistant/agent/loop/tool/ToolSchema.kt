package com.airi.assistant.agent.loop.tool

/**
 * ToolSchema — the single canonical tool definition used across AgentLoop.
 *
 * Replaces both [com.airi.assistant.tools.ToolDefinition] (String maps) and
 * [com.airi.assistant.tools.capability.ToolCapabilitySchema] (duplication).
 * The old classes are preserved for their connectors/skills callers but
 * AgentLoop only uses ToolSchema.
 */
data class ToolSchema(
    val name:        String,
    val description: String,
    val parameters:  Map<String, Param> = emptyMap(),
    /** Risk/capability marker used by exposure and sandbox policy; not itself an approval grant. */
    val dangerous:   Boolean = false,
    val category:    Category = Category.SYSTEM,
    /** True when this capability is required to satisfy the current request. */
    val requiredForRequest: Boolean = false,
    /** Explicit admission semantics; never infer this from a display label. */
    val sideEffectPolicy: SideEffectPolicy = SideEffectPolicy.READ_ONLY,
    /** User-facing lifecycle class for device capabilities. */
    val actionClass: ActionClass = ActionClass.READ,
) {
    data class Param(
        val type:        String,          // "string" | "int" | "number" | "boolean"
        val description: String = "",
        val required:    Boolean = true,
        val nullable:    Boolean = false,
        val defaultValue: String? = null,
        val minLength:   Int? = null,
        val maxLength:   Int? = null,
        val minInt:      Long? = null,
        val maxInt:      Long? = null,
        val minNumber:   Double? = null,
        val maxNumber:   Double? = null,
        val allowedValues: Set<String> = emptySet(),
        val allowedSchemes: Set<String> = emptySet(),
        /** Schema for each array element, when [type] is array. */
        val items:        Param? = null,
        /** Named child properties, when [type] is object. */
        val properties:   Map<String, Param> = emptyMap(),
    )

    enum class Category {
        SYSTEM,         // Android OS (alarm, calendar, contacts)
        PRODUCTIVITY,   // Notes, files, tasks
        SEARCH,         // Web, memory
        AUTOMATION,     // Accessibility / app navigation
        COMMUNICATION,  // Email, messaging
        EXTERNAL        // Third-party connectors
    }

    enum class SideEffectPolicy {
        READ_ONLY,
        /** A narrowly scoped action that is allowed only when the current user message asks for it. */
        REQUIRES_EXPLICIT_REQUEST,
        REQUIRES_DURABLE_CONTEXT,
        REQUIRES_USER_CONFIRMATION,
    }

    enum class ActionClass { READ, APPROVAL_REQUIRED, HIGH_IMPACT }

    companion object {
        /** Canonical SkillToolBridge name; this must not be inferred from a display description. */
        const val MEMORY_SAVE_TOOL_NAME = "skill_memory_manager_memory_save"
    }
}

/** The concrete tool schemas wired into AgentLoop for every session. */
object BuiltinTools {

    val READ_SCREEN = ToolSchema(
        name        = "read_screen",
        description = "Read the current Android screen content — returns visible text, focused element, and active app name.",
        category    = ToolSchema.Category.AUTOMATION
    )

    val OPEN_APP = ToolSchema(
        name        = "open_app",
        description = "Launch an installed Android app by its name.",
        parameters  = mapOf("app_name" to ToolSchema.Param("string", "App name as shown on device, e.g. 'Settings', 'WhatsApp'", maxLength = 128)),
        category    = ToolSchema.Category.AUTOMATION,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
    )

    val PREPARE_MESSAGE = ToolSchema(
        name = "prepare_message",
        description = "Prepare a message in the user's messaging application; the user reviews and sends it.",
        parameters = mapOf(
            "recipient" to ToolSchema.Param("string", "Phone number in international or local format", minLength = 3, maxLength = 32),
            "body" to ToolSchema.Param("string", "Message body; sending remains a user action", minLength = 1, maxLength = 4_000),
        ),
        category = ToolSchema.Category.COMMUNICATION,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
    )

    val TAP = ToolSchema(
        name        = "tap",
        description = "Tap a UI element by its visible text or content description.",
        parameters  = mapOf("target" to ToolSchema.Param("string", "Visible text or label of the element to tap", minLength = 1, maxLength = 256)),
        category    = ToolSchema.Category.AUTOMATION,
        dangerous   = false,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
    )

    val TYPE_TEXT = ToolSchema(
        name        = "type_text",
        description = "Type text into the currently focused input field.",
        parameters  = mapOf("text" to ToolSchema.Param("string", "Text to type", minLength = 1, maxLength = 10_000)),
        category    = ToolSchema.Category.AUTOMATION,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
    )

    val SCROLL_DOWN = ToolSchema(
        name        = "scroll_down",
        description = "Scroll the current screen downward.",
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
    )

    val GO_BACK = ToolSchema(
        name        = "go_back",
        description = "Press the Android back button.",
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
    )

    val WEB_SEARCH = ToolSchema(
        name        = "web_search",
        description = "Search the web and return the top results summary.",
        parameters  = mapOf("query" to ToolSchema.Param("string", "Search query", minLength = 1, maxLength = 2_000)),
        category    = ToolSchema.Category.SEARCH
    )

    val MEMORY_RECALL = ToolSchema(
        name        = "memory_recall",
        description = "Search the user's personal memory for relevant facts.",
        parameters  = mapOf("query" to ToolSchema.Param("string", "What to look for in memory", minLength = 1, maxLength = 2_000)),
        category    = ToolSchema.Category.SEARCH
    )

    val CALENDAR_READ = ToolSchema(
        name        = "calendar_read",
        description = "Read upcoming calendar events.",
        parameters  = mapOf("days" to ToolSchema.Param("int", "How many days ahead to look", required = false, minInt = 1, maxInt = 366)),
        category    = ToolSchema.Category.SYSTEM
    )

    val CURRENT_TIME = ToolSchema(
        name        = "current_time",
        description = "Read the current date, time, timezone, and UTC offset from the Android device.",
        category    = ToolSchema.Category.SYSTEM
    )

    val FLASHLIGHT = ToolSchema(
        name = "flashlight",
        description = "Turn the rear camera torch on or off and verify the hardware state.",
        parameters = mapOf("enabled" to ToolSchema.Param("boolean", "true to turn on, false to turn off")),
        category = ToolSchema.Category.SYSTEM,
        dangerous = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
        actionClass = ToolSchema.ActionClass.HIGH_IMPACT,
    )

    val CALENDAR_CREATE = ToolSchema(
        name        = "calendar_create",
        description = "Create a new calendar event.",
        parameters  = mapOf(
            "title"       to ToolSchema.Param("string", "Event title", minLength = 1, maxLength = 256),
            "start_time"  to ToolSchema.Param("string", "ISO-8601 datetime or natural language like '3pm tomorrow'", minLength = 1, maxLength = 128),
            "duration_min" to ToolSchema.Param("int", "Duration in minutes", required = false, minInt = 1, maxInt = 1_440)
        ),
        category  = ToolSchema.Category.SYSTEM,
        dangerous = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
        actionClass = ToolSchema.ActionClass.HIGH_IMPACT,
    )

    val SET_ALARM = ToolSchema(
        name        = "set_alarm",
        description = "Set an alarm or reminder.",
        parameters  = mapOf(
            "time"  to ToolSchema.Param("string", "Time as 'HH:mm' or natural language like '7am'", minLength = 1, maxLength = 128),
            "label" to ToolSchema.Param("string", "Alarm label", required = false, maxLength = 256)
        ),
        category = ToolSchema.Category.SYSTEM,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
        actionClass = ToolSchema.ActionClass.HIGH_IMPACT,
    )

    val CREATE_NOTE = ToolSchema(
        name        = "create_note",
        description = "Save a note to the user's notes.",
        parameters  = mapOf(
            "title"   to ToolSchema.Param("string", "Note title", minLength = 1, maxLength = 256),
            "content" to ToolSchema.Param("string", "Note body text", minLength = 1, maxLength = 50_000)
        ),
        category = ToolSchema.Category.PRODUCTIVITY,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
        actionClass = ToolSchema.ActionClass.HIGH_IMPACT,
    )

    val TERMINAL_EXECUTE = ToolSchema(
        name        = "terminal_execute",
        description = "Run one command in AIRI's restricted sandbox terminal and return its output. Network and unsafe commands remain blocked by AIRI governance.",
        parameters  = mapOf("command" to ToolSchema.Param("string", "A single shell command for the restricted AIRI sandbox", minLength = 1, maxLength = 4_000)),
        category    = ToolSchema.Category.PRODUCTIVITY,
        dangerous  = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )

    /**
     * Report 1, item 5 (stage 33): writes one text file into AIRI's private "agent files"
     * folder. Admitted exactly like terminal_execute: only with a task-owned durable
     * context, under governance, with a flat sanitized file name and a size cap.
     */
    val WRITE_FILE = ToolSchema(
        name        = "write_file",
        description = "Save text content as a file in AIRI's private files folder (code, notes, CSV, Markdown, JSON). Use a plain file name with an extension; it cannot write outside that folder or overwrite an existing file unless overwrite is true.",
        parameters  = mapOf(
            "filename"  to ToolSchema.Param("string", "Plain file name with extension, e.g. 'report.md' or 'script.py'", minLength = 1, maxLength = 96),
            "content"   to ToolSchema.Param("string", "Full text content of the file", minLength = 1, maxLength = 200_000),
            "overwrite" to ToolSchema.Param("boolean", "Replace the file if it already exists", required = false),
        ),
        category    = ToolSchema.Category.PRODUCTIVITY,
        dangerous   = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )

    private val ARTIFACT_CONTENT = ToolSchema.Param("string", "Content or CSV/TSV rows", minLength = 1, maxLength = 200_000)
    private val ARTIFACT_NAME = ToolSchema.Param(
        "string",
        "Optional output file name; AIRI derives a safe name when omitted",
        required = false,
        minLength = 1,
        maxLength = 96,
    )

    val GENERATE_PRESENTATION = ToolSchema(
        name = "generate_presentation",
        description = "Create and register a verified PowerPoint (.pptx) presentation from the user's request; use a .odp file name for OpenDocument. The first line of each slide is its title, the following lines are bullets, and slides are separated by a line containing ---. Long slides continue on numbered slides; more than 100 slides is rejected. When the content starts with an @airi-theme line, layouts follow each slide: the first is a cover (title and up to four short lines); two to four lines written as 'label: figure' become large numbers; three or four short lines become cards; anything else is a list.",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT),
        category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_DOCUMENT = ToolSchema(
        name = "generate_document", description = "Create and register a verified document or text artifact (DOCX, XLSX, PPTX, PDF, ODF, EPUB, Markdown, CSV, JSON, HTML, or TXT).",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_TEXT_ARTIFACT = ToolSchema(
        name = "generate_text_artifact",
        description = "Create, store, and verify a UTF-8 CSV, TSV, JSON, Markdown, HTML, XML, YAML, TXT, or LOG artifact.",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_SPREADSHEET = ToolSchema(
        name = "generate_spreadsheet", description = "Create and register a verified XLSX spreadsheet artifact from CSV or TSV content.",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_PDF = ToolSchema(
        name = "generate_pdf", description = "Create and register a verified PDF artifact from text content.",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_WEBSITE = ToolSchema(
        name = "generate_website",
        description = "Create and register one self-contained, verified HTML website file. Return complete HTML/CSS/JS in content; external network dependencies are not assumed.",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_APP = ToolSchema(
        name = "generate_app",
        description = "Create and register a verified app project ZIP. Pass content as a JSON object mapping safe relative file paths to UTF-8 text contents; this is not silently presented as a compiled APK. A build guide is added automatically; after creation, suggest next steps (Android Studio, or optionally GitHub Actions) without promising a build.",
        parameters = mapOf("filename" to ARTIFACT_NAME, "content" to ARTIFACT_CONTENT), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val PROCESS_IMAGE = ToolSchema(
        name = "process_image", description = "Process a supplied image URI and save a verified AIRI image artifact. This does not generate an image from a prompt.",
        parameters = mapOf("uri" to ToolSchema.Param("string", "The airi-attachment:// uri from the attachment metadata, or an Android content URI", minLength = 1, maxLength = 4096), "filename" to ARTIFACT_NAME), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_IMAGE_FROM_PROMPT = ToolSchema(
        name = "generate_image_from_prompt", description = "Generate a polished contemporary image from the user's prompt, preserve the requested subject/style, and save it as a verified AIRI image artifact.",
        parameters = mapOf(
            "prompt" to ToolSchema.Param("string", "Image description sent to the configured image provider", minLength = 1, maxLength = 4_000),
            "aspect_ratio" to ToolSchema.Param("string", "Image shape; set it when the user asks for one", required = false, allowedValues = setOf("1:1", "16:9", "9:16"), defaultValue = "1:1"),
            "filename" to ARTIFACT_NAME,
        ), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val PROCESS_AUDIO = ToolSchema(
        name = "process_audio", description = "Trim an attached audio file with start_seconds/end_seconds and save a verified AIRI audio artifact. This does not generate audio from a prompt.",
        parameters = mapOf("uri" to ToolSchema.Param("string", "The airi-attachment:// uri from the attachment metadata, or an Android content URI", minLength = 1, maxLength = 4096), "start_seconds" to ToolSchema.Param("number", "Keep from this time, in seconds", required = false), "end_seconds" to ToolSchema.Param("number", "Keep up to this time, in seconds", required = false), "filename" to ARTIFACT_NAME), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_MUSIC_FROM_PROMPT = ToolSchema(
        name = "generate_music_from_prompt",
        description = "Create original music from a prompt using the active provider's supported music API. Describe genre, mood, instruments, intended use, and optional lyric direction. It does not imitate a named artist.",
        parameters = mapOf(
            "prompt" to ToolSchema.Param("string", "Original music brief: genre, mood, instruments, tempo, use case, and optional lyric theme", minLength = 1, maxLength = 4_000),
            "filename" to ARTIFACT_NAME,
        ),
        category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val PROCESS_VIDEO = ToolSchema(
        name = "process_video", description = "Trim an attached video with start_seconds/end_seconds (the cut starts at the nearest earlier key frame) and save a verified AIRI video artifact. This does not generate video from a prompt.",
        parameters = mapOf("uri" to ToolSchema.Param("string", "The airi-attachment:// uri from the attachment metadata, or an Android content URI", minLength = 1, maxLength = 4096), "start_seconds" to ToolSchema.Param("number", "Keep from this time, in seconds", required = false), "end_seconds" to ToolSchema.Param("number", "Keep up to this time, in seconds", required = false), "filename" to ARTIFACT_NAME), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val GENERATE_VIDEO_FROM_PROMPT = ToolSchema(
        name = "generate_video_from_prompt",
        description = "Create an original video clip or promotional concept from a prompt using the active provider's supported video API. For ads include brand, audience, product benefit, visual direction, and call to action.",
        parameters = mapOf(
            "prompt" to ToolSchema.Param("string", "Video or ad brief (brand, audience, key message, visual style, and CTA for promotions)", minLength = 1, maxLength = 4_000),
            "filename" to ARTIFACT_NAME,
            "duration_seconds" to ToolSchema.Param("int", "Requested clip duration in seconds", required = false, minInt = 3, maxInt = 15, defaultValue = "5"),
            "aspect_ratio" to ToolSchema.Param("string", "Video orientation", required = false, allowedValues = setOf("16:9", "9:16"), defaultValue = "16:9"),
        ),
        category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true,
        sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )
    val COMPRESS_FILES = ToolSchema(
        name = "compress_files", description = "Package attached files or project-owned AIRI artifacts into a verified ZIP artifact.",
        parameters = mapOf("artifact_ids" to ToolSchema.Param("string", "Comma-separated artifact IDs and/or airi-attachment:// uris from attachment metadata", minLength = 1, maxLength = 4096), "filename" to ARTIFACT_NAME), category = ToolSchema.Category.PRODUCTIVITY,
        dangerous = true, sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
    )

    val ASK_CONFIRMATION = ToolSchema(
        name        = "ask_confirmation",
        description = "Ask the user to confirm before proceeding with a sensitive action.",
        parameters  = mapOf(
            "action"  to ToolSchema.Param("string", "What you are about to do", minLength = 1, maxLength = 512),
            "details" to ToolSchema.Param("string", "Why this is needed", required = false, maxLength = 4_000)
        ),
        category  = ToolSchema.Category.SYSTEM,
        dangerous = false
    )

    /** Emits a validated GenUI document through the normal AgentLoop tool path. */
    val RENDER_UI = ToolSchema(
        name = "render_ui",
        description = "Render a validated AIRI UI document (chart, table, checklist, diagram, form, quick actions) for the user when a visual surface clearly beats prose. Pass only the JSON document as a string; do not include an airi-ui fence. If the tool reports the document was rejected, fix exactly what it names and call it again once.",
        parameters = mapOf(
            "document" to ToolSchema.Param("string", com.airi.assistant.ui.generative.GenerativeUiPromptContract.compactSchema(), minLength = 2, maxLength = 32_000),
            "text" to ToolSchema.Param("string", "Optional answer prose. Put [[ui:<blockId>]] on its own line to draw that block at that spot, between paragraphs; blocks without a marker follow the text.", required = false, maxLength = 8_000),
        ),
        category = ToolSchema.Category.SYSTEM,
    )

    val FETCH_URL = ToolSchema(
        name        = "fetch_url",
        description = "Fetch the full text content of a web page. Use after web_search to read the actual content, verify facts, or extract detailed information from a specific URL.",
        parameters  = mapOf("url" to ToolSchema.Param("url", "Full URL to fetch (must start with https://", minLength = 1, maxLength = 4_096, allowedSchemes = setOf("https"))),
        category    = ToolSchema.Category.SEARCH,
        dangerous   = false
    )

    val BROWSER_AGENT = ToolSchema(
        name = "browser_agent",
        description = "Drive AIRI's visible in-app browser: search the web, open an https page, read it (more = rest of the text), list the page's links (action=links, text filters them), go back, scroll, wait for text to appear, click a link or type in a field by ref. Use it when other web tools fail or a page needs a real browser. Payment, sign-in and submitting are done by the user. Use ask when you need information or a decision from the user; never ask for passwords or card numbers.",
        parameters = mapOf(
            "action" to ToolSchema.Param("string", "open, search, read, more, links, back, click, type, scroll, wait or ask", allowedValues = setOf("open", "search", "read", "more", "links", "back", "click", "type", "scroll", "wait", "ask")),
            "url" to ToolSchema.Param("url", "https URL for open", required = false, maxLength = 4_096, allowedSchemes = setOf("https")),
            "ref" to ToolSchema.Param("string", "Element number from the last read", required = false, maxLength = 4),
            "text" to ToolSchema.Param("string", "Text for type or wait, the words for search, a filter word for links, up for scroll, or the question for ask", required = false, maxLength = 2_000),
        ),
        category = ToolSchema.Category.SEARCH,
        dangerous = false,
    )

    val CREATE_SKILL_PROPOSAL = ToolSchema(
        name = "create_skill_proposal",
        description = "Create a validated skill proposal for the user to review and explicitly save. Never persist or activate the skill before user approval.",
        parameters = mapOf(
            "name" to ToolSchema.Param("string", "Skill name", minLength = 3, maxLength = 80),
            "description" to ToolSchema.Param("string", "What the skill does", minLength = 10, maxLength = 500),
            "endpoint" to ToolSchema.Param("url", "HTTPS API endpoint", minLength = 1, maxLength = 4096, allowedSchemes = setOf("https")),
            "method" to ToolSchema.Param("string", "HTTP method", required = false, allowedValues = setOf("GET", "POST", "PUT", "PATCH", "DELETE")),
            "body_template" to ToolSchema.Param("string", "JSON request body template", required = false, maxLength = 20_000),
            "permissions" to ToolSchema.Param("string", "Comma-separated declared permissions", required = false, maxLength = 2_000),
            "source_url" to ToolSchema.Param("url", "Internet source URL, if this was imported", required = false, maxLength = 4096, allowedSchemes = setOf("https")),
        ),
        category = ToolSchema.Category.EXTERNAL,
    )

    val IMPORT_SKILL_PROPOSAL = ToolSchema(
        name = "import_skill_proposal",
        description = "Import and validate a skill manifest from a trusted HTTPS GitHub skill URL, then ask the user whether to save it. Never persist before approval.",
        parameters = mapOf("url" to ToolSchema.Param("url", "HTTPS GitHub skill URL", minLength = 1, maxLength = 4096, allowedSchemes = setOf("https"))),
        category = ToolSchema.Category.EXTERNAL,
    )

    /**
     * Report 3, phase 2, item 2: the prompt carries only skill names and one-line descriptions;
     * the full SKILL.md text is loaded on demand. Read-only: it returns instructions, no side effects.
     */
    val LOAD_SKILL = ToolSchema(
        name        = "load_skill",
        description = "Load the full step-by-step instructions of a built-in skill before starting work that matches it. " +
            "Available skills:\n" + com.airi.assistant.agent.loop.skill.AgentSkillCatalog.promptCatalog(),
        parameters  = mapOf(
            "name" to ToolSchema.Param(
                "string", "Skill name from the list",
                minLength = 1, maxLength = 64,
                allowedValues = com.airi.assistant.agent.loop.skill.AgentSkillCatalog.names.toSet(),
            ),
        ),
        category    = ToolSchema.Category.PRODUCTIVITY,
    )

        /** Full set of tools for an ACTION-capable session. */
    val ALL: List<ToolSchema> = listOf(
        READ_SCREEN, OPEN_APP, PREPARE_MESSAGE, TAP, TYPE_TEXT, SCROLL_DOWN, GO_BACK,
        WEB_SEARCH, FETCH_URL, BROWSER_AGENT, MEMORY_RECALL,
        CALENDAR_READ, CURRENT_TIME, FLASHLIGHT, CALENDAR_CREATE, SET_ALARM, CREATE_NOTE, TERMINAL_EXECUTE, WRITE_FILE,
        RENDER_UI, CREATE_SKILL_PROPOSAL, IMPORT_SKILL_PROPOSAL, LOAD_SKILL,
        GENERATE_PRESENTATION, GENERATE_DOCUMENT, GENERATE_TEXT_ARTIFACT, GENERATE_SPREADSHEET, GENERATE_PDF, GENERATE_WEBSITE, GENERATE_APP, PROCESS_IMAGE, GENERATE_IMAGE_FROM_PROMPT,
        PROCESS_AUDIO, GENERATE_MUSIC_FROM_PROMPT, PROCESS_VIDEO, GENERATE_VIDEO_FROM_PROMPT, COMPRESS_FILES
    )

    /** Minimal set for plain chat (no accessibility, no calendar write). */
    val CHAT_ONLY: List<ToolSchema> = listOf(
        WEB_SEARCH, FETCH_URL, BROWSER_AGENT, MEMORY_RECALL, CALENDAR_READ, CURRENT_TIME, CREATE_NOTE, TERMINAL_EXECUTE, WRITE_FILE,
        RENDER_UI, CREATE_SKILL_PROPOSAL, IMPORT_SKILL_PROPOSAL, LOAD_SKILL,
        GENERATE_PRESENTATION, GENERATE_DOCUMENT, GENERATE_TEXT_ARTIFACT, GENERATE_SPREADSHEET, GENERATE_PDF, GENERATE_WEBSITE, GENERATE_APP, PROCESS_IMAGE, GENERATE_IMAGE_FROM_PROMPT,
        PROCESS_AUDIO, GENERATE_MUSIC_FROM_PROMPT, PROCESS_VIDEO, GENERATE_VIDEO_FROM_PROMPT, COMPRESS_FILES
    )
}
