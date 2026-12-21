package com.airi.assistant.ui.components

/**
 * Pure layout decisions for attachments. It consumes only metadata (context, kind, counts,
 * the width the parent really offers, an optional intrinsic aspect ratio) and returns sizes
 * in dp. It never touches Compose, Android or the filesystem, so every rule is JVM-testable.
 *
 * The renderer (UnifiedAttachmentPresentation.kt) must size cards from these specs and must
 * never exceed the width it measured from its real parent.
 */
enum class AttachmentLayoutFamily { COMPOSER, MESSAGE, OUTPUT, TRACE }

enum class AttachmentLayoutVariant {
    /** Small square preview above the text input. */
    MEDIA_THUMB,

    /** Image/video bounded by parent width and a maximum height, intrinsic ratio preserved. */
    MEDIA_BOUNDED,

    /** Compact horizontal file tile: icon, name, type/size, optional actions. */
    DOC_TILE,

    /** Same tile as [DOC_TILE] but the leading control is a play/pause button. */
    AUDIO_PLAYER,

    /** One-line, non-interactive-by-default evidence row. */
    TRACE_ROW,
}

enum class AttachmentMediaCollectionLayout { NONE, SINGLE, GRID }
enum class AttachmentDocumentCollectionLayout { NONE, SINGLE, LIST }
enum class AttachmentSecondaryActionMode { NONE, INLINE, OVERFLOW }

/**
 * [heightDp] is exact for thumbnails, bounded media and composer tiles, and a minimum for
 * message/output tiles and trace rows (their text may need more room at large font scales).
 */
data class AttachmentLayoutSpec(
    val family: AttachmentLayoutFamily,
    val variant: AttachmentLayoutVariant,
    val widthDp: Float,
    val heightDp: Float,
    val heightIsExact: Boolean,
    val iconBoxDp: Float = 0f,
)

data class AttachmentCollectionSpec(
    val family: AttachmentLayoutFamily,
    val mediaLayout: AttachmentMediaCollectionLayout,
    val gridColumns: Int,
    /** Width of the media group (single image or whole grid). */
    val mediaGroupWidthDp: Float,
    val gridCell: AttachmentLayoutSpec?,
    val documentLayout: AttachmentDocumentCollectionLayout,
    val documentWidthDp: Float,
)

object AttachmentLayoutPolicy {
    const val FALLBACK_AVAILABLE_DP = 280f

    // Composer
    const val COMPOSER_THUMB_DP = 80f
    const val COMPOSER_BADGE_GUTTER_DP = 8f
    const val COMPOSER_TILE_HEIGHT_DP = 68f
    const val COMPOSER_TILE_MIN_WIDTH_DP = 188f
    const val COMPOSER_TILE_MAX_WIDTH_DP = 248f
    const val COMPOSER_TILE_WIDTH_FRACTION = 0.68f

    // Thread (message / output)
    const val MESSAGE_MEDIA_MAX_WIDTH_DP = 280f
    const val OUTPUT_MEDIA_MAX_WIDTH_DP = 320f
    const val MEDIA_MAX_HEIGHT_DP = 320f
    const val MESSAGE_DOC_MAX_WIDTH_DP = 320f
    const val OUTPUT_DOC_MAX_WIDTH_DP = 420f
    const val DOC_TILE_MIN_HEIGHT_DP = 64f
    const val DOC_ICON_BOX_DP = 40f
    const val GRID_GAP_DP = 4f
    const val GRID_MIN_AVAILABLE_FOR_TWO_COLUMNS_DP = 220f

    // Trace
    const val TRACE_ROW_MIN_HEIGHT_DP = 40f
    const val TRACE_ROW_MAX_WIDTH_DP = 360f
    const val TRACE_ICON_DP = 18f

    const val DEFAULT_IMAGE_RATIO = 4f / 3f
    const val DEFAULT_VIDEO_RATIO = 16f / 9f
    private const val MIN_RATIO = 0.2f
    private const val MAX_RATIO = 5f

