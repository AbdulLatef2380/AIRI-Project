package com.airi.assistant.ui.generative

import com.airi.assistant.ui.text.ResponseLane
import kotlin.reflect.KClass

/** Stable wire identifiers shared by the compiler, provider schema, prompt and native renderer. */
enum class GenerativeUiComponentId(val wireId: String) {
    STAT("stat"),
    BAR_CHART("bar_chart"),
    LINE_CHART("line_chart"),
    PIE_CHART("pie_chart"),
    IMAGE("image"),
    CARDS("cards"),
    TABS("tabs"),
    TIMELINE("timeline"),
    DIAGRAM("diagram"),
    FORM("form"),
    ACTIONS("actions"),
    ROUTE("route"),
    TABLE("table"),
    CHECKLIST("checklist"),
    RATING("rating"),
    APPROVAL("approval"),
    DIFF_VIEWER("diff_viewer"),
    DATA_WORKSPACE("data_workspace"),
    BADGES("badges"),
    LINK_CARD("link_card"),
    COLUMNS("columns"),
    CALCULATOR("calculator"),
    SANDBOX("sandbox");

    companion object {
        fun fromWireId(value: String): GenerativeUiComponentId? =
            entries.firstOrNull { it.wireId == value }
    }
}

enum class GenerativeUiInteractionPolicy { NONE, LOCAL_STATE, REVIEWED_ACTION }
enum class GenerativeUiStatePolicy { NONE, EPHEMERAL_ONLY, PERSISTENCE_CANDIDATE }
enum class GenerativeUiLayoutCapability { INLINE, EXPANDED, WORKSPACE }
enum class GenerativeUiFallback { PLAIN_TEXT }

data class GenerativeUiComponentSpec(
    val id: GenerativeUiComponentId,
    val blockClass: KClass<out GenerativeUiBlock>,
    val schemaVersion: Int,
    val supportedLanes: Set<ResponseLane>,
    val interactionPolicy: GenerativeUiInteractionPolicy,
    val statePolicy: GenerativeUiStatePolicy,
    val layoutCapabilities: Set<GenerativeUiLayoutCapability>,
    /** Human-readable summary only; executable limits remain enforced in GenerativeUiCompiler. */
    val dataConstraints: String,
    val fallback: GenerativeUiFallback = GenerativeUiFallback.PLAIN_TEXT,
)

/**
 * Closed, Kotlin-owned catalog. It describes existing components; model output cannot
 * register new renderers or change action/state policy. The compiler remains authoritative
 * for detailed field validation and payload limits.
 */
object GenerativeUiComponentCatalog {
    private val inline = setOf(GenerativeUiLayoutCapability.INLINE)
    private val inlineExpanded = setOf(GenerativeUiLayoutCapability.INLINE, GenerativeUiLayoutCapability.EXPANDED)
    private val inlineExpandedWorkspace = inlineExpanded + GenerativeUiLayoutCapability.WORKSPACE

