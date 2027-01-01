package com.airi.assistant.ai

/**
 * Detects runtime data dependencies independently from [QueryType].
 *
 * QueryType describes the shape of an answer; this object describes which
 * live capability is required to produce a truthful answer. It is deliberately
 * pure and conservative so it can be tested on the JVM and used before the
 * agent/tool loop is selected.
 */
object CapabilityIntentDetector {
    enum class Capability {
        CURRENT_TIME,
        MEMORY_READ,
        MEMORY_WRITE,
        WEB_SEARCH,
        CONNECTOR_READ,
        CONNECTOR_WRITE,
        DEVICE_STATE,
        DEVICE_ACTION,
        TERMINAL_EXECUTE,
        FILE_WRITE,
        /** "Build me a program": needs write_file so the result is delivered as a file. */
        CODE_TASK,
        /** "Draw/generate an image of ...": delivered by generate_image_from_prompt. */
        IMAGE_GENERATE,
        /** "Make a video of ...": delivered by generate_video_from_prompt (needs user approval). */
        VIDEO_GENERATE,
        /** "Compose music/a song ...": delivered by generate_music_from_prompt (needs user approval). */
        MUSIC_GENERATE,
        /** "Create a PDF/Word/Excel file ...": delivered by the generate_* artifact tools. */
        DOCUMENT_GENERATE,
        PRESENTATION_GENERATE,
        WEBSITE_GENERATE,
        APP_GENERATE,
    }

    data class Intent(
        val capabilities: Set<Capability> = emptySet(),
        val connectorIds: Set<String> = emptySet(),
    ) {
        val requiresTools: Boolean get() = capabilities.isNotEmpty()
        val requiresLiveData: Boolean
            get() = capabilities.any { it != Capability.MEMORY_READ && it != Capability.MEMORY_WRITE }
        fun requires(capability: Capability): Boolean = capability in capabilities
    }

    private val timePatterns = normalizedTerms(
        "what time", "current time", "time is it", "today's date", "todays date",
        "current date", "date today", "what date",
        "كم الساعة", "الساعة الان", "الوقت الان", "التاريخ اليوم",
        "تاريخ اليوم", "التاريخ الحالي", "التاريخ الميلادي", "اليوم كم",
        "كم اليوم", "ما تاريخ اليوم", "ما هو تاريخ اليوم", "تاريخ اليوم كم",
    )

    private val memoryReadPatterns = normalizedTerms(
        "recall", "what did i tell you", "what do you remember", "do you remember",
        "my memories", "search my memory", "from my memory", "previously",
        "استرجع من الذاكرة", "ابحث في ذاكرتك", "ابحث في ذاكرتي", "ماذا تتذكر",
        "ماذا تذكر عني", "هل تتذكر", "ما الذي اخبرتك", "المعلومات التي حفظتها",
        "الذكريات المحفوظة",
    )
    private val memoryWritePatterns = normalizedTerms(
        "remember this", "remember that", "remember my", "save to memory", "save this to memory",
        "save it to memory", "store this in memory", "store it in memory", "memorize this",
        "keep this in memory", "add this to memory", "احفظ هذا في الذاكرة", "احفظه في الذاكرة",
        "احفظ في الذاكرة", "احفظ في ذاكرتك", "احفظ هذا في ذاكرتك", "سجل في الذاكرة",
        "سجل هذا في الذاكرة", "خزن في الذاكرة", "خزن هذا في الذاكرة", "أضف إلى الذاكرة",
        "اضف الى الذاكرة", "تذكر هذا", "تذكر أن", "تذكر ان", "لا تنس هذا",
    )
    private val memoryWriteCommandPatterns = listOf(
        Regex("(?:save|store|memorize)\\s+.{1,80}\\s+(?:to|in)\\s+(?:my\\s+)?memory"),
        Regex("(?:احفظ|خزن|سجل|اضف)\\s+.{1,80}\\s+(?:في|الى)\\s+(?:الذاكرة|ذاكرتك|ذاكرتي)"),
    )

    private val webPatterns = normalizedTerms(
        "search the web", "search online", "look up", "latest news", "current price",
        "ابحث في الويب", "ابحث على الانترنت", "ابحث على الإنترنت", "آخر الأخبار",
        "اخر الاخبار", "السعر الحالي", "سعر الدولار",
        "سعر الصرف", "معلومات حديثة", "معلومة حديثة", "احدث اصدار", "أحدث إصدار",
        "افتح هذا الرابط", "افتح الرابط", "اقرأ هذا الرابط", "اقرأ الرابط", "لخص محتواه",
        "لخص هذا الرابط", "لخص الرابط", "قارن أحدث المعلومات", "read this link", "open this link",
        "fetch this link", "summarize this link", "read this url", "open this url",
    )

