package com.example.mangatranslator.core.common

import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Lightweight local model status repository used for isolated unit testing.
 * Production builds use [com.example.mangatranslator.core.modelmanager.AndroidModelManager].
 */
class DefaultModelStatusRepository(
    private val modelsRootDir: File,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ModelStatusRepository {

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val statusesState = MutableStateFlow(defaultStatusMap())

    override val modelInfos: StateFlow<Map<ModelId, ModelInfo>> = statusesState.asStateFlow()

    init {
        refreshStatuses()
    }

    override fun getModelStatus(modelId: ModelId): ModelStatus {
        return statusesState.value[modelId]?.status ?: ModelStatus.NOT_DOWNLOADED
    }

    override fun getModelInfo(modelId: ModelId): ModelInfo {
        return statusesState.value[modelId] ?: ModelInfo(modelId, ModelStatus.NOT_DOWNLOADED)
    }

    override fun refreshStatuses() {
        scope.launch {
            statusesState.value = buildStatusMap()
        }
    }

    private fun defaultStatusMap(): Map<ModelId, ModelInfo> {
        return mapOf(
            ModelId.MANGA_OCR_ONNX to ModelInfo(
                modelId = ModelId.MANGA_OCR_ONNX,
                status = ModelStatus.NOT_DOWNLOADED,
                statusNote = "Model download and ONNX integration are scheduled for Phase 2."
            ),
            ModelId.PADDLE_OCR to ModelInfo(
                modelId = ModelId.PADDLE_OCR,
                status = ModelStatus.NOT_DOWNLOADED,
                statusNote = "Model download and ONNX integration are scheduled for Phase 2."
            ),
            ModelId.ML_KIT_JAPANESE to ModelInfo(
                modelId = ModelId.ML_KIT_JAPANESE,
                status = ModelStatus.NOT_DOWNLOADED,
                statusNote = "Offline language model management will be enabled in Phase 3."
            ),
            ModelId.ML_KIT_ENGLISH to ModelInfo(
                modelId = ModelId.ML_KIT_ENGLISH,
                status = ModelStatus.NOT_DOWNLOADED,
                statusNote = "Offline language model management will be enabled in Phase 3."
            )
        )
    }

    private fun buildStatusMap(): Map<ModelId, ModelInfo> {
        return mapOf(
            ModelId.MANGA_OCR_ONNX to inspectLocalOcrModel(
                modelId = ModelId.MANGA_OCR_ONNX,
                relativeDir = "manga_ocr_onnx",
                requiredMarkerFile = "model.verified"
            ),
            ModelId.PADDLE_OCR to inspectLocalOcrModel(
                modelId = ModelId.PADDLE_OCR,
                relativeDir = "paddle_ocr",
                requiredMarkerFile = "model.verified"
            ),
            ModelId.ML_KIT_JAPANESE to ModelInfo(
                modelId = ModelId.ML_KIT_JAPANESE,
                status = ModelStatus.NOT_DOWNLOADED,
                version = null,
                verifiedSizeBytes = null,
                downloadAvailable = false,
                deleteAvailable = false,
                statusNote = "Offline language model management will be enabled in Phase 3."
            ),
            ModelId.ML_KIT_ENGLISH to ModelInfo(
                modelId = ModelId.ML_KIT_ENGLISH,
                status = ModelStatus.NOT_DOWNLOADED,
                version = null,
                verifiedSizeBytes = null,
                downloadAvailable = false,
                deleteAvailable = false,
                statusNote = "Offline language model management will be enabled in Phase 3."
            )
        )
    }

    private fun inspectLocalOcrModel(
        modelId: ModelId,
        relativeDir: String,
        requiredMarkerFile: String
    ): ModelInfo {
        val modelDir = File(modelsRootDir, relativeDir)
        val marker = File(modelDir, requiredMarkerFile)
        val onnxFiles = modelDir.listFiles { file ->
            file.isFile && file.extension.equals("onnx", ignoreCase = true) && file.length() > 0L
        }.orEmpty()

        val isVerifiedInstalled = marker.exists() && onnxFiles.isNotEmpty()
        return if (isVerifiedInstalled) {
            ModelInfo(
                modelId = modelId,
                status = ModelStatus.DOWNLOADED,
                version = null,
                verifiedSizeBytes = onnxFiles.sumOf { it.length() },
                downloadAvailable = false,
                deleteAvailable = true,
                statusNote = "Verified local model files detected."
            )
        } else {
            ModelInfo(
                modelId = modelId,
                status = ModelStatus.NOT_DOWNLOADED,
                version = null,
                verifiedSizeBytes = null,
                downloadAvailable = false,
                deleteAvailable = false,
                statusNote = "Model download and ONNX integration are scheduled for Phase 2."
            )
        }
    }
}
