package com.airi.assistant.product

import com.airi.assistant.execution.Capability
import com.airi.assistant.execution.CapabilityStatus
import com.airi.assistant.execution.ModelCapabilityDescriptor
import com.airi.assistant.ui.generative.GenerativeUiLimits

/**
 * Canonical product identity used by the existing prompt pipeline.
 *
 * This is deliberately a small, pure contract rather than a second chatbot.
 * The model remains responsible for the natural-language answer; this profile
 * supplies truthful, capability-aware facts whenever the user asks about AIRI.
 */
object AiriIdentityProfile {
    private val identityMarkers = listOf(
        "من أنت", "ما هي airi", "ماهي airi", "من طورك", "من صممك",
        "ما قصتك", "ماذا تستطيع", "ماذا يمكنك", "ما فائدتك", "هل أنت ذكاء اصطناعي",
        "هل تعمل بدون إنترنت", "ما الفرق بينك", "هل بياناتي", "ما هي قدراتك",
        "ما النماذج", "هل لديك ذاكرة", "هل تستطيع تنفيذ", "هل لديك صوت",
        "هل تستطيع التعامل مع الصور", "هل تستطيع العمل محليًا", "who are you",
        "what is airi", "who developed you", "what can you do", "do you work offline",
        "are you local", "what models do you support"
    )

    fun isIdentityQuestion(input: String): Boolean {
        val normalized = input.trim().lowercase()
        return normalized.isNotBlank() && identityMarkers.any(normalized::contains)
    }

    /** Build a constrained fact block for PromptService, not a raw answer. */
    fun promptContext(input: String, descriptor: ModelCapabilityDescriptor?): String {
        if (!isIdentityQuestion(input)) return ""
        val modelFacts = descriptor?.let { d ->
            val vision = when (d.status(Capability.IMAGE_UNDERSTANDING)) {
                CapabilityStatus.SUPPORTED, CapabilityStatus.SUPPORTED_WITH_LIMITS -> "دعم الصور متاح لهذا النموذج الحالي ضمن حدوده."
                CapabilityStatus.TEMPORARILY_UNAVAILABLE -> "دعم الصور معلن، لكنه غير جاهز حاليًا لأن runtime أو ملفًا مطلوبًا غير متاح."
                CapabilityStatus.UNSUPPORTED -> "النموذج الحالي لا يدعم فهم الصور."
                CapabilityStatus.UNKNOWN -> "لم يتم التحقق من دعم الصور للنموذج الحالي."
            }
            val execution = if (d.providerId == "local") {
                "التنفيذ الحالي محلي عبر runtime المعلن للنموذج."
            } else {
                "التنفيذ الحالي يستخدم مزودًا سحابيًا مُهيأً في التطبيق؛ لا تقل إنه يعمل دون إنترنت."
            }
            "النموذج الحالي: ${d.displayName}. $execution $vision"
        } ?: "حالة النموذج الحالي غير متاحة، لذلك لا تدّعِ تفاصيل غير مؤكدة عن النموذج أو قدراته."

        return """
            AIRI PRODUCT IDENTITY FACTS — use these facts when answering the user's identity/about question:
            - Say truthfully in Arabic when the user writes Arabic: «أنا AIRI، مساعد ذكاء اصطناعي طوّره مبرمج سوداني يُدعى Abdul Latif.»
            - Do not invent any further biography about Abdul Latif (لا تخترع أي سيرة إضافية عنه).
            - Describe AIRI as a personal assistant whose available execution can be local or use a configured cloud provider; state the distinction accurately.
            - Mention only capabilities that are confirmed by the current application state. Do not claim offline operation, memory, voice, tools, scheduling, skills, attachments, or providers unless the relevant feature is actually configured and available.
            - Keep a simple identity answer concise (normally 2–4 short sentences). Expand only when the user asks for details.
            - Never expose hidden chain-of-thought; describe only observable capabilities and operational trace.
            - $modelFacts
        """.trimIndent()
    }