    /**
     * News nouns must be whole words (optionally with an Arabic proclitic such as و / ال / لل).
     * A substring test made "اخبر كمال" (tell Kamal) contain "خبر" and forced a web search.
     * Matched against [normalize]d text, so hamza forms are already folded.
     */
    private val newsWordPattern =
        Regex("(^|[^\\p{L}\\p{N}])[وف]?(?:ب|ك)?(?:ال|لل)?(?:خبر|اخبار)($|[^\\p{L}\\p{N}])")

    private val connectorTargets = mapOf(
        "gmail" to "google", "جيميل" to "google", "البريد" to "google",
        "email" to "google", "google drive" to "google", "drive" to "google",
        "جوجل درايف" to "google", "درايف" to "google", "google calendar" to "google", "calendar" to "google",
        "التقويم" to "google", "github" to "github", "جيت هب" to "github",
        "telegram" to "telegram", "تلغرام" to "telegram", "slack" to "slack",
        "discord" to "discord", "notion" to "notion", "الموصلات" to "*",
    )

    /**
     * Report 1, item 7 (stage 30): personal-data nouns that imply a connector without
     * naming it ("بريدي", "my repos"). These widen discovery for READ only: a write
     * still requires the connector to be named explicitly, and the connector must be
     * connected and healthy for its tools to be exposed at all.
     */
    private val impliedReadTargets: Map<String, String> = mapOf(
        "my emails" to "google", "my email" to "google", "my inbox" to "google",
        "my calendar events" to "google", "my meetings" to "google", "my schedule" to "google",
        "بريدي" to "google", "ايميلاتي" to "google", "رسائل بريدي" to "google",
        "صندوق الوارد" to "google", "مواعيدي" to "google", "اجتماعاتي" to "google",
        "my repos" to "github", "my repositories" to "github", "my pull requests" to "github",
        "مستودعاتي" to "github", "طلبات الدمج" to "github",
    ).mapKeys { normalize(it.key) }

    // Report 1, item 5 (stage 33): asking for a file to be produced ("اكتب ملف", "save it as a
    // file"). This only offers the write_file tool; the tool itself still needs a task-owned
    // context, governance and a sanitized name.
    private val fileWritePhrases = normalizedTerms(
        "write a file", "create a file", "make a file", "save to a file", "save it to a file",
        "save it as a file",
        "save as a file", "save this as a file", "write it to a file", "generate a file",
        "اكتب ملف", "اكتب ملفا", "انشئ ملف", "انشئ ملفا", "انشاء ملف", "انشاء ملفا",
        "انشئ مستند", "انشاء مستند", "انشئ وثيقة", "انشاء وثيقة", "سو ملف", "سوي ملف",
        "احفظ في ملف", "احفظه في ملف",
        "احفظ كملف", "احفظه كملف", "احفظ الكود في ملف", "اعطني ملف", "ولد ملف",
    )
    private val fileCreationVerbs = normalizedTerms(
        "create", "make", "generate", "write", "save", "export", "produce",
        "انشئ", "انشاء", "اصنع", "اعمل", "اكتب", "ولد", "سوي", "سو", "جهز", "صدر",
    )
    private val fileTargetNouns = normalizedTerms(
        "file", "document", "report", "note", "spreadsheet", "pdf", "markdown", "مستند",
        "وثيقة", "ملف", "تقرير", "مذكرة", "جدول", "بي دي اف", "مرفق",
    )
    private val explicitFileTarget = Regex(
        "(?:احفظ(?:ه|ها)?|اكتب|save(?: it)?)\\s+(?:في|to|as)\\s+[\\p{L}\\p{N}_.-]+\\.[\\p{L}\\p{N}]{1,8}(?![\\p{L}\\p{N}_])",
        RegexOption.IGNORE_CASE,
    )

    private val connectorReadActions = normalizedTerms(
        "list", "show", "read", "check", "find", "search", "get", "access", "summarize",
        "اعرض", "عرض", "اقرأ", "اقرا", "تحقق", "ابحث", "أحضر", "احضر", "الوصول",
        "افتح", "لخص", "لخّص", "استخرج", "راجع", "حلل", "حلّل", "تحليل", "آخر", "اخر",
        "my", "mine",
        "لدي", "لديك", "حساب", "ملفاتي", "رسائلي", "مستودعاتي", "المستودعات",
    )

    private val connectorWriteActions = normalizedTerms(
        "send", "create", "make", "generate", "update", "delete", "write", "post", "reply", "upload", "commit",
        "edit", "modify", "rename", "move", "clear",
        "ارسل", "انشئ", "انشاء", "اصنع", "اعمل", "اكتب", "ولد", "حدث", "احذف", "انشر", "ارفع", "رد", "عدل", "غير",
        "تحديث", "تعديل", "حذف",
    )
    private val connectorWriteVerbStems = normalizedTerms(
        "انشئ", "انشاء", "اصنع", "اعمل", "اكتب", "ولد", "سوي", "سو", "ارسل", "حدث", "احذف", "انشر", "ارفع", "عدل", "غير",
    )