    fun familyOf(context: AttachmentPresentationContext): AttachmentLayoutFamily = when (context) {
        AttachmentPresentationContext.COMPOSER -> AttachmentLayoutFamily.COMPOSER
        AttachmentPresentationContext.MESSAGE -> AttachmentLayoutFamily.MESSAGE
        AttachmentPresentationContext.TRACE -> AttachmentLayoutFamily.TRACE
        AttachmentPresentationContext.TOOL_OUTPUT,
        AttachmentPresentationContext.ARTIFACT,
        AttachmentPresentationContext.WORKSPACE,
        AttachmentPresentationContext.GENUI -> AttachmentLayoutFamily.OUTPUT
    }

    /** A visual preview exists only for image/video items whose source can really be drawn. */
    fun isVisualMedia(kind: AttachmentPresentationKind, hasDrawableSource: Boolean): Boolean =
        hasDrawableSource && (kind == AttachmentPresentationKind.IMAGE || kind == AttachmentPresentationKind.VIDEO)

    /** GenUI already prints the title above its image; every other output shows a caption. */
    fun showsMediaCaption(context: AttachmentPresentationContext): Boolean =
        familyOf(context) == AttachmentLayoutFamily.OUTPUT && context != AttachmentPresentationContext.GENUI

    fun resolve(
        context: AttachmentPresentationContext,
        kind: AttachmentPresentationKind,
        hasDrawableSource: Boolean,
        availableWidthDp: Float,
        mediaAspectRatio: Float? = null,
    ): AttachmentLayoutSpec {
        val family = familyOf(context)
        val available = sanitizeAvailable(availableWidthDp)
        val visual = isVisualMedia(kind, hasDrawableSource)
        return when (family) {
            AttachmentLayoutFamily.TRACE -> AttachmentLayoutSpec(
                family, AttachmentLayoutVariant.TRACE_ROW,
                widthDp = minOf(available, TRACE_ROW_MAX_WIDTH_DP),
                heightDp = TRACE_ROW_MIN_HEIGHT_DP,
                heightIsExact = false,
                iconBoxDp = TRACE_ICON_DP,
            )
            AttachmentLayoutFamily.COMPOSER -> if (visual) {
                val side = minOf(COMPOSER_THUMB_DP, available)
                AttachmentLayoutSpec(family, AttachmentLayoutVariant.MEDIA_THUMB, side, side, heightIsExact = true, iconBoxDp = 24f)
            } else {
                val width = (available * COMPOSER_TILE_WIDTH_FRACTION)
                    .coerceIn(COMPOSER_TILE_MIN_WIDTH_DP, COMPOSER_TILE_MAX_WIDTH_DP)
                    .coerceAtMost(available)
                AttachmentLayoutSpec(
                    family, documentVariant(kind), width, COMPOSER_TILE_HEIGHT_DP,
                    heightIsExact = false, iconBoxDp = DOC_ICON_BOX_DP,
                )
            }
            AttachmentLayoutFamily.MESSAGE, AttachmentLayoutFamily.OUTPUT -> if (visual) {
                val maxWidth = minOf(available, mediaMaxWidth(family))
                val ratio = mediaAspectRatio ?: if (kind == AttachmentPresentationKind.VIDEO) DEFAULT_VIDEO_RATIO else DEFAULT_IMAGE_RATIO
                val (w, h) = fitMedia(ratio, maxWidth, MEDIA_MAX_HEIGHT_DP)
                AttachmentLayoutSpec(family, AttachmentLayoutVariant.MEDIA_BOUNDED, w, h, heightIsExact = true)
            } else {
                AttachmentLayoutSpec(
                    family, documentVariant(kind),
                    widthDp = minOf(available, docMaxWidth(family)),
                    heightDp = DOC_TILE_MIN_HEIGHT_DP,
                    heightIsExact = false,
                    iconBoxDp = DOC_ICON_BOX_DP,
                )
            }
        }
    }

