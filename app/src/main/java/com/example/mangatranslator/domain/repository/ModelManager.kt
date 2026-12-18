package com.example.mangatranslator.domain.repository

import com.example.mangatranslator.domain.model.ModelId

/**
 * Explicit user-initiated lifecycle operations for downloadable on-device models.
 */
interface ModelManager {
    suspend fun downloadModel(modelId: ModelId): Result<Unit>
    fun cancelDownload(modelId: ModelId)
    suspend fun deleteModel(modelId: ModelId): Result<Unit>
}
