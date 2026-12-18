package com.example.mangatranslator.domain.model

/**
 * Supported OCR engine implementations.
 */
enum class OcrEngineType(
    val id: String,
    val displayName: String,
    val description: String,
    val modelId: ModelId
) {
    MANGA_OCR_ONNX(
        id = "manga_ocr_onnx",
        displayName = "Manga OCR ONNX",
        description = "Japanese manga-specific OCR engine designed for vertical and horizontal manga text.",
        modelId = ModelId.MANGA_OCR_ONNX
    ),
    PADDLE_OCR(
        id = "paddle_ocr",
        displayName = "PaddleOCR",
        description = "General-purpose OCR engine with Japanese detection and recognition support.",
        modelId = ModelId.PADDLE_OCR
    );

    companion object {
        fun fromId(id: String?): OcrEngineType {
            return entries.firstOrNull { it.id == id } ?: MANGA_OCR_ONNX
        }
    }
}

/**
 * Orientation detected or assumed for a Japanese manga text block.
 */
enum class OcrTextOrientation {
    VERTICAL,
    HORIZONTAL,
    UNKNOWN
}

/**
 * Pixel-space bounding box for a recognized text region.
 */
data class OcrBoundingBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

/**
 * Single text recognition output returned by an [com.example.mangatranslator.engine.ocr.OcrEngine].
 * [boundingBox] and [confidence] are null when not produced by the underlying model.
 */
data class OcrResult(
    val text: String,
    val boundingBox: OcrBoundingBox? = null,
    val orientation: OcrTextOrientation = OcrTextOrientation.UNKNOWN,
    val confidence: Float? = null
)

/**
 * Live execution state of an OCR engine.
 */
enum class OcrProcessingStatus(val label: String) {
    IDLE("Idle"),
    INITIALIZING_MODEL("Loading Model"),
    PROCESSING("Recognizing Text"),
    ERROR("Error")
}

/**
 * Reason recorded when a redundant or overlapping candidate box is suppressed during OCR deduplication.
 */
enum class DuplicateRemovalReason(val label: String) {
    EXACT_OR_SHIFTED_DUPLICATE("Exact or Shifted Duplicate"),
    NESTED_REDUNDANT_FRAGMENT("Nested Redundant Fragment"),
    PARTIAL_SAME_TEXT_DUPLICATE("Partial Same-Text Duplicate"),
    RECOGNITION_CONFIRMED_SUBSET("Recognition-Confirmed Subset"),
    OVERSIZED_SPANNING_CONTAINER("Oversized Multi-Column Container")
}

/**
 * Debug record describing one candidate bounding box suppressed during deduplication while
 * preserving raw detector traceability.
 */
data class RemovedDuplicateRecord(
    val originalIndex: Int,
    val boundingBox: OcrBoundingBox,
    val recognizedText: String? = null,
    val reason: DuplicateRemovalReason,
    val retainedIndex: Int,
    val retainedBoundingBox: OcrBoundingBox,
    val retainedText: String? = null
)

/**
 * Summary diagnostics emitted by OCR engines after pre- and post-recognition duplicate filtering.
 */
data class OcrDeduplicationDiagnostics(
    val rawDetectionCount: Int,
    val preFilteredCount: Int,
    val finalResultCount: Int,
    val removedDuplicates: List<RemovedDuplicateRecord> = emptyList(),
    val preservedOverlappingPairs: Int = 0
)

/**
 * Complete result from an [com.example.mangatranslator.engine.ocr.OcrEngine.recognize] invocation.
 */
data class OcrOutput(
    val results: List<OcrResult>,
    val processingTimeMs: Long,
    val engineType: OcrEngineType,
    val modelVersion: String?,
    val memoryDeltaKb: Long? = null,
    val deduplicationDiagnostics: OcrDeduplicationDiagnostics? = null
)
