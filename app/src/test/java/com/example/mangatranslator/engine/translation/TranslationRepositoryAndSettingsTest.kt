package com.example.mangatranslator.engine.translation

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mangatranslator.core.preferences.DataStoreSettingsRepository
import com.example.mangatranslator.core.translation.DefaultTranslationRepository
import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.EngineStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationErrorCode
import com.example.mangatranslator.domain.model.TranslationFailureException
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.model.TranslationResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationRepositoryAndSettingsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingTranslationEngine(
        override val engineId: String,
        override val displayName: String,
        var failWithCode: TranslationErrorCode? = null
    ) : TranslationEngine {
        var translateCallCount = 0
        var lastOptions: TranslationOptions? = null

        override suspend fun initialize(): Result<Unit> = Result.success(Unit)

        override suspend fun translate(
            dialogues: List<DialogueInput>,
            options: TranslationOptions
        ): Result<List<TranslationResult>> {
            translateCallCount++
            lastOptions = options
            failWithCode?.let { code ->
                return Result.failure(TranslationFailureException(code, "Simulated failure $code"))
            }
            return Result.success(
                dialogues.map { block ->
                    TranslationResult(
                        dialogueId = block.id,
                        originalText = block.text,
                        translatedText = "[$engineId] ${block.text}",
                        speakerLabel = block.speakerLabel
                    )
                }
            )
        }

        override suspend fun release() = Unit

        override fun getEngineStatus(): EngineStatus = EngineStatus.READY
    }

    @Test
    fun supportsAllFourOcrAndTranslationCombinationsAndPersistsPreferences() = runTest(UnconfinedTestDispatcher()) {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "phase3_settings.preferences_pb") }
        )
        val settingsRepo = DataStoreSettingsRepository(dataStore)
        settingsRepo.setGeminiModelId("gemini-2.5-pro")
        settingsRepo.setGlossaryNotes("先輩=senpai\n黒崎: Kurosaki")
        settingsRepo.setTranslationQuality(TranslationQuality.ACCURATE)

        val gemini = RecordingTranslationEngine(TranslationEngineType.ONLINE_GEMINI.id, "Gemini")
        val mlKit = RecordingTranslationEngine(TranslationEngineType.OFFLINE_ML_KIT.id, "ML Kit")
        val repo = DefaultTranslationRepository(
            settingsRepository = settingsRepo,
            translationEngineRegistry = TranslationEngineRegistry(gemini, mlKit)
        )

        val sample = listOf(
            DialogueInput("dlg_1", "何をしているんだ？", 1),
            DialogueInput("dlg_2", "いや、別に……", 2)
        )

        val combos = listOf(
            OcrEngineType.MANGA_OCR_ONNX to TranslationEngineType.ONLINE_GEMINI,
            OcrEngineType.MANGA_OCR_ONNX to TranslationEngineType.OFFLINE_ML_KIT,
            OcrEngineType.PADDLE_OCR to TranslationEngineType.ONLINE_GEMINI,
            OcrEngineType.PADDLE_OCR to TranslationEngineType.OFFLINE_ML_KIT
        )

        for ((ocr, trans) in combos) {
            settingsRepo.setOcrEngine(ocr)
            settingsRepo.setTranslationEngine(trans)
            val saved = settingsRepo.settings.first()
            assertEquals(ocr, saved.selectedOcrEngine)
            assertEquals(trans, saved.selectedTranslationEngine)

            val output = repo.translate(sample).getOrThrow()
            assertEquals(trans, output.engineType)
            assertEquals(listOf("dlg_1", "dlg_2"), output.results.map { it.dialogueId })
            assertEquals(listOf("何をしているんだ？", "いや、別に……"), output.results.map { it.originalText })
            if (trans == TranslationEngineType.ONLINE_GEMINI) {
                assertTrue(output.contextAwareUsed)
                assertEquals("gemini-2.5-pro", output.modelIdentifier)
            } else {
                assertFalse(output.contextAwareUsed)
            }
        }

        assertEquals(2, gemini.translateCallCount)
        assertEquals(2, mlKit.translateCallCount)
        assertEquals(mapOf("先輩" to "senpai", "黒崎" to "Kurosaki"), gemini.lastOptions?.glossaryTerms)
    }

    @Test
    fun offlineFailureNeverSilentlyFallsBackToOnlineGemini() = runTest(UnconfinedTestDispatcher()) {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "no_fallback.preferences_pb") }
        )
        val settingsRepo = DataStoreSettingsRepository(dataStore)
        settingsRepo.setTranslationEngine(TranslationEngineType.OFFLINE_ML_KIT)

        val gemini = RecordingTranslationEngine(TranslationEngineType.ONLINE_GEMINI.id, "Gemini")
        val mlKit = RecordingTranslationEngine(
            TranslationEngineType.OFFLINE_ML_KIT.id,
            "ML Kit",
            failWithCode = TranslationErrorCode.MODEL_MISSING
        )
        val repo = DefaultTranslationRepository(
            settingsRepository = settingsRepo,
            translationEngineRegistry = TranslationEngineRegistry(gemini, mlKit)
        )

        val result = repo.translate(listOf(DialogueInput("1", "おはよう", 1)))
        assertTrue(result.isFailure)
        assertEquals(1, mlKit.translateCallCount)
        assertEquals(0, gemini.translateCallCount)
    }
}