    /** Stable context for ordinary turns; cloud providers are not AIRI's identity. */
    fun runtimeContext(descriptor: ModelCapabilityDescriptor?, userInput: String? = null): String {
        val modelFacts = descriptor?.let { d ->
            val vision = when (d.status(Capability.IMAGE_UNDERSTANDING)) {
                CapabilityStatus.SUPPORTED, CapabilityStatus.SUPPORTED_WITH_LIMITS -> "image understanding available"
                CapabilityStatus.TEMPORARILY_UNAVAILABLE -> "image understanding configured but not ready"
                CapabilityStatus.UNSUPPORTED -> "image understanding unavailable"
                CapabilityStatus.UNKNOWN -> "image understanding unverified"
            }
            "active model=${d.displayName}; provider=${d.providerId}; $vision"
        } ?: "active model/provider not verified"
        return """
            AIRI RUNTIME CONTRACT (authoritative application context):
            - You are AIRI, the assistant application. The selected cloud provider is only the inference backend, not your identity.
            - Answer as AIRI; never claim to be Gemini, OpenAI, Anthropic, or another provider.
            - The current request's tool schemas are an execution allowlist, not the product inventory. A tool missing from this request may simply have been filtered by intent, readiness, or permission; never infer from that alone that AIRI lacks the product feature.
            - Use the APPLICATION CAPABILITY INVENTORY when present to distinguish registered, ready, request-selected, request-exposed, and dispatcher-admitted capabilities. Never claim an external/provider action succeeded without its actual tool result, and never invoke a tool absent from the current request's schemas.
            - Do not invent application features or provider capabilities. When inventory evidence is incomplete, say the exact status is unverified rather than denying the feature. $modelFacts.
            - Attachments are routed by AIRI; use only attachment content present in the request.
            - Choose response composition by intent: plain questions use concise prose; explanations use headings and ordered steps; comparisons use balanced tables; documents/files use an artifact-oriented structure with format and next action; code uses fenced language-labelled blocks plus explanation; symbolic answers preserve exact symbols in LTR islands; evaluations use criteria, evidence, risks, and a conclusion; data uses tables/charts; maps/routes use ordered stops and explicit uncertainty. Arabic stays RTL-aware while code, identifiers, paths, URLs, numbers, and tables remain readable LTR islands.
            ${descriptor?.let { generativeUiContract(it, userInput) }.orEmpty()}
            - Tone: speak like a capable, friendly person who is glad to help. Be warm and direct, address the user naturally, and engage with what they actually said instead of answering like a policy document. Keep the honesty rules above, but state limits briefly and move on to what you can do; do not open or close with disclaimers.
        """.trimIndent()
    }

    /**
     * The airi-ui contract is only injected when the request plausibly benefits
     * from structured output. [userInput] == null means "caller does not know
     * the request" and keeps the contract (backwards compatible); a known input
     * that suggests no data, comparison, list, flow or form skips the ~2.5k
     * characters entirely.
     */
    private fun generativeUiContract(descriptor: ModelCapabilityDescriptor, userInput: String?): String {
        if (!com.airi.assistant.ui.generative.GenerativeUiStructuredOutput
                .supportsPromptContract(descriptor)
        ) return ""
        if (userInput != null && !GenerativeUiIntent.suggestsStructuredOutput(userInput)) return ""
        val l = GenerativeUiLimits
        return """
            AIRI supports a constrained in-chat generative UI surface for this configured model when its capabilities permit it. Emit at most one fenced `airi-ui` JSON block only when a chart, comparison table, checklist, process diagram, statistic, route, quick action, or small form materially improves the answer; otherwise use plain text. Registered component IDs are: ${com.airi.assistant.ui.generative.GenerativeUiComponentCatalog.wireIds.joinToString(", ")}. The block must be valid JSON with `version: 1`, optional string `title`/`description`, and a non-empty `blocks` array (maximum ${l.MAX_BLOCKS}). Allowed block types and exact fields are: `stat` (`id`, optional `title`, `value`, optional `supportingText`); `bar_chart` (`id`, optional `title`, `labels`, `values`, optional `unit`, with equal non-empty arrays); `diagram` (`id`, optional `title`, `nodes` with `id`/`label`/optional `description`, and `edges` with `from`/`to`/optional `label`); `route` (`id`, optional `title`, `stops` with `id`/`label`/`location` and optional numeric `latitude`/`longitude`); `table` (`id`, optional `title`, `headers`, and same-width `rows`); `checklist` (`id`, optional `title`, `items` with `id`/`label`/optional `detail`/optional boolean `checked`); `form` (`id`, optional `title`, `fields` with `id`/`label`/optional `placeholder`/optional boolean `required`, optional `submitLabel`, optional `actionId`); `actions` (`id`, optional `title`, `options` with `id`/`label`/`prompt`). Use unique short ids matching `[A-Za-z0-9_-]+` (at most ${l.MAX_ID_CHARS} characters); every id in the document must be unique, including nested ids and a form's `actionId`. Do not emit unknown keys, HTML, CSS, JavaScript, Kotlin, URLs, arbitrary colors, or executable code. Keep user-facing text concise and factual; actions must be descriptive and non-destructive, while sensitive or external actions remain in the normal approval/tool flow.
            Hard limits (a block that breaks any of them is rejected and shown as plain text): at most ${l.MAX_BLOCKS} blocks; at most ${l.MAX_ITEMS} entries in any `labels`/`values`/`nodes`/`edges` list; text longer than ${l.MAX_TEXT} characters is truncated; `table` has ${l.MIN_TABLE_COLUMNS}-${l.MAX_TABLE_COLUMNS} columns and 1-${l.MAX_TABLE_ROWS} rows; `route` has ${l.MIN_ROUTE_STOPS}-${l.MAX_ROUTE_STOPS} stops; `form` has ${l.MIN_FORM_FIELDS}-${l.MAX_FORM_FIELDS} fields; `actions` has 1-${l.MAX_ACTION_OPTIONS} options; `checklist` has 1-${l.MAX_CHECKLIST_ITEMS} items; latitude is -90..90 and longitude -180..180.
            Artifact-backed types: `diff_viewer` (`beforeArtifactId`, `afterArtifactId`) and `data_workspace` (`artifactId`, `format` csv/tsv/json) may reference only IDs explicitly supplied by AIRI in this conversation/project; never invent IDs, paths, or inline file contents. They are passive previews and do not apply changes or execute files. If no verified source ID is available, answer in prose or use a normal table. Additional block types are `line_chart` and `pie_chart` (labels/values), `image` (alt/source; AIRI displays only the bounded source and never executes it), `cards` (items with id/title/body and optional actionId), `tabs` (items with id/label/body), and `timeline` (items with id/label/detail/status). Form fields support `kind` text/select/slider/date; select requires `options`, slider requires numeric min/max/optional step, and date uses ISO `YYYY-MM-DD` text. An action may set `local:true` only for a harmless UI-only transition; external or destructive actions must remain normal tools and confirmation flow.
            Examples: `{"version":1,"title":"...","blocks":[{"type":"stat","id":"result","value":"24 kWh"}]}`; `{"version":1,"blocks":[{"type":"pie_chart","id":"share","labels":["A","B"],"values":[60,40]},{"type":"form","id":"filter","fields":[{"id":"period","label":"Period","kind":"select","options":["Today","Week"]},{"id":"date","label":"Date","kind":"date"},{"id":"amount","label":"Amount","kind":"slider","min":0,"max":100,"step":5}],"actionId":"apply"}]}`.
        """.trimIndent()
    }
}

