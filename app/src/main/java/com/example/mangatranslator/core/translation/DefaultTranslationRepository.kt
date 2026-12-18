package com.example.mangatranslator.core.translation

import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.GeminiModelCatalog
import com.example.mangatranslator.domain.model.TranslationBatchOutput
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.repository.SettingsRepository
import com.example.mangatranslator.domain.repository.TranslationRepository
import com.example.mangatranslator.engine.translation.TranslationEngineRegistry
import kotlinx.coroutines.flow.first

/**
 * Default [TranslationRepository] wiring persisted [SettingsRepository] options with the active
 * [TranslationEngineRegistry]. Never performs silent cross-engine fallbacks.
 */
class DefaultTranslationRepository(
    private val settingsRepository: SettingsRepository,
    private val translationEngineRegistry: TranslationEngineRegistry
) : TranslationRepository {

    override suspend fun translate(
        dialogues: List<DialogueInput>,
        engineTypeOverride: TranslationEngineType?,
        optionsOverride: TranslationOptions?
    ): Result<TranslationBatchOutput> {
        val settings = settingsRepository.settings.first()
        val targetEngine = engineTypeOverride ?: settings.selectedTranslationEngine
        val options = optionsOverride ?: TranslationOptions(
            sourceLanguage = settings.sourceLanguage,
            targetLanguage = settings.targetLanguage,
            preserveHonorifics = settings.preserveHonorifics,
            contextAware = settings.contextAwareTranslation,
            useCache = settings.translationCaching,
            quality = settings.translationQuality,
            geminiModelId = settings.geminiModelId,
            glossaryTerms = settings.parsedGlossaryTerms()
        )

        val engine = translationEngineRegistry.getEngine(targetEngine)
        val startNs = System.nanoTime()
        val result = engine.translate(dialogues, options)
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

        val contextUsed = targetEngine == TranslationEngineType.ONLINE_GEMINI &&
            options.contextAware &&
            (dialogues.size > 1 || options.previousDialogue.isNotEmpty() || options.glossaryTerms.isNotEmpty())

        val modelIdentifier = when (targetEngine) {
            TranslationEngineType.ONLINE_GEMINI -> options.geminiModelId.ifBlank { GeminiModelCatalog.DEFAULT_MODEL_ID }
            TranslationEngineType.OFFLINE_ML_KIT -> "mlkit-translate-17.0.3"
        }

        return result.map { items ->
            TranslationBatchOutput(
                results = items,
                engineType = targetEngine,
                sourceLanguage = options.sourceLanguage,
                targetLanguage = options.targetLanguage,
                processingTimeMs = elapsedMs,
                contextAwareUsed = contextUsed,
                modelIdentifier = modelIdentifier
            )
        }
    }
}