    private val githubRepositoryTerms = normalizedTerms(
        "repository", "repositories", "repo", "المستودع", "المستودعات",
        "المشروع", "مشروع github", "رابط github"
    )

    /** Capability-discovery questions must request the complete connector surface. */
    private val capabilityDiscoveryPatterns = normalizedTerms(
        "what tools", "available tools", "what skills", "available skills", "what connectors",
        "how many connectors", "how many tools", "how many skills", "what is enabled", "what is currently enabled",
        "ما هي الادوات", "ما هي الأدوات", "الأدوات المتاحة", "الادوات المتاحة",
        "ما هي المهارات", "المهارات المتاحة", "ما هي الموصلات", "الموصلات المتاحة",
        "كم موصل", "كم من الموصلات", "عدد الموصلات", "كم اداة", "كم أداة", "عدد الأدوات",
        "كم مهارة", "عدد المهارات", "ما الذي تم تفعيله", "ما الذي يعمل حاليا", "ما الذي يعمل الآن",
        "ما هي الخدمات الخارجية", "الخدمات الخارجية المتاحة",
        "ما الذي تستطيع", "ماذا تستطيع", "بماذا يمكنك مساعدتي", "ما قدراتك",
        "ما الذي يمكنك فعله", "ما يمكنك فعله", "اعطني قائمة الادوات", "أعطني قائمة الأدوات",
    )

    // Do not require one exact phrase for a harmless inventory question. Small
    // models and Arabic users vary word order and use colloquial wording.
    private val capabilityInventoryNouns = normalizedTerms(
        "tool", "tools", "skill", "skills", "connector", "connectors", "capability",
        "اداة", "ادوات", "مهارة", "مهارات", "موصل", "موصلات", "قدرات",
        "خدمات", "خدمة", "integrations", "تكاملات", "الموصلات الخارجية",
    )

    private val capabilityInventoryQuestionWords = normalizedTerms(
        "what", "which", "how many", "list", "show", "available", "enabled",
        "ما", "ماذا", "اي", "أي", "كم", "عدد", "اذكر", "اعرض", "اعطني",
    )

    private val deviceActionVerbs = normalizedTerms(
        "turn on", "turn off", "switch on", "switch off", "enable", "disable", "toggle",
        "activate", "deactivate", "قم بتشغيل", "قم بايقاف", "قم بإيقاف", "شغل", "شغّل",
        "تشغيل", "فعل", "فعّل", "اطفئ", "أطفئ", "اطفاء", "إطفاء", "إيقاف", "ايقاف",
    )

    private val deviceActionTargets = normalizedTerms(
        "flash", "flashlight", "torch", "wifi", "wi-fi", "bluetooth", "hotspot",
        "airplane mode", "mobile data", "location", "الفلاش", "فلاش", "الكشاف",
        "المصباح", "الواي فاي", "واي فاي", "البلوتوث", "نقطة الاتصال", "وضع الطيران",
        "بيانات الهاتف", "الموقع",
    )

    private val deviceInteractionPhrases = normalizedTerms(
        "open app", "launch app", "tap", "click", "type text", "scroll down", "go back",
        "set an alarm", "set alarm", "create a note", "add a note", "create calendar event",
        "افتح تطبيق", "افتح برنامج", "اضغط", "انقر", "اكتب داخل", "مرر للاسفل", "مرر لأسفل",
        "ارجع للخلف", "رجوع", "اضبط منبه", "اضبط المنبه", "انشئ ملاحظة", "انشاء ملاحظة",
        "انشئ موعد", "انشئ حدث", "اضف موعد", "أضف موعد",
    )

    private val terminalTargets = normalizedTerms(
        "terminal", "shell", "sandbox", "command line",
        "الطرفية", "طرفية", "سطر الاوامر", "سطر الأوامر", "بيئة الاختبار",
    )

    private val terminalActionPatterns = normalizedTerms(
        "run", "execute", "list", "show", "read", "print", "pwd", "ls", "cat",
        "نفذ", "شغل", "اعرض", "اقرا", "اقرأ", "اطبع", "اعرض الملفات",
        "نفذ امرا", "نفذ أمرا", "شغل امرا", "شغل أمرا",
    )

    // Report 1, item 8 (stage 24): a command can be asked for without naming the
    // terminal ("run `ls -la`", "نفذ الأمر pwd"). These three lists describe that
    // shape; execution stays bounded by TerminalExecutionPolicy and its approvals,
    // so widening detection only decides whether the tool is offered to the model.
    private val terminalExecuteVerbs = normalizedTerms(
        "run", "execute", "نفذ", "شغل", "شغّل",
    )

