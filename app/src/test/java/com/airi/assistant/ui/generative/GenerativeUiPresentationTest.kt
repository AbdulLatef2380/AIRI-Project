package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The numbers behind the charts, sliders, diagram and timeline must be right before they are pretty. */
class GenerativeUiPresentationTest {
    private val epsilon = 1e-4f

    // ---- number formatting ----------------------------------------------------------------

    @Test
    fun displayUsesGroupingTwoDecimalsAndNeverNegativeZero() {
        assertEquals("1,234.5", GenerativeUiNumberFormat.display(1234.5f, Locale.US))
        assertEquals("0", GenerativeUiNumberFormat.display(0.001f, Locale.US))
        assertEquals("0", GenerativeUiNumberFormat.display(-0.001f, Locale.US))
        assertEquals("3.14", GenerativeUiNumberFormat.display(3.14159f, Locale.US))
        assertEquals("-", GenerativeUiNumberFormat.display(Float.NaN, Locale.US))
        assertEquals("-", GenerativeUiNumberFormat.display(Float.POSITIVE_INFINITY, Locale.US))
    }

    @Test
    fun plainIsStableAsciiWithoutExponents() {
        assertEquals("42", GenerativeUiNumberFormat.plain(42f))
        assertEquals("3.5", GenerativeUiNumberFormat.plain(3.5f))
        assertEquals("0.0001", GenerativeUiNumberFormat.plain(1e-4f))
        assertEquals("10000000000", GenerativeUiNumberFormat.plain(1.0E10f))
        assertEquals("0", GenerativeUiNumberFormat.plain(-0f))
        assertEquals("0", GenerativeUiNumberFormat.plain(0.00001f))
        assertEquals("-2.5", GenerativeUiNumberFormat.plain(-2.5f))
        assertEquals("0", GenerativeUiNumberFormat.plain(Float.NaN))
    }

    @Test
    fun percentIsClampedAndLocalised() {
        assertEquals("25%", GenerativeUiNumberFormat.percent(0.25f, Locale.US))
        assertEquals("100%", GenerativeUiNumberFormat.percent(7f, Locale.US))
        assertEquals("0%", GenerativeUiNumberFormat.percent(-1f, Locale.US))
    }

    // ---- bar and line scales ----------------------------------------------------------------

    @Test
    fun barsAlwaysGrowFromZeroSoTheSmallestBarIsNotErased() {
        val scale = GenerativeUiChartMath.barScale(listOf(100f, 120f, 130f))
        assertEquals(0f, scale.low, 0f)
        assertEquals(130f, scale.high, 0f)
        assertEquals(0f, scale.zeroFraction, 0f)
        assertEquals(100f / 130f, scale.fraction(100f), epsilon)
        assertEquals(1f, scale.fraction(130f), 0f)
    }

    @Test
    fun barsWithNegativesPlaceZeroInsideTheAxis() {
        val scale = GenerativeUiChartMath.barScale(listOf(-5f, 10f))
        assertEquals(1f / 3f, scale.zeroFraction, epsilon)
        val allNegative = GenerativeUiChartMath.barScale(listOf(-4f, -2f))
        assertEquals(1f, allNegative.zeroFraction, 0f)
        val zeros = GenerativeUiChartMath.barScale(listOf(0f, 0f))
        assertTrue(zeros.high > zeros.low)
    }

    @Test
    fun smallDecimalDataIsNotFlattenedByAMinimumSpanOfOne() {
        val scale = GenerativeUiChartMath.barScale(listOf(0.001f, 0.005f))
        assertEquals(0.2f, scale.fraction(0.001f), epsilon)
        assertEquals(1f, scale.fraction(0.005f), epsilon)
    }

    @Test
    fun lineScaleKeepsPointsOffTheFrameEvenWhenTheSeriesIsFlat() {
        val flat = GenerativeUiChartMath.lineScale(listOf(5f, 5f, 5f))
        assertTrue(flat.low < 5f && flat.high > 5f)
        assertEquals(0.5f, flat.fraction(5f), epsilon)
        val rising = GenerativeUiChartMath.lineScale(listOf(10f, 20f))
        assertTrue(rising.fraction(10f) > 0f && rising.fraction(20f) < 1f)
    }

    @Test
    fun axisFractionIsSafeForAnyInput() {
        val scale = AxisScale(0f, 10f)
        assertEquals(0f, scale.fraction(Float.NaN), 0f)
        assertEquals(1f, scale.fraction(999f), 0f)
        assertEquals(0f, scale.fraction(-999f), 0f)
        assertEquals(0f, AxisScale(3f, 3f).fraction(3f), 0f)
    }

