package com.example.mangatranslator.feature.appsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.model.UserSettings
import com.example.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AppSettingsUiState(
    val isLoading: Boolean = true,
    val settings: UserSettings = UserSettings(),
    val errorMessage: String? = null
)

class AppSettingsViewModel(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val actionErrorState = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AppSettingsUiState> = combine(
        settingsRepository.settings,
        actionErrorState
    ) { settings, actionError ->
        AppSettingsUiState(
            isLoading = false,
            settings = settings,
            errorMessage = actionError
        )
    }
        .catch { throwable ->
            emit(
                AppSettingsUiState(
                    isLoading = false,
                    errorMessage = throwable.message ?: "Failed to load application settings."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AppSettingsUiState(isLoading = true)
        )

    fun setSourceLanguage(language: SupportedLanguage) {
        updateSetting { settingsRepository.setSourceLanguage(language) }
    }

    fun setTargetLanguage(language: SupportedLanguage) {
        updateSetting { settingsRepository.setTargetLanguage(language) }
    }

    fun setPreserveHonorifics(enabled: Boolean) {
        updateSetting { settingsRepository.setPreserveHonorifics(enabled) }
    }

    fun setContextAwareTranslation(enabled: Boolean) {
        updateSetting { settingsRepository.setContextAwareTranslation(enabled) }
    }

    fun setTranslationCaching(enabled: Boolean) {
        updateSetting { settingsRepository.setTranslationCaching(enabled) }
    }

    fun setTranslationQuality(quality: TranslationQuality) {
        updateSetting { settingsRepository.setTranslationQuality(quality) }
    }

    private fun updateSetting(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { actionErrorState.value = null }
                .onFailure { throwable ->
                    actionErrorState.value = throwable.message ?: "Unable to update setting."
                }
        }
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AppSettingsViewModel(settingsRepository) as T
            }
        }
    }
}
