package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentLayoutPolicyTest {
    private val screenWidths = listOf(320f, 360f, 393f, 412f, 840f)
    private val allKinds = AttachmentPresentationKind.values().toList()

    private fun bubbleWidth(screen: Float) = minOf(640f, screen * 0.78f)

    @Test
    fun everyContextMapsToExactlyOneFamily() {
        assertEquals(AttachmentLayoutFamily.COMPOSER, AttachmentLayoutPolicy.familyOf(AttachmentPresentationContext.COMPOSER))
        assertEquals(AttachmentLayoutFamily.MESSAGE, AttachmentLayoutPolicy.familyOf(AttachmentPresentationContext.MESSAGE))
        assertEquals(AttachmentLayoutFamily.TRACE, AttachmentLayoutPolicy.familyOf(AttachmentPresentationContext.TRACE))
        listOf(
            AttachmentPresentationContext.TOOL_OUTPUT,
            AttachmentPresentationContext.ARTIFACT,
            AttachmentPresentationContext.WORKSPACE,
            AttachmentPresentationContext.GENUI,
        ).forEach { assertEquals(AttachmentLayoutFamily.OUTPUT, AttachmentLayoutPolicy.familyOf(it)) }
    }

    @Test
    fun noSpecEverExceedsTheWidthItsParentOffers() {
        AttachmentPresentationContext.values().forEach { context ->
            allKinds.forEach { kind ->
                listOf(true, false).forEach { drawable ->
                    screenWidths.forEach { screen ->
                        val available = when (AttachmentLayoutPolicy.familyOf(context)) {
                            AttachmentLayoutFamily.COMPOSER -> screen - 16f
                            AttachmentLayoutFamily.MESSAGE -> bubbleWidth(screen)
                            else -> screen - 32f
                        }
                        listOf(null, 0.46f, 1f, 2.2f, 4.9f).forEach { ratio ->
                            val spec = AttachmentLayoutPolicy.resolve(context, kind, drawable, available, ratio)
                            assertTrue("$context/$kind/$drawable@$screen: ${spec.widthDp} > $available", spec.widthDp <= available + 0.01f)
                            assertTrue(spec.heightDp > 0f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun portraitScreenshotIsBoundedAndKeepsItsRatio() {
        val ratio = 9f / 19.5f
        val spec = AttachmentLayoutPolicy.resolve(
            AttachmentPresentationContext.MESSAGE, AttachmentPresentationKind.IMAGE, true, bubbleWidth(360f), ratio,
        )
        assertEquals(AttachmentLayoutVariant.MEDIA_BOUNDED, spec.variant)
        assertEquals(AttachmentLayoutPolicy.MEDIA_MAX_HEIGHT_DP, spec.heightDp, 0.01f)
        assertEquals(ratio, spec.widthDp / spec.heightDp, 0.001f)
        // Readable: far larger than the old 120dp box that shrank this image to ~53dp wide.
        assertTrue(spec.widthDp > 120f)
    }

    @Test
    fun landscapeImageFillsAvailableWidthWithoutDistortion() {
        val spec = AttachmentLayoutPolicy.resolve(
            AttachmentPresentationContext.MESSAGE, AttachmentPresentationKind.IMAGE, true, 250f, 16f / 9f,
        )
        assertEquals(250f, spec.widthDp, 0.01f)
        assertEquals(16f / 9f, spec.widthDp / spec.heightDp, 0.001f)
    }

    @Test
    fun fitMediaClampsPathologicalRatiosAndNeverDistortsNormalOnes() {
        val (w, h) = AttachmentLayoutPolicy.fitMedia(Float.NaN, 280f, 320f)
        assertEquals(AttachmentLayoutPolicy.DEFAULT_IMAGE_RATIO, w / h, 0.001f)
        val (w2, h2) = AttachmentLayoutPolicy.fitMedia(100f, 280f, 320f)
        assertTrue(w2 <= 280f && h2 <= 320f)
        val (w3, h3) = AttachmentLayoutPolicy.fitMedia(0.0001f, 280f, 320f)
        assertTrue(w3 <= 280f && h3 <= 320f)
    }

    @Test
    fun composerSizesStayInsideTheDesignTargets() {
        screenWidths.forEach { screen ->
            val available = screen - 16f
            val thumb = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.COMPOSER, AttachmentPresentationKind.IMAGE, true, available)
            assertEquals(AttachmentLayoutVariant.MEDIA_THUMB, thumb.variant)
            assertTrue(thumb.widthDp in 72f..88f && thumb.heightDp in 72f..88f)
            val tile = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.COMPOSER, AttachmentPresentationKind.DOCUMENT, false, available)
            assertEquals(AttachmentLayoutVariant.DOC_TILE, tile.variant)
            assertTrue(tile.heightDp in 64f..72f)
            assertFalse("tile must grow with font scale", tile.heightIsExact)
            assertTrue("thumbnail stays exact", thumb.heightIsExact)
            assertTrue(tile.iconBoxDp in 36f..40f)
            assertTrue(tile.widthDp in AttachmentLayoutPolicy.COMPOSER_TILE_MIN_WIDTH_DP..AttachmentLayoutPolicy.COMPOSER_TILE_MAX_WIDTH_DP)
        }
    }

    @Test
    fun imageWithoutDrawableSourceFallsBackToACompactTile() {
        val spec = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.MESSAGE, AttachmentPresentationKind.IMAGE, false, 280f)
        assertEquals(AttachmentLayoutVariant.DOC_TILE, spec.variant)
        assertEquals(AttachmentLayoutPolicy.DOC_TILE_MIN_HEIGHT_DP, spec.heightDp, 0.01f)
    }

    @Test
    fun audioGetsAPlayerTileAndTraceGetsANonInteractiveRow() {
        assertEquals(
            AttachmentLayoutVariant.AUDIO_PLAYER,
            AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.MESSAGE, AttachmentPresentationKind.AUDIO, false, 280f).variant,
        )
        val trace = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.TRACE, AttachmentPresentationKind.FILE, false, 500f)
        assertEquals(AttachmentLayoutVariant.TRACE_ROW, trace.variant)
        assertEquals(AttachmentLayoutPolicy.TRACE_ROW_MAX_WIDTH_DP, trace.widthDp, 0.01f)
        assertFalse(trace.heightIsExact)
    }

    @Test
    fun singleAttachmentIsNeverGridded() {
        val spec = AttachmentLayoutPolicy.resolveCollection(AttachmentPresentationContext.MESSAGE, 1, 0, 280f)
        assertEquals(AttachmentMediaCollectionLayout.SINGLE, spec.mediaLayout)
        assertNull(spec.gridCell)
        val docs = AttachmentLayoutPolicy.resolveCollection(AttachmentPresentationContext.MESSAGE, 0, 1, 280f)
        assertEquals(AttachmentDocumentCollectionLayout.SINGLE, docs.documentLayout)
    }

    @Test
    fun multipleImagesUseAtMostTwoColumnsAndCellsFitTheGroup() {
        screenWidths.forEach { screen ->
            val available = bubbleWidth(screen)
            val spec = AttachmentLayoutPolicy.resolveCollection(AttachmentPresentationContext.MESSAGE, 4, 0, available)
            assertEquals(AttachmentMediaCollectionLayout.GRID, spec.mediaLayout)
            assertTrue(spec.gridColumns in 1..2)
            assertNotNull(spec.gridCell)
            val cell = spec.gridCell!!
            val rowWidth = cell.widthDp * spec.gridColumns + AttachmentLayoutPolicy.GRID_GAP_DP * (spec.gridColumns - 1)
            assertTrue(rowWidth <= available + 0.01f)
            assertTrue(spec.mediaGroupWidthDp <= available + 0.01f)
        }
    }

    @Test
    fun narrowParentFallsBackToOneColumn() {
        val spec = AttachmentLayoutPolicy.resolveCollection(AttachmentPresentationContext.MESSAGE, 3, 0, 180f)
        assertEquals(1, spec.gridColumns)
    }

    @Test
    fun multipleDocumentsAreAVerticalListBoundedByTheBubble() {
        val spec = AttachmentLayoutPolicy.resolveCollection(AttachmentPresentationContext.MESSAGE, 0, 3, bubbleWidth(320f))
        assertEquals(AttachmentDocumentCollectionLayout.LIST, spec.documentLayout)
        assertTrue(spec.documentWidthDp <= bubbleWidth(320f) + 0.01f)
    }

    @Test
    fun composerAndTraceNeverGroupTheirItems() {
        listOf(AttachmentPresentationContext.COMPOSER, AttachmentPresentationContext.TRACE).forEach {
            val spec = AttachmentLayoutPolicy.resolveCollection(it, 3, 3, 300f)
            assertEquals(AttachmentMediaCollectionLayout.NONE, spec.mediaLayout)
            assertEquals(AttachmentDocumentCollectionLayout.NONE, spec.documentLayout)
        }
    }

    @Test
    fun outputsAreWiderThanMessagesButStillBounded() {
        val message = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.MESSAGE, AttachmentPresentationKind.TEXT, false, 800f)
        val output = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.ARTIFACT, AttachmentPresentationKind.TEXT, false, 800f)
        assertEquals(AttachmentLayoutPolicy.MESSAGE_DOC_MAX_WIDTH_DP, message.widthDp, 0.01f)
        assertEquals(AttachmentLayoutPolicy.OUTPUT_DOC_MAX_WIDTH_DP, output.widthDp, 0.01f)
    }

    @Test
    fun secondaryActionsOnlyAppearWhenSupportedAndCollapseWhenMany() {
        assertEquals(AttachmentSecondaryActionMode.NONE, AttachmentLayoutPolicy.secondaryActionMode(0))
        assertEquals(AttachmentSecondaryActionMode.INLINE, AttachmentLayoutPolicy.secondaryActionMode(1))
        assertEquals(AttachmentSecondaryActionMode.OVERFLOW, AttachmentLayoutPolicy.secondaryActionMode(2))
        assertEquals(AttachmentSecondaryActionMode.OVERFLOW, AttachmentLayoutPolicy.secondaryActionMode(3))
    }

    @Test
    fun captionRulesKeepGenUiAndMessagesCaptionFree() {
        assertTrue(AttachmentLayoutPolicy.showsMediaCaption(AttachmentPresentationContext.ARTIFACT))
        assertTrue(AttachmentLayoutPolicy.showsMediaCaption(AttachmentPresentationContext.TOOL_OUTPUT))
        assertFalse(AttachmentLayoutPolicy.showsMediaCaption(AttachmentPresentationContext.GENUI))
        assertFalse(AttachmentLayoutPolicy.showsMediaCaption(AttachmentPresentationContext.MESSAGE))
        assertFalse(AttachmentLayoutPolicy.showsMediaCaption(AttachmentPresentationContext.COMPOSER))
    }

    @Test
    fun cropIsAllowedOnlyForTheComposerThumbnail() {
        assertTrue(AttachmentLayoutPolicy.allowsCrop(AttachmentLayoutVariant.MEDIA_THUMB))
        listOf(
            AttachmentLayoutVariant.MEDIA_BOUNDED,
            AttachmentLayoutVariant.DOC_TILE,
            AttachmentLayoutVariant.AUDIO_PLAYER,
            AttachmentLayoutVariant.TRACE_ROW,
        ).forEach { assertFalse(it.name, AttachmentLayoutPolicy.allowsCrop(it)) }
    }

    @Test
    fun gridCellsAndBoundedMediaNeverExceedTheMaximumHeight() {
        screenWidths.forEach { screen ->
            val spec = AttachmentLayoutPolicy.resolveCollection(AttachmentPresentationContext.ARTIFACT, 6, 0, screen - 32f)
            assertTrue(spec.gridCell!!.heightDp <= AttachmentLayoutPolicy.MEDIA_MAX_HEIGHT_DP)
            listOf(0.3f, 0.5f, 1f, 3f).forEach { ratio ->
                val media = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.ARTIFACT, AttachmentPresentationKind.IMAGE, true, screen - 32f, ratio)
                assertTrue(media.heightDp <= AttachmentLayoutPolicy.MEDIA_MAX_HEIGHT_DP + 0.01f)
            }
        }
    }

    @Test
    fun invalidAvailableWidthUsesTheFallbackInsteadOfCrashing() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, -5f, 0f).forEach {
            val spec = AttachmentLayoutPolicy.resolve(AttachmentPresentationContext.MESSAGE, AttachmentPresentationKind.FILE, false, it)
            assertTrue(spec.widthDp <= AttachmentLayoutPolicy.FALLBACK_AVAILABLE_DP)
        }
    }

    @Test
    fun agentWrittenFileUsesTheOutputFamilyAndACompactTile() {
        val item = AgentFileCard("خطة_تنفيذ_AIRI_2026.md", 18_432, AgentFileCard.Kind.TEXT).toAttachmentPresentationItem()
        assertEquals(AttachmentLayoutFamily.OUTPUT, AttachmentLayoutPolicy.familyOf(item.context))
        val spec = AttachmentLayoutPolicy.resolve(item.context, item.kind, item.hasDrawableVisual(), 808f)
        assertEquals(AttachmentLayoutVariant.DOC_TILE, spec.variant)
        assertTrue(spec.widthDp <= AttachmentLayoutPolicy.OUTPUT_DOC_MAX_WIDTH_DP)
        // Real exporter actions stay declared on the projection; the card shows them only with handlers.
        assertTrue(item.capabilities.open && item.capabilities.download && item.capabilities.share)
        assertEquals("خطة_تنفيذ_AIRI_2026.md", item.displayName)
    }
}
