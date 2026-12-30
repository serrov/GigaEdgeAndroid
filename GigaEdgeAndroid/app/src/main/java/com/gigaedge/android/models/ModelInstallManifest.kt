package com.gigaedge.android.models

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class InstalledFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

/** Локальный install manifest: какие именно файлы и версии установлены на устройстве. */
data class ModelInstallManifest(
    val schemaVersion: Int,
    val modelSetId: String,
    val modelSetVersion: String,
    val catalogVersion: String,
    val installedAtUtc: String,
    val files: List<InstalledFile>,
) {
    fun fileMap(): Map<String, InstalledFile> = files.associateBy { it.path }

    fun toJson(): String {
        val root = JSONObject()
        root.put("schemaVersion", schemaVersion)
        root.put("modelSetId", modelSetId)
        root.put("modelSetVersion", modelSetVersion)
        root.put("catalogVersion", catalogVersion)
        root.put("installedAtUtc", installedAtUtc)
        val filesJson = JSONArray()
        for (file in files.sortedBy { it.path }) {
            filesJson.put(
                JSONObject().apply {
                    put("path", file.path)
                    put("size", file.size)
                    put("sha256", file.sha256)
                }
            )
        }
        root.put("files", filesJson)
        return root.toString(2)
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private val SHA256 = Regex("[0-9a-f]{64}")

        fun parse(json: String): ModelInstallManifest? {
            return try {
                val root = JSONObject(json)
                val schema = root.optInt("schemaVersion", -1)
                if (schema != SCHEMA_VERSION) return null
                val modelSetId = root.optString("modelSetId", "").trim()
                val modelSetVersion = root.optString("modelSetVersion", "").trim()
                val catalogVersion = root.optString("catalogVersion", "").trim()
                if (modelSetId.isEmpty() || modelSetVersion.isEmpty()) return null
                val array = root.optJSONArray("files") ?: return null
                val files = ArrayList<InstalledFile>()
                val seen = HashSet<String>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: return null
                    val path = item.optString("path", "")
                    val size = item.optLong("size", -1L)
                    val sha = item.optString("sha256", "").lowercase()
                    if (!ModelCatalogParser.isSafeRelativePath(path) || size <= 0L || !SHA256.matches(sha)) {
                        return null
                    }
                    if (!seen.add(path)) return null
                    files.add(InstalledFile(path, size, sha))
                }
                ModelInstallManifest(
                    schemaVersion = schema,
                    modelSetId = modelSetId,
                    modelSetVersion = modelSetVersion,
                    catalogVersion = catalogVersion,
                    installedAtUtc = root.optString("installedAtUtc", ""),
                    files = files,
                )
            } catch (_: Exception) {
                null
            }
        }

        fun read(file: File): ModelInstallManifest? {
            if (!file.isFile) return null
            return try {
                parse(file.readText(Charsets.UTF_8))
            } catch (_: Exception) {
                null
            }
        }

        /** Строит manifest по фактическому содержимому подготовленного каталога (включая overrides и meta.json). */
        fun buildFromDirectory(
            filesDir: File,
            modelSetId: String,
            modelSetVersion: String,
            catalogVersion: String,
            installedAtUtc: String,
        ): ModelInstallManifest {
            val files = ArrayList<InstalledFile>()
            val rootPath = filesDir.canonicalFile.toPath()
            filesDir.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(filesDir).invariantSeparatorsPath }
                .forEach { file ->
                    val relative = rootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
                    files.add(InstalledFile(relative, file.length(), ModelStorage.sha256Hex(file)))
                }
            return ModelInstallManifest(
                schemaVersion = SCHEMA_VERSION,
                modelSetId = modelSetId,
                modelSetVersion = modelSetVersion,
                catalogVersion = catalogVersion,
                installedAtUtc = installedAtUtc,
                files = files,
            )
        }
    }
}
