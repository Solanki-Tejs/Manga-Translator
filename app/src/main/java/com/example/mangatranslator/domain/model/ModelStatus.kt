package com.example.mangatranslator.domain.model

/**
 * Centralized installation and readiness states for OCR and offline translation models.
 */
enum class ModelStatus(
    val label: String,
    val isInstalled: Boolean
) {
    NOT_DOWNLOADED("Not Downloaded", isInstalled = false),
    DOWNLOADING("Downloading", isInstalled = false),
    DOWNLOADED("Downloaded", isInstalled = true),
    INITIALIZING("Initializing", isInstalled = true),
    READY("Ready", isInstalled = true),
    FAILED("Failed", isInstalled = false),
    UPDATE_AVAILABLE("Update Available", isInstalled = true)
}

/**
 * Identifiers for independently tracked on-device models.
 */
enum class ModelId(
    val displayName: String,
    val targetPhase: String
) {
    MANGA_OCR_ONNX("Manga OCR ONNX", "Phase 2"),
    PADDLE_OCR("PaddleOCR", "Phase 2"),
    ML_KIT_JAPANESE("Japanese ML Kit Language Model", "Phase 3"),
    ML_KIT_ENGLISH("English ML Kit Language Model", "Phase 3")
}

/**
 * Metadata, download progress, and verified availability state for a tracked model.
 * [verifiedSizeBytes] remains null until actual downloaded files pass SHA-256 verification.
 */
data class ModelInfo(
    val modelId: ModelId,
    val status: ModelStatus,
    val version: String? = null,
    val expectedDownloadBytes: Long? = null,
    val verifiedSizeBytes: Long? = null,
    val downloadedBytes: Long = 0L,
    val downloadProgress: Float? = null,
    val license: String? = null,
    val sourceLabel: String? = null,
    val downloadAvailable: Boolean = false,
    val deleteAvailable: Boolean = false,
    val statusNote: String = "",
    val errorMessage: String? = null
)
