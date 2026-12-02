package com.slidenotes.app.model

import kotlinx.serialization.Serializable

@Serializable
enum class DrawingTool {
    PEN,
    FOUNTAIN_PEN,
    HIGHLIGHTER,
    ERASER,
    LASER
}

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
    val points: List<InkPoint>
)

@Serializable
data class SlideAnnotations(
    val slideIndex: Int,
    val strokes: List<InkStroke> = emptyList()
)

@Serializable
data class DocumentAnnotations(
    val documentId: String,
    val title: String,
    val lastOpenedEpochMs: Long,
    val lastSlideIndex: Int = 0,
    val slides: Map<Int, List<InkStroke>> = emptyMap()
)

@Serializable
data class RecentDocument(
    val documentId: String,
    val title: String,
    val uriString: String,
    val format: String,
    val slideCount: Int,
    val lastOpenedEpochMs: Long,
    val hasAnnotations: Boolean = false
)
