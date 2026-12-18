package com.example.mangatranslator.domain.repository

import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.TranslationBatchOutput
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationOptions

/**
 * Coordinates translation execution using persisted settings and the selected [TranslationEngineType]
 * without silent cross-engine fallbacks.
 */
interface TranslationRepository {
    suspend fun translate(
        dialogues: List<DialogueInput>,
        engineTypeOverride: TranslationEngineType? = null,
        optionsOverride: TranslationOptions? = null
    ): Result<TranslationBatchOutput>
}
