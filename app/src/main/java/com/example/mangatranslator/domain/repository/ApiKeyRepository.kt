package com.example.mangatranslator.domain.repository

import com.example.mangatranslator.domain.model.GeminiConfigStatus
import kotlinx.coroutines.flow.StateFlow

/**
 * Secure storage contract for the user's online translation API key.
 * Keys must never be stored in plain text or exposed in logs.
 */
interface ApiKeyRepository {
    val geminiConfigStatus: StateFlow<GeminiConfigStatus>

    suspend fun saveApiKey(apiKey: String): Result<Unit>
    suspend fun getApiKey(): Result<String?>
    suspend fun deleteApiKey(): Result<Unit>
    suspend fun hasApiKey(): Boolean
    suspend fun updateConnectionStatus(status: GeminiConfigStatus) {}
}
