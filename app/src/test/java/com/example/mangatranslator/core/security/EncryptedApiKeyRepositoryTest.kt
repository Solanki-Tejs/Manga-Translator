package com.example.mangatranslator.core.security

import com.example.mangatranslator.domain.model.GeminiConfigStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@OptIn(ExperimentalCoroutinesApi::class)
class EncryptedApiKeyRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()

    private fun createRepo(storageFile: File, cipher: KeyCipher): EncryptedApiKeyRepository {
        return EncryptedApiKeyRepository(storageFile, cipher, ioDispatcher = testDispatcher)
    }

    /**
     * JVM-compatible AES-256-GCM cipher matching AndroidKeystoreCipher's algorithm and tag length.
     */
    private class JvmAesGcmCipher : KeyCipher {
        private var secretKey: SecretKey = generateKey()

        override fun encrypt(plaintext: ByteArray): EncryptedPayload {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            return EncryptedPayload(iv = cipher.iv, cipherText = cipher.doFinal(plaintext))
        }

        override fun decrypt(payload: EncryptedPayload): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, payload.iv))
            return cipher.doFinal(payload.cipherText)
        }

        override fun resetKey() {
            secretKey = generateKey()
        }

        private fun generateKey(): SecretKey {
            val generator = KeyGenerator.getInstance("AES")
            generator.init(256)
            return generator.generateKey()
        }
    }

    @Test
    fun encryptsPersistsAndDecryptsSyntheticKeyWithoutPlaintextOnDisk() = runTest {
        val storageFile = File(tempFolder.root, "secure/test_key.enc")
        val cipher = JvmAesGcmCipher()
        val repository = createRepo(storageFile, cipher)

        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repository.geminiConfigStatus.first())
        assertFalse(repository.hasApiKey())

        val dummyKey = "dummy-test-credential-alpha"
        val saveResult = repository.saveApiKey("  $dummyKey  ")
        assertTrue(saveResult.isSuccess)
        assertTrue(repository.hasApiKey())
        assertEquals(GeminiConfigStatus.API_KEY_CONFIGURED, repository.geminiConfigStatus.first())

        val storedText = storageFile.readText(Charsets.UTF_8)
        assertFalse("Ciphertext file must not contain plaintext", storedText.contains(dummyKey))

        val loaded = repository.getApiKey()
        assertTrue(loaded.isSuccess)
        assertEquals(dummyKey, loaded.getOrNull())
    }

    @Test
    fun replaceAndDeleteApiKeyUpdatesStorageAndStatus() = runTest {
        val storageFile = File(tempFolder.root, "secure/test_key.enc")
        val cipher = JvmAesGcmCipher()
        val repository = createRepo(storageFile, cipher)

        assertTrue(repository.saveApiKey("dummy-first-token").isSuccess)
        assertEquals("dummy-first-token", repository.getApiKey().getOrNull())

        assertTrue(repository.saveApiKey("dummy-second-token").isSuccess)
        assertEquals("dummy-second-token", repository.getApiKey().getOrNull())
        assertEquals(GeminiConfigStatus.API_KEY_CONFIGURED, repository.geminiConfigStatus.first())

        assertTrue(repository.deleteApiKey().isSuccess)
        assertFalse(repository.hasApiKey())
        assertFalse(storageFile.exists())
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repository.geminiConfigStatus.first())
        assertNull(repository.getApiKey().getOrNull())
    }

    @Test
    fun blankKeyIsRejected() = runTest {
        val storageFile = File(tempFolder.root, "secure/test_key.enc")
        val repository = createRepo(storageFile, JvmAesGcmCipher())

        val result = repository.saveApiKey("   ")
        assertTrue(result.isFailure)
        assertFalse(repository.hasApiKey())
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repository.geminiConfigStatus.first())
    }

    @Test
    fun corruptedCiphertextClearsInvalidDataAndResetsStatus() = runTest {
        val storageFile = File(tempFolder.root, "secure/test_key.enc")
        val cipher = JvmAesGcmCipher()
        val repository = createRepo(storageFile, cipher)

        assertTrue(repository.saveApiKey("dummy-valid-token").isSuccess)
        // Corrupt stored payload
        storageFile.writeText("not-valid-base64-iv\nnot-valid-base64-cipher", Charsets.UTF_8)

        val result = repository.getApiKey()
        assertTrue(result.isFailure)
        assertFalse(storageFile.exists())
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repository.geminiConfigStatus.first())
    }

    @Test
    fun invalidatedKeyFailsGracefullyAndClearsUnreadablePayload() = runTest {
        val storageFile = File(tempFolder.root, "secure/test_key.enc")
        val cipher = JvmAesGcmCipher()
        val repository = createRepo(storageFile, cipher)

        assertTrue(repository.saveApiKey("dummy-valid-token").isSuccess)
        // Simulate key rotation / invalidation
        cipher.resetKey()

        val result = repository.getApiKey()
        assertTrue(result.isFailure)
        assertFalse(storageFile.exists())
        assertEquals(GeminiConfigStatus.API_KEY_MISSING, repository.geminiConfigStatus.first())
    }
}
