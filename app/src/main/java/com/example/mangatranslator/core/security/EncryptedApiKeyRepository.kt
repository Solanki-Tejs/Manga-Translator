package com.example.mangatranslator.core.security

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.example.mangatranslator.domain.model.GeminiConfigStatus
import com.example.mangatranslator.domain.repository.ApiKeyRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.GeneralSecurityException
import java.util.Base64

/**
 * Persists encrypted Gemini API key bytes and IV in app-private no-backup storage.
 */
class EncryptedApiKeyRepository(
    private val storageFile: File,
    private val keyCipher: KeyCipher,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ApiKeyRepository {

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val statusState = MutableStateFlow(GeminiConfigStatus.API_KEY_MISSING)

    override val geminiConfigStatus: StateFlow<GeminiConfigStatus> = statusState.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                statusState.value = computeInitialStatus()
            }
        }
    }

    override suspend fun saveApiKey(apiKey: String): Result<Unit> = withContext(ioDispatcher) {
        mutex.withLock {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) {
                return@withLock Result.failure(IllegalArgumentException("API key cannot be blank."))
            }

            val plaintextBytes = trimmed.toByteArray(Charsets.UTF_8)
            try {
                runCatching {
                    val payload = try {
                        keyCipher.encrypt(plaintextBytes)
                    } catch (_: KeyPermanentlyInvalidatedException) {
                        keyCipher.resetKey()
                        keyCipher.encrypt(plaintextBytes)
                    }
                    writePayload(payload)
                    statusState.value = GeminiConfigStatus.API_KEY_CONFIGURED
                }
            } finally {
                plaintextBytes.fill(0)
            }
        }
    }

    override suspend fun getApiKey(): Result<String?> = withContext(ioDispatcher) {
        mutex.withLock {
            if (!storageFile.exists() || storageFile.length() == 0L) {
                statusState.value = GeminiConfigStatus.API_KEY_MISSING
                return@withLock Result.success(null)
            }

            try {
                val payload = readPayload()
                val decryptedBytes = keyCipher.decrypt(payload)
                val key = decryptedBytes.toString(Charsets.UTF_8)
                decryptedBytes.fill(0)
                if (key.isBlank()) {
                    clearStoredFile()
                    Result.success(null)
                } else {
                    Result.success(key)
                }
            } catch (e: KeyPermanentlyInvalidatedException) {
                clearStoredFile()
                keyCipher.resetKey()
                Result.failure(
                    IllegalStateException("Stored encryption key was invalidated. Please re-enter your API key.", e)
                )
            } catch (e: GeneralSecurityException) {
                clearStoredFile()
                Result.failure(
                    IllegalStateException("Unable to decrypt stored API key. Please re-enter your API key.", e)
                )
            } catch (e: IllegalArgumentException) {
                clearStoredFile()
                Result.failure(
                    IllegalStateException("Stored API key data was corrupted and has been cleared.", e)
                )
            } catch (e: IllegalStateException) {
                clearStoredFile()
                Result.failure(
                    IllegalStateException("Stored API key could not be unlocked. Please re-enter your API key.", e)
                )
            }
        }
    }

    override suspend fun deleteApiKey(): Result<Unit> = withContext(ioDispatcher) {
        mutex.withLock {
            runCatching {
                clearStoredFile()
                Unit
            }
        }
    }

    override suspend fun hasApiKey(): Boolean = withContext(ioDispatcher) {
        mutex.withLock {
            hasStoredPayload()
        }
    }

    override suspend fun updateConnectionStatus(status: GeminiConfigStatus) = withContext(ioDispatcher) {
        mutex.withLock {
            if (!hasStoredPayload()) {
                statusState.value = GeminiConfigStatus.API_KEY_MISSING
            } else {
                statusState.value = status
            }
        }
    }

    private fun computeInitialStatus(): GeminiConfigStatus {
        return if (hasStoredPayload()) {
            GeminiConfigStatus.API_KEY_CONFIGURED
        } else {
            GeminiConfigStatus.API_KEY_MISSING
        }
    }

    private fun hasStoredPayload(): Boolean {
        return storageFile.exists() && storageFile.length() > 0L
    }

    private fun writePayload(payload: EncryptedPayload) {
        storageFile.parentFile?.mkdirs()
        val encoder = Base64.getEncoder()
        val encodedIv = encoder.encodeToString(payload.iv)
        val encodedCipher = encoder.encodeToString(payload.cipherText)
        val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tempFile.writeText("$encodedIv\n$encodedCipher", Charsets.UTF_8)
        tempFile.setReadable(false, false)
        tempFile.setReadable(true, true)
        tempFile.setWritable(false, false)
        tempFile.setWritable(true, true)
        if (storageFile.exists() && !storageFile.delete()) {
            tempFile.delete()
            throw IllegalStateException("Failed to replace encrypted API key file.")
        }
        if (!tempFile.renameTo(storageFile)) {
            tempFile.delete()
            throw IllegalStateException("Failed to commit encrypted API key file.")
        }
    }

    private fun readPayload(): EncryptedPayload {
        val lines = storageFile.readLines(Charsets.UTF_8)
        require(lines.size == 2) { "Malformed encrypted API key payload." }
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(lines[0])
        val cipherText = decoder.decode(lines[1])
        require(iv.isNotEmpty() && cipherText.isNotEmpty()) { "Empty encrypted API key payload." }
        return EncryptedPayload(iv = iv, cipherText = cipherText)
    }

    private fun clearStoredFile() {
        if (storageFile.exists()) {
            storageFile.delete()
        }
        statusState.value = GeminiConfigStatus.API_KEY_MISSING
    }
}
