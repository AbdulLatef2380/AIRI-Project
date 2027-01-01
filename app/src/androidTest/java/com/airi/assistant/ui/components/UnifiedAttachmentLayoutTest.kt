package com.airi.assistant.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Real-dimension tests for the unified attachment design system. Parents are simulated at the
 * phone widths 320/360/393/412dp and one large 840dp layout using `requiredWidth`, so the
 * measurements do not depend on the device the test happens to run on.
 *
 * These are instrumented tests: they need an emulator or device (`connectedDebugAndroidTest`).
 */
@RunWith(AndroidJUnit4::class)
class UnifiedAttachmentLayoutTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val targetContext get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val widths = listOf(320, 360, 393, 412, 840)
    private val tolerance = 0.75f

    // ---------------------------------------------------------------- helpers

    private val DpRect.w: Float get() = (right - left).value
    private val DpRect.h: Float get() = (bottom - top).value

    private fun bubbleDp(screen: Int) = minOf(640f, screen * 0.78f)

    private fun bounds(tag: String): DpRect =
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    private fun host(screenDp: Int, rtl: Boolean, fontScale: Float, content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                AiriTheme { Box(Modifier.requiredWidth(screenDp.dp)) { content() } }
            }
        }
    }

    private fun forEachWidth(
        rtl: Boolean = false,
        fontScale: Float = 1f,
        content: @Composable (screenDp: Int) -> Unit,
        check: (screenDp: Int) -> Unit,
    ) {
        val current = mutableStateOf(widths.first())
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                AiriTheme { Box(Modifier.requiredWidth(current.value.dp)) { content(current.value) } }
            }
        }
        widths.forEach { screen ->
            composeRule.runOnIdle { current.value = screen }
            composeRule.waitForIdle()
            check(screen)
        }
    }

    private fun image(id: String, width: Int, height: Int, context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE) =
        AttachmentPresentationItem(
            id = id,
            displayName = "$id.png",
            mimeType = "image/png",
            kind = AttachmentPresentationKind.IMAGE,
            extension = "png",
            previewData = AttachmentPreviewData.BitmapSource(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)),
            capabilities = AttachmentPresentationCapabilities(open = true),
            context = context,
        )

    private fun document(
        id: String,
        name: String = "$id.pdf",
        context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
        capabilities: AttachmentPresentationCapabilities = AttachmentPresentationCapabilities(open = true),
        state: AttachmentPresentationState = AttachmentPresentationState.READY,
    ) = AttachmentPresentationItem(
        id = id,
        displayName = name,
        mimeType = "application/pdf",
        sizeBytes = 18_432,
        kind = AttachmentPresentationKind.DOCUMENT,
        extension = name.substringAfterLast('.', "").lowercase(),
        state = state,
        capabilities = capabilities,
        context = context,
    )

    @Composable
    private fun MessageRow(screen: Int, items: List<AttachmentPresentationItem>) {
        // Same structure as the user message: one physically-left row, collection capped by the bubble width.
        Row(Modifier.fillMaxWidth().testTag("row"), horizontalArrangement = Arrangement.Absolute.Left) {
            UnifiedAttachmentItemCollection(
                items = items,
                modifier = Modifier.widthIn(max = bubbleDp(screen).dp),
                plainImage = true,
                context = AttachmentPresentationContext.MESSAGE,
            )
        }
    }

    private val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
    private val progressMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    private fun countSemanticsNodes(matcher: SemanticsMatcher): Int {
        fun count(node: androidx.compose.ui.semantics.SemanticsNode): Int =
            (if (matcher.matches(node)) 1 else 0) + node.children.sumOf(::count)

        return count(composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
    }

    private fun assertSemanticsNodeCount(matcher: SemanticsMatcher, expected: Int) {
        assertEquals(expected, countSemanticsNodes(matcher))
    }

    // ---------------------------------------------------- message: single items

    private fun singleDocumentStaysInsideBubble(rtl: Boolean) {
        val item = document("doc")
        forEachWidth(
            rtl = rtl,
            content = { screen -> MessageRow(screen, listOf(item)) },
            check = { screen ->
                val row = bounds("row")
                val card = bounds(AttachmentTestTags.item("doc"))
                val limit = bubbleDp(screen)
                assertTrue("width ${card.w} > bubble $limit @${screen}dp", card.w <= limit + tolerance)
                assertTrue("left edge clipped @${screen}dp", card.left.value >= row.left.value - tolerance)
                assertTrue("right edge clipped @${screen}dp", card.right.value <= row.left.value + limit + tolerance)
                assertTrue(card.w <= AttachmentLayoutPolicy.MESSAGE_DOC_MAX_WIDTH_DP + tolerance)
            },
        )
    }

    @Test fun messageDocument_staysInsideBubble_ltr() = singleDocumentStaysInsideBubble(rtl = false)
    @Test fun messageDocument_staysInsideBubble_rtl() = singleDocumentStaysInsideBubble(rtl = true)

    @Test
    fun messageSingleAttachment_hasNoScrollContainer() {
        host(360, rtl = false, fontScale = 1f) { MessageRow(360, listOf(document("doc"))) }
        assertSemanticsNodeCount(horizontalScrollMatcher, 0)
    }

    @Test
    fun messageDocuments_areAVerticalListNotAScrollContainer() {
        host(360, rtl = false, fontScale = 1f) {
            MessageRow(360, listOf(document("a"), document("b"), document("c")))
        }
        assertSemanticsNodeCount(horizontalScrollMatcher, 0)
        val tiles = listOf("a", "b", "c").map { bounds(AttachmentTestTags.item(it)) }
        assertTrue("equal widths", tiles.all { abs(it.w - tiles[0].w) <= tolerance })
        assertTrue("same left edge", tiles.all { abs(it.left.value - tiles[0].left.value) <= tolerance })
        assertTrue("stacked", tiles[0].top < tiles[1].top && tiles[1].top < tiles[2].top)
    }

    // ------------------------------------------------------ message: images

    @Test
    fun messageImages_useAtMostTwoColumnsAndStayInside() {
        val items = listOf(image("i1", 160, 90), image("i2", 90, 195), image("i3", 100, 100), image("i4", 120, 80))
        forEachWidth(
            content = { screen -> MessageRow(screen, items) },
            check = { screen ->
                val row = bounds("row")
                val cells = items.map { bounds(AttachmentTestTags.item(it.id)) }
                val columns = cells.map { (it.left.value * 2).toInt() }.distinct().size
                assertTrue("columns=$columns @${screen}dp", columns <= 2)
                cells.forEach {
                    assertTrue("cell too wide @${screen}dp", it.w <= bubbleDp(screen) + tolerance)
                    assertTrue("cell clipped left @${screen}dp", it.left.value >= row.left.value - tolerance)
                    assertTrue("cell clipped right @${screen}dp", it.right.value <= row.left.value + bubbleDp(screen) + tolerance)
                }
                assertTrue("equal cell width", cells.all { abs(it.w - cells[0].w) <= tolerance })
            },
        )
    }

    private fun assertRatio(tag: String, expected: Float, screen: Int) {
        val card = bounds(tag)
        assertEquals("ratio @${screen}dp", expected, card.w / card.h, expected * 0.03f)
        assertTrue("taller than the cap @${screen}dp", card.h <= AttachmentLayoutPolicy.MEDIA_MAX_HEIGHT_DP + tolerance)
    }

    @Test
    fun portraitScreenshot_keepsRatio_isReadableAndBounded() {
        forEachWidth(
            content = { screen -> MessageRow(screen, listOf(image("shot", 90, 195))) },
            check = { screen ->
                assertRatio(AttachmentTestTags.item("shot"), 90f / 195f, screen)
                assertTrue("portrait screenshot must be readable", bounds(AttachmentTestTags.item("shot")).w > 120f)
            },
        )
    }

    @Test
    fun landscapeImage_fillsTheBubbleWithoutDistortion() {
        forEachWidth(
            content = { screen -> MessageRow(screen, listOf(image("wide", 160, 90))) },
            check = { screen ->
                assertRatio(AttachmentTestTags.item("wide"), 160f / 90f, screen)
                val expected = minOf(bubbleDp(screen), AttachmentLayoutPolicy.MESSAGE_MEDIA_MAX_WIDTH_DP)
                assertEquals(expected, bounds(AttachmentTestTags.item("wide")).w, tolerance)
            },
        )
    }

    // ------------------------------------------------------- RTL / LTR alignment

    private fun imageGroupSitsOnTheBubbleSide(rtl: Boolean) {
        forEachWidth(
            rtl = rtl,
            content = { screen -> MessageRow(screen, listOf(image("shot", 90, 195))) },
            check = { screen ->
                // Physically-left row: the image must start at the row's left edge in BOTH directions.
                assertEquals("@${screen}dp rtl=$rtl", bounds("row").left.value, bounds(AttachmentTestTags.item("shot")).left.value, tolerance)
            },
        )
    }

    @Test fun messageImage_alignsWithTheBubbleSide_ltr() = imageGroupSitsOnTheBubbleSide(rtl = false)
    @Test fun messageImage_alignsWithTheBubbleSide_rtl() = imageGroupSitsOnTheBubbleSide(rtl = true)

    private fun nameDirectionFollowsTheName(rtl: Boolean) {
        val arabic = document("ar", name = "خطة_تنفيذ_AIRI_2026.md")
        val english = document("en", name = "AIRI_Project_Final_Report.pdf")
        host(360, rtl = rtl, fontScale = 1f) { MessageRow(360, listOf(arabic, english)) }
        val arStem = bounds(AttachmentTestTags.fileStem("ar"))
        val arExt = bounds(AttachmentTestTags.fileExtension("ar"))
        val enStem = bounds(AttachmentTestTags.fileStem("en"))
        val enExt = bounds(AttachmentTestTags.fileExtension("en"))
        assertTrue("Arabic name: extension sits left of the stem (rtl app=$rtl)", arExt.right.value <= arStem.left.value + tolerance)
        assertTrue("English name: extension sits right of the stem (rtl app=$rtl)", enStem.right.value <= enExt.left.value + tolerance)
    }

    @Test fun fileNameDirection_followsTheName_inAnLtrApp() = nameDirectionFollowsTheName(rtl = false)
    @Test fun fileNameDirection_followsTheName_inAnRtlApp() = nameDirectionFollowsTheName(rtl = true)

    // ------------------------------------------------- long and mixed-script names

    @Test
    fun longAndMixedNames_keepTheExtensionVisibleInsideTheTile() {
        val names = listOf(
            "خطة_تنفيذ_AIRI_2026.md",
            "تقرير_النتائج_النهائية.pdf",
            "AIRI_Project_Final_Report.pdf",
            "2026_analysis_results.json",
            "خطة_تنفيذ_موحدة_لمعالجة_نتائج_التدقيق_الشامل_للمشروع_كاملاً_AIRI_2026_final_v12_reviewed.md",
            "a_very_long_english_file_name_that_cannot_possibly_fit_in_a_narrow_phone_bubble_at_all_2026.json",
        )
        val items = names.mapIndexed { index, name -> document("n$index", name = name) }
        forEachWidth(
            content = { screen -> MessageRow(screen, items) },
            check = { screen ->
                items.forEachIndexed { index, item ->
                    val tile = bounds(AttachmentTestTags.item(item.id))
                    val stem = bounds(AttachmentTestTags.fileStem(item.id))
                    val ext = bounds(AttachmentTestTags.fileExtension(item.id))
                    val expectedExt = "." + names[index].substringAfterLast('.')
                    composeRule.onNodeWithTag(AttachmentTestTags.fileExtension(item.id), useUnmergedTree = true)
                        .assertTextEquals(expectedExt)
                    listOf(stem, ext).forEach {
                        assertTrue("${names[index]} clipped left @${screen}dp", it.left.value >= tile.left.value - tolerance)
                        assertTrue("${names[index]} clipped right @${screen}dp", it.right.value <= tile.right.value + tolerance)
                    }
                    assertTrue("extension has a non-empty box", ext.w > 0f)
                }
            },
        )
    }

    // ---------------------------------------------------------------- composer

    @Composable
    private fun ComposerStrip(
        items: List<AttachmentPresentationItem>,
        removable: Boolean,
        removed: MutableList<String> = mutableListOf(),
    ) {
        Box(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            UnifiedAttachmentItemCollection(
                items = items,
                compact = true,
                context = AttachmentPresentationContext.COMPOSER,
                removable = removable,
                onRemove = { removed += it.id },
            )
        }
    }

    @Test
    fun composerSizes_matchTheDesignTargets() {
        val items = listOf(
            image("p", 100, 100, AttachmentPresentationContext.COMPOSER),
            document("d", context = AttachmentPresentationContext.COMPOSER),
        )
        forEachWidth(
            content = { ComposerStrip(items, removable = false) },
            check = { screen ->
                val thumb = bounds(AttachmentTestTags.item("p"))
                val tile = bounds(AttachmentTestTags.item("d"))
                val target = AttachmentLayoutPolicy.COMPOSER_THUMB_DP
                assertTrue("thumb ${thumb.w}x${thumb.h} @${screen}dp", abs(thumb.w - target) <= tolerance && abs(thumb.h - target) <= tolerance)
                assertTrue("tile ${tile.w}x${tile.h} @${screen}dp", abs(tile.w - target) <= tolerance && abs(tile.h - target) <= tolerance)
            },
        )
    }

    @Test
    fun composerMultipleItems_useOneHorizontalStrip_singleItemUsesNone() {
        host(360, rtl = false, fontScale = 1f) {
            ComposerStrip(
                listOf(
                    image("a", 100, 100, AttachmentPresentationContext.COMPOSER),
                    document("b", context = AttachmentPresentationContext.COMPOSER),
                    document("c", context = AttachmentPresentationContext.COMPOSER),
                ),
                removable = false,
            )
        }
        assertSemanticsNodeCount(horizontalScrollMatcher, 1)
    }

    @Test
    fun composerSingleItem_hasNoScrollContainer() {
        host(360, rtl = false, fontScale = 1f) {
            ComposerStrip(listOf(document("only", context = AttachmentPresentationContext.COMPOSER)), removable = false)
        }
        assertSemanticsNodeCount(horizontalScrollMatcher, 0)
    }

    @Test
    fun composerTile_growsWithFontScaleInsteadOfClippingText() {
        val item = document("big", name = "AIRI_Project_Final_Report.pdf", context = AttachmentPresentationContext.COMPOSER)
        host(360, rtl = false, fontScale = 2f) { ComposerStrip(listOf(item), removable = true) }
        val tile = bounds(AttachmentTestTags.item("big"))
        val stem = bounds(AttachmentTestTags.fileStem("big"))
        assertTrue("tile ${tile.h} must keep the 58dp side", tile.h >= 58f - tolerance)
        assertTrue("name text clipped by the tile", stem.bottom.value <= tile.bottom.value + tolerance && stem.top.value >= tile.top.value - tolerance)
    }

    @Test
    fun composerRemove_isA48dpTargetAndCallsBackWithTheItem() {
        val removed = mutableListOf<String>()
        val items = listOf(
            image("p", 100, 100, AttachmentPresentationContext.COMPOSER),
            document("d", context = AttachmentPresentationContext.COMPOSER),
        )
        host(360, rtl = false, fontScale = 1f) { ComposerStrip(items, removable = true, removed = removed) }
        items.forEach {
            val badge = bounds(AttachmentTestTags.remove(it.id))
            assertTrue("remove target ${badge.w}x${badge.h}", badge.w >= 48f - tolerance && badge.h >= 48f - tolerance)
        }
        composeRule.onNodeWithTag(AttachmentTestTags.remove("d"), useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag(AttachmentTestTags.remove("p"), useUnmergedTree = true).performClick()
        assertEquals(listOf("d", "p"), removed)
    }

    @Test
    fun composerNotRemovable_showsNoRemoveControl() {
        host(360, rtl = false, fontScale = 1f) {
            ComposerStrip(listOf(document("d", context = AttachmentPresentationContext.COMPOSER)), removable = false)
        }
        composeRule.onAllNodesWithTag(AttachmentTestTags.remove("d"), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun composerPendingState_showsProgressAndKeepsTheRemoveControlWhenAllowed() {
        val item = document("d", context = AttachmentPresentationContext.COMPOSER, capabilities = AttachmentPresentationCapabilities(), state = AttachmentPresentationState.PROCESSING)
        host(360, rtl = false, fontScale = 1f) { ComposerStrip(listOf(item), removable = true) }
        assertTrue(countSemanticsNodes(progressMatcher) > 0)
        composeRule.onAllNodesWithTag(AttachmentTestTags.remove("d"), useUnmergedTree = true).assertCountEquals(1)
    }

    // ------------------------------------------- assistant output: real actions only

    private fun label(id: Int) = targetContext.getString(id)

    private fun outputCard(
        item: AttachmentPresentationItem,
        onOpen: () -> Unit = {},
        onDownload: (() -> Unit)? = null,
        onShare: (() -> Unit)? = null,
        onCopy: (() -> Unit)? = null,
    ) = host(360, rtl = false, fontScale = 1f) {
        Box(Modifier.padding(16.dp)) {
            UnifiedAttachmentItemCard(
                item = item,
                modifier = Modifier.fillMaxWidth(),
                onOpen = onOpen,
                onDownload = onDownload,
                onShare = onShare,
                onCopy = onCopy,
            )
        }
    }

    private val allCapabilities = AttachmentPresentationCapabilities(open = true, download = true, share = true, copy = true)

    @Test
    fun outputCard_withoutHandlers_showsNoFakeActions_andTapOpens() {
        var opened = 0
        outputCard(document("f", context = AttachmentPresentationContext.ARTIFACT, capabilities = allCapabilities), onOpen = { opened++ })
        composeRule.onAllNodesWithContentDescription(label(R.string.attachment_save)).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(label(R.string.attachment_share)).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(label(R.string.attachment_more_actions)).assertCountEquals(0)
        composeRule.onNodeWithTag(AttachmentTestTags.item("f"), useUnmergedTree = true).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun outputCard_singleSupportedAction_isInline() {
        var shared = 0
        outputCard(document("f", context = AttachmentPresentationContext.ARTIFACT, capabilities = allCapabilities), onShare = { shared++ })
        composeRule.onAllNodesWithContentDescription(label(R.string.attachment_more_actions)).assertCountEquals(0)
        composeRule.onNodeWithContentDescription(label(R.string.attachment_share)).performClick()
        assertEquals(1, shared)
    }

    @Test
    fun outputCard_manyActions_collapseIntoAMenuThatCallsTheRealHandlers() {
        var saved = 0
        var shared = 0
        var copied = 0
        outputCard(
            document("f", context = AttachmentPresentationContext.ARTIFACT, capabilities = allCapabilities),
            onDownload = { saved++ },
            onShare = { shared++ },
            onCopy = { copied++ },
        )
        listOf(R.string.attachment_save, R.string.attachment_share, R.string.attachment_copy).forEach { text ->
            composeRule.onNodeWithContentDescription(label(R.string.attachment_more_actions)).performClick()
            composeRule.onNodeWithText(label(text)).assertIsDisplayed().performClick()
        }
        assertEquals(listOf(1, 1, 1), listOf(saved, shared, copied))
    }

    @Test
    fun outputCard_capabilityMissing_hidesTheActionEvenWithAHandler() {
        outputCard(
            document("f", context = AttachmentPresentationContext.ARTIFACT, capabilities = AttachmentPresentationCapabilities(open = true)),
            onDownload = {},
            onShare = {},
        )
        composeRule.onAllNodesWithContentDescription(label(R.string.attachment_save)).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(label(R.string.attachment_more_actions)).assertCountEquals(0)
    }

    @Test
    fun outputCards_areBoundedByTheirParentAndTheOutputCap() {
        forEachWidth(
            content = {
                Box(Modifier.padding(16.dp)) {
                    UnifiedAttachmentItemCard(item = document("art", context = AttachmentPresentationContext.ARTIFACT), modifier = Modifier.fillMaxWidth())
                }
            },
            check = { screen ->
                val card = bounds(AttachmentTestTags.item("art"))
                assertTrue("width ${card.w} @${screen}dp", card.w <= minOf(screen - 32f, AttachmentLayoutPolicy.OUTPUT_DOC_MAX_WIDTH_DP) + tolerance)
            },
        )
    }

    @Test
    fun outputImage_showsACaption_messageImageDoesNot() {
        host(360, rtl = false, fontScale = 1f) {
            Column(Modifier.padding(16.dp)) {
                UnifiedAttachmentItemCard(item = image("art", 160, 90, AttachmentPresentationContext.ARTIFACT))
                UnifiedAttachmentItemCard(item = image("msg", 160, 90), plainImage = true, context = AttachmentPresentationContext.MESSAGE)
            }
        }
        composeRule.onAllNodesWithTag(AttachmentTestTags.fileStem("art"), useUnmergedTree = true).assertCountEquals(1)
        composeRule.onAllNodesWithTag(AttachmentTestTags.fileStem("msg"), useUnmergedTree = true).assertCountEquals(0)
    }

    // ------------------------------------------------------------------- trace

    @Test
    fun trace_isCompactAndNonInteractiveWithoutARealAction() {
        val evidence = document("ev", name = "evidence.json", context = AttachmentPresentationContext.TRACE, capabilities = AttachmentPresentationCapabilities())
        host(360, rtl = false, fontScale = 1f) {
            Box(Modifier.padding(8.dp)) {
                UnifiedAttachmentItemCollection(items = listOf(evidence), compact = true, context = AttachmentPresentationContext.TRACE)
            }
        }
        composeRule.onNodeWithTag(AttachmentTestTags.item("ev"), useUnmergedTree = true).assertHasNoClickAction()
        assertTrue("trace row too tall: ${bounds(AttachmentTestTags.item("ev")).h}", bounds(AttachmentTestTags.item("ev")).h <= 72f)
    }

    @Test
    fun trace_becomesTappableOnlyWithAnOpenCapability_andKeepsA48dpTarget() {
        val evidence = document("ev", name = "evidence.json", context = AttachmentPresentationContext.TRACE, capabilities = AttachmentPresentationCapabilities(open = true))
        host(360, rtl = false, fontScale = 1f) {
            Box(Modifier.padding(8.dp)) {
                UnifiedAttachmentItemCollection(items = listOf(evidence), compact = true, context = AttachmentPresentationContext.TRACE)
            }
        }
        composeRule.onNodeWithTag(AttachmentTestTags.item("ev"), useUnmergedTree = true).assertHasClickAction()
        assertTrue(bounds(AttachmentTestTags.item("ev")).h >= 48f - tolerance)
    }

    // ------------------------------------------------------ no duplicate rendering

    @Test
    fun everyItemIsRenderedExactlyOnce() {
        val items = listOf(image("i", 160, 90), document("a"), document("b"))
        host(360, rtl = false, fontScale = 1f) { MessageRow(360, items) }
        items.forEach {
            composeRule.onAllNodesWithTag(AttachmentTestTags.item(it.id), useUnmergedTree = true).assertCountEquals(1)
        }
        composeRule.onAllNodesWithTag(AttachmentTestTags.COLLECTION, useUnmergedTree = true).assertCountEquals(1)
    }
}
