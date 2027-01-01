package com.airi.assistant.domain.intent

import com.airi.assistant.ai.CapabilityIntentDetector
import com.airi.assistant.ai.CodingTaskDetector
import com.airi.assistant.ai.QueryType

/** Pure classifier adapter: it describes intent and never dispatches a tool. */
object CanonicalIntentClassifier {
    // InputNormalizer folds hamza forms (أ/إ/آ -> ا), ى -> ي and strips diacritics from the
    // INPUT. Every phrase list below is passed through the same normalizer so that entries such
    // as "أرسل" / "أنشئ" can match the normalized text ("ارسل" / "انشئ"). Without this, any verb
    // spelled with a hamza in the list could never match (report item 1).
    private fun normalizedList(vararg phrases: String): List<String> =
        phrases.map { InputNormalizer.normalize(it).normalized }
            .distinct()

    private val creative = normalizedList(
        "write a poem", "write me a poem", "write a story", "create a poem",
        "اكتب قصيدة", "اكتب قصة", "قصة قصيرة", "ابتكر", "تخيل",
    )
    private val creativeGenerationPattern = Regex(
        """^(?:write|create|compose|invent|draft|generate)\s+(?:me\s+)?(?:a\s+)?(?:[a-z0-9]+(?:-[a-z0-9]+)?\s+){0,4}(?:story|poem|tale|song|lyrics|fiction|narrative|novel)\b"""
    )

    private val analyticalPrefixes = normalizedList(
        "explain", "analyze", "analyse", "compare", "describe in detail",
        "summarize", "evaluate", "assess", "elaborate", "discuss",
        "step by step", "in detail", "حلل", "قارن", "اشرح", "لخص", "ناقش",
        "خطوة بخطوة", "الفرق بين", "ايجابيات", "سلبيات", "مميزات", "عيوب",
    )

    /**
     * Imperative verbs. Latin verbs keep a trailing space (word boundary); Arabic verbs are
     * matched as prefixes. [InputNormalizer.normalize] trims trailing spaces, so the Latin
     * entries are re-suffixed after normalization.
     */
    private val actionVerbs: List<String> = run {
        val latin = listOf("send", "open", "write", "create", "run", "execute", "build", "configure", "install")
            .map { "$it " }
        val arabic = normalizedList(
            "أرسل", "ارسل", "افتح", "اكتب", "أنشئ", "انشئ", "انشي", "أنشىء", "انشىء",
            "نفذ", "شغل", "شغّل",
        )
        latin + arabic
    }

    private val questionMarkers: List<String> = run {
        val latin = listOf("what", "who", "why", "how").map { "$it " }
        val arabic = normalizedList("ماذا", "ما", "لماذا", "كيف").map { "$it " }
        latin + arabic
    }

    private val codeGenerationRequests = normalizedList(
        "write code", "write a program", "write a script", "create code", "create a program",
        "make code", "make a program", "build a program", "generate a script",
        "اكتب كود", "اكتب لي كود", "اصنع كود", "اصنع لي كود", "انشئ كود", "انشئ لي كود",
        "اكتب برنامج", "اكتب لي برنامج", "اصنع برنامج", "اصنع لي برنامج", "انشئ برنامج", "انشئ لي برنامج",
        "كود بلغة", "برنامج بلغة", "شفرة برمجية",
    )

