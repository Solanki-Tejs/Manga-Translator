package com.example.mangatranslator.feature.modelmanagement

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mangatranslator.core.modelmanager.AndroidModelManager
import com.example.mangatranslator.domain.model.ModelId
import com.example.mangatranslator.domain.model.ModelInfo
import com.example.mangatranslator.domain.repository.ModelManager
import com.example.mangatranslator.domain.repository.ModelStatusRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelManagementUiState(
    val isLoading: Boolean = true,
    val models: List<ModelInfo> = emptyList(),
    val isTransferringBackup: Boolean = false,
    val supportsFolderBackup: Boolean = false,
    val actionMessage: String? = null,
    val errorMessage: String? = null
)

class ModelManagementViewModel(
    private val modelStatusRepository: ModelStatusRepository,
    private val modelManager: ModelManager,
    private val appContext: Context? = null
) : ViewModel() {

    private val messageState = MutableStateFlow<Pair<String?, String?>>(null to null)
    private val backupBusyState = MutableStateFlow(false)

    val uiState: StateFlow<ModelManagementUiState> = combine(
        modelStatusRepository.modelInfos,
        messageState,
        backupBusyState
    ) { modelMap, messages, backupBusy ->
        val orderedModels = listOfNotNull(
            modelMap[ModelId.MANGA_OCR_ONNX],
            modelMap[ModelId.PADDLE_OCR],
            modelMap[ModelId.ML_KIT_JAPANESE],
            modelMap[ModelId.ML_KIT_ENGLISH]
        )
        ModelManagementUiState(
            isLoading = false,
            models = orderedModels,
            isTransferringBackup = backupBusy,
            supportsFolderBackup = appContext != null && modelManager is AndroidModelManager,
            actionMessage = messages.first,
            errorMessage = messages.second
        )
    }
        .catch { throwable ->
            emit(
                ModelManagementUiState(
                    isLoading = false,
                    errorMessage = throwable.message ?: "Failed to inspect model statuses."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ModelManagementUiState(isLoading = true)
        )

    fun downloadModel(modelId: ModelId) {
        messageState.value = null to null
        viewModelScope.launch {
            val result = modelManager.downloadModel(modelId)
            result.onSuccess {
                messageState.value = "${modelId.displayName} downloaded and SHA-256 verified." to null
            }.onFailure { throwable ->
                messageState.value = null to (throwable.message ?: "Download failed for ${modelId.displayName}.")
            }
        }
    }

    fun cancelDownload(modelId: ModelId) {
        modelManager.cancelDownload(modelId)
        messageState.value = "Download cancelled for ${modelId.displayName}." to null
    }

    fun deleteModel(modelId: ModelId) {
        messageState.value = null to null
        viewModelScope.launch {
            val result = modelManager.deleteModel(modelId)
            result.onSuccess {
                messageState.value = "${modelId.displayName} deleted." to null
            }.onFailure { throwable ->
                messageState.value = null to (throwable.message ?: "Failed to delete ${modelId.displayName}.")
            }
        }
    }

    fun clearMessages() {
        messageState.value = null to null
    }

    fun backupModelsToFolder(treeUri: Uri) {
        val ctx = appContext ?: return
        val androidMgr = modelManager as? AndroidModelManager ?: return
        if (backupBusyState.value) return
        messageState.value = null to null
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        backupBusyState.value = true
        viewModelScope.launch {
            try {
                val res = androidMgr.backupModelsToFolder(ctx, treeUri)
                res.onSuccess { summary ->
                    val names = summary.backedUpModels.joinToString { it.displayName }
                    messageState.value = "Backed up verified models to folder: $names" to null
                }.onFailure { err ->
                    messageState.value = null to (err.message ?: "Model backup failed.")
                }
            } finally {
                backupBusyState.value = false
            }
        }
    }

    fun restoreModelsFromFolder(treeUri: Uri) {
        val ctx = appContext ?: return
        val androidMgr = modelManager as? AndroidModelManager ?: return
        if (backupBusyState.value) return
        messageState.value = null to null
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        backupBusyState.value = true
        viewModelScope.launch {
            try {
                val res = androidMgr.restoreModelsFromFolder(ctx, treeUri)
                res.onSuccess { summary ->
                    val restoredNames = summary.restoredModels.joinToString { it.displayName }
                    val failedText = summary.failedModels.entries.joinToString { "${it.key.displayName}: ${it.value}" }
                    if (summary.restoredModels.isNotEmpty() && failedText.isBlank()) {
                        messageState.value = "Restored & SHA-256 verified offline: $restoredNames" to null
                    } else if (summary.restoredModels.isNotEmpty()) {
                        messageState.value = "Restored $restoredNames; failed: $failedText" to null
                    } else {
                        messageState.value = null to failedText.ifBlank { "No valid models restored." }
                    }
                }.onFailure { err ->
                    messageState.value = null to (err.message ?: "Offline restore failed.")
                }
            } finally {
                backupBusyState.value = false
            }
        }
    }

    fun refresh() {
        modelStatusRepository.refreshStatuses()
    }

    companion object {
        fun factory(
            modelStatusRepository: ModelStatusRepository,
            modelManager: ModelManager,
            appContext: Context? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ModelManagementViewModel(modelStatusRepository, modelManager, appContext) as T
            }
        }
    }
}
