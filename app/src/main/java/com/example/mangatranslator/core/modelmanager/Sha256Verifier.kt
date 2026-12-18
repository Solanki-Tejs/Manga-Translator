package com.example.mangatranslator.core.modelmanager

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Streaming SHA-256 checksum computation and verification for downloaded model files.
 */
object Sha256Verifier {
    private const val BUFFER_SIZE_BYTES = 16 * 1024

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE_BYTES)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString(separator = "") { byte ->
            "%02x".format(byte)
        }
    }

    fun verify(file: File, expectedSha256: String): Boolean {
        if (!file.exists() || !file.isFile) return false
        val actual = computeSha256(file)
        return actual.equals(expectedSha256, ignoreCase = true)
    }
}
