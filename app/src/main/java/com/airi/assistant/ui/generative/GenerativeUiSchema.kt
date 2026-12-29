package com.airi.assistant.ui.generative

import org.json.JSONArray
import org.json.JSONObject

/** A small, versioned allow-list for interactive response surfaces.
 *
 * The model can describe data and actions, but it cannot provide Kotlin,
 * JavaScript, HTML, colors, URLs, or arbitrary layout instructions.
 */
data class GenerativeUiDocument(
    val version: Int,
    val title: String?,
    val description: String?,
    val blocks: List<GenerativeUiBlock>,
)

sealed interface GenerativeUiBlock {
    val id: String
    val title: String?

    data class Stat(
        override val id: String,
        override val title: String?,
        val value: String,
        val supportingText: String?,
        /** A short change such as "+12%", coloured by [tone]. */
        val delta: String? = null,
        val tone: Tone = Tone.NEUTRAL,
    ) : GenerativeUiBlock

    data class Badges(
        override val id: String,
        override val title: String?,
        val items: List<BadgeItem>,
    ) : GenerativeUiBlock

    /** A link the person may open. Nothing is fetched to draw it. */
    data class LinkCard(
        override val id: String,
        override val title: String?,
        val label: String,
        val url: String,
        val description: String?,
    ) : GenerativeUiBlock

    /** Sliders whose results are computed on the device, with no new model request. */
    data class Calculator(
        override val id: String,
        override val title: String?,
        val inputs: List<CalculatorInput>,
        val outputs: List<CalculatorOutput>,
        val chart: CalculatorChart?,
    ) : GenerativeUiBlock

    /** Model-written HTML/JS, run only on a tap, in a WebView with no network and no app bridge. */
    data class Sandbox(
        override val id: String,
        override val title: String?,
        val html: String,
    ) : GenerativeUiBlock

    /** Options side by side. */
    data class Columns(
        override val id: String,
        override val title: String?,
        val items: List<ColumnItem>,
    ) : GenerativeUiBlock

    data class BarChart(
        override val id: String,
        override val title: String?,
        val labels: List<String>,
        val values: List<Float>,
        val unit: String?,
    ) : GenerativeUiBlock
    data class LineChart(
        override val id: String,
        override val title: String?,
        val labels: List<String>,
        val values: List<Float>,
        val unit: String?,
    ) : GenerativeUiBlock

    data class PieChart(
        override val id: String,
        override val title: String?,
        val labels: List<String>,
        val values: List<Float>,
    ) : GenerativeUiBlock

    data class Image(
        override val id: String,
        override val title: String?,
        val alt: String,
        /** Empty when the image is asked for by [query]. */
        val source: String,
        /** A search phrase AIRI resolves itself, so the model never has to invent a URL. */
        val query: String? = null,
    ) : GenerativeUiBlock

    data class Cards(
        override val id: String,
        override val title: String?,
        val items: List<CardItem>,
    ) : GenerativeUiBlock

    data class Tabs(
        override val id: String,
        override val title: String?,
        val items: List<TabItem>,
    ) : GenerativeUiBlock

    data class Timeline(
        override val id: String,
        override val title: String?,
        val items: List<TimelineItem>,
    ) : GenerativeUiBlock

    data class Diagram(
        override val id: String,
        override val title: String?,
        val nodes: List<DiagramNode>,
        val edges: List<DiagramEdge>,
    ) : GenerativeUiBlock

    data class Form(
        override val id: String,
        override val title: String?,
        val fields: List<FormField>,
        val submitLabel: String,
        val actionId: String,
    ) : GenerativeUiBlock

    data class Actions(
        override val id: String,
        override val title: String?,
        val options: List<ActionOption>,
    ) : GenerativeUiBlock

    data class Route(
        override val id: String,
        override val title: String?,
        val stops: List<RouteStop>,
    ) : GenerativeUiBlock

    data class Table(
        override val id: String,
        override val title: String?,
        val headers: List<String>,
        val rows: List<List<String>>,
    ) : GenerativeUiBlock

    data class Checklist(
        override val id: String,
        override val title: String?,
        val items: List<ChecklistItem>,
    ) : GenerativeUiBlock

    data class Rating(
        override val id: String,
        override val title: String?,
        val label: String,
        val maximum: Int,
        val initialValue: Int,
        val actionId: String?,
    ) : GenerativeUiBlock

    /** A review-only approval surface; it never grants authority by itself. */
    data class Approval(
        override val id: String,
        override val title: String?,
        val approvalId: String,
        val taskId: String,
        val executionId: String,
        val runId: String,
        val stepId: String,
        val actionId: String,
        val phase: ApprovalPhase,
        val expiresAt: Long,
        val approveActionId: String,
        val denyActionId: String,
        val denyWithNoteActionId: String,
        val alternativeActionId: String,
    ) : GenerativeUiBlock

    data class DiffViewer(
        override val id: String,
        override val title: String?,
        val beforeArtifactId: String,
        val afterArtifactId: String,
    ) : GenerativeUiBlock

    data class DataWorkspace(
        override val id: String,
        override val title: String?,
        val artifactId: String,
        val format: String,
    ) : GenerativeUiBlock
}

/** Meaning of a value; the app chooses the colour. */
enum class Tone { POSITIVE, NEGATIVE, WARNING, NEUTRAL }
data class BadgeItem(val id: String, val label: String, val tone: Tone)
data class ColumnItem(val id: String, val title: String, val value: String?, val tone: Tone, val points: List<String>)
data class CalculatorInput(
    val id: String,
    val label: String,
    val min: Double,
    val max: Double,
    val step: Double?,
    val initial: Double,
    val unit: String?,
)
data class CalculatorOutput(val id: String, val label: String, val expression: String, val unit: String?, val decimals: Int)
/** [x] is an input id, [y] an output id. */
data class CalculatorChart(val x: String, val y: String)
data class DiagramNode(val id: String, val label: String, val description: String?)
data class DiagramEdge(val from: String, val to: String, val label: String?)
enum class FormFieldKind { TEXT, SELECT, SLIDER, DATE }
data class FormField(
    val id: String,
    val label: String,
    val placeholder: String?,
    val required: Boolean,
    val kind: FormFieldKind = FormFieldKind.TEXT,
    val options: List<String> = emptyList(),
    val min: Float? = null,
    val max: Float? = null,
    val step: Float? = null,
)
data class ActionOption(val id: String, val label: String, val prompt: String, val local: Boolean = false)
data class CardItem(val id: String, val title: String, val body: String, val actionId: String?)
data class TabItem(val id: String, val label: String, val body: String)
data class TimelineItem(val id: String, val label: String, val detail: String?, val status: String?)
data class RouteStop(val id: String, val label: String, val location: String, val latitude: Double?, val longitude: Double?)
data class ChecklistItem(val id: String, val label: String, val detail: String?, val initiallyChecked: Boolean)
enum class ApprovalPhase { WAITING, APPROVED, DENIED, RESUMING, COMPLETED, FAILED, EXPIRED, CANCELLED }
enum class GenerativeUiActionSourceKind { ASSISTANT_MESSAGE }
data class GenerativeUiAction(
    val id: String,
    val fields: Map<String, String> = emptyMap(),
    val sourceExecutionId: String? = null,
    val sourceMessageId: String? = null,
    val sourceTaskId: String? = null,
    val sourceRunId: String? = null,
    val sourceKind: GenerativeUiActionSourceKind = GenerativeUiActionSourceKind.ASSISTANT_MESSAGE,
    val schemaVersion: Int = 1,
) {
    /**
     * The exact text staged in the composer. Blank values are omitted (an untouched
     * optional field is not an answer), control and bidi-override characters are
     * removed, and `]` is neutralised so a value can never close the marker early.
     * The preview dialog, the staged text and the pending-action gate all read this
     * one property, so what the user reviews is byte-for-byte what is sent.
     */
    val prompt: String
        get() = buildString {
            append("[AIRI_UI_ACTION:")
            append(id)
            append("]")
            fields.toSortedMap().forEach { (key, value) ->
                val cleaned = GenerativeUiTextSanitizer.clean(value)
                    .replace(lineBreaks, " ")
                    .replace("]", "}")
                    .trim()
                if (cleaned.isEmpty()) return@forEach
                append(" ")
                append(key)
                append("=")
                append(GenerativeUiTextSanitizer.takeSafely(cleaned, MAX_ACTION_VALUE_CHARS))
            }
        }
}