    private val terminalCommandNouns = normalizedTerms(
        "command", "shell command", "bash command", "الامر", "الأمر", "امر", "أمر",
    )

    private val terminalCommandWords = normalizedTerms(
        "ls", "pwd", "grep", "git status", "git log", "git diff",
    )

    private val inlineCodeCommand = Regex("`([^`\\n]{1,200})`")

    private fun hasInlineTerminalCommand(input: String): Boolean =
        inlineCodeCommand.findAll(input).any { match ->
            val first = match.groupValues[1].trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
            first in setOf("ls", "pwd", "grep", "cat", "echo", "head", "tail", "wc", "git")
        }

    /**
     * The input goes through [normalize] (hamza/alef/ya/diacritics folded), so
     * the phrase lists must go through it too. Raw lists such as "إيقاف",
     * "ابحث على الإنترنت" or "آخر الأخبار" never matched a normalized input.
     * Report 1, stage 13.
     */
    private fun normalizedTerms(vararg terms: String): List<String> =
        terms.map { normalize(it) }.filter { it.isNotEmpty() }.distinct()

    /**
     * Phrase match used for device and terminal intent. Terms of four letters
     * or fewer ("ls", "cat", "run", "flash", Arabic "فعل") must stand alone;
     * a plain substring test made "cat" match "locate" and "فعل" match
     * "يفعل". Longer phrases keep the substring behaviour so Arabic clitics
     * (والبطارية) still match. Report 1, stage 14.
     */
    private fun matchesAny(text: String, terms: List<String>): Boolean =
        terms.any { term -> if (term.length <= 4) containsTerm(text, term) else text.contains(term) }

    /**
     * Arabic clitics and verb inflections must not be treated as separate intent systems.
     * For example, "قم بإنشاء ملف" normalizes to "قم بانشاء ملف" and the verb is
     * still the same operation as "انشئ ملف". This bounded token-window matcher keeps
     * the detector semantic enough for natural phrasing without making every tool own
     * a growing list of spelling variants.
     */
    private fun hasCreationTarget(text: String): Boolean {
        val tokens = text.split(Regex("\\s+|[,;.!؟?]"))
            .filter { it.isNotBlank() }
        val verbIndex = tokens.indexOfFirst { token ->
            val bare = token.trim('(', ')', ':', '،')
            fileCreationVerbs.any { verb ->
                bare == verb || bare.removePrefix("ب") == verb || bare.removePrefix("ل") == verb
            }
        }
        if (verbIndex < 0) return false
        return tokens.drop(verbIndex + 1).take(7).any { token ->
            val cleaned = token.trim('(', ')', ':', '،')
            fileTargetNouns.any { target -> cleaned == target || cleaned.contains(target) }
        }
    }

    private fun hasConnectorWriteAction(text: String): Boolean =
        connectorWriteActions.any { containsTerm(text, it) } ||
            text.split(Regex("\\s+|[,;.!؟?]"))
                .any { token -> connectorWriteVerbStems.any { stem -> token == stem || token.removePrefix("ب") == stem } }

    private val urlPattern = Regex("https?://[^\\s<>]+|www\\.[^\\s<>]+", RegexOption.IGNORE_CASE)

    /** Starts quoted material, such as a web page. Nothing after it may request a tool. */
    const val QUOTED_DATA_MARK = '\u2063'

