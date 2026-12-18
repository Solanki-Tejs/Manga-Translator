package com.example.mangatranslator.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.UserSettings
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import com.example.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DashboardUiState(
    val isLoading: Boolean = true,
    val selectedOcrEngine: OcrEngineType = OcrEngineType.MANGA_OCR_ONNX,
    val ocrModelStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val selectedTranslationEngine: TranslationEngineType = TranslationEngineType.OFFLINE_ML_KIT,
    val geminiConfigStatus: GeminiConfigStatus = GeminiConfigStatus.API_KEY_MISSING,
    val mlKitJapaneseStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val mlKitEnglishStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val showDeferredCaptureDialog: Boolean = false,
    val errorMessage: String? = null
)

class DashboardViewModel(
    settingsRepository: SettingsRepository,
    modelStatusRepository: ModelStatusRepository,
    apiKeyRepository: ApiKeyRepository
) : ViewModel() {

    private val showDeferredDialogState = MutableStateFlow(false)

    val uiState: StateFlow<DashboardUiState> = combine(
        settingsRepository.settings,
        modelStatusRepository.modelInfos,
        apiKeyRepository.geminiConfigStatus,
        showDeferredDialogState
    ) { settings: UserSettings, modelInfos, geminiStatus, showDialog ->
        val ocrModelId = when (settings.selectedOcrEngine) {
            OcrEngineType.MANGA_OCR_ONNX -> ModelId.MANGA_OCR_ONNX
            OcrEngineType.PADDLE_OCR -> ModelId.PADDLE_OCR
        }
        DashboardUiState(
            isLoading = false,
            selectedOcrEngine = settings.selectedOcrEngine,
            ocrModelStatus = modelInfos[ocrModelId]?.status ?: ModelStatus.NOT_DOWNLOADED,
            selectedTranslationEngine = settings.selectedTranslationEngine,
            geminiConfigStatus = geminiStatus,
            mlKitJapaneseStatus = modelInfos[ModelId.ML_KIT_JAPANESE]?.status ?: ModelStatus.NOT_DOWNLOADED,
            mlKitEnglishStatus = modelInfos[ModelId.ML_KIT_ENGLISH]?.status ?: ModelStatus.NOT_DOWNLOADED,
            showDeferredCaptureDialog = showDialog,
            errorMessage = null
        )
    }
        .catch { throwable ->
            emit(
                DashboardUiState(
                    isLoading = false,
                    errorMessage = throwable.message ?: "Failed to load dashboard configuration."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DashboardUiState(isLoading = true)
        )

    fun onStartScreenTranslationClicked() {
        showDeferredDialogState.value = true
    }

    fun onDismissDeferredCaptureDialog() {
        showDeferredDialogState.value = false
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            modelStatusRepository: ModelStatusRepository,
            apiKeyRepository: ApiKeyRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DashboardViewModel(
                    settingsRepository = settingsRepository,
                    modelStatusRepository = modelStatusRepository,
                    apiKeyRepository = apiKeyRepository
                ) as T
            }
        }
    }
}
