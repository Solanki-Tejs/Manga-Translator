package com.example.mangatranslator.engine.translation

import com.example.mangatranslator.domain.model.SupportedLanguage
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Abstraction for ML Kit remote language model status, explicit downloads, and deletions.
 * Allows unit testing without Google Play Services.
 */
interface MlKitLanguageModelGateway {
    suspend fun isJapaneseModelDownloaded(): Boolean
    suspend fun downloadJapaneseModel(requireWifi: Boolean = false): Result<Unit>
    suspend fun deleteJapaneseModel(): Result<Unit>
}

/**
 * Session wrapper over an active ML Kit [Translator] instance for a single language pair.
 */
interface MlKitTranslatorSession {
    val sourceLanguage: SupportedLanguage
    val targetLanguage: SupportedLanguage
    suspend fun translate(text: String): String
    fun close()
}

/**
 * Factory creating [MlKitTranslatorSession] instances for [SupportedLanguage] pairs.
 */
interface MlKitTranslatorFactory {
    fun create(
        sourceLanguage: SupportedLanguage,
        targetLanguage: SupportedLanguage
    ): MlKitTranslatorSession
}

object MlKitLanguageMapper {
    fun toMlKitCode(language: SupportedLanguage): String {
        return when (language) {
            SupportedLanguage.JAPANESE -> TranslateLanguage.JAPANESE
            SupportedLanguage.ENGLISH -> TranslateLanguage.ENGLISH
        }
    }
}

class AndroidMlKitLanguageModelGateway(
    private val remoteModelManager: RemoteModelManager = RemoteModelManager.getInstance()
) : MlKitLanguageModelGateway {

    private fun japaneseModel(): TranslateRemoteModel {
        // Per official ML Kit docs, only non-English models are managed via TranslateRemoteModel;
        // TranslateLanguage.ENGLISH is built-in to the SDK and cannot be downloaded or deleted.
        return TranslateRemoteModel.Builder(TranslateLanguage.JAPANESE).build()
    }

    override suspend fun isJapaneseModelDownloaded(): Boolean {
        return runCatching {
            remoteModelManager.isModelDownloaded(japaneseModel()).awaitCancellable()
        }.getOrDefault(false)
    }

    override suspend fun downloadJapaneseModel(requireWifi: Boolean): Result<Unit> {
        return try {
            val builder = DownloadConditions.Builder()
            if (requireWifi) {
                builder.requireWifi()
            }
            remoteModelManager.download(japaneseModel(), builder.build()).awaitCancellable()
            val verified = isJapaneseModelDownloaded()
            if (verified) {
                Result.success(Unit)
            } else {
                Result.failure(
                    IOException("ML Kit download finished, but the Japanese model is not available locally.")
                )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(mapMlKitThrowable("Failed to download ML Kit Japanese model", t))
        }
    }

    override suspend fun deleteJapaneseModel(): Result<Unit> {
        return try {
            remoteModelManager.deleteDownloadedModel(japaneseModel()).awaitCancellable()
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(mapMlKitThrowable("Failed to delete ML Kit Japanese model", t))
        }
    }
}

class AndroidMlKitTranslatorFactory : MlKitTranslatorFactory {
    override fun create(
        sourceLanguage: SupportedLanguage,
        targetLanguage: SupportedLanguage
    ): MlKitTranslatorSession {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(MlKitLanguageMapper.toMlKitCode(sourceLanguage))
            .setTargetLanguage(MlKitLanguageMapper.toMlKitCode(targetLanguage))
            .build()
        val translator: Translator = Translation.getClient(options)
        return object : MlKitTranslatorSession {
            override val sourceLanguage: SupportedLanguage = sourceLanguage
            override val targetLanguage: SupportedLanguage = targetLanguage

            override suspend fun translate(text: String): String {
                return try {
                    translator.translate(text).awaitCancellable()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (t: Throwable) {
                    throw mapMlKitThrowable("ML Kit on-device translation failed", t)
                }
            }

            override fun close() {
                translator.close()
            }
        }
    }
}

internal fun mapMlKitThrowable(prefix: String, throwable: Throwable): Exception {
    if (throwable is MlKitException) {
        val detail = when (throwable.errorCode) {
            MlKitException.NOT_ENOUGH_SPACE ->
                "Insufficient device storage for ML Kit Japanese translation model."
            MlKitException.NETWORK_ISSUE,
            MlKitException.UNAVAILABLE ->
                "Network unavailable while contacting ML Kit model service."
            MlKitException.MODEL_HASH_MISMATCH ->
                "Downloaded ML Kit model failed integrity verification."
            MlKitException.NOT_FOUND ->
                "ML Kit Japanese translation model was not found on device."
            MlKitException.CANCELLED ->
                "ML Kit operation was cancelled."
            else -> throwable.message ?: "ML Kit error code ${throwable.errorCode}."
        }
        return IOException("$prefix: $detail", throwable)
    }
    return IOException("$prefix: ${throwable.message ?: "Unknown ML Kit error."}", throwable)
}

internal suspend fun <T> Task<T>.awaitCancellable(): T {
    if (isComplete) {
        val ex = exception
        if (ex != null) throw ex
        if (isCanceled) throw CancellationException("ML Kit task was cancelled.")
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
    return suspendCancellableCoroutine { cont ->
        addOnCompleteListener { completed ->
            if (!cont.isActive) return@addOnCompleteListener
            val ex = completed.exception
            when {
                ex != null -> cont.resumeWithException(ex)
                completed.isCanceled -> cont.cancel()
                else -> {
                    @Suppress("UNCHECKED_CAST")
                    cont.resume(completed.result as T)
                }
            }
        }
    }
}