private val lineBreaks = Regex("[\\r\\n]+")

data class CompiledGenerativeUi(
    val document: GenerativeUiDocument,
    val surroundingText: String,
    /** Prose written before and after the block, so the surface renders where the model put it. */
    val leadingText: String = surroundingText,
    val trailingText: String = "",
    /** One entry per rendered fence, in reading order. [document] holds all their blocks. */
    val surfaces: List<GenerativeUiSurface> = listOf(GenerativeUiSurface(leadingText, document)),
)

/** A surface and the prose the model wrote right before it. */
data class GenerativeUiSurface(val leadingText: String, val document: GenerativeUiDocument)

enum class GenerativeUiRejectReason {
    NO_FENCE,
    UNCLOSED_FENCE,
    OVERSIZE,
    BAD_JSON,
    BAD_VERSION,
    UNKNOWN_KEY,
    UNKNOWN_BLOCK,
    BAD_ID,
    DUPLICATE_ID,
    LIMIT_EXCEEDED,
    INVALID_SCHEMA,
    UNSUPPORTED_RENDERER,

    /** A form asked for a credential or another secret (password, PIN, card number, token...). */
    SENSITIVE_INPUT,
}

sealed interface GenerativeUiCompileResult {
    data class Accepted(val value: CompiledGenerativeUi) : GenerativeUiCompileResult
    /**
     * [detail] is a short, bounded, model-safe description of the first violation (for example
     * "table row width differs from headers"); it exists so a repair attempt can name what to fix.
     */
    data class Rejected(val reason: GenerativeUiRejectReason, val detail: String? = null) : GenerativeUiCompileResult
}

/**
 * Hard limits of the airi-ui contract. They are public so the model-facing
 * prompt contract and the parser are generated from one set of numbers and
 * cannot drift apart.
 */
object GenerativeUiLimits {
    const val MAX_BLOCKS = 8
    const val MAX_ITEMS = 30
    const val MAX_TEXT = 240
    const val MIN_FORM_FIELDS = 1
    const val MAX_FORM_FIELDS = 8
    const val MAX_ACTION_OPTIONS = 8
    const val MIN_ROUTE_STOPS = 2
    const val MAX_ROUTE_STOPS = 20
    const val MIN_TABLE_COLUMNS = 2
    const val MAX_TABLE_COLUMNS = 6
    const val MAX_TABLE_ROWS = 20
    const val MAX_CHECKLIST_ITEMS = 20
    const val MAX_ID_CHARS = 48
    const val MAX_BADGES = 8
    const val MIN_COLUMNS = 2
    const val MAX_COLUMNS = 4
    const val MAX_COLUMN_POINTS = 6
    const val MAX_QUERY_CHARS = 120
    const val MAX_CALCULATOR_INPUTS = 6
    const val MAX_CALCULATOR_OUTPUTS = 6
    const val MIN_RATING_MAXIMUM = 2
    const val MAX_RATING_MAXIMUM = 10

    /** A slider bound beyond this is a data error, not a range a person can drag across. */
    const val MAX_SLIDER_MAGNITUDE = 1_000_000_000.0

    /** Tab panels are reading space; every other free-text field stays at [MAX_TEXT]. */
    const val MAX_BODY_TEXT = 800
    const val MAX_IMAGE_URL_CHARS = 2048
}

/**
 * Defense-in-depth policy before a model-provided URL may be *shown* as an image
 * source. It is the static half of the protection: the runtime half (DNS
 * resolution and redirects, which a string check can never see) lives in
 * [GenerativeUiImageNetworkPolicy] and is enforced by the image loader itself.
 */
internal object GenerativeUiImageSourcePolicy {
    private val blockedHostNames = setOf(
        "localhost",
        "localhost.localdomain",
        "metadata",
        "metadata.google.internal",
    )
    private val blockedSuffixes = listOf(
        ".local", ".localhost", ".internal", ".lan", ".home", ".corp", ".intranet", ".home.arpa",
    )
    private val dottedQuad = Regex("\\d{1,3}(?:\\.\\d{1,3}){3}")
    private val numericLabel = Regex("(?:0x[0-9a-f]+|\\d+)")

    fun isAllowed(uri: java.net.URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return false
        // Only the default TLS port: an image CDN never needs :8443, an internal admin panel often does.
        if (uri.port != -1 && uri.port != 443) return false
        if (uri.toString().length > GenerativeUiLimits.MAX_IMAGE_URL_CHARS) return false
        val rawHost = uri.host?.trimEnd('.')?.lowercase()
        if (rawHost.isNullOrEmpty()) return false
        if (rawHost in blockedHostNames || blockedSuffixes.any { rawHost.endsWith(it) }) return false
        if (rawHost.startsWith("[")) return !isBlockedIpv6Literal(rawHost)
        // A single label ("intranet") can only be resolved inside a private network.
        if (!rawHost.contains('.')) return false
        if (dottedQuad.matches(rawHost)) return !isBlockedIpv4Literal(rawHost)
        // `2130706433`, `0x7f.1` and friends are spellings of an IP address, never of a public host name.
        if (numericLabel.matches(rawHost.substringAfterLast('.'))) return false
        return true
    }

    /** Host shown to the person before they decide to load a remote image, or null for an unusable URL. */
    fun displayHost(source: String): String? {
        val uri = runCatching { java.net.URI(source) }.getOrNull() ?: return null
        if (!isAllowed(uri)) return null
        return uri.host?.trimEnd('.')?.lowercase()
    }

    private fun isBlockedIpv4Literal(host: String): Boolean {
        val parts = host.split('.').map { it.toInt() }
        if (parts.any { it !in 0..255 }) return true
        return GenerativeUiImageNetworkPolicy.isBlockedAddress(ByteArray(4) { parts[it].toByte() })
    }

    private fun isBlockedIpv6Literal(bracketed: String): Boolean {
        val literal = bracketed.removePrefix("[").removeSuffix("]")
        // Only hexadecimal groups, colons and an optional embedded IPv4 tail reach the parser,
        // so InetAddress never performs a DNS lookup for this value.
        if (literal.isEmpty() || !literal.all { it in "0123456789abcdef:." }) return true
        return try {
            GenerativeUiImageNetworkPolicy.isBlockedAddress(java.net.InetAddress.getByName(literal).address)
        } catch (error: Exception) {
            true
        }
    }
}

/**
 * Address-level rules shared by the static URL policy and by the image loader's
 * DNS hook. Pure over raw address bytes so it can be tested without a network.
 */
internal object GenerativeUiImageNetworkPolicy {
    /** True for any address that is not a public unicast address. */
    fun isBlockedAddress(address: ByteArray): Boolean = when (address.size) {
        4 -> isBlockedIpv4(address)
        16 -> isBlockedIpv6(address)
        else -> true
    }

    private fun isBlockedIpv4(b: ByteArray): Boolean {
        val a = b[0].toInt() and 0xFF
        val c = b[1].toInt() and 0xFF
        val d = b[2].toInt() and 0xFF
        return a == 0 || a == 10 || a == 127 ||
            (a == 100 && c in 64..127) || // carrier-grade NAT
            (a == 169 && c == 254) || // link local, cloud metadata
            (a == 172 && c in 16..31) ||
            (a == 192 && c == 0 && d == 0) ||
            (a == 192 && c == 0 && d == 2) ||
            (a == 192 && c == 168) ||
            (a == 198 && c in 18..19) ||
            (a == 198 && c == 51 && d == 100) ||
            (a == 203 && c == 0 && d == 113) ||
            a >= 224 // multicast, reserved, broadcast
    }