    fun resolveCollection(
        context: AttachmentPresentationContext,
        mediaCount: Int,
        documentCount: Int,
        availableWidthDp: Float,
    ): AttachmentCollectionSpec {
        val family = familyOf(context)
        val available = sanitizeAvailable(availableWidthDp)
        if (family == AttachmentLayoutFamily.COMPOSER || family == AttachmentLayoutFamily.TRACE) {
            // Composer is one ordered horizontal strip; trace is one compact column. Neither groups.
            return AttachmentCollectionSpec(
                family, AttachmentMediaCollectionLayout.NONE, 1, 0f, null,
                AttachmentDocumentCollectionLayout.NONE, 0f,
            )
        }
        val groupWidth = minOf(available, mediaMaxWidth(family))
        val mediaLayout = when {
            mediaCount <= 0 -> AttachmentMediaCollectionLayout.NONE
            mediaCount == 1 -> AttachmentMediaCollectionLayout.SINGLE
            else -> AttachmentMediaCollectionLayout.GRID
        }
        val columns = if (mediaLayout == AttachmentMediaCollectionLayout.GRID &&
            groupWidth >= GRID_MIN_AVAILABLE_FOR_TWO_COLUMNS_DP
        ) 2 else 1
        val cell = if (mediaLayout == AttachmentMediaCollectionLayout.GRID) {
            val side = (groupWidth - GRID_GAP_DP * (columns - 1)) / columns
            AttachmentLayoutSpec(family, AttachmentLayoutVariant.MEDIA_BOUNDED, side, side, heightIsExact = true)
        } else null
        val docLayout = when {
            documentCount <= 0 -> AttachmentDocumentCollectionLayout.NONE
            documentCount == 1 -> AttachmentDocumentCollectionLayout.SINGLE
            else -> AttachmentDocumentCollectionLayout.LIST
        }
        return AttachmentCollectionSpec(
            family, mediaLayout, columns, groupWidth, cell,
            docLayout, minOf(available, docMaxWidth(family)),
        )
    }

    /**
     * Largest box with the intrinsic [ratio] (width / height) that fits inside
     * [maxWidthDp] x [maxHeightDp]. The ratio is never distorted; a pathological ratio is
     * clamped only to keep the box drawable.
     */
    fun fitMedia(ratio: Float, maxWidthDp: Float, maxHeightDp: Float): Pair<Float, Float> {
        val r = if (ratio.isFinite() && ratio > 0f) ratio.coerceIn(MIN_RATIO, MAX_RATIO) else DEFAULT_IMAGE_RATIO
        var width = maxWidthDp
        var height = width / r
        if (height > maxHeightDp) {
            height = maxHeightDp
            width = height * r
        }
        return width to height
    }

    /**
     * Crop hides part of the picture, so it is allowed only for the small square composer
     * thumbnail. Bounded media and grid cells already take the intrinsic ratio, and document
     * screenshots must always be shown whole.
     */
    fun allowsCrop(variant: AttachmentLayoutVariant): Boolean = variant == AttachmentLayoutVariant.MEDIA_THUMB

    /** 0 -> nothing, 1 -> one inline icon button, 2+ -> a single overflow menu. */
    fun secondaryActionMode(count: Int): AttachmentSecondaryActionMode = when {
        count <= 0 -> AttachmentSecondaryActionMode.NONE
        count == 1 -> AttachmentSecondaryActionMode.INLINE
        else -> AttachmentSecondaryActionMode.OVERFLOW
    }

    private fun documentVariant(kind: AttachmentPresentationKind) =
        if (kind == AttachmentPresentationKind.AUDIO) AttachmentLayoutVariant.AUDIO_PLAYER else AttachmentLayoutVariant.DOC_TILE

    private fun mediaMaxWidth(family: AttachmentLayoutFamily) =
        if (family == AttachmentLayoutFamily.OUTPUT) OUTPUT_MEDIA_MAX_WIDTH_DP else MESSAGE_MEDIA_MAX_WIDTH_DP

    private fun docMaxWidth(family: AttachmentLayoutFamily) =
        if (family == AttachmentLayoutFamily.OUTPUT) OUTPUT_DOC_MAX_WIDTH_DP else MESSAGE_DOC_MAX_WIDTH_DP

    private fun sanitizeAvailable(value: Float): Float =
        if (value.isFinite() && value > 0f) value else FALLBACK_AVAILABLE_DP
}
