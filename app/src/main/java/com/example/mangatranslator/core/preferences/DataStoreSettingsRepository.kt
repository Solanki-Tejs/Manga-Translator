package com.example.mangatranslator.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.mangatranslator.domain.model.GeminiModelCatalog
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.model.UserSettings
import com.example.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

val Context.userSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "manga_translator_settings"
)

/**
 * DataStore-backed implementation of [SettingsRepository].
 * Note: API keys are never stored in this DataStore.
 */
class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>
) : SettingsRepository {

    private object Keys {
        val OCR_ENGINE = stringPreferencesKey("selected_ocr_engine")
        val TRANSLATION_ENGINE = stringPreferencesKey("selected_translation_engine")
        val SOURCE_LANGUAGE = stringPreferencesKey("source_language")
        val TARGET_LANGUAGE = stringPreferencesKey("target_language")
        val PRESERVE_HONORIFICS = booleanPreferencesKey("preserve_honorifics")
        val CONTEXT_AWARE_TRANSLATION = booleanPreferencesKey("context_aware_translation")
        val TRANSLATION_CACHING = booleanPreferencesKey("translation_caching")
        val TRANSLATION_QUALITY = stringPreferencesKey("translation_quality")
        val GEMINI_MODEL_ID = stringPreferencesKey("gemini_model_id")
        val GLOSSARY_NOTES = stringPreferencesKey("glossary_notes")
    }

    override val settings: Flow<UserSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            UserSettings(
                selectedOcrEngine = OcrEngineType.fromId(prefs[Keys.OCR_ENGINE]),
                selectedTranslationEngine = TranslationEngineType.fromId(prefs[Keys.TRANSLATION_ENGINE]),
                sourceLanguage = SupportedLanguage.fromCode(
                    prefs[Keys.SOURCE_LANGUAGE],
                    default = SupportedLanguage.JAPANESE
                ),
                targetLanguage = SupportedLanguage.fromCode(
                    prefs[Keys.TARGET_LANGUAGE],
                    default = SupportedLanguage.ENGLISH
                ),
                preserveHonorifics = prefs[Keys.PRESERVE_HONORIFICS] ?: true,
                contextAwareTranslation = prefs[Keys.CONTEXT_AWARE_TRANSLATION] ?: true,
                translationCaching = prefs[Keys.TRANSLATION_CACHING] ?: true,
                translationQuality = TranslationQuality.fromId(prefs[Keys.TRANSLATION_QUALITY]),
                geminiModelId = prefs[Keys.GEMINI_MODEL_ID]
                    ?.takeIf { it.isNotBlank() }
                    ?: GeminiModelCatalog.DEFAULT_MODEL_ID,
                glossaryNotes = prefs[Keys.GLOSSARY_NOTES].orEmpty()
            )
        }

    override suspend fun setOcrEngine(engine: OcrEngineType) {
        dataStore.edit { prefs ->
            prefs[Keys.OCR_ENGINE] = engine.id
        }
    }

    override suspend fun setTranslationEngine(engine: TranslationEngineType) {
        dataStore.edit { prefs ->
            prefs[Keys.TRANSLATION_ENGINE] = engine.id
        }
    }

    override suspend fun setSourceLanguage(language: SupportedLanguage) {
        dataStore.edit { prefs ->
            prefs[Keys.SOURCE_LANGUAGE] = language.code
        }
    }

    override suspend fun setTargetLanguage(language: SupportedLanguage) {
        dataStore.edit { prefs ->
            prefs[Keys.TARGET_LANGUAGE] = language.code
        }
    }

    override suspend fun setPreserveHonorifics(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.PRESERVE_HONORIFICS] = enabled
        }
    }

    override suspend fun setContextAwareTranslation(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.CONTEXT_AWARE_TRANSLATION] = enabled
        }
    }

    override suspend fun setTranslationCaching(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.TRANSLATION_CACHING] = enabled
        }
    }

    override suspend fun setTranslationQuality(quality: TranslationQuality) {
        dataStore.edit { prefs ->
            prefs[Keys.TRANSLATION_QUALITY] = quality.id
        }
    }

    override suspend fun setGeminiModelId(modelId: String) {
        val sanitized = modelId.trim().ifBlank { GeminiModelCatalog.DEFAULT_MODEL_ID }
        dataStore.edit { prefs ->
            prefs[Keys.GEMINI_MODEL_ID] = sanitized
        }
    }

    override suspend fun setGlossaryNotes(notes: String) {
        dataStore.edit { prefs ->
            prefs[Keys.GLOSSARY_NOTES] = notes
        }
    }
}
