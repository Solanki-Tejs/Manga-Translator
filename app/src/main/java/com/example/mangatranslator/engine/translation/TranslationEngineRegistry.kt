package com.example.mangatranslator.engine.translation

import com.example.mangatranslator.domain.model.TranslationEngineType

/**
 * Resolves registered [TranslationEngine] instances by [TranslationEngineType].
 */
class TranslationEngineRegistry(
    private val geminiTranslationEngine: TranslationEngine,
    private val mlKitTranslationEngine: TranslationEngine
) {
    fun getEngine(type: TranslationEngineType): TranslationEngine {
        return when (type) {
            TranslationEngineType.ONLINE_GEMINI -> geminiTranslationEngine
            TranslationEngineType.OFFLINE_ML_KIT -> mlKitTranslationEngine
        }
    }

    fun getAllEngines(): List<TranslationEngine> = listOf(geminiTranslationEngine, mlKitTranslationEngine)
}
