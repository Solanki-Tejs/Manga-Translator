package com.example.mangatranslator.domain.model

/**
 * Languages supported by the manga translation configuration.
 */
enum class SupportedLanguage(
    val code: String,
    val displayName: String
) {
    JAPANESE("ja", "Japanese"),
    ENGLISH("en", "English");

    companion object {
        fun fromCode(code: String?, default: SupportedLanguage): SupportedLanguage {
            return entries.firstOrNull { it.code == code } ?: default
        }
    }
}

/**
 * Quality/latency preference for translation requests.
 */
enum class TranslationQuality(
    val id: String,
    val displayName: String
) {
    FAST("fast", "Fast"),
    BALANCED("balanced", "Balanced"),
    ACCURATE("accurate", "Accurate");

    companion object {
        fun fromId(id: String?): TranslationQuality {
            return entries.firstOrNull { it.id == id } ?: BALANCED
        }
    }
}

/**
 * Persisted hybrid application configuration.
 */
data class UserSettings(
    val selectedOcrEngine: OcrEngineType = OcrEngineType.MANGA_OCR_ONNX,
    val selectedTranslationEngine: TranslationEngineType = TranslationEngineType.OFFLINE_ML_KIT,
    val sourceLanguage: SupportedLanguage = SupportedLanguage.JAPANESE,
    val targetLanguage: SupportedLanguage = SupportedLanguage.ENGLISH,
    val preserveHonorifics: Boolean = true,
    val contextAwareTranslation: Boolean = true,
    val translationCaching: Boolean = true,
    val translationQuality: TranslationQuality = TranslationQuality.BALANCED,
    val geminiModelId: String = GeminiModelCatalog.DEFAULT_MODEL_ID,
    val glossaryNotes: String = ""
) {
    fun parsedGlossaryTerms(): Map<String, String> {
        if (glossaryNotes.isBlank()) return emptyMap()
        val parsed = linkedMapOf<String, String>()
        glossaryNotes.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val sep = trimmed.indexOf('=').takeIf { it > 0 }
                ?: trimmed.indexOf(':').takeIf { it > 0 }
                ?: return@forEach
            val term = trimmed.substring(0, sep).trim()
            val replacement = trimmed.substring(sep + 1).trim()
            if (term.isNotEmpty() && replacement.isNotEmpty()) {
                parsed[term] = replacement
            }
        }
        return parsed
    }
}
