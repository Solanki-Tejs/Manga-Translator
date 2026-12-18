package com.example.mangatranslator.core.modelmanager

import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.model.ModelStatus
import com.example.mangatranslator.domain.repository.ModelManager
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import com.example.mangatranslator.engine.translation.MlKitLanguageModelGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Explicit user-triggered model downloader, SHA-256 verifier, and app-private storage manager.
 */
class AndroidModelManager(
    private val modelsRootDir: File,
    private val manifest: Map<ModelId, ModelManifestEntry>,
    private val httpClient: OkHttpClient,
    private val storageSpaceProvider: StorageSpaceProvider = AndroidStorageSpaceProvider(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onBeforeDelete: suspend (ModelId) -> Unit = {},
    private val mlKitModelGateway: MlKitLanguageModelGateway? = null
) : ModelStatusRepository, ModelManager {

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val downloadMutex = Mutex()
    private val activeCalls = mutableMapOf<ModelId, Call>()
    private val activeJobs = mutableMapOf<ModelId, Job>()

    private val statusesState = MutableStateFlow(buildInitialPlaceholders())
    override val modelInfos: StateFlow<Map<ModelId, ModelInfo>> = statusesState.asStateFlow()

    init {
        refreshStatuses()
    }

    override fun getModelStatus(modelId: ModelId): ModelStatus {
        return statusesState.value[modelId]?.status ?: ModelStatus.NOT_DOWNLOADED
    }

    override fun getModelInfo(modelId: ModelId): ModelInfo {
        return statusesState.value[modelId] ?: buildFallbackInfo(modelId)
    }

    override fun refreshStatuses() {
        scope.launch {
            val inspected = inspectAllModels()
            statusesState.update { current ->
                inspected.mapValues { (id, diskInfo) ->
                    val existing = current[id]
                    if (existing?.status == ModelStatus.DOWNLOADING) existing else diskInfo
                }
            }
        }
    }

    /**
     * Backs up verified local OCR model files into a user-selected SAF folder so models survive
     * app uninstall/reinstall cycles without re-downloading.
     */
    suspend fun backupModelsToFolder(
        context: android.content.Context,
        treeUri: android.net.Uri
    ): Result<ModelBackupSummary> {
        return ModelFolderBackup.backupInstalledModels(
            context = context,
            treeUri = treeUri,
            modelsRootDir = modelsRootDir,
            manifest = manifest,
            ioDispatcher = ioDispatcher
        )
    }

    /**
     * Restores OCR models from a user-selected folder, strictly verifying sizes and SHA-256 hashes
     * against the bundled APK manifest before activating them in app-private storage.
     */
    suspend fun restoreModelsFromFolder(
        context: android.content.Context,
        treeUri: android.net.Uri
    ): Result<ModelRestoreSummary> {
        val outcome = ModelFolderBackup.restoreModelsFromFolder(
            context = context,
            treeUri = treeUri,
            modelsRootDir = modelsRootDir,
            manifest = manifest,
            ioDispatcher = ioDispatcher
        )
        if (outcome.isSuccess) {
            val inspected = inspectAllModels()
            statusesState.update { current ->
                inspected.mapValues { (id, diskInfo) ->
                    val existing = current[id]
                    if (existing?.status == ModelStatus.DOWNLOADING) existing else diskInfo
                }
            }
        }
        return outcome
    }

    /**
     * Resolves verified local directory for [modelId], or null if not installed/verified.
     */
    fun getVerifiedModelDirectory(modelId: ModelId): File? {
        val entry = manifest[modelId] ?: return null
        val dir = File(modelsRootDir, entry.directoryName)
        val marker = File(dir, VERIFIED_MARKER_FILE)
        if (!marker.exists()) return null
        val allExist = entry.artifacts.all { art ->
            val file = File(dir, art.fileName)
            file.isFile && file.length() == art.sizeBytes
        }
        return if (allExist) dir else null
    }

    override suspend fun downloadModel(modelId: ModelId): Result<Unit> = withContext(ioDispatcher) {
        if (modelId == ModelId.ML_KIT_JAPANESE && mlKitModelGateway != null) {
            return@withContext downloadMlKitJapaneseModel(mlKitModelGateway)
        }
        if (modelId == ModelId.ML_KIT_ENGLISH && mlKitModelGateway != null) {
            statusesState.update { it + (ModelId.ML_KIT_ENGLISH to buildMlKitEnglishInfo()) }
            return@withContext Result.success(Unit)
        }
        val entry = manifest[modelId]
            ?: return@withContext Result.failure(
                UnsupportedOperationException("${modelId.displayName} download is not supported here.")
            )

        val currentJob = currentCoroutineContext()[Job]
        val started = downloadMutex.withLock {
            if (activeJobs.containsKey(modelId)) {
                false
            } else {
                if (currentJob != null) {
                    activeJobs[modelId] = currentJob
                }
                true
            }
        }
        if (!started) {
            return@withContext Result.failure(
                IllegalStateException("${entry.displayName} is already downloading.")
            )
        }

        val modelDir = File(modelsRootDir, entry.directoryName)
        try {
            val available = storageSpaceProvider.availableBytes(modelsRootDir)
            val requiredWithBuffer = entry.totalSizeBytes + STORAGE_SAFETY_BUFFER_BYTES
            if (available < requiredWithBuffer) {
                val neededMb = requiredWithBuffer / (1024 * 1024)
                val availableMb = available / (1024 * 1024)
                val message = "Insufficient storage: need ~${neededMb} MB free, only ${availableMb} MB available."
                updateModelState(
                    entry = entry,
                    status = ModelStatus.FAILED,
                    errorMessage = message,
                    statusNote = message
                )
                return@withContext Result.failure(IOException(message))
            }

            if (!modelDir.exists() && !modelDir.mkdirs()) {
                val message = "Unable to create model storage directory."
                updateModelState(entry, ModelStatus.FAILED, errorMessage = message, statusNote = message)
                return@withContext Result.failure(IOException(message))
            }

            // Remove previous verification marker so partial/replaced files are never treated as installed.
            File(modelDir, VERIFIED_MARKER_FILE).delete()
            cleanupPartialFiles(modelDir)

            val totalExpected = entry.totalSizeBytes
            var completedArtifactsBytes = 0L

            updateModelState(
                entry = entry,
                status = ModelStatus.DOWNLOADING,
                downloadedBytes = 0L,
                downloadProgress = 0f,
                statusNote = "Starting download..."
            )

            val stagedFiles = mutableListOf<Pair<File, File>>()

            for (artifact in entry.artifacts) {
                currentCoroutineContext().ensureActive()
                val partFile = File(modelDir, "${artifact.fileName}.part")
                val finalFile = File(modelDir, artifact.fileName)

                downloadSingleArtifact(
                    modelId = modelId,
                    entry = entry,
                    artifact = artifact,
                    targetPartFile = partFile,
                    completedBeforeBytes = completedArtifactsBytes,
                    totalExpectedBytes = totalExpected
                )

                currentCoroutineContext().ensureActive()
                updateModelState(
                    entry = entry,
                    status = ModelStatus.DOWNLOADING,
                    downloadedBytes = completedArtifactsBytes + artifact.sizeBytes,
                    downloadProgress = ((completedArtifactsBytes + artifact.sizeBytes).toFloat() / totalExpected).coerceIn(0f, 1f),
                    statusNote = "Verifying SHA-256 for ${artifact.fileName}..."
                )

                if (partFile.length() != artifact.sizeBytes) {
                    throw IOException(
                        "Downloaded size mismatch for ${artifact.fileName}: expected ${artifact.sizeBytes}, got ${partFile.length()}."
                    )
                }
                if (!Sha256Verifier.verify(partFile, artifact.sha256)) {
                    throw SecurityException(
                        "SHA-256 integrity check failed for ${artifact.fileName}."
                    )
                }

                stagedFiles += partFile to finalFile
                completedArtifactsBytes += artifact.sizeBytes
            }

            // Promote all verified artifacts atomically and write verified manifest marker.
            for ((partFile, finalFile) in stagedFiles) {
                if (finalFile.exists() && !finalFile.delete()) {
                    throw IOException("Failed to replace existing file ${finalFile.name}.")
                }
                if (!partFile.renameTo(finalFile)) {
                    throw IOException("Failed to finalize ${finalFile.name}.")
                }
            }

            writeVerifiedMarker(modelDir, entry)
            statusesState.update { current ->
                current + (modelId to inspectDiskModel(entry))
            }
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            cleanupPartialFiles(modelDir)
            val diskInfo = inspectDiskModel(entry).copy(
                status = ModelStatus.NOT_DOWNLOADED,
                downloadedBytes = 0L,
                downloadProgress = null,
                statusNote = "Download cancelled.",
                errorMessage = null
            )
            statusesState.update { it + (modelId to diskInfo) }
            throw cancel
        } catch (t: Throwable) {
            cleanupPartialFiles(modelDir)
            val message = t.message ?: "Model download failed."
            updateModelState(
                entry = entry,
                status = ModelStatus.FAILED,
                downloadedBytes = 0L,
                downloadProgress = null,
                statusNote = "Download failed: $message",
                errorMessage = message
            )
            Result.failure(t)
        } finally {
            downloadMutex.withLock {
                activeCalls.remove(modelId)
                activeJobs.remove(modelId)
            }
        }
    }

    override fun cancelDownload(modelId: ModelId) {
        scope.launch {
            val (call, job) = downloadMutex.withLock {
                activeCalls[modelId] to activeJobs[modelId]
            }
            call?.cancel()
            job?.cancel()
        }
    }

    override suspend fun deleteModel(modelId: ModelId): Result<Unit> = withContext(ioDispatcher) {
        if (modelId == ModelId.ML_KIT_JAPANESE && mlKitModelGateway != null) {
            cancelDownload(ModelId.ML_KIT_JAPANESE)
            return@withContext runCatching {
                onBeforeDelete(ModelId.ML_KIT_JAPANESE)
                mlKitModelGateway.deleteJapaneseModel().getOrThrow()
                statusesState.update {
                    it + (ModelId.ML_KIT_JAPANESE to buildMlKitJapaneseInfo(isDownloaded = false))
                }
            }
        }
        val entry = manifest[modelId]
            ?: return@withContext Result.failure(
                UnsupportedOperationException("${modelId.displayName} deletion is not supported for this model.")
            )

        cancelDownload(modelId)
        runCatching {
            onBeforeDelete(modelId)
            val modelDir = File(modelsRootDir, entry.directoryName)
            if (modelDir.exists()) {
                modelDir.deleteRecursively()
            }
            statusesState.update { current ->
                current + (modelId to inspectDiskModel(entry))
            }
            Unit
        }
    }

    /**
     * Marks a verified installed model as [ModelStatus.INITIALIZING], [ModelStatus.READY], or [ModelStatus.FAILED].
     */
    fun updateRuntimeStatus(modelId: ModelId, status: ModelStatus, errorMessage: String? = null) {
        statusesState.update { current ->
            val existing = current[modelId] ?: return@update current
            if (existing.status == ModelStatus.DOWNLOADING) return@update current
            current + (
                modelId to existing.copy(
                    status = status,
                    errorMessage = errorMessage,
                    statusNote = errorMessage ?: existing.statusNote
                )
            )
        }
    }

    private suspend fun downloadSingleArtifact(
        modelId: ModelId,
        entry: ModelManifestEntry,
        artifact: ModelArtifactSpec,
        targetPartFile: File,
        completedBeforeBytes: Long,
        totalExpectedBytes: Long
    ) {
        val request = Request.Builder()
            .url(artifact.url)
            .get()
            .build()

        val call = httpClient.newCall(request)
        downloadMutex.withLock {
            activeCalls[modelId] = call
        }

        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} downloading ${artifact.fileName}.")
            }
            val body = response.body ?: throw IOException("Empty response body for ${artifact.fileName}.")
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            var artifactBytes = 0L
            var lastUiUpdateMs = 0L

            FileOutputStream(targetPartFile).use { output ->
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        artifactBytes += read

                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastUiUpdateMs >= PROGRESS_THROTTLE_MS) {
                            lastUiUpdateMs = nowMs
                            val totalDownloaded = completedBeforeBytes + artifactBytes
                            val progress = (totalDownloaded.toFloat() / totalExpectedBytes).coerceIn(0f, 1f)
                            updateModelState(
                                entry = entry,
                                status = ModelStatus.DOWNLOADING,
                                downloadedBytes = totalDownloaded,
                                downloadProgress = progress,
                                statusNote = "Downloading ${artifact.fileName}..."
                            )
                        }
                    }
                    output.flush()
                }
            }
        }
    }

    private fun updateModelState(
        entry: ModelManifestEntry,
        status: ModelStatus,
        downloadedBytes: Long = 0L,
        downloadProgress: Float? = null,
        statusNote: String = "",
        errorMessage: String? = null
    ) {
        statusesState.update { current ->
            val existing = current[entry.modelId] ?: inspectDiskModel(entry)
            current + (
                entry.modelId to existing.copy(
                    status = status,
                    downloadedBytes = downloadedBytes,
                    downloadProgress = downloadProgress,
                    downloadAvailable = status != ModelStatus.DOWNLOADING,
                    deleteAvailable = false,
                    statusNote = statusNote,
                    errorMessage = errorMessage
                )
            )
        }
    }

    private suspend fun inspectAllModels(): Map<ModelId, ModelInfo> {
        return ModelId.entries.associateWith { id ->
            val entry = manifest[id]
            when {
                entry != null -> inspectDiskModel(entry)
                id == ModelId.ML_KIT_JAPANESE && mlKitModelGateway != null ->
                    buildMlKitJapaneseInfo(isDownloaded = mlKitModelGateway.isJapaneseModelDownloaded())
                id == ModelId.ML_KIT_ENGLISH && mlKitModelGateway != null ->
                    buildMlKitEnglishInfo()
                else -> buildFallbackInfo(id)
            }
        }
    }

    private suspend fun downloadMlKitJapaneseModel(gateway: MlKitLanguageModelGateway): Result<Unit> {
        val currentJob = currentCoroutineContext()[Job]
        val started = downloadMutex.withLock {
            if (activeJobs.containsKey(ModelId.ML_KIT_JAPANESE)) {
                false
            } else {
                if (currentJob != null) {
                    activeJobs[ModelId.ML_KIT_JAPANESE] = currentJob
                }
                true
            }
        }
        if (!started) {
            return Result.failure(IllegalStateException("Japanese ML Kit model is already downloading."))
        }

        try {
            val available = storageSpaceProvider.availableBytes(modelsRootDir)
            val requiredWithBuffer = ML_KIT_JA_ESTIMATED_BYTES + STORAGE_SAFETY_BUFFER_BYTES
            if (available < requiredWithBuffer) {
                val neededMb = requiredWithBuffer / (1024 * 1024)
                val availableMb = available / (1024 * 1024)
                val message = "Insufficient storage: need ~${neededMb} MB free, only ${availableMb} MB available."
                statusesState.update {
                    it + (
                        ModelId.ML_KIT_JAPANESE to buildMlKitJapaneseInfo(isDownloaded = false).copy(
                            status = ModelStatus.FAILED,
                            statusNote = message,
                            errorMessage = message
                        )
                    )
                }
                return Result.failure(IOException(message))
            }

            statusesState.update {
                it + (
                    ModelId.ML_KIT_JAPANESE to buildMlKitJapaneseInfo(isDownloaded = false).copy(
                        status = ModelStatus.DOWNLOADING,
                        downloadProgress = null,
                        downloadAvailable = false,
                        deleteAvailable = false,
                        statusNote = "Downloading Japanese offline model via Google ML Kit...",
                        errorMessage = null
                    )
                )
            }

            val result = gateway.downloadJapaneseModel(requireWifi = false)
            return if (result.isSuccess) {
                statusesState.update {
                    it + (ModelId.ML_KIT_JAPANESE to buildMlKitJapaneseInfo(isDownloaded = true))
                }
                Result.success(Unit)
            } else {
                val message = result.exceptionOrNull()?.message ?: "ML Kit Japanese model download failed."
                statusesState.update {
                    it + (
                        ModelId.ML_KIT_JAPANESE to buildMlKitJapaneseInfo(isDownloaded = false).copy(
                            status = ModelStatus.FAILED,
                            statusNote = "Download failed: $message",
                            errorMessage = message
                        )
                    )
                }
                result
            }
        } catch (cancel: CancellationException) {
            val downloaded = runCatching { gateway.isJapaneseModelDownloaded() }.getOrDefault(false)
            statusesState.update {
                it + (
                    ModelId.ML_KIT_JAPANESE to buildMlKitJapaneseInfo(isDownloaded = downloaded).copy(
                        statusNote = if (downloaded) "Japanese offline model ready." else "Download cancelled."
                    )
                )
            }
            throw cancel
        } finally {
            downloadMutex.withLock {
                activeJobs.remove(ModelId.ML_KIT_JAPANESE)
            }
        }
    }

    private fun buildMlKitJapaneseInfo(isDownloaded: Boolean): ModelInfo {
        return ModelInfo(
            modelId = ModelId.ML_KIT_JAPANESE,
            status = if (isDownloaded) ModelStatus.DOWNLOADED else ModelStatus.NOT_DOWNLOADED,
            version = ML_KIT_VERSION_LABEL,
            expectedDownloadBytes = ML_KIT_JA_ESTIMATED_BYTES,
            verifiedSizeBytes = null,
            license = "Google ML Kit Terms of Service",
            sourceLabel = "Google ML Kit On-Device Translation (managed internally)",
            downloadAvailable = !isDownloaded,
            deleteAvailable = isDownloaded,
            statusNote = if (isDownloaded) {
                "Japanese offline model installed (verified via ML Kit RemoteModelManager; size managed internally)."
            } else {
                "Requires ~30 MB download via ML Kit before offline translation can run."
            }
        )
    }

    private fun buildMlKitEnglishInfo(): ModelInfo {
        return ModelInfo(
            modelId = ModelId.ML_KIT_ENGLISH,
            status = ModelStatus.READY,
            version = ML_KIT_VERSION_LABEL,
            expectedDownloadBytes = null,
            verifiedSizeBytes = null,
            license = "Google ML Kit Terms of Service",
            sourceLabel = "Built-in English pivot model in ML Kit Translate SDK",
            downloadAvailable = false,
            deleteAvailable = false,
            statusNote = "English base model is built into Google ML Kit Translate SDK."
        )
    }

    private fun inspectDiskModel(entry: ModelManifestEntry): ModelInfo {
        val modelDir = File(modelsRootDir, entry.directoryName)
        val marker = File(modelDir, VERIFIED_MARKER_FILE)
        val installedArtifactsOk = marker.exists() && entry.artifacts.all { art ->
            val f = File(modelDir, art.fileName)
            f.isFile && f.length() == art.sizeBytes
        }

        if (!installedArtifactsOk) {
            return ModelInfo(
                modelId = entry.modelId,
                status = ModelStatus.NOT_DOWNLOADED,
                version = entry.version,
                expectedDownloadBytes = entry.totalSizeBytes,
                verifiedSizeBytes = null,
                license = entry.license,
                sourceLabel = entry.sourceLabel,
                downloadAvailable = true,
                deleteAvailable = false,
                statusNote = "Ready to download (${entry.license})."
            )
        }

        val installedVersion = readMarkerVersion(marker)
        val totalInstalledBytes = entry.artifacts.sumOf { File(modelDir, it.fileName).length() }
        val status = if (installedVersion == entry.version) {
            ModelStatus.DOWNLOADED
        } else {
            ModelStatus.UPDATE_AVAILABLE
        }

        return ModelInfo(
            modelId = entry.modelId,
            status = status,
            version = installedVersion ?: entry.version,
            expectedDownloadBytes = entry.totalSizeBytes,
            verifiedSizeBytes = totalInstalledBytes,
            license = entry.license,
            sourceLabel = entry.sourceLabel,
            downloadAvailable = status == ModelStatus.UPDATE_AVAILABLE,
            deleteAvailable = true,
            statusNote = if (status == ModelStatus.DOWNLOADED) {
                "Verified local model files ready."
            } else {
                "Update available (${entry.version})."
            }
        )
    }

    private fun buildInitialPlaceholders(): Map<ModelId, ModelInfo> {
        return ModelId.entries.associateWith { id ->
            val entry = manifest[id]
            if (entry != null) {
                ModelInfo(
                    modelId = id,
                    status = ModelStatus.NOT_DOWNLOADED,
                    version = entry.version,
                    expectedDownloadBytes = entry.totalSizeBytes,
                    license = entry.license,
                    sourceLabel = entry.sourceLabel,
                    downloadAvailable = true,
                    deleteAvailable = false,
                    statusNote = "Checking local model files..."
                )
            } else {
                buildFallbackInfo(id)
            }
        }
    }

    private fun buildFallbackInfo(modelId: ModelId): ModelInfo {
        return ModelInfo(
            modelId = modelId,
            status = ModelStatus.NOT_DOWNLOADED,
            downloadAvailable = false,
            deleteAvailable = false,
            statusNote = "Offline language model management will be enabled in ${modelId.targetPhase}."
        )
    }

    private fun writeVerifiedMarker(modelDir: File, entry: ModelManifestEntry) {
        val json = JSONObject().apply {
            put("modelId", entry.modelId.name)
            put("version", entry.version)
            put("totalSizeBytes", entry.totalSizeBytes)
        }
        File(modelDir, VERIFIED_MARKER_FILE).writeText(json.toString(), Charsets.UTF_8)
    }

    private fun readMarkerVersion(marker: File): String? {
        return runCatching {
            val text = marker.readText(Charsets.UTF_8)
            JSONObject(text).optString("version").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun cleanupPartialFiles(modelDir: File) {
        if (!modelDir.exists()) return
        modelDir.listFiles { file -> file.name.endsWith(".part") }?.forEach { it.delete() }
    }

    companion object {
        const val VERIFIED_MARKER_FILE = "model.verified.json"
        private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024
        private const val PROGRESS_THROTTLE_MS = 100L
        private const val STORAGE_SAFETY_BUFFER_BYTES = 32L * 1024L * 1024L
        private const val ML_KIT_JA_ESTIMATED_BYTES = 30L * 1024L * 1024L
        private const val ML_KIT_VERSION_LABEL = "mlkit-translate-17.0.3"
    }
}
