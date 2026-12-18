package com.example.mangatranslator.feature.ocrtesting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrBoundingBox
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.OcrOutput
import com.example.mangatranslator.domain.model.OcrProcessingStatus
import com.example.mangatranslator.domain.model.OcrResult
import com.example.mangatranslator.domain.model.OcrTextOrientation
import com.example.mangatranslator.domain.model.PageAnalysisResult
import com.example.mangatranslator.domain.model.TextClassification
import com.example.mangatranslator.domain.model.TranslationBatchOutput
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import com.example.mangatranslator.domain.repository.SettingsRepository
import com.example.mangatranslator.domain.repository.TranslationRepository
import com.example.mangatranslator.engine.ocr.OcrBitmapUtils
import com.example.mangatranslator.engine.ocr.OcrDuplicateFilter
import com.example.mangatranslator.engine.ocr.OcrEngine
import com.example.mangatranslator.engine.ocr.OcrEngineRegistry
import com.example.mangatranslator.engine.ocr.PaddleOcrEngine
import com.example.mangatranslator.engine.ocr.PreRecognitionFilterResult
import com.example.mangatranslator.engine.page.MangaPageProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class OcrTestMode(val label: String) {
    MANGA_OCR("Manga OCR"),
    PADDLE_OCR("PaddleOCR"),
    COMPARE_BOTH("Compare Both")
}

enum class MangaOcrRegionMode(val label: String) {
    AUTO_DETECT_REGIONS("Auto Regions"),
    MANUAL_CROP("Manual Crop"),
    FULL_IMAGE("Full Image")
}

enum class TranslationInputSource(val label: String) {
    LATEST_OCR("From OCR Results"),
    MANUAL_TEXT("Manual Japanese Text")
}

enum class TestingWorkspaceTab(val label: String) {
    QUICK_TEST("Quick OCR & Translation"),
    PAGE_ANALYSIS("Page Understanding")
}

enum class TranslationTestMode(val label: String) {
    ML_KIT("ML Kit Offline"),
    GEMINI("Gemini Online"),
    COMPARE_BOTH("Compare Both")
}

data class TranslationRunReport(
    val engineType: TranslationEngineType,
    val output: TranslationBatchOutput? = null,
    val errorMessage: String? = null
)

data class NormalizedRect(
    val left: Float = 0.15f,
    val top: Float = 0.15f,
    val right: Float = 0.85f,
    val bottom: Float = 0.85f
) {
    fun normalized(): NormalizedRect {
        val rawLeft = min(left, right).coerceIn(0f, 1f - MIN_EXTENT)
        val rawTop = min(top, bottom).coerceIn(0f, 1f - MIN_EXTENT)
        val rawRight = max(left, right).coerceIn(rawLeft + MIN_EXTENT, 1f)
        val rawBottom = max(top, bottom).coerceIn(rawTop + MIN_EXTENT, 1f)
        return NormalizedRect(
            left = rawLeft,
            top = rawTop,
            right = rawRight,
            bottom = rawBottom
        )
    }

    companion object {
        const val MIN_EXTENT = 0.05f
    }
}

data class EngineRunReport(
    val engineType: OcrEngineType,
    val output: OcrOutput? = null,
    val errorMessage: String? = null,
    val note: String? = null
)

data class OcrTestingUiState(
    val activeTab: TestingWorkspaceTab = TestingWorkspaceTab.QUICK_TEST,
    val selectedMode: OcrTestMode = OcrTestMode.MANGA_OCR,
    val regionMode: MangaOcrRegionMode = MangaOcrRegionMode.AUTO_DETECT_REGIONS,
    val manualCropRect: NormalizedRect = NormalizedRect(),
    val previewBitmap: Bitmap? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val isRunning: Boolean = false,
    val processingStatus: OcrProcessingStatus = OcrProcessingStatus.IDLE,
    val mangaOcrModelStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val paddleOcrModelStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val reports: List<EngineRunReport> = emptyList(),
    val errorMessage: String? = null,
    val translationInputSource: TranslationInputSource = TranslationInputSource.LATEST_OCR,
    val selectedOcrSourceForTranslation: OcrEngineType = OcrEngineType.PADDLE_OCR,
    val translationTestMode: TranslationTestMode = TranslationTestMode.ML_KIT,
    val manualJapaneseText: String = "",
    val manualPreviousContext: String = "",
    val onlineConsentConfirmed: Boolean = false,
    val isTranslating: Boolean = false,
    val translationReports: List<TranslationRunReport> = emptyList(),
    val translationErrorMessage: String? = null,
    val mlKitJapaneseStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val geminiConfigStatus: GeminiConfigStatus = GeminiConfigStatus.API_KEY_MISSING,
    val selectedGeminiModelId: String = "",
    val pageOcrEngine: OcrEngineType = OcrEngineType.PADDLE_OCR,
    val isAnalyzingPage: Boolean = false,
    val pageAnalysis: PageAnalysisResult? = null,
    val savedSessionAnalysis: PageAnalysisResult? = null,
    val pageUndoCount: Int = 0,
    val selectedRegionId: String? = null,
    val selectedGroupIdsForMerge: Set<String> = emptySet(),
    val pageErrorMessage: String? = null,
    val pageStatusMessage: String? = null,
    val pageTranslationReport: TranslationRunReport? = null,
    val isTranslatingPage: Boolean = false,
    val isExporting: Boolean = false,
    val exportMessage: String? = null,
    val exportErrorMessage: String? = null
)

