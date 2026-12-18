package com.example.mangatranslator.engine.translation

import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.core.modelmanager.StorageSpaceProvider
import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.EngineStatus
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationErrorCode
import com.example.mangatranslator.domain.model.TranslationFailureException
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationQuality
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class MlKitTranslationEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeMlKitModelGateway(
        var downloaded: Boolean = false,
        var failDownload: Boolean = false
    ) : MlKitLanguageModelGateway {
        var downloadCalls = 0
        var deleteCalls = 0

        override suspend fun isJapaneseModelDownloaded(): Boolean = downloaded

        override suspend fun downloadJapaneseModel(requireWifi: Boolean): Result<Unit> {
            downloadCalls++
            if (failDownload) return Result.failure(IOException("Network unavailable"))
            downloaded = true
            return Result.success(Unit)
        }

        override suspend fun deleteJapaneseModel(): Result<Unit> {
            deleteCalls++
            downloaded = false
            return Result.success(Unit)
        }
    }

    private class FakeTranslatorSession(
        override val sourceLanguage: SupportedLanguage,
        override val targetLanguage: SupportedLanguage,
        private val delayMs: Long = 0L,
        private val shouldFail: Boolean = false
    ) : MlKitTranslatorSession {
        var closed = false
        var translateCalls = 0

        override suspend fun translate(text: String): String {
            translateCalls++
            if (delayMs > 0L) delay(delayMs)
            if (shouldFail) throw IOException("Native ML Kit error")
            return when (text) {
                "何をしているんだ？" -> "What are you doing?"
                "いや、別に……" -> "No, nothing..."
                else -> "Translated($text)"
            }
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeTranslatorFactory(
        var nextDelayMs: Long = 0L,
        var nextShouldFail: Boolean = false
    ) : MlKitTranslatorFactory {
        val createdSessions = mutableListOf<FakeTranslatorSession>()

        override fun create(
            sourceLanguage: SupportedLanguage,
            targetLanguage: SupportedLanguage
        ): MlKitTranslatorSession {
            return FakeTranslatorSession(
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                delayMs = nextDelayMs,
                shouldFail = nextShouldFail
            ).also { createdSessions += it }
        }
    }

    private fun options(
        source: SupportedLanguage = SupportedLanguage.JAPANESE,
        target: SupportedLanguage = SupportedLanguage.ENGLISH
    ) = TranslationOptions(
        sourceLanguage = source,
        targetLanguage = target,
        preserveHonorifics = true,
        contextAware = true,
        useCache = false,
        quality = TranslationQuality.BALANCED
    )

    @Test
    fun languageMappingMatchesMlKitCodes() {
        assertEquals(TranslateLanguage.JAPANESE, MlKitLanguageMapper.toMlKitCode(SupportedLanguage.JAPANESE))
        assertEquals(TranslateLanguage.ENGLISH, MlKitLanguageMapper.toMlKitCode(SupportedLanguage.ENGLISH))
    }

    @Test
    fun missingModelPreventsTranslationAndNeverSilentlyDownloads() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val gateway = FakeMlKitModelGateway(downloaded = false)
        val factory = FakeTranslatorFactory()
        val modelManager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = emptyMap(),
            httpClient = OkHttpClient(),
            storageSpaceProvider = StorageSpaceProvider { 2L * 1024L * 1024L * 1024L },
            ioDispatcher = dispatcher,
            mlKitModelGateway = gateway
        )
        val engine = MlKitTranslationEngine(modelManager, gateway, factory, dispatcher)

        assertEquals(EngineStatus.MODEL_MISSING, engine.getEngineStatus())
        val result = engine.translate(
            listOf(DialogueInput("m1", "おはよう", 1)),
            options()
        )
        val err = result.exceptionOrNull() as TranslationFailureException
        assertEquals(TranslationErrorCode.MODEL_MISSING, err.code)
        assertEquals(0, gateway.downloadCalls)
        assertEquals(0, factory.createdSessions.size)
    }

    @Test
    fun explicitDownloadEnablesTranslationReusesTranslatorAndReleasesResources() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val gateway = FakeMlKitModelGateway(downloaded = false)
        val factory = FakeTranslatorFactory()
        lateinit var engine: MlKitTranslationEngine
        val modelManager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = emptyMap(),
            httpClient = OkHttpClient(),
            storageSpaceProvider = StorageSpaceProvider { 2L * 1024L * 1024L * 1024L },
            ioDispatcher = dispatcher,
            onBeforeDelete = { id ->
                if (id == ModelId.ML_KIT_JAPANESE) engine.release()
            },
            mlKitModelGateway = gateway
        )
        engine = MlKitTranslationEngine(modelManager, gateway, factory, dispatcher)

        val initialInfos = modelManager.modelInfos.first()
        assertEquals(ModelStatus.READY, initialInfos[ModelId.ML_KIT_ENGLISH]?.status)
        assertEquals(ModelStatus.NOT_DOWNLOADED, initialInfos[ModelId.ML_KIT_JAPANESE]?.status)

        assertTrue(modelManager.downloadModel(ModelId.ML_KIT_JAPANESE).isSuccess)
        assertEquals(1, gateway.downloadCalls)
        assertEquals(ModelStatus.DOWNLOADED, modelManager.getModelStatus(ModelId.ML_KIT_JAPANESE))
        assertEquals(EngineStatus.READY, engine.getEngineStatus())

        val firstBatch = engine.translate(
            listOf(
                DialogueInput("b1", "何をしているんだ？", 1),
                DialogueInput("b2", "いや、別に……", 2, speakerLabel = "Mika")
            ),
            options()
        ).getOrThrow()
        assertEquals("What are you doing?", firstBatch[0].translatedText)
        assertEquals("Mika: No, nothing...", firstBatch[1].translatedText)
        assertEquals("何をしているんだ？", firstBatch[0].originalText)

        // Second translation with same pair reuses translator instance
        assertTrue(engine.translate(listOf(DialogueInput("b3", "こんにちは", 1)), options()).isSuccess)
        assertEquals(1, factory.createdSessions.size)
        assertFalse(factory.createdSessions[0].closed)

        // Switching language direction closes old session and creates a new one
        assertTrue(
            engine.translate(
                listOf(DialogueInput("b4", "Hello", 1)),
                options(source = SupportedLanguage.ENGLISH, target = SupportedLanguage.JAPANESE)
            ).isSuccess
        )
        assertEquals(2, factory.createdSessions.size)
        assertTrue(factory.createdSessions[0].closed)
        assertFalse(factory.createdSessions[1].closed)

        // Delete releases active session first and resets status
        assertTrue(modelManager.deleteModel(ModelId.ML_KIT_JAPANESE).isSuccess)
        assertEquals(1, gateway.deleteCalls)
        assertTrue(factory.createdSessions[1].closed)
        assertEquals(ModelStatus.NOT_DOWNLOADED, modelManager.getModelStatus(ModelId.ML_KIT_JAPANESE))
    }

    @Test
    fun translationFailureAndCancellationBehaveSafely() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val gateway = FakeMlKitModelGateway(downloaded = true)
        val factory = FakeTranslatorFactory(nextShouldFail = true)
        val modelManager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = emptyMap(),
            httpClient = OkHttpClient(),
            storageSpaceProvider = StorageSpaceProvider { 2L * 1024L * 1024L * 1024L },
            ioDispatcher = dispatcher,
            mlKitModelGateway = gateway
        )
        val engine = MlKitTranslationEngine(modelManager, gateway, factory, dispatcher)

        val failResult = engine.translate(listOf(DialogueInput("1", "おはよう", 1)), options())
        assertTrue(failResult.isFailure)

        factory.nextShouldFail = false
        factory.nextDelayMs = 500L
        engine.release()

        val deferred = async {
            engine.translate(
                listOf(DialogueInput("1", "おはよう", 1), DialogueInput("2", "こんばんは", 2)),
                options()
            )
        }
        delay(50)
        deferred.cancel()
        val caught = runCatching { deferred.await() }.exceptionOrNull()
        assertTrue(caught is CancellationException)
    }
}