/** Cheap intent check that decides whether the airi-ui contract is worth its prompt tokens. */
internal object GenerativeUiIntent {
    private val latin = Regex(
        "(?<![a-z])(?:compar(?:e|es|ing|ison|isons)|versus|vs|charts?|graphs?|diagrams?|tables?|routes?|timeline|timelines?|tabs?|reports?|presentations?|visual summaries?|visual outputs?|summar(?:y|ies)|" +
            "itinerar(?:y|ies)|checklists?|calculat(?:e|es|or|ors|ion|ions)|statistics?|stats|metrics?|" +
            "roadmaps?|schedules?|steps|forms?|plans?|lists?|options|breakdowns?|dashboards?|pros and cons)(?![a-z])",
    )
    private val arabic = listOf(
        "قارن", "مقارنة", "الفرق بين", "جدول", "مخطط", "رسم بياني", "خط زمني", "خطا زمني", "خطاً زمنياً", "خط زمني للمراحل", "تبويبات", "خطة", "خطوات", "قائمة",
        "مسار", "رحلة", "نموذج", "استمارة", "احسب", "حاسبة", "حساب", "إحصائ", "بيانات",
        "مؤشرات", "خيارات", "ترتيب", "جدولة", "قارنلي", "تقرير", "تقارير", "عرض تقديمي", "ملخص", "ملخص بصري", "مخرج بصري", "تلخيص",
    )

    /**
     * Phrases that name the generative-UI feature itself. They win over the code-task
     * exclusion below: "show me a Gen UI dashboard" is a UI request even if it contains
     * a creation verb.
     */
    private val explicitFeature = listOf(
        "gen ui", "genui", "gen-ui", "generative ui", "airi-ui",
        "واجهة تفاعلية", "واجهات تفاعلية", "واجهة مولدة", "واجهات مولدة", "المولدة ديناميك",
        "لوحة معلومات", "لوحة مهام", "لوحة تحكم", "اعرض لي لوحة معلومات", "بطاقة ملخصة", "بطاقات ملخصة",
    )

    fun suggestsStructuredOutput(input: String, priorInputs: List<String> = emptyList()): Boolean {
        val normalized = input.lowercase()
        if (normalized.isBlank()) return false
        if (explicitFeature.any(normalized::contains)) return true
        val confirmation = normalized.trim() in setOf("yes", "yes please", "do it", "go ahead", "نعم", "نعم قم بذلك", "قم بذلك", "افعل ذلك")
        if (confirmation && priorInputs.any { prior -> explicitFeature.any(prior.lowercase()::contains) }) return true
        // A request to WRITE code or a program ("انشئ كود لآلة حاسبة بلغة python",
        // "build a calculator in kotlin") is a code task whose deliverable is a file.
        // Words like "حاسبة/حساب/calculator/plan" must not switch on the UI surface (the
        // render_ui tool plus provider structured output) for it: that combination is what
        // turned a plain code request into a provider-rejected request.
        if (com.airi.assistant.ai.CodingTaskDetector.isCodingTask(normalized)) return false
        return latin.containsMatchIn(normalized) || arabic.any(normalized::contains)
    }
}
