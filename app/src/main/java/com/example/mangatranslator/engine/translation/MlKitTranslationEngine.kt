package com.example.mangatranslator.engine.translation

import com.example.mangatranslator.domain.model.DialogueInput
import com.example.mangatranslator.domain.model.EngineStatus
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.model.SupportedLanguage
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.domain.model.TranslationErrorCode
import com.example.mangatranslator.domain.model.TranslationFailureException
import com.example.mangatranslator.domain.model.TranslationOptions
import com.example.mangatranslator.domain.model.TranslationResult
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * On-device manga dialogue translator backed by Google ML Kit (`com.google.mlkit:translate`).
 * Requires the Japanese remote model to be explicitly downloaded before offline translation;
 * never silently downloads models or falls back to an online engine.
 */
class MlKitTranslationEngine(
    private val modelStatusRepository: ModelStatusRepository,
    private val modelGateway: MlKitLanguageModelGateway = AndroidMlKitLanguageModelGateway(),
    private val translatorFactory: MlKitTranslatorFactory = AndroidMlKitTranslatorFactory(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : TranslationEngine {

    override val engineId: String = TranslationEngineType.OFFLINE_ML_KIT.id
    override val displayName: String = TranslationEngineType.OFFLINE_ML_KIT.displayName

    private val sessionMutex = Mutex()
    private var activeSession: MlKitTranslatorSession? = null

    override suspend fun initialize(): Result<Unit> = withContext(ioDispatcher) {
        val jaDownloaded = modelGateway.isJapaneseModelDownloaded()
        if (!jaDownloaded) {
            return@withContext Result.failure(
                TranslationFailureException(
                    code = TranslationErrorCode.MODEL_MISSING,
                    message = "ML Kit Japanese offline model is not downloaded. Download it in Translation Settings or Model Management first."
                )
            )
        }
        sessionMutex.withLock {
            getOrCreateSessionLocked(
                sourceLanguage = SupportedLanguage.JAPANESE,
                targetLanguage = SupportedLanguage.ENGLISH
            )
        }
        Result.success(Unit)
    }

    override suspend fun translate(
        dialogues: List<DialogueInput>,
        options: TranslationOptions
    ): Result<List<TranslationResult>> = withContext(ioDispatcher) {
        if (options.sourceLanguage == options.targetLanguage) {
            return@withContext Result.failure(
                TranslationFailureException(
                    code = TranslationErrorCode.UNSUPPORTED_LANGUAGE_PAIR,
                    message = "Source and target languages must be different for ML Kit translation."
                )
            )
        }

        if (dialogues.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        // Strict offline/explicit-download guarantee: never invoke downloadModelIfNeeded() silently.
        val statusReady = modelStatusRepository.getModelStatus(ModelId.ML_KIT_JAPANESE).isInstalled
        val gatewayReady = modelGateway.isJapaneseModelDownloaded()
        if (!statusReady && !gatewayReady) {
            return@withContext Result.failure(
                TranslationFailureException(
                    code = TranslationErrorCode.MODEL_MISSING,
                    message = "ML Kit Japanese offline model is not downloaded. Download it explicitly before translating."
                )
            )
        }
        if (!gatewayReady) {
            return@withContext Result.failure(
                TranslationFailureException(
                    code = TranslationErrorCode.MODEL_MISSING,
                    message = "ML Kit Japanese offline model is missing on device. Re-download it in Translation Settings."
                )
            )
        }

        try {
            sessionMutex.withLock {
                val session = getOrCreateSessionLocked(
                    sourceLanguage = options.sourceLanguage,
                    targetLanguage = options.targetLanguage
                )
                val outputs = ArrayList<TranslationResult>(dialogues.size)
                for (block in dialogues) {
                    currentCoroutineContext().ensureActive()
                    if (block.text.isBlank()) {
                        outputs += TranslationResult(
                            dialogueId = block.id,
                            originalText = block.text,
                            translatedText = "",
                            speakerLabel = block.speakerLabel
                        )
                        continue
                    }

                    val translatedRaw = session.translate(block.text)
                    val formatted = if (!block.speakerLabel.isNullOrBlank()) {
                        "${block.speakerLabel}: $translatedRaw"
                    } else {
                        translatedRaw
                    }
                    outputs += TranslationResult(
                        dialogueId = block.id,
                        originalText = block.text,
                        translatedText = formatted,
                        speakerLabel = block.speakerLabel
                    )
                }
                Result.success(outputs)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: TranslationFailureException) {
            Result.failure(e)
        } catch (t: Throwable) {
            Result.failure(
                TranslationFailureException(
                    code = TranslationErrorCode.UNKNOWN,
                    message = t.message ?: "ML Kit offline translation failed.",
                    cause = t
                )
            )
        }
    }

    override suspend fun release() {
        withContext(ioDispatcher) {
            sessionMutex.withLock {
                activeSession?.close()
                activeSession = null
            }
        }
    }

    override fun getEngineStatus(): EngineStatus {
        val jaStatus = modelStatusRepository.getModelStatus(ModelId.ML_KIT_JAPANESE)
        return when {
            jaStatus == ModelStatus.FAILED -> EngineStatus.ERROR
            jaStatus == ModelStatus.DOWNLOADING || jaStatus == ModelStatus.INITIALIZING -> EngineStatus.INITIALIZING
            !jaStatus.isInstalled -> EngineStatus.MODEL_MISSING
            else -> EngineStatus.READY
        }
    }

    private fun getOrCreateSessionLocked(
        sourceLanguage: SupportedLanguage,
        targetLanguage: SupportedLanguage
    ): MlKitTranslatorSession {
        val existing = activeSession
        if (existing != null &&
            existing.sourceLanguage == sourceLanguage &&
            existing.targetLanguage == targetLanguage
        ) {
            return existing
        }
        existing?.close()
        return translatorFactory.create(sourceLanguage, targetLanguage).also {
            activeSession = it
        }
    }
}