    private fun isBlockedIpv6(b: ByteArray): Boolean {
        fun at(index: Int) = b[index].toInt() and 0xFF
        val leadingZeros = (0 until 10).all { at(it) == 0 }
        // ::, ::1, IPv4-mapped (::ffff:a.b.c.d) and the deprecated IPv4-compatible form.
        if (leadingZeros && at(10) == 0 && at(11) == 0) {
            val tailZero = (12 until 16).all { at(it) == 0 }
            val loopback = (12 until 15).all { at(it) == 0 } && at(15) == 1
            if (tailZero || loopback) return true
            return isBlockedIpv4(b.copyOfRange(12, 16))
        }
        if (leadingZeros && at(10) == 0xFF && at(11) == 0xFF) return isBlockedIpv4(b.copyOfRange(12, 16))
        // NAT64 (64:ff9b::/96) carries an IPv4 address in its tail.
        if (at(0) == 0x00 && at(1) == 0x64 && at(2) == 0xFF && at(3) == 0x9B && (4 until 12).all { at(it) == 0 }) {
            return isBlockedIpv4(b.copyOfRange(12, 16))
        }
        // 6to4 (2002::/16) embeds the IPv4 address in bytes 2..5.
        if (at(0) == 0x20 && at(1) == 0x02) return isBlockedIpv4(b.copyOfRange(2, 6))
        return (at(0) and 0xFE) == 0xFC || // unique local fc00::/7
            (at(0) == 0xFE && (at(1) and 0xC0) == 0x80) || // link local fe80::/10
            (at(0) == 0xFE && (at(1) and 0xC0) == 0xC0) || // deprecated site local fec0::/10
            at(0) == 0xFF || // multicast
            (at(0) == 0x20 && at(1) == 0x01 && at(2) == 0x00 && at(3) == 0x00) || // Teredo
            (at(0) == 0x20 && at(1) == 0x01 && at(2) == 0x0D && at(3) == 0xB8) || // documentation
            (at(0) == 0x01 && at(1) == 0x00 && (2 until 8).all { at(it) == 0 }) // discard-only
    }
}

/**
 * Typed parser failure. The rejection category is part of the exception, so
 * classification can never depend on the wording of an error message.
 */
private class SchemaViolation(
    val reason: GenerativeUiRejectReason,
    message: String,
) : IllegalArgumentException(message)

private fun reject(reason: GenerativeUiRejectReason, message: String): Nothing =
    throw SchemaViolation(reason, message)

private inline fun ensure(
    condition: Boolean,
    reason: GenerativeUiRejectReason = GenerativeUiRejectReason.INVALID_SCHEMA,
    message: () -> String,
) {
    if (!condition) reject(reason, message())
}

