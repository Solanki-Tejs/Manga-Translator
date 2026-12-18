package com.example.mangatranslator.domain.model

/**
 * Supported translation engine implementations.
 */
enum class TranslationEngineType(
    val id: String,
    val displayName: String,
    val shortName: String,
    val description: String
) {
    ONLINE_GEMINI(
        id = "online_gemini",
        displayName = "Online AI Translation (Gemini)",
        shortName = "Gemini (Online)",
        description = "Context-aware online AI translation. Internet access and a valid Gemini API key are required."
    ),
    OFFLINE_ML_KIT(
        id = "offline_ml_kit",
        displayName = "Offline Translation (Google ML Kit)",
        shortName = "Offline ML Kit",
        description = "On-device Japanese to English translation. Language models must be downloaded before offline translation can work."
    );

    companion object {
        fun fromId(id: String?): TranslationEngineType {
            return entries.firstOrNull { it.id == id } ?: OFFLINE_ML_KIT
        }
    }
}

/**
 * Runtime status reported by a [com.example.mangatranslator.engine.translation.TranslationEngine].
 */
enum class EngineStatus(val label: String) {
    NOT_CONFIGURED("Not Configured"),
    MODEL_MISSING("Model Missing"),
    INITIALIZING("Initializing"),
    READY("Ready"),
    NOT_IMPLEMENTED("Coming in Phase 3"),
    ERROR("Error")
}

/**
 * Configuration and connection verification status for the Gemini online translation provider.
 */
enum class GeminiConfigStatus(val label: String) {
    API_KEY_MISSING("API Key Missing"),
    API_KEY_CONFIGURED("API Key Configured"),
    CONNECTION_NOT_TESTED("Connection Not Tested"),
    CONNECTION_FAILED("Connection Failed"),
    CONNECTION_READY("Connection Ready")
}

/**
 * Single manga dialogue unit submitted for batch translation.
 */
data class DialogueInput(
    val id: String,
    val text: String,
    val readingOrder: Int,
    val speakerLabel: String? = null
)

/**
 * Translated dialogue output preserving the originating [dialogueId] and [originalText].
 */
data class TranslationResult(
    val dialogueId: String,
    val originalText: String,
    val translatedText: String,
    val speakerLabel: String? = null
)

/**
 * Verified current Gemini Developer API model identifiers configurable by the user.
 */
object GeminiModelCatalog {
    const val DEFAULT_MODEL_ID = "gemini-2.5-flash"

    val presets: List<String> = listOf(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.5-pro"
    )
}

/**
 * Categorized failure reasons for translation and connection checks.
 */
enum class TranslationErrorCode {
    INVALID_INPUT,
    API_KEY_MISSING,
    INVALID_API_KEY,
    MODEL_MISSING,
    MODEL_UNAVAILABLE,
    RATE_LIMITED,
    NETWORK_ERROR,
    TIMEOUT,
    SERVER_ERROR,
    BAD_REQUEST,
    SAFETY_BLOCKED,
    TRUNCATED_RESPONSE,
    MALFORMED_RESPONSE,
    INCOMPLETE_BATCH,
    UNSUPPORTED_LANGUAGE_PAIR,
    CANCELLED,
    UNKNOWN
}

/**
 * Domain exception surfacing structured failure code and actionable user message.
 */
class TranslationFailureException(
    val code: TranslationErrorCode,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Per-request translation preferences passed to a translation engine.
 */
data class TranslationOptions(
    val sourceLanguage: SupportedLanguage,
    val targetLanguage: SupportedLanguage,
    val preserveHonorifics: Boolean,
    val contextAware: Boolean,
    val useCache: Boolean,
    val quality: TranslationQuality,
    val geminiModelId: String = GeminiModelCatalog.DEFAULT_MODEL_ID,
    val previousDialogue: List<String> = emptyList(),
    val glossaryTerms: Map<String, String> = emptyMap()
)

/**
 * Aggregate translation response produced by [com.example.mangatranslator.domain.repository.TranslationRepository].
 */
data class TranslationBatchOutput(
    val results: List<TranslationResult>,
    val engineType: TranslationEngineType,
    val sourceLanguage: SupportedLanguage,
    val targetLanguage: SupportedLanguage,
    val processingTimeMs: Long,
    val contextAwareUsed: Boolean,
    val modelIdentifier: String? = null
)
