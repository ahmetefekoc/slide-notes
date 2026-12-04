package com.slidenotes.app.model

import kotlinx.serialization.Serializable

@Serializable
enum class DrawingTool {
    SELECT,
    PEN,
    FOUNTAIN_PEN,
    HIGHLIGHTER,
    TAPE,
    ERASER,
    LASER
}

@Serializable
enum class EraserMode {
    OBJECT,
    PIXEL
}

@Serializable
enum class PageTemplate(val displayName: String) {
    BLANK("Boş"),
    LINED_NARROW("Dar Çizgili"),
    LINED_MEDIUM("Çizgili"),
    LINED_WIDE("Geniş Çizgili"),
    GRID_NARROW("Dar Kareli"),
    GRID_MEDIUM("Kareli"),
    GRID_WIDE("Geniş Kareli"),
    DOTTED("Noktalı")
}

@Serializable
enum class PageOrientation {
    PORTRAIT,
    LANDSCAPE
}

@Serializable
enum class PageScrollMode {
    PAGED,
    VERTICAL_SCROLL
}

@Serializable
enum class ToolbarDockPosition {
    TOP,
    LEFT,
    RIGHT
}

@Serializable
enum class LibrarySortField {
    DATE_MODIFIED,
    TITLE,
    FORMAT,
    CUSTOM
}

@Serializable
data class InsertedBlankPage(
    val position: Int,
    val template: PageTemplate = PageTemplate.BLANK
)

@Serializable
data class InkPoint(
    /** Normalized 0..1 relative to slide width */
    val x: Float,
    /** Normalized 0..1 relative to slide height */
    val y: Float,
    /** Stylus pressure 0..1 (defaults to 0.5f for finger/mouse) */
    val pressure: Float = 0.5f
)

@Serializable
data class InkStroke(
    val id: String,
    val tool: DrawingTool,
    /** ARGB color as signed Int */
    val colorArgb: Int,
    /** Normalized stroke width relative to slide width (e.g. 0.004f for pen, 0.024f for highlighter) */
    val widthRatio: Float,
    /** Alpha 0f..1f */
    val alpha: Float = 1f,
    val points: List<InkPoint>,
    /** For DrawingTool.TAPE: when true, tape becomes transparent to reveal hidden text underneath */
    val revealed: Boolean = false
)

@Serializable
data class SlideAnnotations(
    val slideIndex: Int,
    val strokes: List<InkStroke> = emptyList()
)

@Serializable
data class UserImageOverlay(
    val id: String,
    /** Absolute path to copied image file inside app-private user_images dir */
    val filePath: String,
    /** Normalized 0..1 coordinates relative to slide dimensions */
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    /** When true, image cannot be dragged or resized until unlocked */
    val locked: Boolean = false
)

@Serializable
data class DocumentToolState(
    val currentTool: DrawingTool = DrawingTool.PEN,
    val penColor: Int = 0xFF2563EB.toInt(),
    val highlighterColor: Int = 0xFFFACC15.toInt(),
    val tapeColor: Int = 0xFFCBD5E1.toInt(),
    val penWidthRatio: Float = 0.0040f,
    val highlighterWidthRatio: Float = 0.026f,
    val tapeWidthRatio: Float = 0.032f,
    val highlighterAlpha: Float = 0.45f,
    val eraserMode: EraserMode = EraserMode.OBJECT,
    val pixelEraserRadiusRatio: Float = 0.024f
)

@Serializable
data class DocumentAnnotations(
    val documentId: String,
    val title: String,
    val lastOpenedEpochMs: Long,
    val lastSlideIndex: Int = 0,
    val slides: Map<Int, List<InkStroke>> = emptyMap(),
    val imagesBySlide: Map<Int, List<UserImageOverlay>> = emptyMap(),
    /** Legacy list kept for backward compatibility */
    val insertedBlankSlidePositions: List<Int> = emptyList(),
    /** Inserted blank pages with their chosen template (lined/grid/dotted/blank) */
    val insertedBlankPages: List<InsertedBlankPage> = emptyList(),
    /** Original 0-based slide indices deleted by the user (for PPTX/PPT/PDF) */
    val deletedOriginalSlideIndices: List<Int> = emptyList(),
    /** Total page count when format == NOTE (standalone blank notebook) */
    val totalNotePages: Int = 1,
    /** Per-page templates for standalone NOTE notebooks */
    val notePageTemplates: Map<Int, PageTemplate> = emptyMap(),
    /** Portrait vs Landscape orientation for standalone NOTE notebooks */
    val noteOrientation: PageOrientation = PageOrientation.PORTRAIT,
    /** Per-document navigation mode: Paged (Next/Prev) vs Vertical Scroll */
    val pageScrollMode: PageScrollMode = PageScrollMode.PAGED,
    /** Persisted per-slide animation step progress (slideIndex -> completedStepCount) */
    val animationProgressBySlide: Map<Int, Int> = emptyMap(),
    /** Persisted per-document pen/highlighter/tape/eraser state */
    val toolState: DocumentToolState? = null
)

@Serializable
data class NoteFolder(
    val id: String,
    val name: String,
    val colorArgb: Int = 0xFF3B82F6.toInt(),
    val createdAtEpochMs: Long = 0L,
    /** Null means top-level root folder; non-null means nested subfolder */
    val parentFolderId: String? = null
)

@Serializable
data class RecentDocument(
    val documentId: String,
    val title: String,
    val uriString: String,
    val format: String,
    val slideCount: Int,
    val lastOpenedEpochMs: Long,
    val hasAnnotations: Boolean = false,
    val folderId: String? = null,
    /** Local PNG thumbnail of page 0 for Home screen cover preview */
    val thumbnailPath: String? = null,
    /** App-private imported copy of the document so it opens directly without WhatsApp / external URI permissions */
    val localFilePath: String? = null,
    /** Soft-delete flag: moved to Trash Bin before permanent deletion */
    val isTrashed: Boolean = false,
    val trashedAtEpochMs: Long? = null
)