    fun detect(input: String): Intent {
        val text = normalize(input.substringBefore(QUOTED_DATA_MARK))
        val capabilities = linkedSetOf<Capability>()
        val connectors = linkedSetOf<String>()

        if (timePatterns.any(text::contains) || text == "today" || text == "اليوم") {
            capabilities += Capability.CURRENT_TIME
        }
        val memoryWriteRequested = memoryWritePatterns.any(text::contains) ||
            memoryWriteCommandPatterns.any { it.containsMatchIn(text) }
        if (memoryWriteRequested) capabilities += Capability.MEMORY_WRITE
        else if (memoryReadPatterns.any(text::contains)) capabilities += Capability.MEMORY_READ
        val hasCurrencyPairRequest = text.contains("سعر") &&
            (text.contains("دولار") || text.contains("جنيه") || text.contains("عملة") || text.contains("صرف"))
        val mentionsNews = newsWordPattern.containsMatchIn(text)
        val hasRecentNewsRequest = mentionsNews &&
            (text.contains("اخر") || text.contains("حديث") || text.contains("اليوم") || text.contains("24 ساع"))
        val hasExplicitWebRequest = webPatterns.any(text::contains) || mentionsNews
        if (hasExplicitWebRequest || hasCurrencyPairRequest || hasRecentNewsRequest) {
            capabilities += Capability.WEB_SEARCH
        }

        // A request may mention more than one provider (for example Gmail and
        // GitHub in the same sentence). Selecting only the first match silently
        // drops the remaining capability and makes the agent appear unable to
        // reach an otherwise connected connector. Collect all matching targets
        // and deduplicate aliases that map to the same runtime connector.
        val connectorDetectionText = urlPattern.replace(text, " ")
        val matchedConnectorIds = connectorTargets.entries
            .filter { containsTerm(connectorDetectionText, it.key) }
            .map { it.value }
            .toCollection(LinkedHashSet())
        val githubRepositoryIntent = githubRepositoryTerms.any(connectorDetectionText::contains) &&
            (containsTerm(connectorDetectionText, "github") || containsTerm(connectorDetectionText, "جيت هب"))
        val capabilityDiscovery = capabilityDiscoveryPatterns.any { containsTerm(text, it) } ||
            isLooseCapabilityInventoryQuestion(text)
        // Ownership wording is an explicit read intent too: "my GitHub repos"
        // and "مستودعاتي في GitHub" previously fell through to a hallucinated
        // answer because they did not contain one of the narrow action verbs.
        val ownershipRead = listOf("my", "mine", "لدي", "لديك", "حساب", "ملفاتي", "رسائلي", "مستودعاتي")
            .any { containsTerm(text, it) }
        val connectorRead = connectorReadActions.any { containsTerm(text, it) } || ownershipRead ||
            (matchedConnectorIds.contains("github") && githubRepositoryIntent)
        val connectorWrite = !capabilityDiscovery && hasConnectorWriteAction(text)
        if (matchedConnectorIds.isNotEmpty() && (connectorRead || connectorWrite ||
                (matchedConnectorIds.contains("github") && githubRepositoryIntent))) {
            if (connectorRead) capabilities += Capability.CONNECTOR_READ
            if (connectorWrite) capabilities += Capability.CONNECTOR_WRITE
            // `*` explicitly requests every connector. An empty set means
            // "no connector requested" to RuntimeToolCatalog, so it must not be
            // discarded here.
            connectors += matchedConnectorIds
        }

        if (matchedConnectorIds.isEmpty() && !capabilityDiscovery) {
            val implied = impliedReadTargets.entries
                .filter { text.contains(it.key) }
                .map { it.value }
            if (implied.isNotEmpty()) {
                capabilities += Capability.CONNECTOR_READ
                connectors += implied
            }
        }

        if (capabilityDiscovery) {
            capabilities += Capability.CONNECTOR_READ
            connectors += "*"
        }

        if (text.contains("battery") || text.contains("network") ||
            text.contains("البطارية") || text.contains("الشبكة")) {
            capabilities += Capability.DEVICE_STATE
        }
        if ((matchesAny(text, deviceActionVerbs) && matchesAny(text, deviceActionTargets)) ||
            deviceInteractionPhrases.any(text::contains)) {
            capabilities += Capability.DEVICE_ACTION
        }
        val namesTerminal = matchesAny(text, terminalTargets) && matchesAny(text, terminalActionPatterns)
        val asksToRunCommand = matchesAny(text, terminalExecuteVerbs) && (
            matchesAny(text, terminalCommandNouns) ||
                matchesAny(text, terminalCommandWords) ||
                hasInlineTerminalCommand(input)
            )
        if (namesTerminal || asksToRunCommand) {
            capabilities += Capability.TERMINAL_EXECUTE
        }
        if (fileWritePhrases.any { text.contains(it) } || explicitFileTarget.containsMatchIn(text) || hasCreationTarget(text)) {
            capabilities += Capability.FILE_WRITE
        }
        if (CodingTaskDetector.isCodingTask(text)) capabilities += Capability.CODE_TASK
        capabilities += detectGenerationCapabilities(text)
        return Intent(capabilities, connectors)
    }

    // ── Media / document generation ────────────────────────────────────────
    // The generate_* tools were registered and dispatchable, but no intent ever named them, so
    // "draw an image" was classified as plain chat, every tool was withheld, and the model
    // answered "I cannot generate images". A request needs a creation verb followed closely by
    // the thing to create (same shape as CodingTaskDetector), and never opens as a question.

    private val generationVerbs = normalizedTerms(
        "انشئ", "انشاء", "انشي", "ولد", "توليد", "اصنع", "ارسم", "صمم", "تصميم", "طور", "طوّر", "تطوير", "اعمل", "سوي",
        "generate", "create", "make", "draw", "design", "produce", "render", "compose", "paint",
        // Dialect imperatives that carry their "for me" suffix.
        "ارسملي", "صمملي", "اعملي", "اعمللي", "سويلي", "ولدلي", "انشئلي", "انشيلي", "اصنعلي", "جهزلي", "جهز",
    ).toSet()

