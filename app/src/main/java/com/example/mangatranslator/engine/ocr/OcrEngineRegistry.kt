package com.example.mangatranslator.engine.ocr

import com.example.mangatranslator.domain.model.OcrEngineType

/**
 * Resolves registered [OcrEngine] instances by [OcrEngineType].
 */
class OcrEngineRegistry(
    private val mangaOcrOnnxEngine: OcrEngine,
    private val paddleOcrEngine: OcrEngine
) {
    fun getEngine(type: OcrEngineType): OcrEngine {
        return when (type) {
            OcrEngineType.MANGA_OCR_ONNX -> mangaOcrOnnxEngine
            OcrEngineType.PADDLE_OCR -> paddleOcrEngine
        }
    }

    fun getAllEngines(): List<OcrEngine> = listOf(mangaOcrOnnxEngine, paddleOcrEngine)
}
