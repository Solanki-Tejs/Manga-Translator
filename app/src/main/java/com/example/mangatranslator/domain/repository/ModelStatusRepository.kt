package com.example.mangatranslator.domain.repository

import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import kotlinx.coroutines.flow.StateFlow

/**
 * Centralized status registry for OCR and offline translation models.
 */
interface ModelStatusRepository {
    val modelInfos: StateFlow<Map<ModelId, ModelInfo>>

    fun getModelStatus(modelId: ModelId): ModelStatus
    fun getModelInfo(modelId: ModelId): ModelInfo
    fun refreshStatuses()
}