    // "عمل", "رسم" and "صنع" are also ordinary nouns ("work", "drawing"), and "تعمل" also means
    // "it works". They only count as a build order right after wording that asks for something.
    private val softVerbs = normalizedTerms(
        "عمل", "رسم", "صنع", "تعمل", "ترسم", "تصمم", "تنشئ", "تنشي", "تولد", "تصنع", "تسوي",
    ).toSet()
    private val softVerbLeads = normalizedTerms(
        "قم", "قومي", "تقوم", "القيام", "ممكن", "يمكنك", "تقدر", "ابي", "ابغى", "ابغي", "اريدك", "اريد",
        "عايزك", "داير", "دايرك", "بدي", "لو", "ان",
    ).toSet()

    /** "I want …" wording that names the media itself, with no creation verb at all. */
    private val wantWords = normalizedTerms(
        "اريد", "أريد", "عايز", "عاوز", "داير", "دايرة", "ابغى", "ابغي", "ابي", "بدي", "محتاج", "محتاجة", "احتاج", "ممكن",
    ).toSet()
    private val wantedImageNouns = normalizedTerms("صورة", "صوره", "رسمة", "رسمه", "شعار", "بوستر", "ملصق", "خلفية", "لوحة").toSet()
    private val wantedFileNouns = normalizedTerms("مستند", "pdf").toSet()
    private val wantedFileFormats = normalizedTerms("pdf", "وورد", "word", "docx", "اكسل", "excel", "xlsx").toSet()
    private val wantedDeckNouns = normalizedTerms("بوربوينت", "شرائح", "powerpoint", "pptx").toSet()

    /** Verbs that only make sense for files ("write a PDF", "export to Excel"). */
    private val documentOnlyVerbs = normalizedTerms(
        "اكتب", "كتابة", "صدر", "تصدير", "احفظ", "حول", "write", "export", "convert", "save",
    ).toSet()

    private val imageNouns = normalizedTerms(
        "صورة", "صوره", "صور", "رسمة", "رسمه", "لوحة", "شعار", "بوستر", "ملصق", "خلفية",
        "image", "images", "picture", "pictures", "photo", "photos", "illustration", "artwork",
        "logo", "poster", "wallpaper",
    ).toSet()
    private val videoNouns = normalizedTerms("فيديو", "فديو", "video", "videos").toSet()
    private val musicNouns = normalizedTerms(
        "موسيقى", "موسيقا", "اغنية", "اغنيه", "لحن", "music", "song", "melody", "soundtrack",
    ).toSet()
    private val documentNouns = normalizedTerms(
        "pdf", "docx", "word", "وورد", "مستند", "وثيقة", "تقرير", "تقريرا", "تقارير", "spreadsheet", "excel", "xlsx", "اكسل", "csv",
    ).toSet()
    private val documentPhrases = normalizedTerms("جدول بيانات", "ملف اكسل", "ملف وورد", "ملف pdf")
    /** A CV or cover letter is delivered as a file, whether or not a format is named. */
    private val resumeNouns = normalizedTerms(
        "cv", "resume", "cover letter", "سي في", "سيرة ذاتية", "سيره ذاتيه", "سيرتي ذاتية", "سيرتي ذاتيه",
    ).toSet()
    /** Between the verb and the noun these turn the request into text about a CV, not the CV itself. */
    private val aboutWords = normalizedTerms("نصائح", "نصيحة", "عن", "about", "tips", "advice").toSet()
    private val fileHandOverWords = normalizedTerms("هات", "هاتلي", "اعطني", "عطني").toSet()

    private val presentationNouns = normalizedTerms("presentation", "presentations", "slides", "slide deck", "عرض", "عرضا", "تقديمي", "تقديميا", "عروض", "تقديمية", "عرض تقديمي", "عروض تقديمية", "شرائح", "بوربوينت", "powerpoint", "pptx", "odp").toSet()
    private val websiteNouns = normalizedTerms("website", "web site", "webpage", "html page", "صفحة html", "landing page", "موقع", "موقعا", "مواقع", "صفحة ويب", "صفحة هبوط").toSet()
    private val appNouns = normalizedTerms("app", "application", "mobile app", "android project", "مشروع اندرويد", "تطبيق", "تطبيقا", "تطبيقات", "تطبيق جوال", "برنامج", "برنامجا", "برامج").toSet()
    // A playable game is delivered as a self-contained web page.
    private val gameNouns = normalizedTerms("لعبة", "ألعاب", "game", "games").toSet()

    /** Matches single-word terms and two-word ones such as "صفحة هبوط". */
    private fun matchesNoun(variants: List<Set<String>>, index: Int, nouns: Set<String>): Boolean =
        variants[index].any { it in nouns } ||
            variants.getOrNull(index + 1).orEmpty().any { second -> variants[index].any { "$it $second" in nouns } }

