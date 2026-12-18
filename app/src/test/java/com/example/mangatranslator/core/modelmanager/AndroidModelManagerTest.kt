package com.example.mangatranslator.core.modelmanager

import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidModelManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    private fun buildManifest(
        payloadA: ByteArray,
        payloadB: ByteArray,
        overrideShaA: String? = null
    ): Map<ModelId, ModelManifestEntry> {
        return mapOf(
            ModelId.PADDLE_OCR to ModelManifestEntry(
                modelId = ModelId.PADDLE_OCR,
                displayName = "PaddleOCR Test",
                version = "test-v1",
                license = "Apache-2.0",
                sourceLabel = "MockWebServer",
                directoryName = "paddle_ocr",
                artifacts = listOf(
                    ModelArtifactSpec(
                        fileName = "det.onnx",
                        url = server.url("/det.onnx").toString(),
                        sizeBytes = payloadA.size.toLong(),
                        sha256 = overrideShaA ?: sha256Hex(payloadA)
                    ),
                    ModelArtifactSpec(
                        fileName = "dict.txt",
                        url = server.url("/dict.txt").toString(),
                        sizeBytes = payloadB.size.toLong(),
                        sha256 = sha256Hex(payloadB)
                    )
                )
            )
        )
    }

    @Test
    fun downloadVerifiesSha256AndDeleteRemovesFiles() = runTest(testDispatcher) {
        val detBytes = "dummy-onnx-det-bytes".toByteArray()
        val dictBytes = "あ\nい\nう\n".toByteArray()
        server.enqueue(MockResponse().setBody(String(detBytes)))
        server.enqueue(MockResponse().setBody(String(dictBytes)))

        val modelsRoot = File(tempFolder.root, "models")
        val manager = AndroidModelManager(
            modelsRootDir = modelsRoot,
            manifest = buildManifest(detBytes, dictBytes),
            httpClient = OkHttpClient(),
            storageSpaceProvider = { 500L * 1024L * 1024L },
            ioDispatcher = testDispatcher
        )

        assertEquals(ModelStatus.NOT_DOWNLOADED, manager.getModelStatus(ModelId.PADDLE_OCR))
        assertNull(manager.getVerifiedModelDirectory(ModelId.PADDLE_OCR))

        val downloadResult = manager.downloadModel(ModelId.PADDLE_OCR)
        assertTrue(downloadResult.isSuccess)
        assertEquals(ModelStatus.DOWNLOADED, manager.getModelStatus(ModelId.PADDLE_OCR))
        assertNotNull(manager.getVerifiedModelDirectory(ModelId.PADDLE_OCR))
        assertEquals((detBytes.size + dictBytes.size).toLong(), manager.getModelInfo(ModelId.PADDLE_OCR).verifiedSizeBytes)

        val deleteResult = manager.deleteModel(ModelId.PADDLE_OCR)
        assertTrue(deleteResult.isSuccess)
        assertEquals(ModelStatus.NOT_DOWNLOADED, manager.getModelStatus(ModelId.PADDLE_OCR))
        assertNull(manager.getVerifiedModelDirectory(ModelId.PADDLE_OCR))
    }

    @Test
    fun checksumMismatchFailsAndCleansPartialFiles() = runTest(testDispatcher) {
        val detBytes = "corrupted-bytes".toByteArray()
        val dictBytes = "あ\n".toByteArray()
        server.enqueue(MockResponse().setBody(String(detBytes)))

        val modelsRoot = File(tempFolder.root, "models")
        val manager = AndroidModelManager(
            modelsRootDir = modelsRoot,
            manifest = buildManifest(detBytes, dictBytes, overrideShaA = "f".repeat(64)),
            httpClient = OkHttpClient(),
            storageSpaceProvider = { 500L * 1024L * 1024L },
            ioDispatcher = testDispatcher
        )

        val result = manager.downloadModel(ModelId.PADDLE_OCR)
        assertTrue(result.isFailure)
        assertEquals(ModelStatus.FAILED, manager.getModelStatus(ModelId.PADDLE_OCR))
        assertNull(manager.getVerifiedModelDirectory(ModelId.PADDLE_OCR))

        val partFiles = File(modelsRoot, "paddle_ocr").listFiles { f -> f.name.endsWith(".part") }.orEmpty()
        assertEquals(0, partFiles.size)
    }

    @Test
    fun retryAfterFailureSucceeds() = runTest(testDispatcher) {
        val detBytes = "valid-det-bytes".toByteArray()
        val dictBytes = "あ\n".toByteArray()

        // First attempt returns HTTP 500
        server.enqueue(MockResponse().setResponseCode(500))
        // Retry succeeds
        server.enqueue(MockResponse().setBody(String(detBytes)))
        server.enqueue(MockResponse().setBody(String(dictBytes)))

        val manager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = buildManifest(detBytes, dictBytes),
            httpClient = OkHttpClient(),
            storageSpaceProvider = { 500L * 1024L * 1024L },
            ioDispatcher = testDispatcher
        )

        val firstAttempt = manager.downloadModel(ModelId.PADDLE_OCR)
        assertTrue(firstAttempt.isFailure)
        assertEquals(ModelStatus.FAILED, manager.getModelStatus(ModelId.PADDLE_OCR))

        val retryAttempt = manager.downloadModel(ModelId.PADDLE_OCR)
        assertTrue(retryAttempt.isSuccess)
        assertEquals(ModelStatus.DOWNLOADED, manager.getModelStatus(ModelId.PADDLE_OCR))
    }

    @Test
    fun insufficientStorageBlocksDownloadBeforeNetwork() = runTest(testDispatcher) {
        val detBytes = "det-bytes".toByteArray()
        val dictBytes = "dict".toByteArray()

        val manager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = buildManifest(detBytes, dictBytes),
            httpClient = OkHttpClient(),
            storageSpaceProvider = { 1024L }, // Far below safety buffer
            ioDispatcher = testDispatcher
        )

        val result = manager.downloadModel(ModelId.PADDLE_OCR)
        assertTrue(result.isFailure)
        assertEquals(ModelStatus.FAILED, manager.getModelStatus(ModelId.PADDLE_OCR))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun cancellationCleansPartialArtifactsAndPreventsInstalledState() = runTest {
        val detBytes = ByteArray(1024 * 128) { 1 }
        val dictBytes = "あ\n".toByteArray()
        server.enqueue(
            MockResponse()
                .setBody(String(detBytes))
                .throttleBody(1024, 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        )

        val modelsRoot = File(tempFolder.root, "models")
        val manager = AndroidModelManager(
            modelsRootDir = modelsRoot,
            manifest = buildManifest(detBytes, dictBytes),
            httpClient = OkHttpClient(),
            storageSpaceProvider = { 500L * 1024L * 1024L }
        )

        val job = async {
            manager.downloadModel(ModelId.PADDLE_OCR)
        }
        delay(80L)
        manager.cancelDownload(ModelId.PADDLE_OCR)

        runCatching { job.await() }
        assertNull(manager.getVerifiedModelDirectory(ModelId.PADDLE_OCR))
        assertFalse(manager.getModelStatus(ModelId.PADDLE_OCR).isInstalled)
    }

    @Test
    fun duplicateDownloadIsRejectedWhileInFlight() = runTest {
        val detBytes = ByteArray(1024 * 8) { 2 }
        val dictBytes = "あ\n".toByteArray()
        val requestStartedLatch = CountDownLatch(1)
        val releaseResponseLatch = CountDownLatch(1)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/det.onnx" -> {
                        requestStartedLatch.countDown()
                        releaseResponseLatch.await(5, TimeUnit.SECONDS)
                        MockResponse().setBody(String(detBytes))
                    }
                    "/dict.txt" -> MockResponse().setBody(String(dictBytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val manager = AndroidModelManager(
            modelsRootDir = File(tempFolder.root, "models"),
            manifest = buildManifest(detBytes, dictBytes),
            httpClient = OkHttpClient(),
            storageSpaceProvider = { 500L * 1024L * 1024L }
        )

        val firstJob = async(Dispatchers.IO) {
            manager.downloadModel(ModelId.PADDLE_OCR)
        }
        assertTrue(withContext(Dispatchers.IO) { requestStartedLatch.await(5, TimeUnit.SECONDS) })

        val duplicateResult = manager.downloadModel(ModelId.PADDLE_OCR)
        assertTrue(duplicateResult.isFailure)
        assertTrue(duplicateResult.exceptionOrNull()?.message?.contains("already downloading") == true)

        releaseResponseLatch.countDown()
        assertTrue(firstJob.await().isSuccess)
    }
}