    fun classify(input: String): ChatIntent {
        val normalized = InputNormalizer.normalize(input)
        val text = normalized.normalized
        require(text.isNotBlank()) { "input must not be blank" }

        if (ConversationIntentDetector.isGreeting(text)) {
            return ChatIntent(ChatIntent.Kind.CONVERSATION, QueryType.SIMPLE, confidence = ChatIntent.Confidence.HIGH,
                risk = ChatIntent.Risk.NONE, rationale = "exact_greeting")
        }
        if (creative.any(text::contains) || creativeGenerationPattern.containsMatchIn(text)) {
            return ChatIntent(ChatIntent.Kind.CREATIVE, QueryType.CREATIVE, confidence = ChatIntent.Confidence.HIGH,
                risk = ChatIntent.Risk.NONE, rationale = "creative_pattern")
        }

        val capabilityIntent = CapabilityIntentDetector.detect(text)
        if (CapabilityIntentDetector.isCapabilityDiscovery(text)) {
            return ChatIntent(
                kind = ChatIntent.Kind.QUESTION,
                queryType = QueryType.ANALYTICAL,
                canonicalCapability = "capability_discovery",
                confidence = ChatIntent.Confidence.HIGH,
                risk = ChatIntent.Risk.READ,
                rationale = "capability_inventory_question",
            )
        }
        val deviceAction = capabilityIntent.requires(CapabilityIntentDetector.Capability.DEVICE_ACTION)
        val terminalExecute = capabilityIntent.requires(CapabilityIntentDetector.Capability.TERMINAL_EXECUTE)
        val connectorRead = capabilityIntent.requires(CapabilityIntentDetector.Capability.CONNECTOR_READ)
        val connectorWrite = capabilityIntent.requires(CapabilityIntentDetector.Capability.CONNECTOR_WRITE)
        val fileWrite = capabilityIntent.requires(CapabilityIntentDetector.Capability.FILE_WRITE)
        // A request to BUILD a program is an agent task (write the file, then deliver it), not a
        // tool-free creative answer. Checked before the legacy phrase list below, which only
        // matched a few literal phrases and missed "قم بإنشاء كود لآلة حاسبة ... بلغة python".
        // Questions about code ("كيف اكتب كود ...") are rejected by the detector and still fall
        // through to the legacy branch / question handling.
        val codingTask = CodingTaskDetector.detect(text)
        if (codingTask != null && !deviceAction && !terminalExecute && !connectorRead && !connectorWrite) {
            return ChatIntent(
                kind = ChatIntent.Kind.POSSIBLE_ACTION,
                queryType = QueryType.ACTION,
                canonicalCapability = "code_task",
                typedSlots = codingTask.languages.firstOrNull()?.let { language ->
                    mapOf("language" to ChatIntent.TypedSlot(language, ChatIntent.TypedSlot.SlotType.TEXT))
                }.orEmpty(),
                confidence = ChatIntent.Confidence.HIGH,
                risk = ChatIntent.Risk.SIDE_EFFECT,
                rationale = "coding_task_detected",
            )
        }
        val meaning = com.airi.assistant.ai.SoftwareNounSense.mask(text)
        if (codeGenerationRequests.any(meaning::contains) &&
            !deviceAction && !terminalExecute && !connectorRead && !connectorWrite && !fileWrite
        ) {
            return ChatIntent(
                kind = ChatIntent.Kind.CREATIVE,
                queryType = QueryType.CREATIVE,
                confidence = ChatIntent.Confidence.HIGH,
                risk = ChatIntent.Risk.NONE,
                rationale = "code_generation_request",
            )
        }
        val liveRead = capabilityIntent.requiresTools && !deviceAction && !terminalExecute && !fileWrite
        val startsAction = actionVerbs.any(text::startsWith)
        // A request to make an image, video, deck or site is an action even when it is two words long
        // ("ارسم قطة") or phrased as a question. A SIMPLE turn is refused the generate_* tools.
        val generation = capabilityIntent.capabilities.any { it.name.endsWith("_GENERATE") } ||
            com.airi.assistant.ai.ArtifactOperationIntent.requestedTools(input).isNotEmpty()
        val possibleAction = deviceAction || terminalExecute || fileWrite || startsAction || connectorRead ||
            connectorWrite || generation
        if (possibleAction) {
            val capability = when {
                deviceAction -> "device_action"
                terminalExecute -> "terminal_execute"
                fileWrite -> "file_write"
                connectorWrite -> "connector_write"
                connectorRead -> "connector_read"
                generation -> "media_generation"
                startsAction && text.contains("settings") -> "open_settings"
                startsAction -> "user_action"
                else -> null
            }
            val slots = buildMap {
                if (connectorRead || connectorWrite) put("connector", ChatIntent.TypedSlot("detected", ChatIntent.TypedSlot.SlotType.TARGET))
                if (text.contains("settings")) put("target", ChatIntent.TypedSlot("settings", ChatIntent.TypedSlot.SlotType.TARGET))
            }
            return ChatIntent(
                kind = ChatIntent.Kind.POSSIBLE_ACTION,
                queryType = QueryType.ACTION,
                canonicalCapability = capability,
                typedSlots = slots,
                confidence = if (capability == "user_action") ChatIntent.Confidence.MEDIUM else ChatIntent.Confidence.HIGH,
                risk = if (deviceAction || terminalExecute || fileWrite || startsAction || connectorWrite || generation) ChatIntent.Risk.SIDE_EFFECT else ChatIntent.Risk.READ,
                rationale = "capability_or_imperative_detected",
            )
        }

        val isAnalyticalRequest = analyticalPrefixes.any { prefix ->
            text == prefix || text.startsWith("$prefix ")
        }
        if (isAnalyticalRequest && !liveRead) {
            return ChatIntent(
                kind = ChatIntent.Kind.QUESTION,
                queryType = QueryType.ANALYTICAL,
                confidence = ChatIntent.Confidence.HIGH,
                risk = ChatIntent.Risk.NONE,
                rationale = "analytical_request_prefix",
            )
        }

        val isQuestion = questionMarkers.any(text::startsWith) || text.endsWith("?") || text.endsWith("؟")
        if (isQuestion || liveRead) {
            return ChatIntent(
                kind = ChatIntent.Kind.QUESTION,
                queryType = if (liveRead) QueryType.ACTION else QueryType.SIMPLE,
                confidence = ChatIntent.Confidence.MEDIUM,
                risk = if (liveRead) ChatIntent.Risk.READ else ChatIntent.Risk.NONE,
                rationale = if (liveRead) "live_read_dependency" else "question_without_action",
            )
        }

        if (text.split(" ").size <= 2) {
            return ChatIntent(ChatIntent.Kind.CONVERSATION, QueryType.SIMPLE, confidence = ChatIntent.Confidence.MEDIUM,
                risk = ChatIntent.Risk.NONE, rationale = "short_non_action")
        }
        return ChatIntent(ChatIntent.Kind.CLARIFICATION, QueryType.UNKNOWN, confidence = ChatIntent.Confidence.LOW,
            risk = ChatIntent.Risk.NONE, rationale = "no_canonical_intent")
    }
}
