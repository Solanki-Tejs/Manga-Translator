package com.example.mangatranslator.domain.repository

import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.model.UserSettings
import kotlinx.coroutines.flow.Flow

/**
 * Persistent storage contract for user engine selections and translation preferences.
 */
interface SettingsRepository {
    val settings: Flow<UserSettings>

    suspend fun setOcrEngine(engine: OcrEngineType)
    suspend fun setTranslationEngine(engine: TranslationEngineType)
    suspend fun setSourceLanguage(language: SupportedLanguage)
    suspend fun setTargetLanguage(language: SupportedLanguage)
    suspend fun setPreserveHonorifics(enabled: Boolean)
    suspend fun setContextAwareTranslation(enabled: Boolean)
    suspend fun setTranslationCaching(enabled: Boolean)
    suspend fun setTranslationQuality(quality: TranslationQuality)
    suspend fun setGeminiModelId(modelId: String)
    suspend fun setGlossaryNotes(notes: String)
}