class OcrTestingViewModel(
    private val appContext: Context,
    private val ocrEngineRegistry: OcrEngineRegistry,
    modelStatusRepository: ModelStatusRepository,
    private val settingsRepository: SettingsRepository,
    private val translationRepository: TranslationRepository? = null,
    apiKeyRepository: ApiKeyRepository? = null,
    private val mangaPageProcessor: MangaPageProcessor? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private data class LocalTestingState(
        val activeTab: TestingWorkspaceTab = TestingWorkspaceTab.QUICK_TEST,
        val selectedMode: OcrTestMode? = null,
        val regionMode: MangaOcrRegionMode = MangaOcrRegionMode.AUTO_DETECT_REGIONS,
        val manualCropRect: NormalizedRect = NormalizedRect(),
        val previewBitmap: Bitmap? = null,
        val isRunning: Boolean = false,
        val processingStatus: OcrProcessingStatus = OcrProcessingStatus.IDLE,
        val reports: List<EngineRunReport> = emptyList(),
        val errorMessage: String? = null,
        val translationInputSource: TranslationInputSource = TranslationInputSource.LATEST_OCR,
        val selectedOcrSourceForTranslation: OcrEngineType? = null,
        val translationTestMode: TranslationTestMode? = null,
        val manualJapaneseText: String = "",
        val manualPreviousContext: String = "",
        val onlineConsentConfirmed: Boolean = false,
        val isTranslating: Boolean = false,
        val translationReports: List<TranslationRunReport> = emptyList(),
        val translationErrorMessage: String? = null,
        val pageOcrEngine: OcrEngineType? = null,
        val isAnalyzingPage: Boolean = false,
        val pageAnalysis: PageAnalysisResult? = null,
        val savedSessionAnalysis: PageAnalysisResult? = null,
        val undoStack: List<PageAnalysisResult> = emptyList(),
        val selectedRegionId: String? = null,
        val selectedGroupIdsForMerge: Set<String> = emptySet(),
        val pageErrorMessage: String? = null,
        val pageStatusMessage: String? = null,
        val pageTranslationReport: TranslationRunReport? = null,
        val isTranslatingPage: Boolean = false,
        val isExporting: Boolean = false,
        val exportMessage: String? = null,
        val exportErrorMessage: String? = null
    )

    private val localState = MutableStateFlow(LocalTestingState())
    private var activeJob: Job? = null
    private var activeTranslationJob: Job? = null
    private var activePageAnalysisJob: Job? = null
    private var activePageTranslationJob: Job? = null

    val uiState: StateFlow<OcrTestingUiState> = combine(
        localState,
        modelStatusRepository.modelInfos,
        settingsRepository.settings,
        apiKeyRepository?.geminiConfigStatus ?: flowOf(GeminiConfigStatus.API_KEY_MISSING)
    ) { local, modelInfos, settings, geminiStatus ->
        val defaultMode = when (settings.selectedOcrEngine) {
            OcrEngineType.MANGA_OCR_ONNX -> OcrTestMode.MANGA_OCR
            OcrEngineType.PADDLE_OCR -> OcrTestMode.PADDLE_OCR
        }
        val defaultTranslationMode = when (settings.selectedTranslationEngine) {
            TranslationEngineType.ONLINE_GEMINI -> TranslationTestMode.GEMINI
            TranslationEngineType.OFFLINE_ML_KIT -> TranslationTestMode.ML_KIT
        }
        val defaultOcrSource = local.reports.firstOrNull { !it.output?.results.isNullOrEmpty() }?.engineType
            ?: settings.selectedOcrEngine
        val bitmap = local.previewBitmap
        OcrTestingUiState(
            activeTab = local.activeTab,
            selectedMode = local.selectedMode ?: defaultMode,
            regionMode = local.regionMode,
            manualCropRect = local.manualCropRect,
            previewBitmap = bitmap,
            imageWidth = bitmap?.width ?: 0,
            imageHeight = bitmap?.height ?: 0,
            isRunning = local.isRunning,
            processingStatus = local.processingStatus,
            mangaOcrModelStatus = modelInfos[ModelId.MANGA_OCR_ONNX]?.status ?: ModelStatus.NOT_DOWNLOADED,
            paddleOcrModelStatus = modelInfos[ModelId.PADDLE_OCR]?.status ?: ModelStatus.NOT_DOWNLOADED,
            reports = local.reports,
            errorMessage = local.errorMessage,
            translationInputSource = local.translationInputSource,
            selectedOcrSourceForTranslation = local.selectedOcrSourceForTranslation ?: defaultOcrSource,
            translationTestMode = local.translationTestMode ?: defaultTranslationMode,
            manualJapaneseText = local.manualJapaneseText,
            manualPreviousContext = local.manualPreviousContext,
            onlineConsentConfirmed = local.onlineConsentConfirmed,
            isTranslating = local.isTranslating,
            translationReports = local.translationReports,
            translationErrorMessage = local.translationErrorMessage,
            mlKitJapaneseStatus = modelInfos[ModelId.ML_KIT_JAPANESE]?.status ?: ModelStatus.NOT_DOWNLOADED,
            geminiConfigStatus = geminiStatus,
            selectedGeminiModelId = settings.geminiModelId,
            pageOcrEngine = local.pageOcrEngine ?: settings.selectedOcrEngine,
            isAnalyzingPage = local.isAnalyzingPage,
            pageAnalysis = local.pageAnalysis,
            savedSessionAnalysis = local.savedSessionAnalysis,
            pageUndoCount = local.undoStack.size,
            selectedRegionId = local.selectedRegionId,
            selectedGroupIdsForMerge = local.selectedGroupIdsForMerge,
            pageErrorMessage = local.pageErrorMessage,
            pageStatusMessage = local.pageStatusMessage,
            pageTranslationReport = local.pageTranslationReport,
            isTranslatingPage = local.isTranslatingPage,
            isExporting = local.isExporting,
            exportMessage = local.exportMessage,
            exportErrorMessage = local.exportErrorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = OcrTestingUiState()
    )

    fun selectTab(tab: TestingWorkspaceTab) {
        localState.update { it.copy(activeTab = tab) }
    }

    fun selectPageOcrEngine(engineType: OcrEngineType) {
        localState.update { it.copy(pageOcrEngine = engineType, pageErrorMessage = null) }
    }

    fun selectMode(mode: OcrTestMode) {
        localState.update { it.copy(selectedMode = mode, errorMessage = null) }
    }

    fun selectRegionMode(regionMode: MangaOcrRegionMode) {
        localState.update { it.copy(regionMode = regionMode, errorMessage = null) }
    }

    fun selectTranslationInputSource(source: TranslationInputSource) {
        localState.update { it.copy(translationInputSource = source, translationErrorMessage = null) }
    }

    fun selectOcrSourceForTranslation(engineType: OcrEngineType) {
        localState.update { it.copy(selectedOcrSourceForTranslation = engineType, translationErrorMessage = null) }
    }

    fun selectTranslationTestMode(mode: TranslationTestMode) {
        localState.update { it.copy(translationTestMode = mode, translationErrorMessage = null) }
    }

    fun updateManualJapaneseText(text: String) {
        localState.update { it.copy(manualJapaneseText = text, translationErrorMessage = null) }
    }

    fun updateManualPreviousContext(text: String) {
        localState.update { it.copy(manualPreviousContext = text) }
    }

    fun setOnlineConsentConfirmed(confirmed: Boolean) {
        localState.update { it.copy(onlineConsentConfirmed = confirmed, translationErrorMessage = null) }
    }

    fun updateManualCrop(rect: NormalizedRect) {
        localState.update { it.copy(manualCropRect = rect.normalized()) }
    }

    fun resetManualCrop() {
        localState.update { it.copy(manualCropRect = NormalizedRect()) }
    }

    fun onImageSelected(uri: Uri) {
        viewModelScope.launch {
            activeJob?.cancel()
            activePageAnalysisJob?.cancel()
            activeJob?.join()
            activePageAnalysisJob?.join()
            localState.update {
                it.copy(
                    errorMessage = null,
                    reports = emptyList(),
                    pageAnalysis = null,
                    undoStack = emptyList(),
                    selectedRegionId = null,
                    selectedGroupIdsForMerge = emptySet(),
                    pageErrorMessage = null,
                    pageStatusMessage = null,
                    pageTranslationReport = null
                )
            }
            val result = withContext(ioDispatcher) { decodeScaledBitmap(uri) }
            result.onSuccess { newBitmap ->
                val old = localState.value.previewBitmap
                localState.update { it.copy(previewBitmap = newBitmap, errorMessage = null) }
                if (old != null && old !== newBitmap && !old.isRecycled) {
                    old.recycle()
                }
            }.onFailure { throwable ->
                localState.update {
                    it.copy(errorMessage = throwable.message ?: "Unable to decode selected image.")
                }
            }
        }
    }

    fun runOcr() {
        val bitmap = localState.value.previewBitmap
        if (bitmap == null || bitmap.isRecycled) {
            localState.update { it.copy(errorMessage = "Please select an image first.") }
            return
        }
        if (localState.value.isRunning) return

        val snapshot = uiState.value
        val mode = snapshot.selectedMode
        val regionMode = snapshot.regionMode
        val cropRect = snapshot.manualCropRect
        val paddleInstalled = snapshot.paddleOcrModelStatus.isInstalled

        activeJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    isRunning = true,
                    processingStatus = OcrProcessingStatus.INITIALIZING_MODEL,
                    reports = emptyList(),
                    errorMessage = null
                )
            }
            try {
                val targetTypes = when (mode) {
                    OcrTestMode.MANGA_OCR -> listOf(OcrEngineType.MANGA_OCR_ONNX)
                    OcrTestMode.PADDLE_OCR -> listOf(OcrEngineType.PADDLE_OCR)
                    // Run PaddleOCR first so DBNet detection is already warm for Auto Regions.
                    OcrTestMode.COMPARE_BOTH -> listOf(OcrEngineType.PADDLE_OCR, OcrEngineType.MANGA_OCR_ONNX)
                }

                var preFilterForManga: PreRecognitionFilterResult? = null
                val collectedReports = mutableListOf<EngineRunReport>()

                for (type in targetTypes) {
                    coroutineContext.ensureActive()
                    val engine = ocrEngineRegistry.getEngine(type)
                    val statusObserver = launch {
                        engine.processingStatus.collect { status ->
                            localState.update { it.copy(processingStatus = status) }
                        }
                    }
                    val report = try {
                        when (type) {
                            OcrEngineType.PADDLE_OCR -> {
                                val runReport = engine.recognize(bitmap).fold(
                                    onSuccess = { output -> EngineRunReport(engineType = type, output = output) },
                                    onFailure = { err ->
                                        if (err is CancellationException) throw err
                                        EngineRunReport(
                                            engineType = type,
                                            errorMessage = err.message ?: "OCR failed."
                                        )
                                    }
                                )
                                if (mode == OcrTestMode.COMPARE_BOTH &&
                                    regionMode == MangaOcrRegionMode.AUTO_DETECT_REGIONS &&
                                    paddleInstalled &&
                                    engine is PaddleOcrEngine
                                ) {
                                    preFilterForManga = engine.detectTextRegionsWithFilter(bitmap).getOrNull()
                                }
                                runReport
                            }

                            OcrEngineType.MANGA_OCR_ONNX -> {
                                runMangaOcr(
                                    mangaEngine = engine,
                                    bitmap = bitmap,
                                    regionMode = regionMode,
                                    manualCropRect = cropRect,
                                    preFilterForManga = preFilterForManga,
                                    paddleInstalled = paddleInstalled
                                )
                            }
                        }
                    } finally {
                        statusObserver.cancel()
                    }
                    collectedReports += report
                    localState.update { it.copy(reports = collectedReports.toList()) }
                }
                localState.update {
                    it.copy(isRunning = false, processingStatus = OcrProcessingStatus.IDLE)
                }
            } catch (_: CancellationException) {
                localState.update {
                    it.copy(
                        isRunning = false,
                        processingStatus = OcrProcessingStatus.IDLE,
                        errorMessage = "OCR cancelled."
                    )
                }
            } catch (t: Throwable) {
                localState.update {
                    it.copy(
                        isRunning = false,
                        processingStatus = OcrProcessingStatus.ERROR,
                        errorMessage = t.message ?: "Unexpected OCR error."
                    )
                }
            } finally {
                activeJob = null
            }
        }
    }

    private suspend fun runMangaOcr(
        mangaEngine: OcrEngine,
        bitmap: Bitmap,
        regionMode: MangaOcrRegionMode,
        manualCropRect: NormalizedRect,
        preFilterForManga: PreRecognitionFilterResult?,
        paddleInstalled: Boolean
    ): EngineRunReport {
        return when (regionMode) {
            MangaOcrRegionMode.FULL_IMAGE -> {
                mangaEngine.recognize(bitmap).toReport(
                    engineType = OcrEngineType.MANGA_OCR_ONNX,
                    note = "Full-image mode: Manga OCR expects single-bubble/line crops; full pages resize to 224x224."
                )
            }

            MangaOcrRegionMode.MANUAL_CROP -> {
                val cropBox = normalizedToPixelBox(manualCropRect, bitmap.width, bitmap.height)
                val cropBitmap = withContext(ioDispatcher) { OcrBitmapUtils.createCropBitmap(bitmap, cropBox) }
                try {
                    mangaEngine.recognize(cropBitmap).map { output ->
                        output.copy(
                            results = output.results.map { it.copy(boundingBox = cropBox) }
                        )
                    }.toReport(
                        engineType = OcrEngineType.MANGA_OCR_ONNX,
                        note = "Recognized user-selected crop [${cropBox.left.roundToInt()}, ${cropBox.top.roundToInt()}, ${cropBox.right.roundToInt()}, ${cropBox.bottom.roundToInt()}]."
                    )
                } finally {
                    if (cropBitmap !== bitmap && !cropBitmap.isRecycled) {
                        cropBitmap.recycle()
                    }
                }
            }

            MangaOcrRegionMode.AUTO_DETECT_REGIONS -> {
                val resolvedPreFilter = when {
                    preFilterForManga != null -> preFilterForManga
                    !paddleInstalled -> {
                        return mangaEngine.recognize(bitmap).toReport(
                            engineType = OcrEngineType.MANGA_OCR_ONNX,
                            note = "PaddleOCR is not installed for auto-region detection, so Manga OCR ran on the full image. Download PaddleOCR or use Manual Crop for multi-bubble pages."
                        )
                    }
                    else -> {
                        val paddleEngine = ocrEngineRegistry.getEngine(OcrEngineType.PADDLE_OCR) as? PaddleOcrEngine
                        if (paddleEngine == null) {
                            null
                        } else {
                            val detectResult = paddleEngine.detectTextRegionsWithFilter(bitmap)
                            if (detectResult.isFailure) {
                                val err = detectResult.exceptionOrNull()
                                if (err is CancellationException) throw err
                                return EngineRunReport(
                                    engineType = OcrEngineType.MANGA_OCR_ONNX,
                                    errorMessage = err?.message ?: "Region detection failed before Manga OCR."
                                )
                            }
                            detectResult.getOrNull()
                        }
                    }
                }

                val boxes = resolvedPreFilter?.keptBoxes?.map { it.boundingBox }.orEmpty()
                if (boxes.isEmpty()) {
                    return mangaEngine.recognize(bitmap).toReport(
                        engineType = OcrEngineType.MANGA_OCR_ONNX,
                        note = "Auto-detection found 0 text boxes; fell back to full image. Try Manual Crop if text was missed."
                    )
                }

                recognizeDetectedRegionsWithMangaOcr(
                    mangaEngine = mangaEngine,
                    sourceBitmap = bitmap,
                    detectedBoxes = boxes,
                    preFilterResult = resolvedPreFilter
                )
            }
        }
    }

    private suspend fun recognizeDetectedRegionsWithMangaOcr(
        mangaEngine: OcrEngine,
        sourceBitmap: Bitmap,
        detectedBoxes: List<OcrBoundingBox>,
        preFilterResult: PreRecognitionFilterResult?
    ): EngineRunReport {
        val startedMs = android.os.SystemClock.elapsedRealtime()
        val beforeHeapKb = currentHeapKb()
        val rawRecognized = mutableListOf<OcrResult>()
        val originalIndices = mutableListOf<Int>()
        var modelVersion: String? = null

        for ((keptIdx, rawBox) in detectedBoxes.withIndex()) {
            coroutineContext.ensureActive()
            val cropBox = OcrBitmapUtils.padCropBox(rawBox, sourceBitmap.width, sourceBitmap.height)
            val crop = withContext(ioDispatcher) { OcrBitmapUtils.createCropBitmap(sourceBitmap, cropBox) }
            try {
                val regionOutcome = mangaEngine.recognize(crop)
                if (regionOutcome.isFailure) {
                    val err = regionOutcome.exceptionOrNull()
                    if (err is CancellationException) throw err
                    return EngineRunReport(
                        engineType = OcrEngineType.MANGA_OCR_ONNX,
                        errorMessage = err?.message ?: "Manga OCR inference failed."
                    )
                }
                val output = regionOutcome.getOrThrow()
                if (modelVersion == null) modelVersion = output.modelVersion
                val first = output.results.firstOrNull()
                if (first != null && first.text.isNotBlank()) {
                    rawRecognized += OcrResult(
                        text = first.text,
                        boundingBox = rawBox,
                        orientation = if (rawBox.height >= rawBox.width * 1.15f) {
                            OcrTextOrientation.VERTICAL
                        } else {
                            OcrTextOrientation.HORIZONTAL
                        },
                        confidence = first.confidence
                    )
                    originalIndices += preFilterResult?.keptOriginalIndices?.getOrElse(keptIdx) { keptIdx } ?: keptIdx
                }
            } finally {
                if (crop !== sourceBitmap && !crop.isRecycled) {
                    crop.recycle()
                }
            }
        }

        val postResult = OcrDuplicateFilter.filterPostRecognition(
            results = rawRecognized,
            originalIndices = originalIndices
        )
        val rawCount = preFilterResult?.originalBoxes?.size ?: detectedBoxes.size
        val diagnostics = OcrDuplicateFilter.buildDiagnostics(
            rawCount = rawCount,
            preResult = preFilterResult,
            postResult = postResult
        )
        val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedMs
        val deltaKb = currentHeapKb() - beforeHeapKb
        return EngineRunReport(
            engineType = OcrEngineType.MANGA_OCR_ONNX,
            output = OcrOutput(
                results = postResult.keptResults,
                processingTimeMs = elapsedMs,
                engineType = OcrEngineType.MANGA_OCR_ONNX,
                modelVersion = modelVersion,
                memoryDeltaKb = deltaKb,
                deduplicationDiagnostics = diagnostics
            ),
            note = "DBNet raw=$rawCount -> pre-filtered=${detectedBoxes.size} -> final=${postResult.keptResults.size} (removed ${diagnostics.removedDuplicates.size} duplicates) via Manga OCR."
        )
    }

    private fun Result<OcrOutput>.toReport(
        engineType: OcrEngineType,
        note: String? = null
    ): EngineRunReport = fold(
        onSuccess = { output -> EngineRunReport(engineType = engineType, output = output, note = note) },
        onFailure = { err ->
            if (err is CancellationException) throw err
            EngineRunReport(
                engineType = engineType,
                errorMessage = err.message ?: "OCR failed.",
                note = note
            )
        }
    )

    private fun normalizedToPixelBox(
        rect: NormalizedRect,
        width: Int,
        height: Int
    ): OcrBoundingBox {
        val safe = rect.normalized()
        val left = (safe.left * width).roundToInt().coerceIn(0, max(0, width - 2))
        val top = (safe.top * height).roundToInt().coerceIn(0, max(0, height - 2))
        val right = (safe.right * width).roundToInt().coerceIn(left + 2, max(2, width))
        val bottom = (safe.bottom * height).roundToInt().coerceIn(top + 2, max(2, height))
        return OcrBoundingBox(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    }

    private fun currentHeapKb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / 1024L
    }

    fun cancelOcr() {
        activeJob?.cancel()
    }

    fun runTranslation() {
        val repo = translationRepository
        if (repo == null) {
            localState.update {
                it.copy(translationErrorMessage = "Translation service is unavailable.")
            }
            return
        }
        if (localState.value.isTranslating) return

        val snapshot = uiState.value
        val mode = snapshot.translationTestMode
        val needsOnline = mode == TranslationTestMode.GEMINI || mode == TranslationTestMode.COMPARE_BOTH
        if (needsOnline && !snapshot.onlineConsentConfirmed) {
            localState.update {
                it.copy(
                    translationErrorMessage = "Please confirm sending dialogue text to Google's Gemini API before running online translation."
                )
            }
            return
        }

        val dialogues = buildDialogueInputs(snapshot)
        if (dialogues.isEmpty()) {
            localState.update {
                it.copy(
                    translationErrorMessage = if (snapshot.translationInputSource == TranslationInputSource.LATEST_OCR) {
                        "No Japanese OCR results available yet. Run OCR first or switch to Manual Japanese Text."
                    } else {
                        "Enter at least one line of Japanese text to translate."
                    }
                )
            }
            return
        }

        activeTranslationJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    isTranslating = true,
                    translationReports = emptyList(),
                    translationErrorMessage = null
                )
            }
            try {
                val settings = settingsRepository.settings.first()
                val previousLines = snapshot.manualPreviousContext
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toList()
                val options = TranslationOptions(
                    sourceLanguage = settings.sourceLanguage,
                    targetLanguage = settings.targetLanguage,
                    preserveHonorifics = settings.preserveHonorifics,
                    contextAware = settings.contextAwareTranslation,
                    useCache = settings.translationCaching,
                    quality = settings.translationQuality,
                    geminiModelId = settings.geminiModelId,
                    previousDialogue = previousLines,
                    glossaryTerms = settings.parsedGlossaryTerms()
                )

                val targets = when (mode) {
                    TranslationTestMode.ML_KIT -> listOf(TranslationEngineType.OFFLINE_ML_KIT)
                    TranslationTestMode.GEMINI -> listOf(TranslationEngineType.ONLINE_GEMINI)
                    TranslationTestMode.COMPARE_BOTH -> listOf(
                        TranslationEngineType.OFFLINE_ML_KIT,
                        TranslationEngineType.ONLINE_GEMINI
                    )
                }

                val collected = mutableListOf<TranslationRunReport>()
                for (engineType in targets) {
                    coroutineContext.ensureActive()
                    val outcome = repo.translate(
                        dialogues = dialogues,
                        engineTypeOverride = engineType,
                        optionsOverride = options
                    )
                    val report = outcome.fold(
                        onSuccess = { output ->
                            TranslationRunReport(engineType = engineType, output = output)
                        },
                        onFailure = { err ->
                            if (err is CancellationException) throw err
                            TranslationRunReport(
                                engineType = engineType,
                                errorMessage = err.message ?: "Translation failed."
                            )
                        }
                    )
                    collected += report
                    localState.update { it.copy(translationReports = collected.toList()) }
                }
                localState.update { it.copy(isTranslating = false) }
            } catch (_: CancellationException) {
                localState.update {
                    it.copy(
                        isTranslating = false,
                        translationErrorMessage = "Translation cancelled."
                    )
                }
            } catch (t: Throwable) {
                localState.update {
                    it.copy(
                        isTranslating = false,
                        translationErrorMessage = t.message ?: "Unexpected translation error."
                    )
                }
            } finally {
                activeTranslationJob = null
            }
        }
    }

    fun cancelTranslation() {
        activeTranslationJob?.cancel()
    }

    private fun buildDialogueInputs(state: OcrTestingUiState): List<DialogueInput> {
        return when (state.translationInputSource) {
            TranslationInputSource.LATEST_OCR -> {
                val selectedReport = state.reports.firstOrNull {
                    it.engineType == state.selectedOcrSourceForTranslation && !it.output?.results.isNullOrEmpty()
                } ?: state.reports.firstOrNull { !it.output?.results.isNullOrEmpty() }

                val ocrResults = selectedReport?.output?.results.orEmpty()
                ocrResults.mapIndexedNotNull { index, item ->
                    val text = item.text.trim()
                    if (text.isEmpty()) {
                        null
                    } else {
                        DialogueInput(
                            id = "${selectedReport!!.engineType.id}_${index + 1}",
                            text = text,
                            readingOrder = index + 1
                        )
                    }
                }
            }

            TranslationInputSource.MANUAL_TEXT -> {
                state.manualJapaneseText
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .mapIndexed { index, rawLine ->
                        val colonIdx = rawLine.indexOf(':').takeIf { it > 0 && it < 16 }
                            ?: rawLine.indexOf('：').takeIf { it > 0 && it < 16 }
                        val speaker = colonIdx?.let { rawLine.substring(0, it).trim() }?.takeIf { it.isNotEmpty() }
                        val text = colonIdx?.let { rawLine.substring(it + 1).trim() }?.takeIf { it.isNotEmpty() }
                            ?: rawLine
                        DialogueInput(
                            id = "manual_${index + 1}",
                            text = text,
                            readingOrder = index + 1,
                            speakerLabel = speaker
                        )
                    }
                    .toList()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeJob?.cancel()
        activeTranslationJob?.cancel()
        activePageAnalysisJob?.cancel()
        activePageTranslationJob?.cancel()
        val bmp = localState.value.previewBitmap
        if (bmp != null && !bmp.isRecycled) {
            bmp.recycle()
        }
    }

    fun runPageAnalysis() {
        val processor = mangaPageProcessor
        if (processor == null) {
            localState.update { it.copy(pageErrorMessage = "Page analysis processor is unavailable.") }
            return
        }
        val bitmap = localState.value.previewBitmap
        if (bitmap == null || bitmap.isRecycled) {
            localState.update { it.copy(pageErrorMessage = "Please select a manga page image first.") }
            return
        }
        if (localState.value.isAnalyzingPage || localState.value.isRunning) return

        val snapshot = uiState.value
        val ocrEngineType = snapshot.pageOcrEngine

        activePageAnalysisJob = viewModelScope.launch {
            localState.update {
                it.copy(
                    isAnalyzingPage = true,
                    pageErrorMessage = null,
                    pageStatusMessage = null,
                    pageTranslationReport = null,
                    selectedRegionId = null,
                    selectedGroupIdsForMerge = emptySet()
                )
            }
            try {
                val result = processor.analyzePage(bitmap, ocrEngineType)
                result.fold(
                    onSuccess = { analysis ->
                        localState.update {
                            it.copy(
                                isAnalyzingPage = false,
                                pageAnalysis = analysis,
                                undoStack = emptyList(),
                                selectedRegionId = analysis.workingRegions.firstOrNull()?.regionId,
                                pageStatusMessage = "Analyzed ${analysis.workingRegions.size} text regions, " +
                                    "${analysis.bubbleCandidates.size} bubbles, " +
                                    "${analysis.dialogueGroups.size} dialogue groups in ${analysis.timings.totalMs} ms."
                            )
                        }
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        localState.update {
                            it.copy(
                                isAnalyzingPage = false,
                                pageErrorMessage = err.message ?: "Page analysis failed."
                            )
                        }
                    }
                )
            } catch (_: CancellationException) {
                localState.update {
                    it.copy(
                        isAnalyzingPage = false,
                        pageStatusMessage = "Page analysis cancelled."
                    )
                }
            } finally {
                activePageAnalysisJob = null
            }
        }
    }

    fun cancelPageAnalysis() {
        activePageAnalysisJob?.cancel()
    }

    fun selectRegion(regionId: String?) {
        localState.update { it.copy(selectedRegionId = regionId) }
    }

    fun assignSelectedRegionToBubble(bubbleId: String?) {
        applyIncrementalPageEdit { processor, current, selectedId ->
            processor.assignRegionToBubble(current, selectedId, bubbleId)
        }
    }

    fun updateSelectedRegionText(newText: String) {
        applyIncrementalPageEdit { processor, current, selectedId ->
            processor.updateRegionText(current, selectedId, newText)
        }
    }

    fun updateSelectedRegionClassification(classification: TextClassification) {
        applyIncrementalPageEdit { processor, current, selectedId ->
            processor.updateRegionClassification(current, selectedId, classification)
        }
    }

    fun toggleGroupForMerge(groupId: String) {
        localState.update { state ->
            val next = if (groupId in state.selectedGroupIdsForMerge) {
                state.selectedGroupIdsForMerge - groupId
            } else {
                state.selectedGroupIdsForMerge + groupId
            }
            state.copy(selectedGroupIdsForMerge = next)
        }
    }

    fun mergeSelectedGroups() {
        val processor = mangaPageProcessor ?: return
        val current = localState.value.pageAnalysis ?: return
        val selectedIds = localState.value.selectedGroupIdsForMerge.toList()
        if (selectedIds.size < 2) {
            localState.update { it.copy(pageErrorMessage = "Select at least 2 dialogue groups to merge.") }
            return
        }
        val updated = processor.mergeDialogueGroups(current, selectedIds)
        pushPageRevision(current, updated, "Merged ${selectedIds.size} dialogue groups.")
        localState.update { it.copy(selectedGroupIdsForMerge = emptySet()) }
    }

    fun splitDialogueGroup(groupId: String) {
        val processor = mangaPageProcessor ?: return
        val current = localState.value.pageAnalysis ?: return
        val updated = processor.splitDialogueGroup(current, groupId)
        if (updated != current) {
            pushPageRevision(current, updated, "Split dialogue group $groupId.")
        }
    }

    fun moveGroupReadingOrder(groupId: String, delta: Int) {
        val processor = mangaPageProcessor ?: return
        val current = localState.value.pageAnalysis ?: return
        val updated = processor.moveReadingOrder(current, groupId, delta)
        if (updated != current) {
            pushPageRevision(current, updated, "Updated reading order.")
        }
    }

    fun undoPageCorrection() {
        localState.update { state ->
            val previous = state.undoStack.lastOrNull() ?: return@update state
            state.copy(
                pageAnalysis = previous,
                undoStack = state.undoStack.dropLast(1),
                pageErrorMessage = null,
                pageStatusMessage = "Reverted last manual correction."
            )
        }
    }

    fun resetPageCorrections() {
        val processor = mangaPageProcessor ?: return
        val current = localState.value.pageAnalysis ?: return
        val reset = processor.resetToOriginalOcr(current)
        pushPageRevision(current, reset, "Restored original immutable OCR regions.")
        localState.update { it.copy(selectedGroupIdsForMerge = emptySet()) }
    }

    fun savePageAnalysisSession() {
        localState.update { state ->
            val current = state.pageAnalysis ?: return@update state
            val saved = current.copy(isSavedInSession = true)
            state.copy(
                pageAnalysis = saved,
                savedSessionAnalysis = saved,
                pageErrorMessage = null,
                pageStatusMessage = "Saved corrected page analysis (${saved.dialogueGroups.size} dialogue groups) for this session."
            )
        }
    }

    fun translatePageAnalysis() {
        val processor = mangaPageProcessor ?: return
        val repo = translationRepository
        if (repo == null) {
            localState.update { it.copy(pageErrorMessage = "Translation service is unavailable.") }
            return
        }
        val current = localState.value.pageAnalysis
        if (current == null || current.dialogueGroups.isEmpty()) {
            localState.update { it.copy(pageErrorMessage = "Run Page Analysis first to gather ordered dialogue groups.") }
            return
        }
        if (localState.value.isTranslatingPage) return

        val snapshot = uiState.value
        activePageTranslationJob = viewModelScope.launch {
            localState.update { it.copy(isTranslatingPage = true, pageErrorMessage = null) }
            try {
                val settings = settingsRepository.settings.first()
                if (settings.selectedTranslationEngine == TranslationEngineType.ONLINE_GEMINI &&
                    !snapshot.onlineConsentConfirmed
                ) {
                    localState.update {
                        it.copy(
                            isTranslatingPage = false,
                            pageErrorMessage = "Confirm sending ordered page dialogue to Google Gemini API before translating online."
                        )
                    }
                    return@launch
                }

                val orderedInputs = processor.toOrderedDialogueInputs(current)
                if (orderedInputs.isEmpty()) {
                    localState.update {
                        it.copy(
                            isTranslatingPage = false,
                            pageErrorMessage = "No non-empty dialogue groups found to translate."
                        )
                    }
                    return@launch
                }

                val options = TranslationOptions(
                    sourceLanguage = settings.sourceLanguage,
                    targetLanguage = settings.targetLanguage,
                    preserveHonorifics = settings.preserveHonorifics,
                    contextAware = settings.contextAwareTranslation,
                    useCache = settings.translationCaching,
                    quality = settings.translationQuality,
                    geminiModelId = settings.geminiModelId,
                    glossaryTerms = settings.parsedGlossaryTerms()
                )
                val outcome = repo.translate(
                    dialogues = orderedInputs,
                    engineTypeOverride = settings.selectedTranslationEngine,
                    optionsOverride = options
                )
                val report = outcome.fold(
                    onSuccess = { out -> TranslationRunReport(settings.selectedTranslationEngine, output = out) },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        TranslationRunReport(
                            engineType = settings.selectedTranslationEngine,
                            errorMessage = err.message ?: "Page translation failed."
                        )
                    }
                )
                localState.update {
                    it.copy(
                        isTranslatingPage = false,
                        pageTranslationReport = report
                    )
                }
            } catch (_: CancellationException) {
                localState.update {
                    it.copy(isTranslatingPage = false, pageStatusMessage = "Page translation cancelled.")
                }
            } finally {
                activePageTranslationJob = null
            }
        }
    }

    fun cancelPageTranslation() {
        activePageTranslationJob?.cancel()
    }

    fun downloadDetectionReport() {
        if (localState.value.isExporting) return
        val snapshot = uiState.value
        viewModelScope.launch {
            localState.update {
                it.copy(isExporting = true, exportMessage = null, exportErrorMessage = null)
            }
            val result = withContext(ioDispatcher) {
                OcrTestingExporter.exportToDownloads(appContext, snapshot)
            }
            result.fold(
                onSuccess = { exported ->
                    val summary = buildString {
                        append("Saved to ${exported.locationLabel}: ${exported.reportFileName}")
                        exported.overlayFileName?.let { append(" & $it") }
                    }
                    localState.update {
                        it.copy(
                            isExporting = false,
                            exportMessage = summary,
                            exportErrorMessage = null
                        )
                    }
                },
                onFailure = { err ->
                    localState.update {
                        it.copy(
                            isExporting = false,
                            exportErrorMessage = err.message ?: "Failed to save detection report."
                        )
                    }
                }
            )
        }
    }

    fun clearExportFeedback() {
        localState.update { it.copy(exportMessage = null, exportErrorMessage = null) }
    }

    private fun applyIncrementalPageEdit(
        transform: (MangaPageProcessor, PageAnalysisResult, String) -> PageAnalysisResult
    ) {
        val processor = mangaPageProcessor ?: return
        val current = localState.value.pageAnalysis ?: return
        val selectedId = localState.value.selectedRegionId ?: return
        val updated = transform(processor, current, selectedId)
        pushPageRevision(current, updated, null)
    }

    private fun pushPageRevision(
        previous: PageAnalysisResult,
        updated: PageAnalysisResult,
        statusMessage: String?
    ) {
        localState.update { state ->
            val trimmedUndo = (state.undoStack + previous).takeLast(MAX_UNDO_STEPS)
            state.copy(
                pageAnalysis = updated,
                undoStack = trimmedUndo,
                pageErrorMessage = null,
                pageStatusMessage = statusMessage
            )
        }
    }

    private fun decodeScaledBitmap(uri: Uri): Result<Bitmap> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(appContext.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val maxDim = max(info.size.width, info.size.height)
                if (maxDim > MAX_IMAGE_DIMENSION) {
                    val scale = MAX_IMAGE_DIMENSION.toFloat() / maxDim.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            var sampleSize = 1
            val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
            while (maxDim / sampleSize > MAX_IMAGE_DIMENSION) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            appContext.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: error("Unable to open image stream.")
        }
    }

    companion object {
        private const val MAX_IMAGE_DIMENSION = 2048
        private const val MAX_UNDO_STEPS = 20

        fun factory(
            appContext: Context,
            ocrEngineRegistry: OcrEngineRegistry,
            modelStatusRepository: ModelStatusRepository,
            settingsRepository: SettingsRepository,
            translationRepository: TranslationRepository? = null,
            apiKeyRepository: ApiKeyRepository? = null,
            mangaPageProcessor: MangaPageProcessor? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return OcrTestingViewModel(
                    appContext = appContext.applicationContext,
                    ocrEngineRegistry = ocrEngineRegistry,
                    modelStatusRepository = modelStatusRepository,
                    settingsRepository = settingsRepository,
                    translationRepository = translationRepository,
                    apiKeyRepository = apiKeyRepository,
                    mangaPageProcessor = mangaPageProcessor
                ) as T
            }
        }
    }
}
