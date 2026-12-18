package com.example.mangatranslator.engine.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Matrix
import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrOutput
import com.example.mangatranslator.domain.model.OcrProcessingStatus
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Real ONNX Runtime implementation of Japanese PaddleOCR (PP-OCRv4 DBNet detector + CTC recognizer).
 */
class PaddleOcrEngine(
    private val modelManager: AndroidModelManager,
    private val sessionManager: OrtSessionManager,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : OcrEngine {

    override val engineId: String = OcrEngineType.PADDLE_OCR.id
    override val displayName: String = OcrEngineType.PADDLE_OCR.displayName
    override val engineType: OcrEngineType = OcrEngineType.PADDLE_OCR

    private val inferenceMutex = Mutex()
    private val processingState = MutableStateFlow(OcrProcessingStatus.IDLE)
    override val processingStatus: StateFlow<OcrProcessingStatus> = processingState.asStateFlow()

    @Volatile
    private var ctcDecoder: PaddleCtcDecoder? = null

    override suspend fun initialize(): Result<Unit> = withContext(defaultDispatcher) {
        inferenceMutex.withLock {
            initializeInternal()
        }
    }

    /**
     * Runs only the DBNet text detection stage and returns pixel-space bounding boxes after
     * conservative geometric deduplication.
     */
    suspend fun detectTextRegions(image: Bitmap): Result<List<OcrBoundingBox>> =
        detectTextRegionsWithFilter(image).map { pre -> pre.keptBoxes.map { it.boundingBox } }

    /**
     * Runs DBNet text detection and Stage-1 geometric deduplication while preserving raw box
     * traceability for diagnostics and Stage-2 recognition-aware pruning.
     */
    suspend fun detectTextRegionsWithFilter(image: Bitmap): Result<PreRecognitionFilterResult> =
        withContext(defaultDispatcher) {
            inferenceMutex.withLock {
                try {
                    val initResult = initializeInternal()
                    if (initResult.isFailure) {
                        return@withLock Result.failure(initResult.exceptionOrNull()!!)
                    }

                    val dir = requireVerifiedModelDir()
                    val sessions = sessionManager.acquireSessions(
                        ModelId.PADDLE_OCR,
                        resolveModelFiles(dir)
                    ).getOrThrow()

                    val detSession = sessions.getValue(KEY_DET)
                    val readableSource = toReadableBitmap(image)
                    try {
                        val rawDetected = runDetection(readableSource, detSession)
                        Result.success(OcrDuplicateFilter.filterPreRecognition(rawDetected))
                    } finally {
                        if (readableSource !== image) {
                            readableSource.recycle()
                        }
                    }
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
        }

    override suspend fun recognize(image: Bitmap): Result<OcrOutput> = withContext(defaultDispatcher) {
        inferenceMutex.withLock {
            val startNs = System.nanoTime()
            val startMemKb = OcrBitmapUtils.currentUsedHeapKb()
            try {
                val initResult = initializeInternal()
                if (initResult.isFailure) {
                    processingState.value = OcrProcessingStatus.ERROR
                    return@withLock Result.failure(initResult.exceptionOrNull()!!)
                }

                processingState.value = OcrProcessingStatus.PROCESSING
                currentCoroutineContext().ensureActive()

                val dir = requireVerifiedModelDir()
                val sessions = sessionManager.acquireSessions(
                    ModelId.PADDLE_OCR,
                    resolveModelFiles(dir)
                ).getOrThrow()

                val detSession = sessions.getValue(KEY_DET)
                val recSession = sessions.getValue(KEY_REC)
                val decoder = ctcDecoder ?: error("PaddleOCR Japanese dictionary failed to load.")

                val (results, diagnostics) = runPipeline(
                    source = image,
                    detSession = detSession,
                    recSession = recSession,
                    decoder = decoder
                )

                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val memDeltaKb = (OcrBitmapUtils.currentUsedHeapKb() - startMemKb).coerceAtLeast(0L)

                processingState.value = OcrProcessingStatus.IDLE
                Result.success(
                    OcrOutput(
                        results = results,
                        processingTimeMs = elapsedMs,
                        engineType = OcrEngineType.PADDLE_OCR,
                        modelVersion = modelManager.getModelInfo(ModelId.PADDLE_OCR).version,
                        memoryDeltaKb = memDeltaKb,
                        deduplicationDiagnostics = diagnostics
                    )
                )
            } catch (t: Throwable) {
                processingState.value = OcrProcessingStatus.ERROR
                Result.failure(t)
            }
        }
    }

    override suspend fun release() {
        inferenceMutex.withLock {
            ctcDecoder = null
            sessionManager.release(ModelId.PADDLE_OCR)
            if (modelManager.getModelStatus(ModelId.PADDLE_OCR) == ModelStatus.READY) {
                modelManager.updateRuntimeStatus(ModelId.PADDLE_OCR, ModelStatus.DOWNLOADED)
            }
            processingState.value = OcrProcessingStatus.IDLE
        }
    }

    override fun getModelStatus(): ModelStatus = modelManager.getModelStatus(ModelId.PADDLE_OCR)

    override fun getModelInfo(): ModelInfo = modelManager.getModelInfo(ModelId.PADDLE_OCR)

    private suspend fun initializeInternal(): Result<Unit> {
        val dir = modelManager.getVerifiedModelDirectory(ModelId.PADDLE_OCR)
            ?: return Result.failure(
                IllegalStateException("PaddleOCR model is not downloaded. Please download it in Model Management.")
            )

        if (sessionManager.isLoaded(ModelId.PADDLE_OCR) && ctcDecoder != null) {
            return Result.success(Unit)
        }

        processingState.value = OcrProcessingStatus.INITIALIZING_MODEL
        modelManager.updateRuntimeStatus(ModelId.PADDLE_OCR, ModelStatus.INITIALIZING)

        return try {
            val sessionResult = sessionManager.acquireSessions(
                ModelId.PADDLE_OCR,
                resolveModelFiles(dir)
            )
            if (sessionResult.isFailure) {
                val err = sessionResult.exceptionOrNull()!!
                modelManager.updateRuntimeStatus(ModelId.PADDLE_OCR, ModelStatus.FAILED, err.message)
                processingState.value = OcrProcessingStatus.ERROR
                return Result.failure(err)
            }

            val recSession = sessionResult.getOrThrow().getValue(KEY_REC)
            val embeddedChars = recSession.metadata.customMetadata["character"]
            val loadedDecoder = if (!embeddedChars.isNullOrBlank()) {
                val lines = embeddedChars.lines().dropLastWhile { it.isEmpty() }
                PaddleCtcDecoder.fromDictionaryLines(lines, appendSpace = true)
            } else {
                PaddleCtcDecoder.fromDictionaryFile(File(dir, FILE_DICT))
            }

            ctcDecoder = loadedDecoder
            modelManager.updateRuntimeStatus(ModelId.PADDLE_OCR, ModelStatus.READY)
            processingState.value = OcrProcessingStatus.IDLE
            Result.success(Unit)
        } catch (t: Throwable) {
            modelManager.updateRuntimeStatus(ModelId.PADDLE_OCR, ModelStatus.FAILED, t.message)
            processingState.value = OcrProcessingStatus.ERROR
            Result.failure(t)
        }
    }

    private suspend fun runDetection(
        readableSource: Bitmap,
        detSession: OrtSession
    ): List<DetectedTextBox> {
        val env = sessionManager.environment
        val (detW, detH) = PaddleDetPostProcessor.computeResizeDimensions(
            srcWidth = readableSource.width,
            srcHeight = readableSource.height
        )
        val detBuffer = OcrBitmapUtils.toNormalizedRgbOrBgrBuffer(
            source = readableSource,
            targetWidth = detW,
            targetHeight = detH,
            paddedWidth = detW,
            bgrOrder = true
        )
        val detInputName = detSession.inputNames.firstOrNull() ?: "x"

        val probMap = OnnxTensor.createTensor(
            env,
            detBuffer,
            longArrayOf(1L, 3L, detH.toLong(), detW.toLong())
        ).use { inputTensor ->
            detSession.run(mapOf(detInputName to inputTensor)).use { output ->
                flattenDetOutput(output[0].value, detW, detH)
            }
        }

        currentCoroutineContext().ensureActive()
        return PaddleDetPostProcessor.extractBoxes(
            probMap = probMap,
            mapWidth = detW,
            mapHeight = detH,
            srcWidth = readableSource.width,
            srcHeight = readableSource.height
        )
    }

    private suspend fun runPipeline(
        source: Bitmap,
        detSession: OrtSession,
        recSession: OrtSession,
        decoder: PaddleCtcDecoder
    ): Pair<List<OcrResult>, com.example.mangatranslator.domain.model.OcrDeduplicationDiagnostics> {
        val readableSource = toReadableBitmap(source)
        try {
            val rawDetectedBoxes = runDetection(readableSource, detSession)
            if (rawDetectedBoxes.isEmpty()) {
                return emptyList<OcrResult>() to com.example.mangatranslator.domain.model.OcrDeduplicationDiagnostics(
                    rawDetectionCount = 0,
                    preFilteredCount = 0,
                    finalResultCount = 0
                )
            }

            val preResult = OcrDuplicateFilter.filterPreRecognition(rawDetectedBoxes)
            val recInputName = recSession.inputNames.firstOrNull() ?: "x"
            val rawRecognized = mutableListOf<OcrResult>()
            val resultOriginalIndices = mutableListOf<Int>()

            for ((keptIdx, detected) in preResult.keptBoxes.withIndex()) {
                currentCoroutineContext().ensureActive()
                val box = detected.boundingBox
                val aspectRatio = box.height / box.width.coerceAtLeast(1f)

                val bestResult = when {
                    aspectRatio >= AMBIGUOUS_ASPECT_HIGH -> {
                        recognizeBoxOrientation(
                            source = readableSource,
                            box = box,
                            rotateVertical = true,
                            orientation = OcrTextOrientation.VERTICAL,
                            recSession = recSession,
                            recInputName = recInputName,
                            decoder = decoder,
                            fallbackScore = detected.score
                        )
                    }
                    aspectRatio <= AMBIGUOUS_ASPECT_LOW -> {
                        recognizeBoxOrientation(
                            source = readableSource,
                            box = box,
                            rotateVertical = false,
                            orientation = OcrTextOrientation.HORIZONTAL,
                            recSession = recSession,
                            recInputName = recInputName,
                            decoder = decoder,
                            fallbackScore = detected.score
                        )
                    }
                    else -> {
                        // Ambiguous near-square 1-3 character box: evaluate both orientations and keep higher confidence.
                        val vertical = recognizeBoxOrientation(
                            source = readableSource,
                            box = box,
                            rotateVertical = true,
                            orientation = OcrTextOrientation.VERTICAL,
                            recSession = recSession,
                            recInputName = recInputName,
                            decoder = decoder,
                            fallbackScore = detected.score
                        )
                        val horizontal = recognizeBoxOrientation(
                            source = readableSource,
                            box = box,
                            rotateVertical = false,
                            orientation = OcrTextOrientation.HORIZONTAL,
                            recSession = recSession,
                            recInputName = recInputName,
                            decoder = decoder,
                            fallbackScore = detected.score
                        )
                        pickHigherConfidence(vertical, horizontal)
                    }
                }

                if (bestResult != null && bestResult.text.isNotBlank()) {
                    rawRecognized += bestResult
                    resultOriginalIndices += preResult.keptOriginalIndices.getOrElse(keptIdx) { keptIdx }
                }
            }

            val postResult = OcrDuplicateFilter.filterPostRecognition(
                results = rawRecognized,
                originalIndices = resultOriginalIndices
            )
            val diagnostics = OcrDuplicateFilter.buildDiagnostics(
                rawCount = rawDetectedBoxes.size,
                preResult = preResult,
                postResult = postResult
            )
            return postResult.keptResults to diagnostics
        } finally {
            if (readableSource !== source) {
                readableSource.recycle()
            }
        }
    }

    private fun recognizeBoxOrientation(
        source: Bitmap,
        box: OcrBoundingBox,
        rotateVertical: Boolean,
        orientation: OcrTextOrientation,
        recSession: OrtSession,
        recInputName: String,
        decoder: PaddleCtcDecoder,
        fallbackScore: Float
    ): OcrResult? {
        val crop = cropRegion(source, box, rotateVertical = rotateVertical) ?: return null
        return try {
            val ratio = crop.width.toFloat() / crop.height.toFloat().coerceAtLeast(1f)
            val resizedW = ceil(REC_IMAGE_HEIGHT * ratio).toInt().coerceIn(1, REC_MAX_WIDTH)
            val paddedW = maxOf(REC_MIN_WIDTH, resizedW)
            val recBuffer = OcrBitmapUtils.toNormalizedRgbOrBgrBuffer(
                source = crop,
                targetWidth = resizedW,
                targetHeight = REC_IMAGE_HEIGHT,
                paddedWidth = paddedW,
                bgrOrder = true
            )

            val timesteps = OnnxTensor.createTensor(
                sessionManager.environment,
                recBuffer,
                longArrayOf(1L, 3L, REC_IMAGE_HEIGHT.toLong(), paddedW.toLong())
            ).use { recTensor ->
                recSession.run(mapOf(recInputName to recTensor)).use { recOut ->
                    extractRecTimesteps(recOut[0].value)
                }
            }

            val decoded = decoder.decode(timesteps)
            if (decoded.text.isBlank()) {
                null
            } else {
                OcrResult(
                    text = decoded.text,
                    boundingBox = box,
                    orientation = orientation,
                    confidence = decoded.confidence ?: fallbackScore
                )
            }
        } finally {
            crop.recycle()
        }
    }

    private fun pickHigherConfidence(a: OcrResult?, b: OcrResult?): OcrResult? {
        if (a == null) return b
        if (b == null) return a
        return if ((a.confidence ?: 0f) >= (b.confidence ?: 0f)) a else b
    }

    private fun cropRegion(
        source: Bitmap,
        box: OcrBoundingBox,
        rotateVertical: Boolean
    ): Bitmap? {
        val left = (box.left.roundToInt() - CROP_PADDING_PX).coerceIn(0, source.width - 1)
        val top = (box.top.roundToInt() - CROP_PADDING_PX).coerceIn(0, source.height - 1)
        val right = (box.right.roundToInt() + CROP_PADDING_PX).coerceIn(left + 1, source.width)
        val bottom = (box.bottom.roundToInt() + CROP_PADDING_PX).coerceIn(top + 1, source.height)
        val w = right - left
        val h = bottom - top
        if (w <= 1 || h <= 1) return null

        val cropped = Bitmap.createBitmap(source, left, top, w, h)
        if (!rotateVertical) return cropped

        val matrix = Matrix().apply { postRotate(-90f) }
        return try {
            Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
        } finally {
            cropped.recycle()
        }
    }

    private fun toReadableBitmap(source: Bitmap): Bitmap {
        return if (source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            source
        }
    }

    private fun flattenDetOutput(raw: Any?, width: Int, height: Int): FloatArray {
        @Suppress("UNCHECKED_CAST")
        val batch = raw as? Array<Array<Array<FloatArray>>>
            ?: error("Unexpected PaddleOCR det output type: ${raw?.javaClass?.simpleName}")
        val map2d = batch[0][0]
        val out = FloatArray(width * height)
        val rows = minOf(height, map2d.size)
        for (y in 0 until rows) {
            val srcRow = map2d[y]
            val cols = minOf(width, srcRow.size)
            System.arraycopy(srcRow, 0, out, y * width, cols)
        }
        return out
    }

    private fun extractRecTimesteps(raw: Any?): Array<FloatArray> {
        @Suppress("UNCHECKED_CAST")
        val batch = raw as? Array<Array<FloatArray>>
            ?: error("Unexpected PaddleOCR rec output type: ${raw?.javaClass?.simpleName}")
        return batch[0]
    }

    private fun requireVerifiedModelDir(): File {
        return modelManager.getVerifiedModelDirectory(ModelId.PADDLE_OCR)
            ?: throw IllegalStateException("PaddleOCR model is not downloaded.")
    }

    private fun resolveModelFiles(dir: File): Map<String, File> {
        return mapOf(
            KEY_DET to File(dir, FILE_DET),
            KEY_REC to File(dir, FILE_REC)
        )
    }

    companion object {
        private const val KEY_DET = "det"
        private const val KEY_REC = "rec"

        private const val FILE_DET = "ch_PP-OCRv4_det_mobile.onnx"
        private const val FILE_REC = "japan_PP-OCRv4_rec_mobile.onnx"
        private const val FILE_DICT = "japan_dict.txt"

        private const val REC_IMAGE_HEIGHT = 48
        private const val REC_MIN_WIDTH = 320
        private const val REC_MAX_WIDTH = 1600
        private const val CROP_PADDING_PX = 4
        private const val AMBIGUOUS_ASPECT_LOW = 0.85f
        private const val AMBIGUOUS_ASPECT_HIGH = 1.35f
    }
}
