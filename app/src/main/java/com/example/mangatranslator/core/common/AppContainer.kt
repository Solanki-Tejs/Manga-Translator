package com.example.mangatranslator.core.common

import android.content.Context
import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.core.modelmanager.ModelManifestParser
import com.example.mangatranslator.core.preferences.DataStoreSettingsRepository
import com.example.mangatranslator.core.preferences.userSettingsDataStore
import com.example.mangatranslator.core.security.AndroidKeystoreCipher
import com.example.mangatranslator.core.security.EncryptedApiKeyRepository
import com.example.mangatranslator.core.translation.DefaultTranslationRepository
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import com.example.mangatranslator.domain.repository.ModelManager
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import com.example.mangatranslator.domain.repository.SettingsRepository
import com.example.mangatranslator.domain.repository.TranslationRepository
import com.example.mangatranslator.engine.ocr.MangaOcrOnnxEngine
import com.example.mangatranslator.engine.ocr.OcrEngineRegistry
import com.example.mangatranslator.engine.ocr.OrtSessionManager
import com.example.mangatranslator.engine.ocr.PaddleOcrEngine
import com.example.mangatranslator.engine.page.MangaPageProcessor
import com.example.mangatranslator.engine.page.PageTextDetector
import com.example.mangatranslator.engine.translation.AndroidMlKitLanguageModelGateway
import com.example.mangatranslator.engine.translation.GeminiTranslationEngine
import com.example.mangatranslator.engine.translation.MlKitLanguageModelGateway
import com.example.mangatranslator.engine.translation.MlKitTranslationEngine
import com.example.mangatranslator.engine.translation.TranslationEngineRegistry
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manual dependency container for MangaTranslator.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val settingsRepository: SettingsRepository by lazy {
        DataStoreSettingsRepository(appContext.userSettingsDataStore)
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val ortSessionManager: OrtSessionManager by lazy {
        OrtSessionManager()
    }

    private val modelManifest by lazy {
        ModelManifestParser.loadFromAssets(appContext)
    }

    val mlKitModelGateway: MlKitLanguageModelGateway by lazy {
        AndroidMlKitLanguageModelGateway()
    }

    private val androidModelManager: AndroidModelManager by lazy {
        AndroidModelManager(
            modelsRootDir = File(appContext.filesDir, "models"),
            manifest = modelManifest,
            httpClient = okHttpClient,
            onBeforeDelete = { modelId ->
                when (modelId) {
                    ModelId.MANGA_OCR_ONNX -> mangaOcrOnnxEngine.release()
                    ModelId.PADDLE_OCR -> paddleOcrEngine.release()
                    ModelId.ML_KIT_JAPANESE -> mlKitTranslationEngine.release()
                    ModelId.ML_KIT_ENGLISH -> Unit
                }
            },
            mlKitModelGateway = mlKitModelGateway
        )
    }

    val modelStatusRepository: ModelStatusRepository get() = androidModelManager
    val modelManager: ModelManager get() = androidModelManager

    val apiKeyRepository: ApiKeyRepository by lazy {
        EncryptedApiKeyRepository(
            storageFile = File(appContext.noBackupFilesDir, "secure/gemini_api_key.enc"),
            keyCipher = AndroidKeystoreCipher()
        )
    }

    private val mangaOcrOnnxEngine by lazy {
        MangaOcrOnnxEngine(
            modelManager = androidModelManager,
            sessionManager = ortSessionManager
        )
    }

    private val paddleOcrEngine by lazy {
        PaddleOcrEngine(
            modelManager = androidModelManager,
            sessionManager = ortSessionManager
        )
    }

    val ocrEngineRegistry: OcrEngineRegistry by lazy {
        OcrEngineRegistry(
            mangaOcrOnnxEngine = mangaOcrOnnxEngine,
            paddleOcrEngine = paddleOcrEngine
        )
    }

    private val geminiTranslationEngine by lazy {
        GeminiTranslationEngine(
            apiKeyRepository = apiKeyRepository,
            httpClient = okHttpClient,
            settingsRepository = settingsRepository
        )
    }

    private val mlKitTranslationEngine by lazy {
        MlKitTranslationEngine(
            modelStatusRepository = modelStatusRepository,
            modelGateway = mlKitModelGateway
        )
    }

    val translationEngineRegistry: TranslationEngineRegistry by lazy {
        TranslationEngineRegistry(
            geminiTranslationEngine = geminiTranslationEngine,
            mlKitTranslationEngine = mlKitTranslationEngine
        )
    }

    val translationRepository: TranslationRepository by lazy {
        DefaultTranslationRepository(
            settingsRepository = settingsRepository,
            translationEngineRegistry = translationEngineRegistry
        )
    }

    val mangaPageProcessor: MangaPageProcessor by lazy {
        MangaPageProcessor(
            textDetector = PageTextDetector(ocrEngineRegistry = ocrEngineRegistry)
        )
    }
}
