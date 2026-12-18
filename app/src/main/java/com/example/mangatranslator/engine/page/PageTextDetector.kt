package com.example.mangatranslator.engine.page

import android.graphics.Bitmap
import com.example.mangatranslator.domain.model.DetectedOcrRegion
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.engine.ocr.MangaOcrOnnxEngine
import com.example.mangatranslator.engine.ocr.OcrBitmapUtils
import com.example.mangatranslator.engine.ocr.OcrDuplicateFilter
import com.example.mangatranslator.engine.ocr.OcrEngineRegistry
import com.example.mangatranslator.engine.ocr.PaddleOcrEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.max
import kotlin.math.min

data class TextDetectionStageResult(
    val regions: List<DetectedOcrRegion>,
    val detectionMs: Long,
    val recognitionMs: Long
)

/**
 * Reuses existing Phase 2 OCR engines without duplicating detection models:
 * - PaddleOCR: runs existing DBNet detector + CTC recognizer cleanly.
 * - Manga OCR: reuses PaddleOCR DBNet boxes and recognizes each padded crop individually,
 *   keeping ONNX sessions loaded across crops and recycling every temporary crop [Bitmap].
 */
class PageTextDetector(
    private val ocrEngineRegistry: OcrEngineRegistry
) {

    suspend fun detectAndRecognize(
        sourceBitmap: Bitmap,
        ocrEngineType: OcrEngineType
    ): Result<TextDetectionStageResult> {
        return try {
            when (ocrEngineType) {
                OcrEngineType.PADDLE_OCR -> runPaddlePageOcr(sourceBitmap)
                OcrEngineType.MANGA_OCR_ONNX -> runMangaOcrOverDetectedRegions(sourceBitmap)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun runPaddlePageOcr(sourceBitmap: Bitmap): Result<TextDetectionStageResult> {
        val paddle = ocrEngineRegistry.getEngine(OcrEngineType.PADDLE_OCR) as PaddleOcrEngine
        val startNs = System.nanoTime()
        val output = paddle.recognize(sourceBitmap).getOrElse { return Result.failure(it) }
        val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

        val candidates = output.results.mapIndexedNotNull { idx, item ->
            val box = item.boundingBox ?: return@mapIndexedNotNull null
            val cleanText = item.text.trim()
            if (cleanText.isEmpty()) return@mapIndexedNotNull null
            DetectedOcrRegion(
                regionId = "reg_${idx + 1}",
                text = cleanText,
                boundingBox = box,
                orientation = item.orientation,
                ocrConfidence = item.confidence,
                classification = TextClassificationHeuristics.classify(
                    text = cleanText,
                    boundingBox = box,
                    orientation = item.orientation,
                    pageWidth = sourceBitmap.width,
                    pageHeight = sourceBitmap.height
                )
            )
        }

        val deduplicated = deduplicateOverlappingRegions(candidates)
        return Result.success(
            TextDetectionStageResult(
                regions = deduplicated,
                detectionMs = totalMs / 2L,
                recognitionMs = totalMs - (totalMs / 2L)
            )
        )
    }

    private suspend fun runMangaOcrOverDetectedRegions(
        sourceBitmap: Bitmap
    ): Result<TextDetectionStageResult> {
        val paddle = ocrEngineRegistry.getEngine(OcrEngineType.PADDLE_OCR) as PaddleOcrEngine
        val mangaOcr = ocrEngineRegistry.getEngine(OcrEngineType.MANGA_OCR_ONNX) as MangaOcrOnnxEngine

        val detStartNs = System.nanoTime()
        val dedupBoxes = paddle.detectTextRegions(sourceBitmap).getOrElse { return Result.failure(it) }
        val detMs = ((System.nanoTime() - detStartNs) / 1_000_000L).coerceAtLeast(1L)

        val recStartNs = System.nanoTime()
        val regions = mutableListOf<DetectedOcrRegion>()

        for (box in dedupBoxes) {
            currentCoroutineContext().ensureActive()
            val cropBox = OcrBitmapUtils.padCropBox(box, sourceBitmap.width, sourceBitmap.height)
            val crop = OcrBitmapUtils.createCropBitmap(sourceBitmap, cropBox)
            try {
                val recOutput = mangaOcr.recognize(crop).getOrElse { err ->
                    if (err is CancellationException) throw err
                    return Result.failure(err)
                }
                val first = recOutput.results.firstOrNull()
                val text = first?.text?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    val orientation = if (box.height >= box.width * 1.15f) {
                        OcrTextOrientation.VERTICAL
                    } else {
                        OcrTextOrientation.HORIZONTAL
                    }
                    regions += DetectedOcrRegion(
                        regionId = "reg_${regions.size + 1}",
                        text = text,
                        boundingBox = box,
                        orientation = orientation,
                        ocrConfidence = first?.confidence,
                        classification = TextClassificationHeuristics.classify(
                            text = text,
                            boundingBox = box,
                            orientation = orientation,
                            pageWidth = sourceBitmap.width,
                            pageHeight = sourceBitmap.height
                        )
                    )
                }
            } finally {
                if (crop !== sourceBitmap && !crop.isRecycled) {
                    crop.recycle()
                }
            }
        }

        val postFiltered = deduplicateOverlappingRegions(regions)
        val recMs = ((System.nanoTime() - recStartNs) / 1_000_000L).coerceAtLeast(1L)
        return Result.success(
            TextDetectionStageResult(
                regions = postFiltered,
                detectionMs = detMs,
                recognitionMs = recMs
            )
        )
    }

    companion object {
        fun computeIoU(a: OcrBoundingBox, b: OcrBoundingBox): Float {
            val interLeft = max(a.left, b.left)
            val interTop = max(a.top, b.top)
            val interRight = min(a.right, b.right)
            val interBottom = min(a.bottom, b.bottom)
            val interW = (interRight - interLeft).coerceAtLeast(0f)
            val interH = (interBottom - interTop).coerceAtLeast(0f)
            val interArea = interW * interH
            if (interArea <= 0f) return 0f
            val areaA = a.width * a.height
            val areaB = b.width * b.height
            val union = (areaA + areaB - interArea).coerceAtLeast(1e-5f)
            return interArea / union
        }

        fun deduplicateBoxes(boxes: List<OcrBoundingBox>): List<OcrBoundingBox> {
            return OcrDuplicateFilter.deduplicateRawBoxes(boxes)
        }

        fun deduplicateOverlappingRegions(regions: List<DetectedOcrRegion>): List<DetectedOcrRegion> {
            return OcrDuplicateFilter.filterDetectedRegions(regions)
                .mapIndexed { idx, r -> r.copy(regionId = "reg_${idx + 1}") }
        }
    }
}
