package com.jintse.smarthomework.model

import kotlinx.serialization.Serializable

/**
 * A single point along an S Pen stroke, stored in normalized page coordinates [0f, 1f]
 * so strokes stay aligned with the textbook page across different screen sizes and zoom levels.
 */
@Serializable
data class StrokePoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 1.0f,
)

/**
 * A single handwriting stroke drawn by S Pen (or stylus).
 */
@Serializable
data class InkStroke(
    val id: String,
    val colorArgb: Long,
    val widthRatio: Float,
    val points: List<StrokePoint>,
)

/**
 * All strokes belonging to a single textbook page.
 */
@Serializable
data class PageStrokes(
    val pageId: String,
    val updatedAt: Long = 0L,
    val strokes: List<InkStroke> = emptyList(),
)

/**
 * Metadata for one scanned page inside a book.
 */
@Serializable
data class BookPage(
    val id: String,
    val index: Int,
    val imageFileName: String,
    val strokesFileName: String,
    val updatedAt: Long = 0L,
    val conflict: Boolean = false,
)

/**
 * A textbook or workbook composed of scanned pages and S Pen annotations.
 */
@Serializable
data class Book(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pages: List<BookPage> = emptyList(),
    val category: String = "",
)

/**
 * Simple pen color presets designed for textbook exercises & corrections (no complex palette).
 */
enum class PenColor(val label: String, val argb: Long) {
    BLACK("黑筆", 0xFF1A1A1A),
    BLUE("藍筆", 0xFF1565C0),
    RED("紅筆", 0xFFD32F2F),
    GREEN("綠筆", 0xFF2E7D32),
}

/**
 * Simple pen thickness presets relative to page width.
 */
enum class PenThickness(val label: String, val widthRatio: Float, val previewDp: Float) {
    FINE("細", 0.0022f, 3f),
    MEDIUM("中", 0.0042f, 5.5f),
    THICK("粗", 0.0075f, 9f),
}

/**
 * Active writing tool in the reader/writer screen.
 */
enum class WritingTool {
    PEN,
    ERASER,
}