    @Test
    fun aStaleSelectionIndexMeansNothingSelected() {
        assertEquals(2, GenerativeUiChartMath.safeSelection(2, 5))
        assertEquals(-1, GenerativeUiChartMath.safeSelection(5, 5))
        assertEquals(-1, GenerativeUiChartMath.safeSelection(-1, 5))
        assertEquals(-1, GenerativeUiChartMath.safeSelection(0, 0))
    }

    @Test
    fun lineGeometryHelpersHandleOnePointAndEdges() {
        assertEquals(0.5f, GenerativeUiChartMath.xFraction(0, 1), 0f)
        assertEquals(0f, GenerativeUiChartMath.xFraction(0, 5), 0f)
        assertEquals(1f, GenerativeUiChartMath.xFraction(4, 5), 0f)
        assertEquals(0, GenerativeUiChartMath.nearestIndex(0.9f, 1))
        assertEquals(2, GenerativeUiChartMath.nearestIndex(0.5f, 5))
        assertEquals(4, GenerativeUiChartMath.nearestIndex(5f, 5))
        assertEquals(0, GenerativeUiChartMath.nearestIndex(-3f, 5))
    }

    // ---- pie ---------------------------------------------------------------------------------

    @Test
    fun pieSweepsAddUpToAFullCircleStartingAtTheTop() {
        val slices = GenerativeUiPieMath.slices(listOf(1f, 1f, 2f))
        assertEquals(-90f, slices.first().startAngle, 0f)
        assertEquals(360f, slices.sumOf { it.sweep.toDouble() }.toFloat(), 0.01f)
        assertEquals(0.5f, slices.last().fraction, epsilon)
        assertEquals(slices[0].startAngle + slices[0].sweep, slices[1].startAngle, epsilon)
    }

    @Test
    fun pieTreatsNegativeAndInvalidValuesAsZeroAndEmptyTotalsAsNothing() {
        val slices = GenerativeUiPieMath.slices(listOf(2f, -3f, Float.NaN, 2f))
        assertEquals(0.5f, slices[0].fraction, epsilon)
        assertEquals(0f, slices[1].sweep, 0f)
        assertEquals(0f, slices[2].sweep, 0f)
        assertTrue(GenerativeUiPieMath.slices(listOf(0f, -1f)).isEmpty())
        assertTrue(GenerativeUiPieMath.slices(emptyList()).isEmpty())
    }

    @Test
    fun paletteIsDistinctAndSafeForAnyIndex() {
        assertNotEquals(GenerativeUiPalette.argb(0), GenerativeUiPalette.argb(1))
        assertEquals(GenerativeUiPalette.argb(0), GenerativeUiPalette.argb(8))
        assertEquals(GenerativeUiPalette.argb(7), GenerativeUiPalette.argb(-1))
        assertEquals(8, (0..7).map { GenerativeUiPalette.argb(it) }.toSet().size)
    }

    // ---- slider ------------------------------------------------------------------------------

    @Test
    fun sliderOnlyDrawsTicksWhenTheyAreFewAndExact() {
        assertEquals(3, SliderSpec.of(0f, 10f, 2.5f).tickSteps)
        assertEquals(0, SliderSpec.of(0f, 100f, 1f).tickSteps) // 99 ticks would be visual noise
        assertEquals(0, SliderSpec.of(0f, 10f, 3f).tickSteps) // range does not divide evenly
        assertEquals(0, SliderSpec.of(0f, 10f, null).tickSteps)
        assertEquals(0, SliderSpec.of(0f, 1_000_000f, 0.000001f).tickSteps) // used to mean a million ticks
    }

    @Test
    fun sliderDefaultsAndDegenerateRangesAreRepaired() {
        val defaults = SliderSpec.of(null, null, null)
        assertEquals(0f, defaults.min, 0f)
        assertEquals(100f, defaults.max, 0f)
        val flat = SliderSpec.of(5f, 5f, null)
        assertTrue(flat.max > flat.min)
        assertEquals(null, SliderSpec.of(0f, 10f, -1f).step)
        assertEquals(null, SliderSpec.of(0f, 10f, Float.NaN).step)
    }

    @Test
    fun sliderSnapsToTheNearestStepAndStaysInRange() {
        val spec = SliderSpec.of(0f, 10f, 5f)
        assertEquals(5f, spec.snap(7.4f), 0f)
        assertEquals(10f, spec.snap(8f), 0f)
        assertEquals(10f, spec.snap(99f), 0f)
        assertEquals(0f, spec.snap(-4f), 0f)
        val offset = SliderSpec.of(2f, 3f, 0.25f)
        assertEquals(2.5f, offset.snap(2.6f), epsilon)
        val fine = SliderSpec.of(0f, 1_000_000_000f, 0.000001f)
        assertTrue(fine.snap(5e8f).isFinite())
    }

    // ---- date --------------------------------------------------------------------------------

