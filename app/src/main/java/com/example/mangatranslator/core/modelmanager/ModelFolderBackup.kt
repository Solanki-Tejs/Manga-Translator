package com.example.mangatranslator.core.modelmanager

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.mangatranslator.domain.model.ModelId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class ModelBackupSummary(
    val backedUpModels: List<ModelId>,
    val skippedModels: List<ModelId>
)

data class ModelRestoreSummary(
    val restoredModels: List<ModelId>,
    val failedModels: Map<ModelId, String>
)

/**
 * Copies verified model artifacts between app-private storage (`files/models/`) and a
 * user-selected Storage Access Framework folder (`OpenDocumentTree`) so models survive app
 * uninstall/reinstall cycles without requiring internet re-downloads. Every restored artifact is
 * strictly size-checked and SHA-256 verified against the bundled APK manifest before activation.
 */
object ModelFolderBackup {

    private const val BUFFER_SIZE = 32 * 1024

    private data class DocEntry(
        val documentId: String,
        val displayName: String,
        val mimeType: String
    )

    suspend fun backupInstalledModels(
        context: Context,
        treeUri: Uri,
        modelsRootDir: File,
        manifest: Map<ModelId, ModelManifestEntry>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<ModelBackupSummary> = withContext(ioDispatcher) {
        try {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val backedUp = mutableListOf<ModelId>()
            val skipped = mutableListOf<ModelId>()

            for ((modelId, entry) in manifest) {
                currentCoroutineContext().ensureActive()
                val localDir = File(modelsRootDir, entry.directoryName)
                val marker = File(localDir, AndroidModelManager.VERIFIED_MARKER_FILE)
                val isComplete = marker.exists() && entry.artifacts.all { art ->
                    val f = File(localDir, art.fileName)
                    f.isFile && f.length() == art.sizeBytes
                }
                if (!isComplete) {
                    skipped += modelId
                    continue
                }

                val subDocId = getOrCreateChildDir(
                    resolver = resolver,
                    treeUri = treeUri,
                    parentDocId = rootDocId,
                    dirName = entry.directoryName
                ) ?: throw IOException("Unable to access folder for ${entry.displayName}.")

                for (artifact in entry.artifacts) {
                    currentCoroutineContext().ensureActive()
                    val srcFile = File(localDir, artifact.fileName)
                    val mime = if (artifact.fileName.endsWith(".txt")) "text/plain" else "application/octet-stream"
                    copyLocalFileToTreeDoc(
                        resolver = resolver,
                        treeUri = treeUri,
                        parentDocId = subDocId,
                        displayName = artifact.fileName,
                        mimeType = mime,
                        sourceFile = srcFile
                    )
                }
                copyLocalFileToTreeDoc(
                    resolver = resolver,
                    treeUri = treeUri,
                    parentDocId = subDocId,
                    displayName = AndroidModelManager.VERIFIED_MARKER_FILE,
                    mimeType = "application/json",
                    sourceFile = marker
                )
                backedUp += modelId
            }

            if (backedUp.isEmpty()) {
                Result.failure(
                    IllegalStateException("No downloaded OCR models found to back up yet.")
                )
            } else {
                Result.success(ModelBackupSummary(backedUpModels = backedUp, skippedModels = skipped))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun restoreModelsFromFolder(
        context: Context,
        treeUri: Uri,
        modelsRootDir: File,
        manifest: Map<ModelId, ModelManifestEntry>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Result<ModelRestoreSummary> = withContext(ioDispatcher) {
        try {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootChildren = queryChildren(resolver, treeUri, rootDocId)

            val restored = mutableListOf<ModelId>()
            val failed = mutableMapOf<ModelId, String>()

            for ((modelId, entry) in manifest) {
                currentCoroutineContext().ensureActive()
                val modelFolderEntry = rootChildren.firstOrNull {
                    it.displayName == entry.directoryName && it.mimeType == DocumentsContract.Document.MIME_TYPE_DIR
                }
                val candidateChildren = if (modelFolderEntry != null) {
                    queryChildren(resolver, treeUri, modelFolderEntry.documentId)
                } else {
                    // Also allow picking the specific model folder directly
                    rootChildren
                }

                val matchedArtifacts = entry.artifacts.associateWith { art ->
                    candidateChildren.firstOrNull { it.displayName == art.fileName }
                }
                if (matchedArtifacts.values.any { it == null }) {
                    continue
                }

                val destDir = File(modelsRootDir, entry.directoryName).apply { mkdirs() }
                val staged = mutableListOf<Pair<File, File>>()
                try {
                    for ((artifact, doc) in matchedArtifacts) {
                        currentCoroutineContext().ensureActive()
                        val docId = doc!!.documentId
                        val partFile = File(destDir, "${artifact.fileName}.part")
                        val finalFile = File(destDir, artifact.fileName)
                        if (partFile.exists()) partFile.delete()

                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        resolver.openInputStream(docUri)?.use { input ->
                            FileOutputStream(partFile).use { output ->
                                val buf = ByteArray(BUFFER_SIZE)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buf)
                                    if (read == -1) break
                                    output.write(buf, 0, read)
                                }
                                output.flush()
                            }
                        } ?: throw IOException("Unable to read ${artifact.fileName} from folder.")

                        if (partFile.length() != artifact.sizeBytes) {
                            throw IOException(
                                "Size mismatch restoring ${artifact.fileName} (expected ${artifact.sizeBytes} bytes, got ${partFile.length()})."
                            )
                        }
                        if (!Sha256Verifier.verify(partFile, artifact.sha256)) {
                            throw SecurityException("SHA-256 verification failed restoring ${artifact.fileName}.")
                        }
                        staged += partFile to finalFile
                    }

                    for ((partFile, finalFile) in staged) {
                        if (finalFile.exists() && !finalFile.delete()) {
                            throw IOException("Failed to overwrite ${finalFile.name}.")
                        }
                        if (!partFile.renameTo(finalFile)) {
                            throw IOException("Failed to finalize ${finalFile.name}.")
                        }
                    }

                    val markerJson = JSONObject().apply {
                        put("modelId", entry.modelId.name)
                        put("version", entry.version)
                        put("totalSizeBytes", entry.totalSizeBytes)
                    }
                    File(destDir, AndroidModelManager.VERIFIED_MARKER_FILE)
                        .writeText(markerJson.toString(), Charsets.UTF_8)
                    restored += modelId
                } catch (cancel: CancellationException) {
                    destDir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
                    throw cancel
                } catch (t: Throwable) {
                    destDir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
                    failed[modelId] = t.message ?: "Restore verification failed."
                }
            }

            if (restored.isEmpty() && failed.isEmpty()) {
                Result.failure(
                    IllegalStateException(
                        "No matching Manga OCR or PaddleOCR model files found in the selected folder."
                    )
                )
            } else {
                Result.success(ModelRestoreSummary(restoredModels = restored, failedModels = failed))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun queryChildren(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String
    ): List<DocEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val entries = mutableListOf<DocEntry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
                entries += DocEntry(id, name, mime)
            }
        }
        return entries
    }

    private fun getOrCreateChildDir(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String,
        dirName: String
    ): String? {
        val existing = queryChildren(resolver, treeUri, parentDocId).firstOrNull {
            it.displayName == dirName && it.mimeType == DocumentsContract.Document.MIME_TYPE_DIR
        }
        if (existing != null) return existing.documentId

        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val createdUri = DocumentsContract.createDocument(
            resolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            dirName
        ) ?: return null
        return DocumentsContract.getDocumentId(createdUri)
    }

    private fun copyLocalFileToTreeDoc(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String,
        displayName: String,
        mimeType: String,
        sourceFile: File
    ) {
        val existing = queryChildren(resolver, treeUri, parentDocId).firstOrNull {
            it.displayName == displayName && it.mimeType != DocumentsContract.Document.MIME_TYPE_DIR
        }
        val docUri = if (existing != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.documentId)
        } else {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            DocumentsContract.createDocument(resolver, parentUri, mimeType, displayName)
                ?: throw IOException("Unable to create backup file $displayName.")
        }

        val outStream = resolver.openOutputStream(docUri, "wt")
            ?: resolver.openOutputStream(docUri)
            ?: throw IOException("Unable to open output stream for $displayName.")
        outStream.use { output ->
            sourceFile.inputStream().use { input ->
                val buf = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    output.write(buf, 0, read)
                }
                output.flush()
            }
        }
    }
}
