package com.example.mangatranslator.engine.ocr

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.example.mangatranslator.domain.model.ModelId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Coordinates lazy ONNX Runtime initialization and ensures at most one OCR model
 * family is resident in memory at any time. Uses CPU execution baseline.
 */
class OrtSessionManager(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val mutex = Mutex()
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private var activeModelId: ModelId? = null
    private val activeSessions = linkedMapOf<String, OrtSession>()

    val environment: OrtEnvironment
        get() = env

    suspend fun acquireSessions(
        modelId: ModelId,
        modelFiles: Map<String, File>
    ): Result<Map<String, OrtSession>> = withContext(ioDispatcher) {
        mutex.withLock {
            if (activeModelId == modelId && activeSessions.keys == modelFiles.keys) {
                return@withLock Result.success(activeSessions.toMap())
            }

            closeActiveSessionsLocked()

            val loaded = linkedMapOf<String, OrtSession>()
            try {
                val options = createCpuSessionOptions()
                try {
                    for ((key, file) in modelFiles) {
                        require(file.exists() && file.isFile && file.length() > 0L) {
                            "Missing or empty ONNX model file: ${file.name}"
                        }
                        loaded[key] = env.createSession(file.absolutePath, options)
                    }
                } finally {
                    options.close()
                }
                activeModelId = modelId
                activeSessions.putAll(loaded)
                Result.success(activeSessions.toMap())
            } catch (oom: OutOfMemoryError) {
                loaded.values.forEach { runCatching { it.close() } }
                Result.failure(
                    IllegalStateException("Insufficient memory to load ${modelId.displayName} ONNX model.", oom)
                )
            } catch (t: Throwable) {
                loaded.values.forEach { runCatching { it.close() } }
                Result.failure(
                    IllegalStateException("Failed to initialize ONNX session for ${modelId.displayName}: ${t.message}", t)
                )
            }
        }
    }

    suspend fun release(modelId: ModelId? = null) = withContext(ioDispatcher) {
        mutex.withLock {
            if (modelId == null || activeModelId == modelId) {
                closeActiveSessionsLocked()
            }
        }
    }

    fun isLoaded(modelId: ModelId): Boolean = activeModelId == modelId && activeSessions.isNotEmpty()

    private fun closeActiveSessionsLocked() {
        activeSessions.values.forEach { session ->
            runCatching { session.close() }
        }
        activeSessions.clear()
        activeModelId = null
    }

    private fun createCpuSessionOptions(): OrtSession.SessionOptions {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        return OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
        }
    }
}