    /** A first word that makes the message a question or an analysis request, not a build order. */
    private val generationNonRequestOpeners = normalizedTerms(
        "ما", "ماذا", "لماذا", "كيف", "من", "هل", "اشرح", "شرح", "حلل", "قارن", "لخص", "راجع",
        "what", "why", "how", "who", "explain", "analyze", "analyse", "compare", "summarize",
        "review", "describe", "can", "could", "do", "does", "is", "are", "would",
    ).toSet()

    private val explanationOpeners = normalizedTerms(
        "كيف", "لماذا", "اشرح", "شرح", "how", "why", "explain",
    ).toSet()

    private val arabicClitics = listOf("ال", "و", "ف", "ب", "ل", "ك")
    private val generationTokenRegex = Regex("[\\p{L}\\p{N}+#]+")
    private const val MAX_VERB_TO_NOUN_DISTANCE = 5

    private fun tokenVariants(token: String): Set<String> {
        val out = linkedSetOf(token)
        var frontier = listOf(token)
        repeat(2) {
            val next = mutableListOf<String>()
            frontier.forEach { current ->
                arabicClitics.forEach { prefix ->
                    if (current.startsWith(prefix) && current.length - prefix.length >= 2) {
                        val stripped = current.removePrefix(prefix)
                        if (out.add(stripped)) next += stripped
                    }
                }
            }
            frontier = next
        }
        if (token.length > 3 && token.endsWith("s") && token.all { it.code < 128 }) out += token.dropLast(1)
        return out
    }

    internal fun detectGenerationCapabilities(input: String): Set<Capability> {
        // A code task is reported as CODE_TASK by detect(), not as a generation.
        MultilingualIntent.detect(input)?.let { return it - Capability.CODE_TASK }
        val normalizedText = SoftwareNounSense.mask(input)
        val tokens = generationTokenRegex.findAll(normalizedText).map { it.value }.toList()
        if (tokens.size < 2) return emptySet()
        val variants = tokens.map(::tokenVariants)
        // "How do I make a picture?" asks to be taught, not to have one made.
        if (tokens.first() in explanationOpeners) return emptySet()
        if (variants.first().any { it in generationNonRequestOpeners }) {
            // A polite question is still an action request when it contains a
            // creation verb followed by an explicit output noun: "Can you
            // create a logo?" / "هل يمكنك إنشاء صورة؟". Explanatory and
            // capability questions remain non-generative.
            val politeAction = variants.drop(1).indices.any { offset ->
                val verbIndex = offset + 1
                val isCreationVerb = isCreationVerbAt(tokens, variants, verbIndex)
                isCreationVerb && (verbIndex + 1..minOf(tokens.lastIndex, verbIndex + MAX_VERB_TO_NOUN_DISTANCE))
                    .any { index ->
                        listOf(imageNouns, videoNouns, musicNouns, documentNouns, presentationNouns,
                            websiteNouns, appNouns, gameNouns).any { matchesNoun(variants, index, it) }
                    }
            }
            if (!politeAction) return emptySet()
        }
        // "build/create an app that generates images" asks for source code,
        // not an image artifact. The nested generation verb must not override
        // the outer application-build intent.
        val appBuildWithNestedGeneration = variants.indices.any { appIndex ->
            variants[appIndex].any { it in appNouns } &&
                variants.indices.any { verbIndex ->
                    verbIndex > appIndex && variants[verbIndex].any { it in generationVerbs }
                }
        } && variants.first().any { it in generationVerbs }
        if (appBuildWithNestedGeneration) return emptySet()
        // Keep the same boundary for ordinary English inflection and longer
        // nested clauses; the outer build request owns the intent.
        if (Regex("\\b(build|create|make|develop|implement)\\b.*\\b(app|application)\\b.*\\b(generate|generates|draw|render|renders)\\b")
                .containsMatchIn(normalizedText)) return emptySet()
        // "build a program that draws images" is a code task whose deliverable is a file.
        if (CodingTaskDetector.isCodingTask(normalizedText)) return emptySet()

        val found = linkedSetOf<Capability>()
        found += wantedMedia(tokens, variants)
        for (verbIndex in variants.indices) {
            val isCreationVerb = isCreationVerbAt(tokens, variants, verbIndex)
            val isDocumentVerb = isCreationVerb || variants[verbIndex].any { it in documentOnlyVerbs }
            if (!isDocumentVerb) continue
            val window = (verbIndex + 1)..minOf(tokens.lastIndex, verbIndex + MAX_VERB_TO_NOUN_DISTANCE)
            fun nounIn(nouns: Set<String>): Boolean = window.any { index -> matchesNoun(variants, index, nouns) }
            if (isCreationVerb) {
                if (nounIn(imageNouns)) found += Capability.IMAGE_GENERATE
                if (nounIn(videoNouns)) found += Capability.VIDEO_GENERATE
                if (nounIn(musicNouns)) found += Capability.MUSIC_GENERATE
                if (nounIn(presentationNouns)) found += Capability.PRESENTATION_GENERATE
                // "make a game plan" asks for a plan, not a game.
                val playableGame = nounIn(gameNouns) && !nounIn(appNouns) && "game plan" !in normalizedText
                if (nounIn(websiteNouns) || playableGame) found += Capability.WEBSITE_GENERATE
                if (nounIn(appNouns)) found += Capability.APP_GENERATE
            }
            if (nounIn(documentNouns) || documentPhrases.any { normalizedText.contains(it) } ||
                (nounIn(setOf("pdf")) && variants[verbIndex].any { it in documentOnlyVerbs })) {
                found += Capability.DOCUMENT_GENERATE
            }
            // A website or app about CVs is that website or app.
            val asksForResume = window.any { index ->
                matchesNoun(variants, index, resumeNouns) &&
                    (verbIndex + 1 until index).none { between -> variants[between].any { it in aboutWords } }
            }
            if (asksForResume && !nounIn(websiteNouns) && !nounIn(appNouns)) {
                found += Capability.DOCUMENT_GENERATE
            }
        }
        return found
    }