    val specs: List<GenerativeUiComponentSpec> = listOf(
        spec(GenerativeUiComponentId.STAT, GenerativeUiBlock.Stat::class, setOf(ResponseLane.DATA, ResponseLane.EVALUATION, ResponseLane.CONVERSATION, ResponseLane.CODE), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inline, "bounded label/value/supporting text"),
        spec(GenerativeUiComponentId.BAR_CHART, GenerativeUiBlock.BarChart::class, setOf(ResponseLane.DATA), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inlineExpanded, "equal bounded labels and finite values"),
        spec(GenerativeUiComponentId.LINE_CHART, GenerativeUiBlock.LineChart::class, setOf(ResponseLane.DATA), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inlineExpanded, "equal bounded labels and finite values"),
        spec(GenerativeUiComponentId.PIE_CHART, GenerativeUiBlock.PieChart::class, setOf(ResponseLane.DATA), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inline, "equal bounded labels and non-negative values"),
        spec(GenerativeUiComponentId.IMAGE, GenerativeUiBlock.Image::class, setOf(ResponseLane.MEDIA, ResponseLane.ARTIFACT), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpanded, "alt text and public HTTPS source only"),
        spec(GenerativeUiComponentId.CARDS, GenerativeUiBlock.Cards::class, setOf(ResponseLane.CONVERSATION, ResponseLane.WORKSPACE), GenerativeUiInteractionPolicy.REVIEWED_ACTION, GenerativeUiStatePolicy.NONE, inlineExpandedWorkspace, "bounded card items and optional action ids"),
        spec(GenerativeUiComponentId.TABS, GenerativeUiBlock.Tabs::class, setOf(ResponseLane.DOCUMENT, ResponseLane.WORKSPACE), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inlineExpandedWorkspace, "bounded tab items"),
        spec(GenerativeUiComponentId.TIMELINE, GenerativeUiBlock.Timeline::class, setOf(ResponseLane.WORKSPACE, ResponseLane.EXPLANATION), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpandedWorkspace, "bounded descriptive items; status is not execution evidence"),
        spec(GenerativeUiComponentId.DIAGRAM, GenerativeUiBlock.Diagram::class, setOf(ResponseLane.DATA, ResponseLane.WORKSPACE), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inlineExpandedWorkspace, "bounded nodes/edges; references validated"),
        spec(GenerativeUiComponentId.FORM, GenerativeUiBlock.Form::class, setOf(ResponseLane.CONVERSATION, ResponseLane.WORKSPACE), GenerativeUiInteractionPolicy.REVIEWED_ACTION, GenerativeUiStatePolicy.PERSISTENCE_CANDIDATE, inlineExpandedWorkspace, "bounded fields and values; submit remains staged"),
        spec(GenerativeUiComponentId.ACTIONS, GenerativeUiBlock.Actions::class, setOf(ResponseLane.CONVERSATION, ResponseLane.WORKSPACE), GenerativeUiInteractionPolicy.REVIEWED_ACTION, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inline, "bounded options; external work uses normal dispatch"),
        spec(GenerativeUiComponentId.ROUTE, GenerativeUiBlock.Route::class, setOf(ResponseLane.MAP, ResponseLane.CONVERSATION), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpanded, "bounded ordered stops; not a geographic map"),
        spec(GenerativeUiComponentId.TABLE, GenerativeUiBlock.Table::class, setOf(ResponseLane.COMPARISON, ResponseLane.DATA), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpanded, "bounded rows and equal-width columns"),
        spec(GenerativeUiComponentId.CHECKLIST, GenerativeUiBlock.Checklist::class, setOf(ResponseLane.WORKSPACE, ResponseLane.CONVERSATION), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.PERSISTENCE_CANDIDATE, inlineExpandedWorkspace, "bounded local checklist; checked state is not task completion"),
        spec(GenerativeUiComponentId.RATING, GenerativeUiBlock.Rating::class, setOf(ResponseLane.EVALUATION), GenerativeUiInteractionPolicy.REVIEWED_ACTION, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inline, "bounded integer scale; optional response action"),
        spec(GenerativeUiComponentId.APPROVAL, GenerativeUiBlock.Approval::class, setOf(ResponseLane.WORKSPACE, ResponseLane.CONVERSATION), GenerativeUiInteractionPolicy.REVIEWED_ACTION, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inlineExpanded, "task-bound review with durable identity; callbacks remain subject to the approval authority"),
        spec(GenerativeUiComponentId.DIFF_VIEWER, GenerativeUiBlock.DiffViewer::class, setOf(ResponseLane.CODE, ResponseLane.WORKSPACE, ResponseLane.ARTIFACT), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpandedWorkspace, "two verified same-project text artifact IDs; bounded display-only diff"),
        spec(GenerativeUiComponentId.DATA_WORKSPACE, GenerativeUiBlock.DataWorkspace::class, setOf(ResponseLane.DATA, ResponseLane.WORKSPACE, ResponseLane.ARTIFACT), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpandedWorkspace, "one verified same-project CSV/TSV/JSON artifact ID; bounded read-only view"),
        spec(GenerativeUiComponentId.BADGES, GenerativeUiBlock.Badges::class, setOf(ResponseLane.CONVERSATION, ResponseLane.EVALUATION, ResponseLane.DATA), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inline, "up to eight short labels with a semantic tone"),
        spec(GenerativeUiComponentId.LINK_CARD, GenerativeUiBlock.LinkCard::class, setOf(ResponseLane.CONVERSATION, ResponseLane.DOCUMENT), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inline, "public HTTPS link opened only by the person's tap"),
        spec(GenerativeUiComponentId.COLUMNS, GenerativeUiBlock.Columns::class, setOf(ResponseLane.COMPARISON, ResponseLane.EVALUATION), GenerativeUiInteractionPolicy.NONE, GenerativeUiStatePolicy.NONE, inlineExpanded, "two to four side-by-side options"),
        spec(GenerativeUiComponentId.CALCULATOR, GenerativeUiBlock.Calculator::class, setOf(ResponseLane.DATA, ResponseLane.EVALUATION, ResponseLane.CONVERSATION), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.EPHEMERAL_ONLY, inlineExpanded, "bounded sliders and arithmetic evaluated by a local parser"),
        spec(GenerativeUiComponentId.SANDBOX, GenerativeUiBlock.Sandbox::class, setOf(ResponseLane.CONVERSATION, ResponseLane.CODE), GenerativeUiInteractionPolicy.LOCAL_STATE, GenerativeUiStatePolicy.NONE, inlineExpanded, "offline WebView started by a tap, no app bridge"),
    )

    private val byWireId = specs.associateBy { it.id.wireId }
    private val byBlockClass = specs.associateBy { it.blockClass }

    init {
        require(specs.map { it.id }.distinct().size == specs.size) { "GenUI component IDs must be unique" }
        require(specs.map { it.blockClass }.distinct().size == specs.size) { "GenUI block classes must be unique" }
        require(specs.all { it.schemaVersion == 1 && it.supportedLanes.isNotEmpty() && it.layoutCapabilities.isNotEmpty() }) {
            "Each GenUI component needs a supported schema, lane and layout"
        }
    }

    val wireIds: List<String> get() = GenerativeUiComponentId.entries.map { it.wireId }

    fun find(wireId: String): GenerativeUiComponentSpec? = byWireId[wireId]

    fun find(id: GenerativeUiComponentId): GenerativeUiComponentSpec =
        requireNotNull(find(id.wireId)) { "Missing GenUI component spec for ${id.wireId}" }

    fun find(block: GenerativeUiBlock): GenerativeUiComponentSpec? = byBlockClass[block::class]

    private fun spec(
        id: GenerativeUiComponentId,
        blockClass: KClass<out GenerativeUiBlock>,
        lanes: Set<ResponseLane>,
        interaction: GenerativeUiInteractionPolicy,
        state: GenerativeUiStatePolicy,
        layouts: Set<GenerativeUiLayoutCapability>,
        constraints: String,
    ) = GenerativeUiComponentSpec(id, blockClass, 1, lanes, interaction, state, layouts, constraints)
}
