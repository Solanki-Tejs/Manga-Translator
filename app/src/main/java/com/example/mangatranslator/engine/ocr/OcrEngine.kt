package com.example.mangatranslator.engine.ocr

import android.graphics.Bitmap
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrOutput
import com.example.mangatranslator.domain.model.OcrProcessingStatus
import kotlinx.coroutines.flow.StateFlow

/**
 * Common abstraction for Japanese manga OCR engines.
 * Implementations operate directly on the provided [Bitmap] without unnecessary copies
 * and support cooperative coroutine cancellation.
 */
interface OcrEngine {
    val engineId: String
    val displayName: String
    val engineType: OcrEngineType
    val processingStatus: StateFlow<OcrProcessingStatus>

    suspend fun initialize(): Result<Unit>

    suspend fun recognize(
        image: Bitmap
    ): Result<OcrOutput>

    suspend fun release()

    fun getModelStatus(): ModelStatus

    fun getModelInfo(): ModelInfo
}