    private fun isCreationVerbAt(tokens: List<String>, variants: List<Set<String>>, index: Int): Boolean {
        if (variants[index].any { it in generationVerbs }) return true
        if (variants[index].none { it in softVerbs }) return false
        // "رسم لي قطة" opening the message is an order.
        if (index == 0) return tokens.getOrNull(1) == "لي"
        return variants[index - 1].any { it in softVerbLeads } || tokens.getOrNull(index + 1) == "لي"
    }

    /**
     * "أريد صورة لميسي", "عايز فيديو عن النيل": the request names the media and no verb. Deliberately
     * narrow (the noun must follow at once and be indefinite) because a generation intent forces the
     * tool call: "أريد موقع المطعم" asks for a location, and "عرض" alone often means a price offer.
     */
    private fun wantedMedia(tokens: List<String>, variants: List<Set<String>>): Set<Capability> {
        val found = linkedSetOf<Capability>()
        for (index in tokens.indices) {
            val handOver = tokens[index] in fileHandOverWords
            if (tokens[index] !in wantWords && !handOver) continue
            var next = index + 1
            if (tokens.getOrNull(next) == "لي" || tokens.getOrNull(next) == "منك") next++
            val noun = tokens.getOrNull(next) ?: continue
            val following = tokens.getOrNull(next + 1).orEmpty()
            val namesFile = noun == "ملف" &&
                (following in wantedFileFormats || (following == "بي" && tokens.getOrNull(next + 2) == "دي"))
            // "هات صورة" may ask to fetch an existing picture, so these words only count for a file format.
            if (handOver) {
                if (namesFile) found += Capability.DOCUMENT_GENERATE
                continue
            }
            when {
                noun in wantedImageNouns -> found += Capability.IMAGE_GENERATE
                noun in videoNouns -> found += Capability.VIDEO_GENERATE
                noun in wantedDeckNouns -> found += Capability.PRESENTATION_GENERATE
                noun == "عرض" && following.startsWith("تقديمي") -> found += Capability.PRESENTATION_GENERATE
                noun in wantedFileNouns || namesFile || matchesNoun(variants, next, resumeNouns) ->
                    found += Capability.DOCUMENT_GENERATE
                (noun == "موقع" || noun == "موقعا") &&
                    (following == "الكتروني" || following == "ويب" || following.startsWith("ل")) ->
                    found += Capability.WEBSITE_GENERATE
            }
        }
        return found
    }

    /** True when the user asks for a capability inventory, not an action. */
    fun isCapabilityDiscovery(input: String): Boolean =
        capabilityDiscoveryPatterns.any(normalize(input)::contains) ||
            isLooseCapabilityInventoryQuestion(normalize(input))

    /** Normalizes Arabic orthography and diacritics before matching phrases. */
    fun normalize(input: String): String = input
        .lowercase()
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        // Tatweel is orthographic decoration, not part of a token. Removing it
        // keeps forms such as "بـKotlin" discoverable as "ب Kotlin".
        .replace('\u0640', ' ')
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ى', 'ي')
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun containsTerm(text: String, term: String): Boolean {
        val escaped = Regex.escape(normalize(term))
        return Regex("(^|[^\\p{L}\\p{N}])$escaped($|[^\\p{L}\\p{N}])")
            .containsMatchIn(text)
    }

    private fun isLooseCapabilityInventoryQuestion(normalizedText: String): Boolean {
        val hasQuestionWord = capabilityInventoryQuestionWords.any { containsTerm(normalizedText, it) }
        val nounCount = capabilityInventoryNouns.count { containsTerm(normalizedText, it) }
        return hasQuestionWord && nounCount > 0
    }
}
