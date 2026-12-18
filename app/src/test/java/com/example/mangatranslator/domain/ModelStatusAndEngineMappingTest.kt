package com.example.mangatranslator.domain

import com.example.mangatranslator.core.common.DefaultModelStatusRepository
import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.EngineStatus
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.OcrEngineType
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationErrorCode
import com.example.mangatranslator.domain.model.TranslationFailureException
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationQuality
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import com.example.mangatranslator.engine.ocr.MangaOcrOnnxEngine
import com.example.mangatranslator.engine.ocr.OcrEngineRegistry
import com.example.mangatranslator.engine.ocr.OrtSessionManager
import com.example.mangatranslator.engine.ocr.PaddleOcrEngine
import com.example.mangatranslator.engine.translation.GeminiTranslationEngine
import com.example.mangatranslator.engine.translation.MlKitLanguageModelGateway
import com.example.mangatranslator.engine.translation.MlKitTranslationEngine
import com.example.mangatranslator.engine.translation.MlKitTranslatorFactory
import com.example.mangatranslator.engine.translation.MlKitTranslatorSession
import com.example.mangatranslator.engine.translation.TranslationEngineRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ModelStatusAndEngineMappingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private class FakeApiKeyRepository(
        initialStatus: GeminiConfigStatus = GeminiConfigStatus.API_KEY_MISSING
    ) : ApiKeyRepository {
        val statusFlow = MutableStateFlow(initialStatus)
        override val geminiConfigStatus: StateFlow<GeminiConfigStatus> = statusFlow
        override suspend fun saveApiKey(apiKey: String): Result<Unit> = Result.success(Unit)
        override suspend fun getApiKey(): Result<String?> = Result.success(null)
        override suspend fun deleteApiKey(): Result<Unit> = Result.success(Unit)
        override suspend fun hasApiKey(): Boolean = statusFlow.value != GeminiConfigStatus.API_KEY_MISSING
    }

    @Test
    fun initialModelStatusesAreNotDownloadedWhenNoVerifiedModelsExist() = runTest {
        val repository = DefaultModelStatusRepository(File(tempFolder.root, "models"), testDispatcher)
        val infos = repository.modelInfos.first()

        ModelId.entries.forEach { modelId ->
            val info = infos.getValue(modelId)
            assertEquals(ModelStatus.NOT_DOWNLOADED, info.status)
            assertNull(info.verifiedSizeBytes)
            assertFalse(info.downloadAvailable)
            assertFalse(info.deleteAvailable)
        }
    }

    @Test
    fun verifiedOnnxFilesWithMarkerReportDownloadedAndExactSize() = runTest {
        val modelsRoot = File(tempFolder.root, "models")
        val mangaDir = File(modelsRoot, "manga_ocr_onnx").apply { mkdirs() }
        File(mangaDir, "encoder.onnx").writeBytes(ByteArray(2048))
        File(mangaDir, "model.verified").writeText("verified")

        val repository = DefaultModelStatusRepository(modelsRoot, testDispatcher)
        val infos = repository.modelInfos.first()

        val mangaInfo = infos.getValue(ModelId.MANGA_OCR_ONNX)
        assertEquals(ModelStatus.DOWNLOADED, mangaInfo.status)
        assertEquals(2048L, mangaInfo.verifiedSizeBytes)
        assertTrue(mangaInfo.deleteAvailable)
        assertEquals(ModelStatus.NOT_DOWNLOADED, infos.getValue(ModelId.PADDLE_OCR).status)
    }

    @Test
    fun ocrAndTranslationRegistriesMapAndHandleMissingModels() = runTest {
        val modelsRoot = File(tempFolder.root, "models")
        val modelManager = AndroidModelManager(
            modelsRootDir = modelsRoot,
            manifest = emptyMap(),
            httpClient = OkHttpClient(),
            ioDispatcher = testDispatcher
        )
        val sessionManager = OrtSessionManager(ioDispatcher = testDispatcher)
        val apiKeyRepo = FakeApiKeyRepository(GeminiConfigStatus.API_KEY_MISSING)

        val mangaOcr = MangaOcrOnnxEngine(modelManager, sessionManager, testDispatcher)
        val paddleOcr = PaddleOcrEngine(modelManager, sessionManager, testDispatcher)
        val ocrRegistry = OcrEngineRegistry(mangaOcr, paddleOcr)

        assertSame(mangaOcr, ocrRegistry.getEngine(OcrEngineType.MANGA_OCR_ONNX))
        assertSame(paddleOcr, ocrRegistry.getEngine(OcrEngineType.PADDLE_OCR))
        assertEquals(ModelStatus.NOT_DOWNLOADED, mangaOcr.getModelStatus())
        assertEquals(ModelStatus.NOT_DOWNLOADED, paddleOcr.getModelStatus())
        assertTrue(mangaOcr.initialize().isFailure)
        assertTrue(paddleOcr.initialize().isFailure)

        val fakeMlKitGateway = object : MlKitLanguageModelGateway {
            override suspend fun isJapaneseModelDownloaded(): Boolean = false
            override suspend fun downloadJapaneseModel(requireWifi: Boolean): Result<Unit> = Result.success(Unit)
            override suspend fun deleteJapaneseModel(): Result<Unit> = Result.success(Unit)
        }
        val fakeMlKitFactory = object : MlKitTranslatorFactory {
            override fun create(
                sourceLanguage: SupportedLanguage,
                targetLanguage: SupportedLanguage
            ): MlKitTranslatorSession = error("Should not instantiate translator when model is missing")
        }

        val geminiEngine = GeminiTranslationEngine(apiKeyRepo, OkHttpClient())
        val mlKitEngine = MlKitTranslationEngine(modelManager, fakeMlKitGateway, fakeMlKitFactory, testDispatcher)
        val translationRegistry = TranslationEngineRegistry(geminiEngine, mlKitEngine)

        assertSame(geminiEngine, translationRegistry.getEngine(TranslationEngineType.ONLINE_GEMINI))
        assertSame(mlKitEngine, translationRegistry.getEngine(TranslationEngineType.OFFLINE_ML_KIT))
        assertEquals(EngineStatus.NOT_CONFIGURED, geminiEngine.getEngineStatus())
        assertEquals(EngineStatus.MODEL_MISSING, mlKitEngine.getEngineStatus())

        apiKeyRepo.statusFlow.value = GeminiConfigStatus.API_KEY_CONFIGURED
        assertEquals(EngineStatus.READY, geminiEngine.getEngineStatus())

        val options = TranslationOptions(
            sourceLanguage = SupportedLanguage.JAPANESE,
            targetLanguage = SupportedLanguage.ENGLISH,
            preserveHonorifics = true,
            contextAware = true,
            useCache = true,
            quality = TranslationQuality.BALANCED
        )
        val dialogues = listOf(DialogueInput(id = "G1", text = "おはよう", readingOrder = 1))
        val geminiErr = geminiEngine.translate(dialogues, options).exceptionOrNull() as? TranslationFailureException
        val mlKitErr = mlKitEngine.translate(dialogues, options).exceptionOrNull() as? TranslationFailureException
        assertEquals(TranslationErrorCode.API_KEY_MISSING, geminiErr?.code)
        assertEquals(TranslationErrorCode.MODEL_MISSING, mlKitErr?.code)
    }

    @Test
    fun ocrEngineIdentifiersMatchDomainEnum() {
        val modelManager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = emptyMap(),
            httpClient = OkHttpClient(),
            ioDispatcher = testDispatcher
        )
        val sessionManager = OrtSessionManager(ioDispatcher = testDispatcher)
        val mangaOcr = MangaOcrOnnxEngine(modelManager, sessionManager, testDispatcher)
        val paddleOcr = PaddleOcrEngine(modelManager, sessionManager, testDispatcher)

        assertEquals(OcrEngineType.MANGA_OCR_ONNX.id, mangaOcr.engineId)
        assertEquals(OcrEngineType.MANGA_OCR_ONNX.displayName, mangaOcr.displayName)
        assertEquals(OcrEngineType.PADDLE_OCR.id, paddleOcr.engineId)
        assertEquals(OcrEngineType.PADDLE_OCR.displayName, paddleOcr.displayName)
    }
}
