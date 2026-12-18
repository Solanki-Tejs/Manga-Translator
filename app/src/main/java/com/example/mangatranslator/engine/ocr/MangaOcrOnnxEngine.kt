package com.example.mangatranslator.engine.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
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
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.ln

/**
 * Real ONNX Runtime implementation of Manga OCR (ViT encoder + cached BERT autoregressive decoder).
 *
 * Scope note: Manga OCR recognizes a single cropped manga text block/bubble; it does not perform
 * page-level text detection and therefore emits [OcrResult.boundingBox] = null.
 */
class MangaOcrOnnxEngine(
    private val modelManager: AndroidModelManager,
    private val sessionManager: OrtSessionManager,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : OcrEngine {

    override val engineId: String = OcrEngineType.MANGA_OCR_ONNX.id
    override val displayName: String = OcrEngineType.MANGA_OCR_ONNX.displayName
    override val engineType: OcrEngineType = OcrEngineType.MANGA_OCR_ONNX

    private val inferenceMutex = Mutex()
    private val processingState = MutableStateFlow(OcrProcessingStatus.IDLE)
    override val processingStatus: StateFlow<OcrProcessingStatus> = processingState.asStateFlow()

    @Volatile
    private var tokenizer: MangaOcrTokenizer? = null

    override suspend fun initialize(): Result<Unit> = withContext(defaultDispatcher) {
        inferenceMutex.withLock {
            initializeInternal()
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

                val sessions = sessionManager.acquireSessions(
                    ModelId.MANGA_OCR_ONNX,
                    resolveModelFiles(requireVerifiedModelDir())
                ).getOrThrow()

                val encoder = sessions.getValue(KEY_ENCODER)
                val crossKvSession = sessions.getValue(KEY_CROSS_KV)
                val decoderStep = sessions.getValue(KEY_DECODER)
                val activeTokenizer = tokenizer
                    ?: error("Manga OCR tokenizer failed to load.")

                val (decodedText, confidence) = runInferencePipeline(
                    image = image,
                    encoder = encoder,
                    crossKvSession = crossKvSession,
                    decoderStep = decoderStep,
                    tokenizer = activeTokenizer
                )

                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val memDeltaKb = (OcrBitmapUtils.currentUsedHeapKb() - startMemKb).coerceAtLeast(0L)
                val orientation = if (image.height > image.width * 1.2f) {
                    OcrTextOrientation.VERTICAL
                } else {
                    OcrTextOrientation.HORIZONTAL
                }

                val results = if (decodedText.isBlank()) {
                    emptyList()
                } else {
                    listOf(
                        OcrResult(
                            text = decodedText,
                            boundingBox = null,
                            orientation = orientation,
                            confidence = confidence
                        )
                    )
                }

                processingState.value = OcrProcessingStatus.IDLE
                Result.success(
                    OcrOutput(
                        results = results,
                        processingTimeMs = elapsedMs,
                        engineType = OcrEngineType.MANGA_OCR_ONNX,
                        modelVersion = modelManager.getModelInfo(ModelId.MANGA_OCR_ONNX).version,
                        memoryDeltaKb = memDeltaKb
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
            tokenizer = null
            sessionManager.release(ModelId.MANGA_OCR_ONNX)
            if (modelManager.getModelStatus(ModelId.MANGA_OCR_ONNX) == ModelStatus.READY) {
                modelManager.updateRuntimeStatus(ModelId.MANGA_OCR_ONNX, ModelStatus.DOWNLOADED)
            }
            processingState.value = OcrProcessingStatus.IDLE
        }
    }

    override fun getModelStatus(): ModelStatus = modelManager.getModelStatus(ModelId.MANGA_OCR_ONNX)

    override fun getModelInfo(): ModelInfo = modelManager.getModelInfo(ModelId.MANGA_OCR_ONNX)

    private suspend fun initializeInternal(): Result<Unit> {
        val dir = modelManager.getVerifiedModelDirectory(ModelId.MANGA_OCR_ONNX)
            ?: return Result.failure(
                IllegalStateException("Manga OCR ONNX model is not downloaded. Please download it in Model Management.")
            )

        if (sessionManager.isLoaded(ModelId.MANGA_OCR_ONNX) && tokenizer != null) {
            return Result.success(Unit)
        }

        processingState.value = OcrProcessingStatus.INITIALIZING_MODEL
        modelManager.updateRuntimeStatus(ModelId.MANGA_OCR_ONNX, ModelStatus.INITIALIZING)

        return try {
            val vocabFile = File(dir, FILE_VOCAB)
            val loadedTokenizer = MangaOcrTokenizer.fromVocabFile(vocabFile)
            val sessionResult = sessionManager.acquireSessions(
                ModelId.MANGA_OCR_ONNX,
                resolveModelFiles(dir)
            )
            if (sessionResult.isFailure) {
                val err = sessionResult.exceptionOrNull()!!
                modelManager.updateRuntimeStatus(ModelId.MANGA_OCR_ONNX, ModelStatus.FAILED, err.message)
                processingState.value = OcrProcessingStatus.ERROR
                Result.failure(err)
            } else {
                tokenizer = loadedTokenizer
                modelManager.updateRuntimeStatus(ModelId.MANGA_OCR_ONNX, ModelStatus.READY)
                processingState.value = OcrProcessingStatus.IDLE
                Result.success(Unit)
            }
        } catch (t: Throwable) {
            modelManager.updateRuntimeStatus(ModelId.MANGA_OCR_ONNX, ModelStatus.FAILED, t.message)
            processingState.value = OcrProcessingStatus.ERROR
            Result.failure(t)
        }
    }

    private suspend fun runInferencePipeline(
        image: Bitmap,
        encoder: OrtSession,
        crossKvSession: OrtSession,
        decoderStep: OrtSession,
        tokenizer: MangaOcrTokenizer
    ): Pair<String, Float?> {
        val env = sessionManager.environment
        val pixelBuffer = MangaOcrPreprocessor.toNormalizedFloatBuffer(image)
        val encoderInputName = encoder.inputNames.firstOrNull() ?: "pixel_values"

        var crossKvTensor: OnnxTensor? = null
        var selfKvTensor: OnnxTensor? = null

        try {
            val encoderHiddenArray = OnnxTensor.createTensor(
                env,
                pixelBuffer,
                longArrayOf(1L, 3L, 224L, 224L)
            ).use { pixelTensor ->
                encoder.run(mapOf(encoderInputName to pixelTensor)).use { encOut ->
                    @Suppress("UNCHECKED_CAST")
                    encOut[0].value as Array<Array<FloatArray>>
                }
            }

            currentCoroutineContext().ensureActive()

            val crossInputName = crossKvSession.inputNames.firstOrNull() ?: "encoder_hidden_states"
            val crossKvArray = OnnxTensor.createTensor(env, encoderHiddenArray).use { hiddenTensor ->
                crossKvSession.run(mapOf(crossInputName to hiddenTensor)).use { crossOut ->
                    crossOut[0].value
                }
            }
            crossKvTensor = OnnxTensor.createTensor(env, crossKvArray)

            // Initialize empty self_kv: [1, 2, 2, 12, 0, 64]
            selfKvTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.allocate(0),
                longArrayOf(1L, 2L, 2L, 12L, 0L, 64L)
            )

            val generatedIds = mutableListOf(MangaOcrTokenizer.CLS_TOKEN_ID)
            var logProbSum = 0.0
            var tokenCount = 0

            val decInputNames = decoderStep.inputNames
            val inputIdsName = decInputNames.firstOrNull { it.contains("input") } ?: "input_ids"
            val selfKvName = decInputNames.firstOrNull { it.contains("self") } ?: "self_kv"
            val crossKvName = decInputNames.firstOrNull { it.contains("cross") } ?: "cross_kv"

            for (step in 0 until MAX_SEQUENCE_LENGTH) {
                currentCoroutineContext().ensureActive()
                val currentTokenId = generatedIds.last().toLong()

                var nextPresentSelfKv: Any? = null
                val currentSelfKv = selfKvTensor ?: error("Missing self_kv tensor.")
                val logits = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(currentTokenId)),
                    longArrayOf(1L, 1L)
                ).use { idTensor ->
                    val inputs = mapOf(
                        inputIdsName to idTensor,
                        selfKvName to currentSelfKv,
                        crossKvName to crossKvTensor
                    )
                    decoderStep.run(inputs).use { decOut ->
                        val rawLogits = decOut[0].value
                        val stepLogits = extractLogitsRow(rawLogits)
                        nextPresentSelfKv = decOut[1].value
                        stepLogits
                    }
                }

                val nextSelfKvTensor = OnnxTensor.createTensor(env, nextPresentSelfKv)
                selfKvTensor?.close()
                selfKvTensor = nextSelfKvTensor

                val forbidden = bannedThreeGramTokens(generatedIds)
                val (nextToken, prob) = selectNextToken(logits, forbidden)
                if (nextToken == MangaOcrTokenizer.SEP_TOKEN_ID) {
                    break
                }

                generatedIds += nextToken
                if (prob > 0.0) {
                    logProbSum += ln(prob)
                    tokenCount++
                }
            }

            val text = tokenizer.decode(generatedIds)
            val confidence = if (tokenCount > 0) {
                exp(logProbSum / tokenCount).toFloat().coerceIn(0f, 1f)
            } else {
                null
            }
            return text to confidence
        } finally {
            runCatching { selfKvTensor?.close() }
            runCatching { crossKvTensor?.close() }
        }
    }

    private fun extractLogitsRow(raw: Any?): FloatArray {
        return when (raw) {
            is Array<*> -> {
                val first = raw.firstOrNull()
                when (first) {
                    is FloatArray -> first
                    is Array<*> -> first.firstOrNull() as? FloatArray
                        ?: error("Unexpected nested logits shape.")
                    else -> error("Unexpected decoder logits output type.")
                }
            }
            is FloatArray -> raw
            else -> error("Unexpected decoder logits output type: ${raw?.javaClass?.simpleName}")
        }
    }

    private fun selectNextToken(logits: FloatArray, forbidden: Set<Int>): Pair<Int, Double> {
        var bestIdx = MangaOcrTokenizer.SEP_TOKEN_ID
        var bestVal = Float.NEGATIVE_INFINITY
        var maxLogit = Float.NEGATIVE_INFINITY

        for (i in logits.indices) {
            val v = logits[i]
            if (v > maxLogit) maxLogit = v
            if (i == MangaOcrTokenizer.PAD_TOKEN_ID || i in forbidden) continue
            if (v > bestVal) {
                bestVal = v
                bestIdx = i
            }
        }

        var sumExp = 0.0
        for (v in logits) {
            sumExp += exp((v - maxLogit).toDouble())
        }
        val prob = if (sumExp > 0.0) exp((bestVal - maxLogit).toDouble()) / sumExp else 0.0
        return bestIdx to prob
    }

    private fun bannedThreeGramTokens(generatedIds: List<Int>): Set<Int> {
        if (generatedIds.size < 3) return emptySet()
        val prefixA = generatedIds[generatedIds.size - 2]
        val prefixB = generatedIds[generatedIds.size - 1]
        val banned = mutableSetOf<Int>()
        for (i in 0..generatedIds.size - 3) {
            if (generatedIds[i] == prefixA && generatedIds[i + 1] == prefixB) {
                banned += generatedIds[i + 2]
            }
        }
        return banned
    }

    private fun requireVerifiedModelDir(): File {
        return modelManager.getVerifiedModelDirectory(ModelId.MANGA_OCR_ONNX)
            ?: throw IllegalStateException("Manga OCR ONNX model is not downloaded.")
    }

    private fun resolveModelFiles(dir: File): Map<String, File> {
        return mapOf(
            KEY_ENCODER to File(dir, FILE_ENCODER),
            KEY_CROSS_KV to File(dir, FILE_CROSS_KV),
            KEY_DECODER to File(dir, FILE_DECODER)
        )
    }

    companion object {
        private const val KEY_ENCODER = "encoder"
        private const val KEY_CROSS_KV = "cross_kv"
        private const val KEY_DECODER = "decoder"

        private const val FILE_ENCODER = "encoder_model_int8.onnx"
        private const val FILE_CROSS_KV = "cross_kv_int8.onnx"
        private const val FILE_DECODER = "decoder_step_int8.onnx"
        private const val FILE_VOCAB = "vocab.txt"

        private const val MAX_SEQUENCE_LENGTH = 300
    }
}