    @Test
    fun dateInputIsStrictIso() {
        assertTrue(GenerativeUiDateInput.isValidIsoDate("2026-02-28"))
        assertTrue(GenerativeUiDateInput.isValidIsoDate("2028-02-29"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate("2026-02-29"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate("2026-02-30"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate("2026-13-01"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate("26-1-1"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate("2026/01/01"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate(" 2026-01-01"))
        assertFalse(GenerativeUiDateInput.isValidIsoDate(""))
    }

    // ---- diagram ------------------------------------------------------------------------------

    private fun node(id: String) = DiagramNode(id, "Label $id", null)
    private fun edge(from: String, to: String, label: String? = null) = DiagramEdge(from, to, label)
    private fun ids(layers: List<List<DiagramNode>>) = layers.map { layer -> layer.map { it.id } }

    @Test
    fun aChainBecomesOneNodePerLayer() {
        val layers = GenerativeUiGraphLayout.layers(
            listOf(node("a"), node("b"), node("c")),
            listOf(edge("a", "b"), edge("b", "c")),
        )
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), ids(layers))
    }

    @Test
    fun aDiamondPlacesTheJoinBelowBothBranches() {
        val layers = GenerativeUiGraphLayout.layers(
            listOf(node("start"), node("left"), node("right"), node("end")),
            listOf(edge("start", "left"), edge("start", "right"), edge("left", "end"), edge("right", "end")),
        )
        assertEquals(listOf(listOf("start"), listOf("left", "right"), listOf("end")), ids(layers))
    }

    @Test
    fun aLongEdgePushesItsTargetBelowTheLongestPath() {
        val layers = GenerativeUiGraphLayout.layers(
            listOf(node("a"), node("b"), node("c")),
            listOf(edge("a", "b"), edge("b", "c"), edge("a", "c")),
        )
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), ids(layers))
    }

    @Test
    fun cyclesAndSelfLoopsTerminateAndKeepEveryNodeExactlyOnce() {
        val nodes = listOf(node("a"), node("b"), node("c"))
        val layers = GenerativeUiGraphLayout.layers(
            nodes,
            listOf(edge("a", "b"), edge("b", "c"), edge("c", "a"), edge("b", "b")),
        )
        assertEquals(nodes.map { it.id }.sorted(), layers.flatten().map { it.id }.sorted())
        assertEquals(3, layers.size)
    }

    @Test
    fun isolatedNodesAndUnknownEdgeEndsAreHandled() {
        val layers = GenerativeUiGraphLayout.layers(
            listOf(node("a"), node("lonely")),
            listOf(edge("a", "ghost"), edge("ghost", "a")),
        )
        assertEquals(listOf(listOf("a", "lonely")), ids(layers))
        assertTrue(GenerativeUiGraphLayout.layers(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun connectionsUseLabelsNotRawIds() {
        val nodes = listOf(node("a"), node("b"), node("c"))
        val edges = listOf(edge("a", "b", "then"), edge("c", "b"))
        val connections = GenerativeUiGraphLayout.connections("b", nodes, edges)
        assertEquals(2, connections.size)
        assertTrue(connections.all { it.direction == GraphDirection.INCOMING })
        assertEquals(listOf("Label a", "Label c"), connections.map { it.otherLabel })
        assertEquals("then", connections.first().edgeLabel)
        assertEquals(GraphDirection.OUTGOING, GenerativeUiGraphLayout.connections("a", nodes, edges).single().direction)
        assertEquals("ghost", GenerativeUiGraphLayout.connections("a", nodes, listOf(edge("a", "ghost"))).single().otherLabel)
    }

    // ---- timeline ------------------------------------------------------------------------------

    @Test
    fun timelineStatusUnderstandsEnglishAndArabicAndStaysNeutralWhenUnsure() {
        fun state(status: String?) = GenerativeUiTimelineStatus.classify(status)
        assertEquals(TimelineState.DONE, state("done"))
        assertEquals(TimelineState.DONE, state("Completed"))
        assertEquals(TimelineState.DONE, state("مكتمل"))
        assertEquals(TimelineState.ACTIVE, state("In Progress"))
        assertEquals(TimelineState.ACTIVE, state("in_progress"))
        assertEquals(TimelineState.ACTIVE, state("قيد التنفيذ"))
        assertEquals(TimelineState.PENDING, state("not started"))
        assertEquals(TimelineState.PENDING, state("لم يبدأ"))
        assertEquals(TimelineState.BLOCKED, state("failed"))
        assertEquals(TimelineState.BLOCKED, state("blocked by legal"))
        assertEquals(TimelineState.BLOCKED, state("فشل"))
        assertEquals(TimelineState.NEUTRAL, state("incomplete"))
        assertEquals(TimelineState.NEUTRAL, state("May 2026"))
        assertEquals(TimelineState.NEUTRAL, state(null))
        assertEquals(TimelineState.NEUTRAL, state("   "))
    }
}
