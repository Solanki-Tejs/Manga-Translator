package com.example.mangatranslator.core.modelmanager

import com.example.mangatranslator.domain.model.ModelId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModelManifestAndChecksumTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesProjectAssetManifestSuccessfully() {
        val manifestFile = File("src/main/assets/models/ocr_model_manifest.json").let {
            if (it.exists()) it else File("app/src/main/assets/models/ocr_model_manifest.json")
        }
        assertTrue("Manifest file must exist at ${manifestFile.absolutePath}", manifestFile.exists())

        val parsed = manifestFile.inputStream().use { ModelManifestParser.parse(it) }
        assertTrue(parsed.containsKey(ModelId.MANGA_OCR_ONNX))
        assertTrue(parsed.containsKey(ModelId.PADDLE_OCR))

        val manga = parsed.getValue(ModelId.MANGA_OCR_ONNX)
        assertEquals("Apache-2.0", manga.license)
        assertEquals(4, manga.artifacts.size)
        assertTrue(manga.totalSizeBytes > 100_000_000L)

        val paddle = parsed.getValue(ModelId.PADDLE_OCR)
        assertEquals("Apache-2.0", paddle.license)
        assertEquals(3, paddle.artifacts.size)
        assertTrue(paddle.totalSizeBytes > 10_000_000L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonHttpsUrlInManifest() {
        val badJson = """
            {
              "schemaVersion": 1,
              "models": [
                {
                  "modelId": "PADDLE_OCR",
                  "displayName": "Paddle",
                  "version": "1.0",
                  "license": "Apache-2.0",
                  "sourceLabel": "test",
                  "directoryName": "paddle_ocr",
                  "artifacts": [
                    {
                      "fileName": "model.onnx",
                      "url": "http://insecure.example.com/model.onnx",
                      "sizeBytes": 100,
                      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        ModelManifestParser.parse(badJson)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidSha256InManifest() {
        val badJson = """
            {
              "schemaVersion": 1,
              "models": [
                {
                  "modelId": "PADDLE_OCR",
                  "displayName": "Paddle",
                  "version": "1.0",
                  "license": "Apache-2.0",
                  "sourceLabel": "test",
                  "directoryName": "paddle_ocr",
                  "artifacts": [
                    {
                      "fileName": "model.onnx",
                      "url": "https://example.com/model.onnx",
                      "sizeBytes": 100,
                      "sha256": "not-a-valid-hash"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        ModelManifestParser.parse(badJson)
    }

    @Test
    fun sha256VerifierValidatesMatchingAndMismatchedFiles() {
        val file = File(tempFolder.root, "sample.bin")
        file.writeBytes("manga-ocr-test-payload".toByteArray(Charsets.UTF_8))

        val computed = Sha256Verifier.computeSha256(file)
        assertTrue(Sha256Verifier.verify(file, computed))
        assertFalse(Sha256Verifier.verify(file, "0".repeat(64)))
        assertFalse(Sha256Verifier.verify(File(tempFolder.root, "missing.bin"), computed))
    }

    private fun assertFalse(value: Boolean) = org.junit.Assert.assertFalse(value)
}
