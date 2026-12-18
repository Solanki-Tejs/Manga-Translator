package com.example.mangatranslator.core.modelmanager

import android.content.Context
import com.example.mangatranslator.domain.model.ModelId
import org.json.JSONObject
import java.io.InputStream

/**
 * Single verified downloadable artifact belonging to a model package.
 */
data class ModelArtifactSpec(
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String
)

/**
 * Pinned model metadata loaded from assets/models/ocr_model_manifest.json.
 */
data class ModelManifestEntry(
    val modelId: ModelId,
    val displayName: String,
    val version: String,
    val license: String,
    val sourceLabel: String,
    val directoryName: String,
    val artifacts: List<ModelArtifactSpec>
) {
    val totalSizeBytes: Long
        get() = artifacts.sumOf { it.sizeBytes }
}

/**
 * Parses and validates externalized OCR model manifests.
 */
object ModelManifestParser {
    private val SHA256_REGEX = Regex("^[a-fA-F0-9]{64}$")

    fun parse(inputStream: InputStream): Map<ModelId, ModelManifestEntry> {
        val jsonText = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return parse(jsonText)
    }

    fun parse(jsonText: String): Map<ModelId, ModelManifestEntry> {
        val root = JSONObject(jsonText)
        val schemaVersion = root.optInt("schemaVersion", 0)
        require(schemaVersion == 1) { "Unsupported model manifest schemaVersion: $schemaVersion" }

        val modelsArray = root.getJSONArray("models")
        val entries = linkedMapOf<ModelId, ModelManifestEntry>()

        for (i in 0 until modelsArray.length()) {
            val obj = modelsArray.getJSONObject(i)
            val modelIdName = obj.getString("modelId")
            val modelId = ModelId.valueOf(modelIdName)
            val displayName = obj.getString("displayName").also {
                require(it.isNotBlank()) { "displayName cannot be blank for $modelIdName" }
            }
            val version = obj.getString("version").also {
                require(it.isNotBlank()) { "version cannot be blank for $modelIdName" }
            }
            val license = obj.getString("license").also {
                require(it.isNotBlank()) { "license cannot be blank for $modelIdName" }
            }
            val sourceLabel = obj.getString("sourceLabel").also {
                require(it.isNotBlank()) { "sourceLabel cannot be blank for $modelIdName" }
            }
            val directoryName = obj.getString("directoryName").also {
                require(it.isNotBlank() && !it.contains("..") && !it.contains("/")) {
                    "Invalid directoryName for $modelIdName: $it"
                }
            }

            val artifactsArray = obj.getJSONArray("artifacts")
            require(artifactsArray.length() > 0) { "Model $modelIdName must list at least one artifact." }

            val artifacts = buildList {
                for (j in 0 until artifactsArray.length()) {
                    val art = artifactsArray.getJSONObject(j)
                    val fileName = art.getString("fileName").also {
                        require(it.isNotBlank() && !it.contains("..") && !it.contains("/") && !it.contains("\\")) {
                            "Invalid artifact fileName: $it"
                        }
                    }
                    val url = art.getString("url").also {
                        require(it.startsWith("https://")) { "Artifact URL must use HTTPS: $it" }
                    }
                    val sizeBytes = art.getLong("sizeBytes").also {
                        require(it > 0L) { "Artifact sizeBytes must be > 0 for $fileName" }
                    }
                    val sha256 = art.getString("sha256").lowercase().also {
                        require(SHA256_REGEX.matches(it)) { "Invalid SHA-256 checksum for $fileName" }
                    }
                    add(ModelArtifactSpec(fileName, url, sizeBytes, sha256))
                }
            }

            entries[modelId] = ModelManifestEntry(
                modelId = modelId,
                displayName = displayName,
                version = version,
                license = license,
                sourceLabel = sourceLabel,
                directoryName = directoryName,
                artifacts = artifacts
            )
        }
        return entries
    }

    fun loadFromAssets(
        context: Context,
        assetPath: String = DEFAULT_MANIFEST_ASSET_PATH
    ): Map<ModelId, ModelManifestEntry> {
        return context.assets.open(assetPath).use { parse(it) }
    }

    const val DEFAULT_MANIFEST_ASSET_PATH = "models/ocr_model_manifest.json"
}
