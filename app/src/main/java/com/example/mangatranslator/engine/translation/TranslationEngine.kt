package com.example.mangatranslator.engine.translation

import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.EngineStatus
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationResult

/**
 * Common abstraction for online and offline manga dialogue translation engines.
 * Implementations must support translating multiple dialogue groups while preserving dialogue IDs.
 */
interface TranslationEngine {
    val engineId: String
    val displayName: String

    suspend fun initialize(): Result<Unit>

    suspend fun translate(
        dialogues: List<DialogueInput>,
        options: TranslationOptions
    ): Result<List<TranslationResult>>

    suspend fun release()

    fun getEngineStatus(): EngineStatus
}
