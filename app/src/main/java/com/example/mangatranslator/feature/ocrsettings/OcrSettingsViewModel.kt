package com.example.mangatranslator.feature.ocrsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import com.example.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class OcrEngineCardUi(
    val engineType: OcrEngineType,
    val isSelected: Boolean,
    val modelInfo: ModelInfo
)

data class OcrSettingsUiState(
    val isLoading: Boolean = true,
    val engines: List<OcrEngineCardUi> = emptyList(),
    val errorMessage: String? = null
)

class OcrSettingsViewModel(
    private val settingsRepository: SettingsRepository,
    modelStatusRepository: ModelStatusRepository
) : ViewModel() {

    private val actionErrorState = MutableStateFlow<String?>(null)

    val uiState: StateFlow<OcrSettingsUiState> = combine(
        settingsRepository.settings,
        modelStatusRepository.modelInfos,
        actionErrorState
    ) { settings, modelInfos, actionError ->
        val cards = listOf(
            OcrEngineCardUi(
                engineType = OcrEngineType.MANGA_OCR_ONNX,
                isSelected = settings.selectedOcrEngine == OcrEngineType.MANGA_OCR_ONNX,
                modelInfo = modelInfos[ModelId.MANGA_OCR_ONNX] ?: ModelInfo(
                    modelId = ModelId.MANGA_OCR_ONNX,
                    status = ModelStatus.NOT_DOWNLOADED
                )
            ),
            OcrEngineCardUi(
                engineType = OcrEngineType.PADDLE_OCR,
                isSelected = settings.selectedOcrEngine == OcrEngineType.PADDLE_OCR,
                modelInfo = modelInfos[ModelId.PADDLE_OCR] ?: ModelInfo(
                    modelId = ModelId.PADDLE_OCR,
                    status = ModelStatus.NOT_DOWNLOADED
                )
            )
        )
        OcrSettingsUiState(
            isLoading = false,
            engines = cards,
            errorMessage = actionError
        )
    }
        .catch { throwable ->
            emit(
                OcrSettingsUiState(
                    isLoading = false,
                    errorMessage = throwable.message ?: "Failed to load OCR settings."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = OcrSettingsUiState(isLoading = true)
        )

    fun selectOcrEngine(engine: OcrEngineType) {
        viewModelScope.launch {
            runCatching {
                settingsRepository.setOcrEngine(engine)
            }.onSuccess {
                actionErrorState.value = null
            }.onFailure { throwable ->
                actionErrorState.value = throwable.message ?: "Unable to save OCR engine selection."
            }
        }
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            modelStatusRepository: ModelStatusRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return OcrSettingsViewModel(
                    settingsRepository = settingsRepository,
                    modelStatusRepository = modelStatusRepository
                ) as T
            }
        }
    }
}
