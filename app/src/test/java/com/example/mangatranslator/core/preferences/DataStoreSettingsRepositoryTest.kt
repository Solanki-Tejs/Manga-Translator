package com.example.mangatranslator.core.preferences

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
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
class DataStoreSettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createRepository(
        scope: TestScope,
        file: File = File(tempFolder.root, "settings.preferences_pb")
    ): DataStoreSettingsRepository {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope.backgroundScope,
            produceFile = { file }
        )
        return DataStoreSettingsRepository(dataStore)
    }

    @Test
    fun defaultsMatchSpecification() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepository(this)
        val settings = repo.settings.first()

        assertEquals(OcrEngineType.MANGA_OCR_ONNX, settings.selectedOcrEngine)
        assertEquals(TranslationEngineType.OFFLINE_ML_KIT, settings.selectedTranslationEngine)
        assertEquals(SupportedLanguage.JAPANESE, settings.sourceLanguage)
        assertEquals(SupportedLanguage.ENGLISH, settings.targetLanguage)
        assertTrue(settings.preserveHonorifics)
        assertTrue(settings.contextAwareTranslation)
        assertTrue(settings.translationCaching)
        assertEquals(TranslationQuality.BALANCED, settings.translationQuality)
    }

    @Test
    fun ocrEngineSelectionPersistsAcrossRepositoryInstances() = runTest(UnconfinedTestDispatcher()) {
        val file = File(tempFolder.root, "ocr_persist.preferences_pb")
        val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val firstDataStore = PreferenceDataStoreFactory.create(
            scope = firstScope,
            produceFile = { file }
        )
        val firstRepo = DataStoreSettingsRepository(firstDataStore)
        firstRepo.setOcrEngine(OcrEngineType.PADDLE_OCR)
        assertEquals(OcrEngineType.PADDLE_OCR, firstRepo.settings.first().selectedOcrEngine)
        firstScope.cancel()
        firstScope.coroutineContext[Job]?.join()

        val secondScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val secondDataStore = PreferenceDataStoreFactory.create(
            scope = secondScope,
            produceFile = { file }
        )
        val secondRepo = DataStoreSettingsRepository(secondDataStore)
        assertEquals(OcrEngineType.PADDLE_OCR, secondRepo.settings.first().selectedOcrEngine)
        secondScope.cancel()
        secondScope.coroutineContext[Job]?.join()
    }

    @Test
    fun translationEngineSelectionPersistsAcrossRepositoryInstances() = runTest(UnconfinedTestDispatcher()) {
        val file = File(tempFolder.root, "trans_persist.preferences_pb")
        val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val firstDataStore = PreferenceDataStoreFactory.create(
            scope = firstScope,
            produceFile = { file }
        )
        val firstRepo = DataStoreSettingsRepository(firstDataStore)
        firstRepo.setTranslationEngine(TranslationEngineType.ONLINE_GEMINI)
        assertEquals(
            TranslationEngineType.ONLINE_GEMINI,
            firstRepo.settings.first().selectedTranslationEngine
        )
        firstScope.cancel()
        firstScope.coroutineContext[Job]?.join()

        val secondScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val secondDataStore = PreferenceDataStoreFactory.create(
            scope = secondScope,
            produceFile = { file }
        )
        val secondRepo = DataStoreSettingsRepository(secondDataStore)
        assertEquals(
            TranslationEngineType.ONLINE_GEMINI,
            secondRepo.settings.first().selectedTranslationEngine
        )
        secondScope.cancel()
        secondScope.coroutineContext[Job]?.join()
    }

    @Test
    fun changingOcrEngineDoesNotModifyTranslationEngineAndViceVersa() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepository(this)

        // Start from defaults: MANGA_OCR_ONNX + OFFLINE_ML_KIT
        repo.setOcrEngine(OcrEngineType.PADDLE_OCR)
        var settings = repo.settings.first()
        assertEquals(OcrEngineType.PADDLE_OCR, settings.selectedOcrEngine)
        assertEquals(TranslationEngineType.OFFLINE_ML_KIT, settings.selectedTranslationEngine)

        // Switch translation to ONLINE_GEMINI; OCR must stay PADDLE_OCR
        repo.setTranslationEngine(TranslationEngineType.ONLINE_GEMINI)
        settings = repo.settings.first()
        assertEquals(OcrEngineType.PADDLE_OCR, settings.selectedOcrEngine)
        assertEquals(TranslationEngineType.ONLINE_GEMINI, settings.selectedTranslationEngine)

        // Switch OCR back to MANGA_OCR_ONNX; translation must stay ONLINE_GEMINI
        repo.setOcrEngine(OcrEngineType.MANGA_OCR_ONNX)
        settings = repo.settings.first()
        assertEquals(OcrEngineType.MANGA_OCR_ONNX, settings.selectedOcrEngine)
        assertEquals(TranslationEngineType.ONLINE_GEMINI, settings.selectedTranslationEngine)

        // Switch translation back to OFFLINE_ML_KIT; OCR must stay MANGA_OCR_ONNX
        repo.setTranslationEngine(TranslationEngineType.OFFLINE_ML_KIT)
        settings = repo.settings.first()
        assertEquals(OcrEngineType.MANGA_OCR_ONNX, settings.selectedOcrEngine)
        assertEquals(TranslationEngineType.OFFLINE_ML_KIT, settings.selectedTranslationEngine)
    }

    @Test
    fun languagePreferencesPersist() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepository(this)
        repo.setSourceLanguage(SupportedLanguage.ENGLISH)
        repo.setTargetLanguage(SupportedLanguage.JAPANESE)

        val settings = repo.settings.first()
        assertEquals(SupportedLanguage.ENGLISH, settings.sourceLanguage)
        assertEquals(SupportedLanguage.JAPANESE, settings.targetLanguage)
    }

    @Test
    fun translationPreferencesPersist() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepository(this)
        repo.setPreserveHonorifics(false)
        repo.setContextAwareTranslation(false)
        repo.setTranslationCaching(false)
        repo.setTranslationQuality(TranslationQuality.ACCURATE)

        val settings = repo.settings.first()
        assertFalse(settings.preserveHonorifics)
        assertFalse(settings.contextAwareTranslation)
        assertFalse(settings.translationCaching)
        assertEquals(TranslationQuality.ACCURATE, settings.translationQuality)
    }
}
