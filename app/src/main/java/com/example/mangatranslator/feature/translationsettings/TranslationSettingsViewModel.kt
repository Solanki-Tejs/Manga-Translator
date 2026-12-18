package com.example.mangatranslator.feature.translationsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.GeminiModelCatalog
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import com.example.mangatranslator.domain.repository.ModelManager
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import com.example.mangatranslator.domain.repository.SettingsRepository
import com.example.mangatranslator.engine.translation.GeminiTranslationEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private data class TranslationSettingsActionState(
    val showApiKeyDialog: Boolean = false,
    val dialogErrorMessage: String? = null,
    val isTestingConnection: Boolean = false,
    val isManagingMlKitModel: Boolean = false,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null
)

data class TranslationSettingsUiState(
    val isLoading: Boolean = true,
    val selectedEngine: TranslationEngineType = TranslationEngineType.OFFLINE_ML_KIT,
    val geminiConfigStatus: GeminiConfigStatus = GeminiConfigStatus.API_KEY_MISSING,
    val geminiModelId: String = GeminiModelCatalog.DEFAULT_MODEL_ID,
    val sourceLanguage: SupportedLanguage = SupportedLanguage.JAPANESE,
    val targetLanguage: SupportedLanguage = SupportedLanguage.ENGLISH,
    val preserveHonorifics: Boolean = true,
    val contextAwareTranslation: Boolean = true,
    val translationQuality: TranslationQuality = TranslationQuality.BALANCED,
    val glossaryNotes: String = "",
    val mlKitJapaneseStatus: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val mlKitJapaneseNote: String = "",
    val mlKitJapaneseError: String? = null,
    val mlKitEnglishStatus: ModelStatus = ModelStatus.READY,
    val showApiKeyDialog: Boolean = false,
    val dialogErrorMessage: String? = null,
    val isTestingConnection: Boolean = false,
    val isManagingMlKitModel: Boolean = false,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null
) {
    val hasConfiguredApiKey: Boolean
        get() = geminiConfigStatus != GeminiConfigStatus.API_KEY_MISSING
}

class TranslationSettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val apiKeyRepository: ApiKeyRepository,
    modelStatusRepository: ModelStatusRepository,
    private val modelManager: ModelManager? = null,
    private val geminiTranslationEngine: GeminiTranslationEngine? = null
) : ViewModel() {

    private val actionState = MutableStateFlow(TranslationSettingsActionState())

    val uiState: StateFlow<TranslationSettingsUiState> = combine(
        settingsRepository.settings,
        apiKeyRepository.geminiConfigStatus,
        modelStatusRepository.modelInfos,
        actionState
    ) { settings, geminiStatus, modelInfos, actions ->
        val jaInfo = modelInfos[ModelId.ML_KIT_JAPANESE]
        val enInfo = modelInfos[ModelId.ML_KIT_ENGLISH]
        TranslationSettingsUiState(
            isLoading = false,
            selectedEngine = settings.selectedTranslationEngine,
            geminiConfigStatus = geminiStatus,
            geminiModelId = settings.geminiModelId,
            sourceLanguage = settings.sourceLanguage,
            targetLanguage = settings.targetLanguage,
            preserveHonorifics = settings.preserveHonorifics,
            contextAwareTranslation = settings.contextAwareTranslation,
            translationQuality = settings.translationQuality,
            glossaryNotes = settings.glossaryNotes,
            mlKitJapaneseStatus = jaInfo?.status ?: ModelStatus.NOT_DOWNLOADED,
            mlKitJapaneseNote = jaInfo?.statusNote.orEmpty(),
            mlKitJapaneseError = jaInfo?.errorMessage,
            mlKitEnglishStatus = enInfo?.status ?: ModelStatus.READY,
            showApiKeyDialog = actions.showApiKeyDialog,
            dialogErrorMessage = actions.dialogErrorMessage,
            isTestingConnection = actions.isTestingConnection,
            isManagingMlKitModel = actions.isManagingMlKitModel,
            feedbackMessage = actions.feedbackMessage,
            errorMessage = actions.errorMessage
        )
    }
        .catch { throwable ->
            emit(
                TranslationSettingsUiState(
                    isLoading = false,
                    errorMessage = throwable.message ?: "Failed to load translation settings."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = TranslationSettingsUiState(isLoading = true)
        )

    fun selectTranslationEngine(engine: TranslationEngineType) {
        viewModelScope.launch {
            runCatching {
                settingsRepository.setTranslationEngine(engine)
            }.onSuccess {
                actionState.value = actionState.value.copy(errorMessage = null)
            }.onFailure { throwable ->
                actionState.value = actionState.value.copy(
                    errorMessage = throwable.message ?: "Unable to save translation engine."
                )
            }
        }
    }

    fun setSourceLanguage(language: SupportedLanguage) {
        updatePreference { settingsRepository.setSourceLanguage(language) }
    }

    fun setTargetLanguage(language: SupportedLanguage) {
        updatePreference { settingsRepository.setTargetLanguage(language) }
    }

    fun setPreserveHonorifics(enabled: Boolean) {
        updatePreference { settingsRepository.setPreserveHonorifics(enabled) }
    }

    fun setContextAwareTranslation(enabled: Boolean) {
        updatePreference { settingsRepository.setContextAwareTranslation(enabled) }
    }

    fun setTranslationQuality(quality: TranslationQuality) {
        updatePreference { settingsRepository.setTranslationQuality(quality) }
    }

    fun setGeminiModelId(modelId: String) {
        updatePreference { settingsRepository.setGeminiModelId(modelId) }
    }

    fun setGlossaryNotes(notes: String) {
        updatePreference { settingsRepository.setGlossaryNotes(notes) }
    }

    fun openApiKeyDialog() {
        actionState.value = actionState.value.copy(
            showApiKeyDialog = true,
            dialogErrorMessage = null,
            errorMessage = null,
            feedbackMessage = null
        )
    }

    fun dismissApiKeyDialog() {
        actionState.value = actionState.value.copy(
            showApiKeyDialog = false,
            dialogErrorMessage = null
        )
    }

    fun saveApiKey(rawApiKey: String) {
        viewModelScope.launch {
            val result = apiKeyRepository.saveApiKey(rawApiKey)
            result.onSuccess {
                actionState.value = actionState.value.copy(
                    showApiKeyDialog = false,
                    dialogErrorMessage = null,
                    feedbackMessage = "API key encrypted with Android Keystore and saved.",
                    errorMessage = null
                )
            }.onFailure { throwable ->
                actionState.value = actionState.value.copy(
                    dialogErrorMessage = throwable.message ?: "Failed to store API key securely."
                )
            }
        }
    }

    fun deleteApiKey() {
        viewModelScope.launch {
            val result = apiKeyRepository.deleteApiKey()
            result.onSuccess {
                actionState.value = actionState.value.copy(
                    showApiKeyDialog = false,
                    dialogErrorMessage = null,
                    feedbackMessage = "Stored API key removed.",
                    errorMessage = null
                )
            }.onFailure { throwable ->
                actionState.value = actionState.value.copy(
                    dialogErrorMessage = throwable.message ?: "Failed to remove API key."
                )
            }
        }
    }

    fun testGeminiConnection() {
        val engine = geminiTranslationEngine
        if (engine == null) {
            actionState.value = actionState.value.copy(
                errorMessage = "Gemini engine is unavailable in this configuration."
            )
            return
        }
        if (actionState.value.isTestingConnection) return

        viewModelScope.launch {
            actionState.value = actionState.value.copy(
                isTestingConnection = true,
                feedbackMessage = null,
                errorMessage = null
            )
            val result = engine.testConnection()
            result.fold(
                onSuccess = { summary ->
                    actionState.value = actionState.value.copy(
                        isTestingConnection = false,
                        feedbackMessage = "Gemini connection verified ($summary).",
                        errorMessage = null
                    )
                },
                onFailure = { throwable ->
                    actionState.value = actionState.value.copy(
                        isTestingConnection = false,
                        errorMessage = throwable.message ?: "Gemini connection check failed."
                    )
                }
            )
        }
    }

    fun downloadMlKitJapaneseModel() {
        val manager = modelManager
        if (manager == null) {
            actionState.value = actionState.value.copy(
                errorMessage = "Model manager is unavailable."
            )
            return
        }
        if (actionState.value.isManagingMlKitModel) return

        viewModelScope.launch {
            actionState.value = actionState.value.copy(
                isManagingMlKitModel = true,
                feedbackMessage = null,
                errorMessage = null
            )
            val result = manager.downloadModel(ModelId.ML_KIT_JAPANESE)
            result.fold(
                onSuccess = {
                    actionState.value = actionState.value.copy(
                        isManagingMlKitModel = false,
                        feedbackMessage = "Japanese offline translation model downloaded and ready.",
                        errorMessage = null
                    )
                },
                onFailure = { throwable ->
                    actionState.value = actionState.value.copy(
                        isManagingMlKitModel = false,
                        errorMessage = throwable.message ?: "Failed to download ML Kit Japanese model."
                    )
                }
            )
        }
    }

    fun deleteMlKitJapaneseModel() {
        val manager = modelManager
        if (manager == null) {
            actionState.value = actionState.value.copy(
                errorMessage = "Model manager is unavailable."
            )
            return
        }
        if (actionState.value.isManagingMlKitModel) return

        viewModelScope.launch {
            actionState.value = actionState.value.copy(
                isManagingMlKitModel = true,
                feedbackMessage = null,
                errorMessage = null
            )
            val result = manager.deleteModel(ModelId.ML_KIT_JAPANESE)
            result.fold(
                onSuccess = {
                    actionState.value = actionState.value.copy(
                        isManagingMlKitModel = false,
                        feedbackMessage = "Japanese offline translation model removed from device.",
                        errorMessage = null
                    )
                },
                onFailure = { throwable ->
                    actionState.value = actionState.value.copy(
                        isManagingMlKitModel = false,
                        errorMessage = throwable.message ?: "Failed to delete ML Kit Japanese model."
                    )
                }
            )
        }
    }

    fun clearFeedback() {
        actionState.value = actionState.value.copy(feedbackMessage = null, errorMessage = null)
    }

    private fun updatePreference(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { actionState.value = actionState.value.copy(errorMessage = null) }
                .onFailure { throwable ->
                    actionState.value = actionState.value.copy(
                        errorMessage = throwable.message ?: "Unable to update translation preference."
                    )
                }
        }
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            apiKeyRepository: ApiKeyRepository,
            modelStatusRepository: ModelStatusRepository,
            modelManager: ModelManager? = null,
            geminiTranslationEngine: GeminiTranslationEngine? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return TranslationSettingsViewModel(
                    settingsRepository = settingsRepository,
                    apiKeyRepository = apiKeyRepository,
                    modelStatusRepository = modelStatusRepository,
                    modelManager = modelManager,
                    geminiTranslationEngine = geminiTranslationEngine
                ) as T
            }
        }
    }
}
