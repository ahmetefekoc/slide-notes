package com.slidenotes.app.model

/**
 * Full in-memory representation of a parsed .pptx or .ppt presentation.
 */
data class Presentation(
    val id: String,
    val title: String,
    val sourceUri: String,
    val format: PresentationFormat,
    val slideWidthPx: Float = 960f,
    val slideHeightPx: Float = 540f,
    /** Exact slide width in typographic points (e.g. 960pt for 16:9, 720pt for 4:3) */
    val slideWidthPt: Float = 960f,
    val slides: List<Slide>,
    val media: Map<String, ByteArray> = emptyMap(),
    /** Optional local cached PDF path for on-demand PdfRenderer page rendering */
    val pdfCachePath: String? = null
) {
    val aspectRatio: Float
        get() = if (slideHeightPx > 0f) slideWidthPx / slideHeightPx else 16f / 9f
}

enum class PresentationFormat {
    PPTX,
    PPT,
    PDF,
    NOTE
}

data class Slide(
    val index: Int,
    val title: String = "",
    val background: SlideBackground = SlideBackground.Solid(ColorUtil.WHITE),
    val pageTemplate: PageTemplate = PageTemplate.BLANK,
    val elements: List<SlideElement> = emptyList(),
    val animationSteps: List<AnimationStep> = emptyList(),
    val transition: SlideTransition = SlideTransition.None,
    val notesText: String = ""
)

sealed class SlideBackground {
    data class Solid(val color: Int) : SlideBackground()
    data class Gradient(val startColor: Int, val endColor: Int, val angleDeg: Float = 90f) : SlideBackground()
    data class Image(val mediaPath: String) : SlideBackground()
}

sealed class SlideTransition {
    data object None : SlideTransition()
    data class Fade(val durationMs: Int = 350) : SlideTransition()
    data class Push(val direction: AnimationDirection = AnimationDirection.LEFT, val durationMs: Int = 400) : SlideTransition()
    data class Zoom(val durationMs: Int = 380) : SlideTransition()
}

/**
 * Coordinates (left, top, width, height) are normalized 0f..1f relative to slideWidth / slideHeight.
 */
sealed class SlideElement {
    abstract val id: String
    abstract val left: Float
    abstract val top: Float
    abstract val width: Float
    abstract val height: Float
    abstract val rotationDeg: Float
    abstract val flipH: Boolean
    abstract val flipV: Boolean

    data class Shape(
        override val id: String,
        override val left: Float,
        override val top: Float,
        override val width: Float,
        override val height: Float,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        val geometry: ShapeGeometry = ShapeGeometry.RECT,
        val fill: FillStyle = FillStyle.None,
        val stroke: StrokeStyle? = null,
        val text: RichText? = null,
        val placeholderType: String? = null
    ) : SlideElement()

    data class Image(
        override val id: String,
        override val left: Float,
        override val top: Float,
        override val width: Float,
        override val height: Float,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        val mediaPath: String,
        val cornerRadiusRatio: Float = 0f,
        val cropLeft: Float = 0f,
        val cropTop: Float = 0f,
        val cropRight: Float = 0f,
        val cropBottom: Float = 0f
    ) : SlideElement()

    data class Connector(
        override val id: String,
        override val left: Float,
        override val top: Float,
        override val width: Float,
        override val height: Float,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        val stroke: StrokeStyle = StrokeStyle(color = ColorUtil.DARK_GRAY, widthPt = 1.5f),
        val hasStartArrow: Boolean = false,
        val hasEndArrow: Boolean = false
    ) : SlideElement()

    data class Table(
        override val id: String,
        override val left: Float,
        override val top: Float,
        override val width: Float,
        override val height: Float,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        val rows: List<TableRow>,
        val colWidths: List<Float>
    ) : SlideElement()
}

data class TableRow(
    val heightRatio: Float,
    val cells: List<TableCell>
)

data class TableCell(
    val text: RichText,
    val fillColor: Int? = null,
    val borderColor: Int = ColorUtil.BORDER_GRAY,
    val colSpan: Int = 1,
    val rowSpan: Int = 1
)

enum class ShapeGeometry {
    RECT,
    ROUND_RECT,
    ELLIPSE,
    TRIANGLE,
    RIGHT_ARROW,
    LEFT_ARROW,
    UP_ARROW,
    DOWN_ARROW,
    DIAMOND,
    STAR,
    LINE
}

sealed class FillStyle {
    data object None : FillStyle()
    data class Solid(val color: Int) : FillStyle()
    data class Gradient(val startColor: Int, val endColor: Int, val angleDeg: Float = 90f) : FillStyle()
    data class Image(val mediaPath: String) : FillStyle()
}

data class StrokeStyle(
    val color: Int,
    val widthPt: Float = 1f,
    val dashed: Boolean = false
)

enum class TextAlign {
    LEFT, CENTER, RIGHT, JUSTIFY
}

enum class VerticalAlign {
    TOP, MIDDLE, BOTTOM
}

data class RichText(
    val paragraphs: List<TextParagraph>,
    val verticalAlign: VerticalAlign = VerticalAlign.TOP,
    val paddingLeftRatio: Float = 0.008f,
    val paddingTopRatio: Float = 0.005f,
    val paddingRightRatio: Float = 0.008f,
    val paddingBottomRatio: Float = 0.005f,
    /** OOXML normAutofit fontScale (e.g. 0.8f = 80%) */
    val fontScale: Float = 1f,
    val wrapText: Boolean = true
)

data class TextParagraph(
    val runs: List<TextRun>,
    val alignment: TextAlign = TextAlign.LEFT,
    val bullet: String? = null,
    val level: Int = 0,
    val spaceBeforePt: Float = 0f,
    val spaceAfterPt: Float = 4f,
    val lineSpacingMultiplier: Float = 1.15f
)

data class TextRun(
    val text: String,
    val fontSizePt: Float = 18f,
    val color: Int = ColorUtil.DARK_TEXT,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val fontFamily: String? = null
)

/**
 * A single click/advance step in a slide's animation timeline.
 * May contain multiple simultaneous effects (e.g. clickEffect + withEffect).
 */
data class AnimationStep(
    val stepIndex: Int,
    val effects: List<AnimationEffect>
)

data class AnimationEffect(
    val targetElementId: String,
    val animClass: AnimationClass,
    val type: AnimationType,
    val direction: AnimationDirection = AnimationDirection.BOTTOM,
    val durationMs: Int = 500,
    val delayMs: Int = 0
)

enum class AnimationClass {
    ENTRANCE,
    EXIT,
    EMPHASIS
}

enum class AnimationType {
    APPEAR,
    FADE,
    FLY_IN,
    FLY_OUT,
    ZOOM,
    WIPE,
    FLOAT_IN,
    PULSE,
    SPIN,
    GROW
}

enum class AnimationDirection {
    BOTTOM, TOP, LEFT, RIGHT
}