object GenerativeUiCompiler {
    private const val MAX_RESPONSE_CHARS = 96_000
    private const val MAX_JSON_CHARS = 32_000
    private const val MAX_JSON_DEPTH = 12
    private const val CACHE_ENTRIES = 4
    private const val FENCE_OPEN = "```airi-ui"
    private const val FENCE_CLOSE = "```"
    private val idPattern = Regex("[A-Za-z0-9_-]+")
    private val noFence = GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.NO_FENCE)

    /**
     * Small access-ordered cache. A finished response is compiled by the
     * view-model, the composition planner and the renderer; the cache makes
     * those three calls cost one parse. Results are immutable value objects.
     */
    private val cache = object : LinkedHashMap<String, GenerativeUiCompileResult>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GenerativeUiCompileResult>?): Boolean =
            size > CACHE_ENTRIES
    }

    fun compileDetailed(text: String): GenerativeUiCompileResult {
        if (text.length > MAX_RESPONSE_CHARS) return GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.OVERSIZE)
        if (!text.contains(FENCE_OPEN, ignoreCase = true)) return noFence
        synchronized(cache) { cache[text] }?.let { return it }
        val result = compileUncached(text)
        com.airi.assistant.core.AiriTrace.line(
            when (result) {
                is GenerativeUiCompileResult.Accepted -> "gen_ui accepted blocks=${result.value.document.blocks.size}"
                is GenerativeUiCompileResult.Rejected -> "gen_ui rejected reason=${result.reason.name}"
            },
        )
        synchronized(cache) { cache[text] = result }
        return result
    }

    /** Backwards-compatible nullable wrapper for existing renderers. */
    fun compile(text: String): CompiledGenerativeUi? =
        (compileDetailed(text) as? GenerativeUiCompileResult.Accepted)?.value

    /**
     * Returns [text] without any airi-ui payload (closed fences, and an
     * unclosed trailing fence). Keyword-based classifiers must run on this
     * value so that interface keys such as "route" or "bar_chart" never
     * influence the response lane.
     */
    fun withoutGenerativeUi(text: String): String {
        if (!text.contains(FENCE_OPEN, ignoreCase = true)) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        while (true) {
            val fence = locateFence(text, cursor)
            if (fence == null) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, fence.start)
            // An unclosed trailing fence (a stream still in progress) is dropped entirely.
            if (!fence.closed) break
            out.append(' ')
            cursor = fence.end
        }
        return out.toString()
    }

    /** Start and payload offsets of the fence still being written, or null when every fence is closed. */
    internal fun openFence(text: String): Pair<Int, Int>? {
        var cursor = 0
        while (true) {
            val fence = locateFence(text, cursor) ?: return null
            if (!fence.closed) return fence.start to fence.payloadStart
            cursor = fence.end
        }
    }

    /** [compileDetailed] for a streaming draft: no cache entry and no trace line per token. */
    internal fun compileDraft(text: String): GenerativeUiCompileResult =
        if (text.length > MAX_RESPONSE_CHARS) GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.OVERSIZE)
        else compileUncached(text)

    /** Whether the model has opened an airi-ui fence that has not been closed yet (a stream in progress). */
    fun hasOpenFence(text: String): Boolean {
        var cursor = 0
        while (true) {
            val fence = locateFence(text, cursor) ?: return false
            if (!fence.closed) return true
            cursor = fence.end
        }
    }

    /**
     * True when [actionId] belongs to an option of an `actions` block marked
     * `local`. The caller must still match the message identity; this only answers
     * what the assistant message itself declared.
     */
    fun isLocalAction(sourceText: String, actionId: String): Boolean {
        val document = compile(sourceText)?.document ?: return false
        return document.blocks.any { block ->
            block is GenerativeUiBlock.Actions && block.options.any { it.id == actionId && it.local }
        }
    }

    internal fun clearCacheForTesting() {
        synchronized(cache) { cache.clear() }
    }

    /** Position of one fenced block. `closeStart` is -1 while the fence is still open. */
    private class Fence(val start: Int, val payloadStart: Int, val closeStart: Int) {
        val closed: Boolean get() = closeStart >= 0
        val end: Int get() = closeStart + FENCE_CLOSE.length
    }

    /**
     * Index of the next genuine `airi-ui` opener at or after [from], or -1. Linear
     * time. (A regular expression with a lazy group behind `\s*` backtracks
     * quadratically on an unclosed fence followed by a long run of blanks, which is
     * exactly what a looping model produces; 40k blank lines cost over two seconds on
     * the main thread, per call, per streamed token.)
     */
    private fun findFenceOpen(text: String, from: Int): Int {
        var index = text.indexOf(FENCE_OPEN, from, ignoreCase = true)
        while (index >= 0) {
            val after = index + FENCE_OPEN.length
            // The language tag must end there: "```airi-ui-notes" is some other fence.
            if (after >= text.length || text[after].isWhitespace() || text[after] == '{') return index
            index = text.indexOf(FENCE_OPEN, after, ignoreCase = true)
        }
        return -1
    }

    private fun locateFence(text: String, from: Int = 0): Fence? {
        val start = findFenceOpen(text, from)
        if (start < 0) return null
        var payloadStart = start + FENCE_OPEN.length
        while (payloadStart < text.length && text[payloadStart].isWhitespace()) payloadStart++
        return Fence(start, payloadStart, findFenceClose(text, payloadStart))
    }

    /**
     * Closing fence of the payload. The first "```" is normally it, but a JSON string value may
     * legitimately contain backticks (a table cell holding code). A real closer follows the
     * document's final `}`, so prefer the first "```" whose previous non-blank character is `}`;
     * fall back to the first "```" for malformed payloads so behaviour there is unchanged.
     */
    private fun findFenceClose(text: String, payloadStart: Int): Int {
        val first = text.indexOf(FENCE_CLOSE, payloadStart)
        if (first < 0) return -1
        var candidate = first
        while (candidate >= 0) {
            var back = candidate - 1
            while (back >= payloadStart && text[back].isWhitespace()) back--
            if (back >= payloadStart && text[back] == '}') return candidate
            candidate = text.indexOf(FENCE_CLOSE, candidate + FENCE_CLOSE.length)
        }
        return first
    }

    /**
     * Compiles every airi-ui fence of the answer. Their blocks are merged into one document, so
     * actions, state and approval lookups keep a single id space; [CompiledGenerativeUi.surfaces]
     * remembers where each fence sat in the prose. An invalid fence is left out, and the answer
     * is rejected only when no fence is usable.
     */
    private fun compileUncached(text: String): GenerativeUiCompileResult {
        val fences = mutableListOf<Fence>()
        var cursor = 0
        while (true) {
            val fence = locateFence(text, cursor) ?: break
            fences += fence
            if (!fence.closed) break
            cursor = fence.end
        }
        if (fences.isEmpty()) return noFence

        var failure: GenerativeUiCompileResult.Rejected? = null
        val surfaces = mutableListOf<GenerativeUiSurface>()
        val takenIds = mutableSetOf<String>()
        var blockCount = 0
        var proseStart = 0
        val surrounding = StringBuilder()
        var copied = 0
        for (fence in fences) {
            if (!fence.closed) {
                if (failure == null) failure = GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.UNCLOSED_FENCE)
                surrounding.append(text, copied, fence.start)
                copied = text.length
                break
            }
            surrounding.append(text, copied, fence.start)
            copied = fence.end
            val (document, rejected) = parseFence(text, fence)
            if (document == null) {
                if (failure == null) failure = rejected
                continue
            }
            if (blockCount + document.blocks.size > GenerativeUiLimits.MAX_BLOCKS) {
                if (failure == null) failure = GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.LIMIT_EXCEEDED)
                continue
            }
            blockCount += document.blocks.size
            val prose = withoutGenerativeUi(text.substring(proseStart, fence.start)).trim()
            surfaces += GenerativeUiSurface(prose, document.copy(blocks = document.blocks.map { withUniqueIds(it, takenIds) }))
            proseStart = fence.end
        }
        if (surfaces.isEmpty()) {
            return failure ?: GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.INVALID_SCHEMA)
        }
        surrounding.append(text, copied, text.length)
        val merged = surfaces.first().document.copy(blocks = surfaces.flatMap { it.document.blocks })
        return GenerativeUiCompileResult.Accepted(
            CompiledGenerativeUi(
                document = merged,
                surroundingText = surrounding.toString().trim(),
                leadingText = surfaces.first().leadingText,
                trailingText = withoutGenerativeUi(text.substring(proseStart)).trim(),
                surfaces = surfaces,
            ),
        )
    }

    private fun parseFence(text: String, fence: Fence): Pair<GenerativeUiDocument?, GenerativeUiCompileResult.Rejected?> {
        fun rejected(reason: GenerativeUiRejectReason, detail: String? = null) =
            null to GenerativeUiCompileResult.Rejected(reason, detail)
        val raw = text.substring(fence.payloadStart, fence.closeStart).trim()
        if (raw.length > MAX_JSON_CHARS) return rejected(GenerativeUiRejectReason.OVERSIZE)
        if (raw.isBlank()) return rejected(GenerativeUiRejectReason.BAD_JSON)
        return try {
            val json = JSONObject(raw)
            validateDepth(json, 0)
            parse(json) to null
        } catch (error: Exception) {
            rejected(reasonFor(error), detailFor(error))
        }
    }

    /**
     * Fences are written independently and often reuse ids. Block ids key saved state and
     * action ids route taps, so a later duplicate gets a suffix. Pure, so rebuilding an action
     * from the same message text yields the same ids.
     */
    private fun withUniqueIds(block: GenerativeUiBlock, taken: MutableSet<String>): GenerativeUiBlock {
        fun unique(id: String): String {
            var candidate = id
            var next = 2
            while (candidate in taken) {
                val suffix = "_${next++}"
                candidate = id.take(GenerativeUiLimits.MAX_ID_CHARS - suffix.length) + suffix
            }
            taken.add(candidate)
            return candidate
        }
        val id = unique(block.id)
        return when (block) {
            is GenerativeUiBlock.Form -> block.copy(
                id = id,
                actionId = if (block.actionId == block.id) id else unique(block.actionId),
            )
            is GenerativeUiBlock.Actions -> block.copy(id = id, options = block.options.map { it.copy(id = unique(it.id)) })
            is GenerativeUiBlock.Cards -> block.copy(id = id, items = block.items.map { item -> item.copy(actionId = item.actionId?.let { unique(it) }) })
            is GenerativeUiBlock.Rating -> block.copy(id = id, actionId = block.actionId?.let { unique(it) })
            is GenerativeUiBlock.Stat -> block.copy(id = id)
            is GenerativeUiBlock.Badges -> block.copy(id = id)
            is GenerativeUiBlock.LinkCard -> block.copy(id = id)
            is GenerativeUiBlock.Columns -> block.copy(id = id)
            is GenerativeUiBlock.Calculator -> block.copy(id = id)
            is GenerativeUiBlock.Sandbox -> block.copy(id = id)
            is GenerativeUiBlock.BarChart -> block.copy(id = id)
            is GenerativeUiBlock.LineChart -> block.copy(id = id)
            is GenerativeUiBlock.PieChart -> block.copy(id = id)
            is GenerativeUiBlock.Image -> block.copy(id = id)
            is GenerativeUiBlock.Tabs -> block.copy(id = id)
            is GenerativeUiBlock.Timeline -> block.copy(id = id)
            is GenerativeUiBlock.Diagram -> block.copy(id = id)
            is GenerativeUiBlock.Route -> block.copy(id = id)
            is GenerativeUiBlock.Table -> block.copy(id = id)
            is GenerativeUiBlock.Checklist -> block.copy(id = id)
            is GenerativeUiBlock.Approval -> block.copy(id = id)
            is GenerativeUiBlock.DiffViewer -> block.copy(id = id)
            is GenerativeUiBlock.DataWorkspace -> block.copy(id = id)
        }
    }

    /** Rebuild an action from its assistant source; callback data is untrusted. */
    fun rebuildAction(sourceText: String, requested: GenerativeUiAction): GenerativeUiAction? {
        val document = compile(sourceText)?.document ?: return null
        if (requested.schemaVersion != document.version) return null
        document.blocks.forEach { block ->
            when (block) {
                is GenerativeUiBlock.Form -> if (block.actionId == requested.id) {
                    val allowed = block.fields.map { it.id }.toSet()
                    if (requested.fields.keys.any { it !in allowed }) return null
                    // Callback data is untrusted: every value is re-validated against the field the
                    // assistant message declared (a select value must be one of its options, a slider
                    // value inside its range, a date a real calendar day) and cleaned of hidden characters.
                    val verified = LinkedHashMap<String, String>()
                    for (field in block.fields) {
                        val value = GenerativeUiTextSanitizer.clean(requested.fields[field.id].orEmpty()).trim()
                        if (value.isEmpty()) {
                            if (field.required) return null
                            continue
                        }
                        if (value.length > MAX_ACTION_FIELD_CHARS || !isValidFieldValue(field, value)) return null
                        verified[field.id] = value
                    }
                    return requested.copy(id = block.actionId, fields = verified)
                }
                is GenerativeUiBlock.Actions -> block.options.firstOrNull { it.id == requested.id }?.let { option ->
                    return requested.copy(id = option.id, fields = mapOf("prompt" to option.prompt))
                }
                is GenerativeUiBlock.Cards -> block.items.firstOrNull { it.actionId == requested.id }?.let { item ->
                    return requested.copy(id = requested.id, fields = mapOf("prompt" to "${item.title}: ${item.body}"))
                }
                is GenerativeUiBlock.Rating -> if (block.actionId == requested.id) {
                    if (requested.fields.keys != setOf("value")) return null
                    val value = requested.fields["value"]?.toIntOrNull() ?: return null
                    if (value !in 1..block.maximum) return null
                    return requested.copy(id = block.actionId, fields = mapOf("value" to value.toString()))
                }
                is GenerativeUiBlock.Approval -> if (requested.id in setOf(
                    block.approveActionId,
                    block.denyActionId,
                    block.denyWithNoteActionId,
                    block.alternativeActionId,
                )) {
                    val expectedFields = if (requested.id == block.denyWithNoteActionId) {
                        setOf("approvalId", "phase", "note")
                    } else {
                        setOf("approvalId", "phase")
                    }
                    if (requested.fields.keys != expectedFields) return null
                    if (requested.fields["approvalId"] != block.approvalId) return null
                    val phase = requested.fields["phase"]?.let { runCatching { ApprovalPhase.valueOf(it) }.getOrNull() } ?: return null
                    if (requested.id == block.denyWithNoteActionId && requested.fields["note"].orEmpty().trim().isEmpty()) return null
                    if (requested.id == block.approveActionId && phase != ApprovalPhase.APPROVED) return null
                    if (requested.id == block.denyActionId && phase != ApprovalPhase.DENIED) return null
                    if (requested.id == block.denyWithNoteActionId && phase != ApprovalPhase.DENIED) return null
                    if (requested.id == block.alternativeActionId && phase != ApprovalPhase.RESUMING) return null
                    return requested
                }
                else -> Unit
            }
        }
        // Checked last, so an action the message itself declares always wins.
        val wanted = GenerativeUiRegenerate.blockId(requested.id) ?: return null
        val block = document.blocks.firstOrNull { it.id == wanted } ?: return null
        val canonical = GenerativeUiRegenerate.action(block, document.version)
        return requested.copy(id = canonical.id, fields = canonical.fields)
    }

    private fun isValidFieldValue(field: FormField, value: String): Boolean {
        return when (field.kind) {
            FormFieldKind.TEXT -> true
            FormFieldKind.SELECT -> value in field.options
            FormFieldKind.DATE -> GenerativeUiDateInput.isValidIsoDate(value)
            FormFieldKind.SLIDER -> {
                val low = field.min
                val high = field.max
                val number = value.toFloatOrNull()
                if (low == null || high == null || number == null || !number.isFinite()) {
                    false
                } else {
                    val tolerance = (high - low) * 1e-4f
                    number >= low - tolerance && number <= high + tolerance
                }
            }
        }
    }

    private fun parse(root: JSONObject): GenerativeUiDocument {
        requireOnlyKeys(root, setOf("version", "title", "description", "blocks"))
        val version = root.opt("version")
        ensure(version is Number, GenerativeUiRejectReason.BAD_VERSION) { "version must be numeric" }
        ensure((version as Number).toDouble() == 1.0, GenerativeUiRejectReason.BAD_VERSION) { "unsupported ui schema" }
        val blocksJson = root.opt("blocks") as? JSONArray
            ?: reject(GenerativeUiRejectReason.INVALID_SCHEMA, "blocks must be an array")
        ensure(blocksJson.length() in 1..GenerativeUiLimits.MAX_BLOCKS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid block count" }
        val blocks = buildList {
            for (index in 0 until blocksJson.length()) {
                add(parseBlock(objectAt(blocksJson, index)))
            }
        }
        // One flat identifier namespace: block ids, nested ids and form action
        // ids may never collide, because an action is later rebuilt by id.
        val ids = mutableSetOf<String>()
        fun claim(id: String) = ensure(ids.add(id), GenerativeUiRejectReason.DUPLICATE_ID) { "duplicate id" }
        blocks.forEachIndexed { index, block ->
            val rawBlock = objectAt(blocksJson, index)
            claim(block.id)
            when (block) {
                is GenerativeUiBlock.Diagram -> block.nodes.forEach { claim(it.id) }
                is GenerativeUiBlock.Form -> {
                    block.fields.forEach { claim(it.id) }
                    // An explicitly supplied actionId participates in the same
                    // namespace as block and field IDs. The implicit default
                    // keeps the legacy action id equal to the form id.
                    // Explicitly repeating the form id is still a collision: the
                    // compiler must distinguish an authored action from the
                    // implicit compatibility default before rebuilding actions.
                    // An explicit JSON null means "not supplied", exactly like omitting the key.
                    if (rawBlock.has("actionId") && !rawBlock.isNull("actionId")) claim(block.actionId)
                }
                is GenerativeUiBlock.Actions -> block.options.forEach { claim(it.id) }
                is GenerativeUiBlock.Route -> block.stops.forEach { claim(it.id) }
                is GenerativeUiBlock.Checklist -> block.items.forEach { claim(it.id) }
                is GenerativeUiBlock.Rating -> block.actionId?.let(::claim)
                is GenerativeUiBlock.Approval -> {
                    claim(block.approvalId)
                    claim(block.actionId)
                    claim(block.approveActionId)
                    claim(block.denyActionId)
                    claim(block.denyWithNoteActionId)
                    claim(block.alternativeActionId)
                }
                is GenerativeUiBlock.Cards -> block.items.forEach { claim(it.id); it.actionId?.let(::claim) }
                is GenerativeUiBlock.Tabs -> block.items.forEach { claim(it.id) }
                is GenerativeUiBlock.Timeline -> block.items.forEach { claim(it.id) }
                is GenerativeUiBlock.Badges -> block.items.forEach { claim(it.id) }
                is GenerativeUiBlock.Columns -> block.items.forEach { claim(it.id) }
                else -> Unit
            }
        }
        return GenerativeUiDocument(
            version = 1,
            title = optionalText(root, "title"),
            description = optionalText(root, "description"),
            blocks = blocks,
        )
    }

    private fun parseBlock(json: JSONObject): GenerativeUiBlock {
        ensure(json.opt("type") is String) { "block type must be text" }
        ensure(json.opt("id") is String) { "block id must be text" }
        val id = safeId(json.getString("id"))
        val type = json.getString("type").lowercase()
        val componentId = GenerativeUiComponentId.fromWireId(type)
            ?: reject(GenerativeUiRejectReason.UNKNOWN_BLOCK, "unsupported ui block")
        val title = optionalText(json, "title")
        return when (componentId) {
            GenerativeUiComponentId.STAT -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "value", "supportingText", "delta", "tone"))
                GenerativeUiBlock.Stat(
                    id = id,
                    title = title,
                    value = requiredText(json, "value"),
                    supportingText = optionalText(json, "supportingText"),
                    delta = optionalText(json, "delta"),
                    tone = optionalTone(json),
                )
            }
            GenerativeUiComponentId.CALCULATOR -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "inputs", "outputs", "chart"))
                parseCalculator(json, id, title)
            }
            GenerativeUiComponentId.SANDBOX -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "html"))
                // Code is kept byte for byte: the text sanitiser would break scripts.
                val html = json.opt("html") as? String
                ensure(!html.isNullOrBlank()) { "html must be text" }
                ensure(html!!.length <= GenerativeUiSandbox.MAX_HTML_CHARS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "html is too long" }
                GenerativeUiBlock.Sandbox(id, title, html)
            }
            GenerativeUiComponentId.BADGES -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "items"))
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                ensure(itemsJson.length() in 1..GenerativeUiLimits.MAX_BADGES, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid badge count" }
                val items = buildList {
                    for (i in 0 until itemsJson.length()) {
                        val item = objectAt(itemsJson, i)
                        requireOnlyKeys(item, setOf("id", "label", "tone"))
                        add(BadgeItem(requiredId(item, "id"), requiredText(item, "label"), optionalTone(item)))
                    }
                }
                GenerativeUiBlock.Badges(id, title, items)
            }
            GenerativeUiComponentId.LINK_CARD -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "label", "url", "description"))
                val url = requiredUrl(json, "url")
                val uri = runCatching { java.net.URI(url) }.getOrNull()
                ensure(uri != null && GenerativeUiImageSourcePolicy.isAllowed(uri)) {
                    "link must be an HTTPS URL for a public host on the default port, without user information"
                }
                GenerativeUiBlock.LinkCard(id, title, requiredText(json, "label"), url, optionalText(json, "description"))
            }
            GenerativeUiComponentId.COLUMNS -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "items"))
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                ensure(
                    itemsJson.length() in GenerativeUiLimits.MIN_COLUMNS..GenerativeUiLimits.MAX_COLUMNS,
                    GenerativeUiRejectReason.LIMIT_EXCEEDED,
                ) { "columns need two to four items" }
                val items = buildList {
                    for (i in 0 until itemsJson.length()) {
                        val item = objectAt(itemsJson, i)
                        requireOnlyKeys(item, setOf("id", "title", "value", "tone", "points"))
                        val points = item.optJSONArray("points").boundedStringsOrEmpty()
                        ensure(points.size <= GenerativeUiLimits.MAX_COLUMN_POINTS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "too many points" }
                        add(ColumnItem(requiredId(item, "id"), requiredText(item, "title"), optionalText(item, "value"), optionalTone(item), points))
                    }
                }
                GenerativeUiBlock.Columns(id, title, items)
            }
            GenerativeUiComponentId.BAR_CHART -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "labels", "values", "unit"))
                val labels = json.optJSONArray("labels").boundedStrings()
                val values = json.optJSONArray("values").boundedNumbers()
                ensure(labels.size == values.size) { "chart labels/values mismatch" }
                GenerativeUiBlock.BarChart(id, title, labels, values, optionalText(json, "unit"))
            }
            GenerativeUiComponentId.LINE_CHART -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "labels", "values", "unit"))
                val labels = json.optJSONArray("labels").boundedStrings()
                val values = json.optJSONArray("values").boundedNumbers()
                ensure(labels.size == values.size) { "chart labels/values mismatch" }
                GenerativeUiBlock.LineChart(id, title, labels, values, optionalText(json, "unit"))
            }
            GenerativeUiComponentId.PIE_CHART -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "labels", "values"))
                val labels = json.optJSONArray("labels").boundedStrings()
                val values = json.optJSONArray("values").boundedNumbers()
                ensure(labels.size == values.size) { "chart labels/values mismatch" }
                // A negative share has no meaning and used to push the slices past 360 degrees.
                ensure(values.all { it >= 0f }) { "pie values must not be negative" }
                ensure(values.sumOf { it.toDouble() } > 0.0) { "pie needs a positive total" }
                GenerativeUiBlock.PieChart(id, title, labels, values)
            }
            GenerativeUiComponentId.IMAGE -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "alt", "source", "query"))
                val query = optionalText(json, "query")
                ensure(query == null || !json.has("source") || json.isNull("source")) { "image takes source or query, not both" }
                if (query != null) {
                    ensure(query.length <= GenerativeUiLimits.MAX_QUERY_CHARS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "query is too long" }
                    GenerativeUiBlock.Image(id, title, requiredText(json, "alt"), source = "", query = query)
                } else {
                    val source = requiredUrl(json, "source")
                    val uri = runCatching { java.net.URI(source) }.getOrNull()
                    ensure(uri != null && GenerativeUiImageSourcePolicy.isAllowed(uri)) {
                        "image source must be an HTTPS URL for a public host on the default port, without user information"
                    }
                    GenerativeUiBlock.Image(id, title, requiredText(json, "alt"), source)
                }
            }
            GenerativeUiComponentId.CARDS -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "items"))
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                ensure(itemsJson.length() in 1..GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid card count" }
                val items = buildList {
                    for (i in 0 until itemsJson.length()) {
                        val item = objectAt(itemsJson, i)
                        requireOnlyKeys(item, setOf("id", "title", "body", "actionId"))
                        add(CardItem(requiredId(item, "id"), requiredText(item, "title"), requiredText(item, "body"), optionalText(item, "actionId")?.let(::safeId)))
                    }
                }
                GenerativeUiBlock.Cards(id, title, items)
            }
            GenerativeUiComponentId.TABS -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "items"))
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                ensure(itemsJson.length() in 1..GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid tab count" }
                val items = buildList {
                    for (i in 0 until itemsJson.length()) {
                        val item = objectAt(itemsJson, i)
                        requireOnlyKeys(item, setOf("id", "label", "body"))
                        add(TabItem(requiredId(item, "id"), requiredText(item, "label"), requiredText(item, "body", GenerativeUiLimits.MAX_BODY_TEXT)))
                    }
                }
                GenerativeUiBlock.Tabs(id, title, items)
            }
            GenerativeUiComponentId.TIMELINE -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "items"))
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                ensure(itemsJson.length() in 1..GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid timeline count" }
                val items = buildList {
                    for (i in 0 until itemsJson.length()) {
                        val item = objectAt(itemsJson, i)
                        requireOnlyKeys(item, setOf("id", "label", "detail", "status"))
                        add(TimelineItem(requiredId(item, "id"), requiredText(item, "label"), optionalText(item, "detail"), optionalText(item, "status")))
                    }
                }
                GenerativeUiBlock.Timeline(id, title, items)
            }
            GenerativeUiComponentId.DIAGRAM -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "nodes", "edges"))
                val nodesJson = json.optJSONArray("nodes") ?: JSONArray()
                ensure(nodesJson.length() in 1..GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid diagram nodes" }
                val nodes = buildList {
                    for (i in 0 until nodesJson.length()) {
                        val node = objectAt(nodesJson, i)
                        requireOnlyKeys(node, setOf("id", "label", "description"))
                        add(DiagramNode(requiredId(node, "id"), requiredText(node, "label"), optionalText(node, "description")))
                    }
                }
                val nodeIds = nodes.map { it.id }.toSet()
                val edgesJson = json.optJSONArray("edges") ?: JSONArray()
                ensure(edgesJson.length() <= GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "too many diagram edges" }
                val edges = buildList {
                    for (i in 0 until edgesJson.length()) {
                        val edge = objectAt(edgesJson, i)
                        requireOnlyKeys(edge, setOf("from", "to", "label"))
                        val from = requiredId(edge, "from")
                        val to = requiredId(edge, "to")
                        ensure(from in nodeIds && to in nodeIds) { "edge references unknown node" }
                        add(DiagramEdge(from, to, optionalText(edge, "label")))
                    }
                }
                GenerativeUiBlock.Diagram(id, title, nodes, edges)
            }
            GenerativeUiComponentId.FORM -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "fields", "submitLabel", "actionId"))
                val fieldsJson = json.optJSONArray("fields") ?: JSONArray()
                ensure(
                    fieldsJson.length() in GenerativeUiLimits.MIN_FORM_FIELDS..GenerativeUiLimits.MAX_FORM_FIELDS,
                    GenerativeUiRejectReason.LIMIT_EXCEEDED,
                ) { "invalid form fields" }
                val fields = buildList {
                    for (i in 0 until fieldsJson.length()) {
                        val field = objectAt(fieldsJson, i)
                        requireOnlyKeys(field, setOf("id", "label", "placeholder", "required", "kind", "options", "min", "max", "step"))
                        val rawKind = optionalText(field, "kind")?.lowercase()
                        val kind = when (rawKind) {
                            "select" -> FormFieldKind.SELECT
                            "slider" -> FormFieldKind.SLIDER
                            "date" -> FormFieldKind.DATE
                            else -> FormFieldKind.TEXT
                        }
                        val fieldId = requiredId(field, "id")
                        val label = requiredText(field, "label")
                        val placeholder = optionalText(field, "placeholder")
                        // An unknown kind such as "password" would otherwise fall back to a plain visible text box.
                        ensure(
                            !GenerativeUiSensitiveInputPolicy.isSensitive(fieldId, label, placeholder, rawKind),
                            GenerativeUiRejectReason.SENSITIVE_INPUT,
                        ) { "form must not ask for credentials or secrets" }
                        val options = field.optJSONArray("options").boundedStringsOrEmpty()
                        ensure(kind != FormFieldKind.SELECT || options.isNotEmpty()) { "select needs options" }
                        val min = sliderBound(field, "min")
                        val max = sliderBound(field, "max")
                        val step = strictOptionalDouble(field, "step")?.toFloat()
                        ensure(step == null || (step.isFinite() && step > 0f)) { "step must be positive" }
                        if (kind == FormFieldKind.SLIDER) {
                            if (min == null || max == null || max <= min) {
                                reject(GenerativeUiRejectReason.INVALID_SCHEMA, "slider needs a valid range")
                            }
                            ensure(step == null || step <= max - min) { "step is larger than the slider range" }
                        }
                        add(FormField(fieldId, label, placeholder, optionalBoolean(field, "required") ?: false, kind, options, min, max, step))
                    }
                }
                GenerativeUiBlock.Form(id, title, fields, optionalText(json, "submitLabel") ?: "Submit", safeId(optionalText(json, "actionId") ?: id))
            }
            GenerativeUiComponentId.ACTIONS -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "options"))
                val optionsJson = json.optJSONArray("options") ?: JSONArray()
                ensure(optionsJson.length() in 1..GenerativeUiLimits.MAX_ACTION_OPTIONS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid action count" }
                val options = buildList {
                    for (i in 0 until optionsJson.length()) {
                        val option = objectAt(optionsJson, i)
                        requireOnlyKeys(option, setOf("id", "label", "prompt", "local"))
                        add(ActionOption(
                            id = requiredId(option, "id"),
                            label = requiredText(option, "label"),
                            prompt = requiredText(option, "prompt"),
                            local = optionalBoolean(option, "local") ?: false,
                        ))
                    }
                }
                GenerativeUiBlock.Actions(id, title, options)
            }
            GenerativeUiComponentId.ROUTE -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "stops"))
                val stopsJson = json.optJSONArray("stops") ?: JSONArray()
                ensure(
                    stopsJson.length() in GenerativeUiLimits.MIN_ROUTE_STOPS..GenerativeUiLimits.MAX_ROUTE_STOPS,
                    GenerativeUiRejectReason.LIMIT_EXCEEDED,
                ) { "invalid route stops" }
                val stops = buildList {
                    for (i in 0 until stopsJson.length()) {
                        val stop = objectAt(stopsJson, i)
                        requireOnlyKeys(stop, setOf("id", "label", "location", "latitude", "longitude"))
                        val latitude = strictOptionalDouble(stop, "latitude")
                        val longitude = strictOptionalDouble(stop, "longitude")
                        ensure(latitude == null || latitude in -90.0..90.0, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "latitude out of range" }
                        ensure(longitude == null || longitude in -180.0..180.0, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "longitude out of range" }
                        // The renderer only shows coordinates as a pair; half a coordinate is a model error.
                        ensure(
                            (latitude == null) == (longitude == null),
                            GenerativeUiRejectReason.INVALID_SCHEMA,
                        ) { "latitude and longitude must be supplied together" }
                        add(RouteStop(
                            id = requiredId(stop, "id"),
                            label = requiredText(stop, "label"),
                            location = requiredText(stop, "location"),
                            latitude = latitude,
                            longitude = longitude,
                        ))
                    }
                }
                GenerativeUiBlock.Route(id, title, stops)
            }
            GenerativeUiComponentId.TABLE -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "headers", "rows"))
                val headers = json.optJSONArray("headers").boundedStrings()
                ensure(
                    headers.size in GenerativeUiLimits.MIN_TABLE_COLUMNS..GenerativeUiLimits.MAX_TABLE_COLUMNS,
                    GenerativeUiRejectReason.LIMIT_EXCEEDED,
                ) { "table needs two to six headers" }
                val rowsJson = json.optJSONArray("rows") ?: JSONArray()
                ensure(rowsJson.length() in 1..GenerativeUiLimits.MAX_TABLE_ROWS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid table rows" }
                val rows = buildList {
                    for (i in 0 until rowsJson.length()) {
                        val rowJson = rowsJson.optJSONArray(i)
                            ?: reject(GenerativeUiRejectReason.INVALID_SCHEMA, "table row must be an array")
                        val row = rowJson.boundedStrings()
                        ensure(row.size == headers.size) { "table row mismatch" }
                        add(row)
                    }
                }
                GenerativeUiBlock.Table(id, title, headers, rows)
            }
            GenerativeUiComponentId.CHECKLIST -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "items"))
                val itemsJson = json.optJSONArray("items") ?: JSONArray()
                ensure(itemsJson.length() in 1..GenerativeUiLimits.MAX_CHECKLIST_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid checklist items" }
                val items = buildList {
                    for (i in 0 until itemsJson.length()) {
                        val item = objectAt(itemsJson, i)
                        requireOnlyKeys(item, setOf("id", "label", "detail", "checked"))
                        add(ChecklistItem(
                            id = requiredId(item, "id"),
                            label = requiredText(item, "label"),
                            detail = optionalText(item, "detail"),
                            initiallyChecked = optionalBoolean(item, "checked") ?: false,
                        ))
                    }
                }
                GenerativeUiBlock.Checklist(id, title, items)
            }
            GenerativeUiComponentId.RATING -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "label", "maximum", "initialValue", "actionId"))
                // optInt would silently coerce "5", 4.9 or true; the contract asks for integers.
                val maximum = strictOptionalInt(json, "maximum") ?: 5
                val initialValue = strictOptionalInt(json, "initialValue") ?: 0
                ensure(maximum in GenerativeUiLimits.MIN_RATING_MAXIMUM..GenerativeUiLimits.MAX_RATING_MAXIMUM, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid rating maximum" }
                ensure(initialValue in 0..maximum, GenerativeUiRejectReason.INVALID_SCHEMA) { "invalid rating initial value" }
                GenerativeUiBlock.Rating(id, title, requiredText(json, "label"), maximum, initialValue, optionalText(json, "actionId")?.let(::safeId))
            }
            GenerativeUiComponentId.APPROVAL -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "approvalId", "taskId", "executionId", "runId", "stepId", "actionId", "phase", "expiresAt", "approveActionId", "denyActionId", "denyWithNoteActionId", "alternativeActionId"))
                val phase = runCatching { ApprovalPhase.valueOf(requiredText(json, "phase").uppercase()) }
                    .getOrElse { reject(GenerativeUiRejectReason.INVALID_SCHEMA, "invalid approval phase") }
                GenerativeUiBlock.Approval(
                    id = id,
                    title = title,
                    approvalId = requiredId(json, "approvalId"),
                    taskId = requiredId(json, "taskId"),
                    executionId = requiredId(json, "executionId"),
                    runId = requiredId(json, "runId"),
                    stepId = requiredId(json, "stepId"),
                    actionId = requiredId(json, "actionId"),
                    phase = phase,
                    expiresAt = strictOptionalLong(json, "expiresAt") ?: reject(GenerativeUiRejectReason.INVALID_SCHEMA, "expiresAt must be numeric"),
                    approveActionId = requiredId(json, "approveActionId"),
                    denyActionId = requiredId(json, "denyActionId"),
                    denyWithNoteActionId = requiredId(json, "denyWithNoteActionId"),
                    alternativeActionId = requiredId(json, "alternativeActionId"),
                )
            }
            GenerativeUiComponentId.DIFF_VIEWER -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "beforeArtifactId", "afterArtifactId"))
                val before = requiredId(json, "beforeArtifactId")
                val after = requiredId(json, "afterArtifactId")
                ensure(before != after) { "diff must reference two distinct artifacts" }
                GenerativeUiBlock.DiffViewer(id, title, before, after)
            }
            GenerativeUiComponentId.DATA_WORKSPACE -> {
                requireOnlyKeys(json, setOf("type", "id", "title", "artifactId", "format"))
                val format = requiredText(json, "format").lowercase()
                ensure(format in setOf("csv", "tsv", "json")) { "unsupported data workspace format" }
                GenerativeUiBlock.DataWorkspace(id, title, requiredId(json, "artifactId"), format)
            }
            else -> reject(GenerativeUiRejectReason.UNKNOWN_BLOCK, "unsupported ui block")
        }
    }

    private fun objectAt(array: JSONArray, index: Int): JSONObject =
        array.optJSONObject(index) ?: reject(GenerativeUiRejectReason.INVALID_SCHEMA, "array item must be an object")

    private fun requiredText(json: JSONObject, key: String, max: Int = GenerativeUiLimits.MAX_TEXT): String {
        ensure(json.has(key) && json.get(key) is String) { "$key must be text" }
        return safeText(json.getString(key), max) ?: reject(GenerativeUiRejectReason.INVALID_SCHEMA, "missing $key")
    }

    /** A URL is never truncated: a shortened URL is a different URL. Too long means rejected. */
    private fun requiredUrl(json: JSONObject, key: String): String {
        ensure(json.has(key) && json.get(key) is String) { "$key must be text" }
        val cleaned = GenerativeUiTextSanitizer.clean(json.getString(key)).trim()
        ensure(cleaned.isNotEmpty()) { "missing $key" }
        ensure(cleaned.length <= GenerativeUiLimits.MAX_IMAGE_URL_CHARS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "$key is too long" }
        ensure(cleaned.none { it.isWhitespace() }) { "$key must not contain whitespace" }
        return cleaned
    }
    private fun requiredId(json: JSONObject, key: String): String = safeId(requiredText(json, key))
    private fun optionalText(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        ensure(json.get(key) is String) { "$key must be text" }
        return safeText(json.getString(key))
    }
    private fun parseCalculator(json: JSONObject, id: String, title: String?): GenerativeUiBlock.Calculator {
        val name = Regex("[A-Za-z_][A-Za-z0-9_]{0,23}")
        val names = mutableSetOf<String>()
        fun claim(item: JSONObject): String {
            val value = requiredId(item, "id")
            ensure(name.matches(value) && names.add(value)) { "calculator ids must be unique words of letters, digits and _" }
            return value
        }
        fun number(item: JSONObject, key: String): Double? {
            if (!item.has(key) || item.isNull(key)) return null
            val value = (item.opt(key) as? Number)?.toDouble()
            ensure(value != null && value.isFinite()) { "$key must be a number" }
            return value
        }
        val inputsJson = json.optJSONArray("inputs") ?: JSONArray()
        val outputsJson = json.optJSONArray("outputs") ?: JSONArray()
        ensure(
            inputsJson.length() in 1..GenerativeUiLimits.MAX_CALCULATOR_INPUTS &&
                outputsJson.length() in 1..GenerativeUiLimits.MAX_CALCULATOR_OUTPUTS,
            GenerativeUiRejectReason.LIMIT_EXCEEDED,
        ) { "calculator needs one to six inputs and outputs" }
        val inputs = buildList {
            for (i in 0 until inputsJson.length()) {
                val item = objectAt(inputsJson, i)
                requireOnlyKeys(item, setOf("id", "label", "min", "max", "step", "default", "unit"))
                val key = claim(item)
                val min = number(item, "min")
                val max = number(item, "max")
                ensure(min != null && max != null && min < max) { "input needs min below max" }
                val step = number(item, "step")
                ensure(step == null || step > 0) { "step must be positive" }
                val initial = (number(item, "default") ?: min!!).coerceIn(min!!, max!!)
                add(CalculatorInput(key, requiredText(item, "label"), min, max, step, initial, optionalText(item, "unit")))
            }
        }
        val outputs = buildList {
            for (i in 0 until outputsJson.length()) {
                val item = objectAt(outputsJson, i)
                requireOnlyKeys(item, setOf("id", "label", "expression", "unit", "decimals"))
                val known = names.toSet()
                val key = claim(item)
                val expression = requiredText(item, "expression", GenerativeUiExpression.MAX_CHARS + 1)
                ensure(GenerativeUiExpression.parse(expression, known) != null) {
                    "expression may use + - * / ^ ( ), min max abs round floor ceil sqrt exp ln pow, inputs and earlier outputs"
                }
                val decimals = (number(item, "decimals") ?: 2.0).toInt().coerceIn(0, 6)
                add(CalculatorOutput(key, requiredText(item, "label"), expression, optionalText(item, "unit"), decimals))
            }
        }
        val chart = json.optJSONObject("chart")?.let { item ->
            requireOnlyKeys(item, setOf("x", "y"))
            val x = requiredId(item, "x")
            val y = requiredId(item, "y")
            ensure(inputs.any { it.id == x } && outputs.any { it.id == y }) { "chart x is an input id and y an output id" }
            CalculatorChart(x, y)
        }
        return GenerativeUiBlock.Calculator(id, title, inputs, outputs, chart)
    }

    /** An unknown tone is only a colour hint, so it falls back instead of rejecting the block. */
    private fun optionalTone(json: JSONObject): Tone {
        val raw = optionalText(json, "tone") ?: return Tone.NEUTRAL
        return Tone.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: Tone.NEUTRAL
    }
    private fun optionalBoolean(json: JSONObject, key: String): Boolean? {
        if (!json.has(key) || json.isNull(key)) return null
        ensure(json.get(key) is Boolean) { "$key must be boolean" }
        return json.getBoolean(key)
    }
    /** Cleans hidden/bidi-override characters, trims and shortens (with an ellipsis) without splitting an emoji. */
    private fun safeText(value: String?, max: Int = GenerativeUiLimits.MAX_TEXT): String? =
        value?.let { GenerativeUiTextSanitizer.clean(it).trim() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { GenerativeUiTextSanitizer.truncate(it, max) }
    private fun safeId(value: String): String {
        val normalized = value.trim()
        return normalized.takeIf {
            it.length in 1..GenerativeUiLimits.MAX_ID_CHARS && idPattern.matches(it)
        } ?: reject(GenerativeUiRejectReason.BAD_ID, "invalid id")
    }

    private fun requireOnlyKeys(json: JSONObject, allowed: Set<String>) {
        json.keys().forEach { key -> ensure(key in allowed, GenerativeUiRejectReason.UNKNOWN_KEY) { "unknown key" } }
    }

    private fun validateDepth(value: Any?, depth: Int) {
        ensure(depth <= MAX_JSON_DEPTH, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "ui schema nesting is too deep" }
        when (value) {
            is JSONObject -> value.keys().forEach { key -> validateDepth(value.get(key), depth + 1) }
            is JSONArray -> for (index in 0 until value.length()) {
                validateDepth(value.get(index), depth + 1)
            }
        }
    }

    private fun strictOptionalDouble(json: JSONObject, key: String): Double? {
        if (!json.has(key) || json.isNull(key)) return null
        val value = json.get(key)
        ensure(value is Number) { "$key must be numeric" }
        return (value as Number).toDouble().also { ensure(it.isFinite()) { "$key must be finite" } }
    }

    private fun strictOptionalInt(json: JSONObject, key: String): Int? {
        if (!json.has(key) || json.isNull(key)) return null
        val value = json.get(key)
        ensure(value is Number) { "$key must be a number" }
        val number = (value as Number).toDouble()
        ensure(number.isFinite() && number == Math.floor(number) && Math.abs(number) <= Int.MAX_VALUE.toDouble()) { "$key must be an integer" }
        return number.toInt()
    }

    private fun strictOptionalLong(json: JSONObject, key: String): Long? {
        if (!json.has(key) || json.isNull(key)) return null
        val value = json.get(key)
        ensure(value is Number) { "$key must be a number" }
        val number = (value as Number).toDouble()
        ensure(number.isFinite() && number == Math.floor(number) && Math.abs(number) <= Long.MAX_VALUE.toDouble()) { "$key must be an integer" }
        return number.toLong()
    }

    private fun sliderBound(json: JSONObject, key: String): Float? {
        val value = strictOptionalDouble(json, key) ?: return null
        ensure(Math.abs(value) <= GenerativeUiLimits.MAX_SLIDER_MAGNITUDE, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "$key is out of range" }
        return value.toFloat()
    }

    private const val MAX_DETAIL_CHARS = 200

    private fun detailFor(error: Throwable): String? =
        (error as? SchemaViolation)?.message
            ?.replace(Regex("[\\r\\n]+"), " ")
            ?.trim()
            ?.take(MAX_DETAIL_CHARS)
            ?.takeIf { it.isNotEmpty() }

    private fun reasonFor(error: Throwable): GenerativeUiRejectReason = when (error) {
        is SchemaViolation -> error.reason
        is org.json.JSONException -> GenerativeUiRejectReason.BAD_JSON
        else -> GenerativeUiRejectReason.INVALID_SCHEMA
    }

    private fun JSONArray?.boundedStrings(): List<String> {
        ensure(this != null, GenerativeUiRejectReason.INVALID_SCHEMA) { "list must be an array" }
        val array = this!!
        ensure(array.length() in 1..GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid list size" }
        return buildList {
            for (i in 0 until array.length()) {
                val raw = when (val item = array.opt(i)) {
                    is String -> item
                    is Number -> item.toString()
                    else -> reject(GenerativeUiRejectReason.INVALID_SCHEMA, "list item must be text")
                }
                add(safeText(raw) ?: reject(GenerativeUiRejectReason.INVALID_SCHEMA, "empty array text"))
            }
        }
    }

    private fun JSONArray?.boundedNumbers(): List<Float> {
        ensure(this != null, GenerativeUiRejectReason.INVALID_SCHEMA) { "chart values must be an array" }
        val values = this!!
        ensure(values.length() in 1..GenerativeUiLimits.MAX_ITEMS, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "invalid list size" }
        return buildList {
            for (i in 0 until values.length()) {
                val raw = values.opt(i)
                ensure(raw is Number) { "chart value must be numeric" }
                val value = (raw as Number).toDouble()
                ensure(value.isFinite()) { "non-finite chart value" }
                ensure(value in -1_000_000.0..1_000_000.0, GenerativeUiRejectReason.LIMIT_EXCEEDED) { "chart value out of range" }
                add(value.toFloat())
            }
        }
    }

    private fun JSONArray?.boundedStringsOrEmpty(): List<String> =
        if (this == null) emptyList() else boundedStrings()
}

private const val MAX_ACTION_VALUE_CHARS = 400
private const val MAX_ACTION_FIELD_CHARS = 500
