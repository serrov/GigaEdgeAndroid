package com.gigaedge.android.models

import android.content.Context
import org.json.JSONObject

class ModelCatalogException(message: String, val code: String) : Exception(message)

data class CatalogFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

data class CatalogPart(
    val id: String,
    val repo: String,
    val revision: String,
    val required: Boolean,
    val files: List<CatalogFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

data class ModelSet(
    val id: String,
    val version: String,
    val parts: List<CatalogPart>,
) {
    val totalBytes: Long get() = parts.sumOf { it.totalBytes }
    val fileCount: Int get() = parts.sumOf { it.files.size }

    fun allFiles(): List<Pair<CatalogPart, CatalogFile>> =
        parts.flatMap { part -> part.files.map { part to it } }
}

data class ModelCatalog(
    val schemaVersion: Int,
    val catalogVersion: String,
    val sdkMin: String,
    val sdkMax: String,
    val modelSets: List<ModelSet>,
) {
    fun primaryModelSet(): ModelSet = modelSets.firstOrNull()
        ?: throw ModelCatalogException("В каталоге моделей нет ни одного комплекта", "no_model_sets")
}

data class SdkCompatibilityResult(
    val compatible: Boolean,
    val runtimeVersion: String,
    val requiredMin: String,
    val requiredMax: String,
    val message: String? = null,
)

object ModelCatalogParser {
    const val SUPPORTED_SCHEMA = 1
    const val ASSET_NAME = "model-catalog.json"

    /** Совпадает с kLibVersion собранного GigaEdge Runtime (см. SDK giga_edge/lib/version). */
    const val RUNTIME_LIB_VERSION = "1.35"

    private val SHA256 = Regex("[0-9a-f]{64}")
    private val PATH = Regex("[A-Za-z0-9._/-]+")
    private val PART_ID = Regex("[A-Za-z0-9_-]+")
    private val REPO = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    private val PINNED_SHA = Regex("[0-9a-f]{40}")
    private val VERSION = Regex("[0-9]+\\.[0-9]+")
    private val FORBIDDEN_REVISIONS = setOf("main", "master", "HEAD", "latest", "dev")

    fun loadFromAssets(context: Context): ModelCatalog {
        val json = try {
            context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (error: Exception) {
            throw ModelCatalogException(
                "Не удалось прочитать ${ASSET_NAME} из APK: ${error.javaClass.simpleName}",
                "catalog_missing",
            )
        }
        return parse(json)
    }

    fun parse(json: String): ModelCatalog {
        val root = try {
            JSONObject(json)
        } catch (error: Exception) {
            throw ModelCatalogException("Каталог моделей повреждён: неверный JSON", "catalog_invalid_json")
        }
        val schema = root.optInt("schemaVersion", -1)
        if (schema != SUPPORTED_SCHEMA) {
            throw ModelCatalogException(
                "Неподдерживаемая схема каталога моделей: $schema (поддерживается $SUPPORTED_SCHEMA)",
                "unsupported_catalog_schema",
            )
        }
        val catalogVersion = root.optString("catalogVersion", "").trim().takeIf { it.isNotEmpty() }
            ?: throw ModelCatalogException("Каталог моделей: не указан catalogVersion", "catalog_invalid")
        val compatibility = root.optJSONObject("sdkCompatibility")
            ?: throw ModelCatalogException("Каталог моделей: нет sdkCompatibility", "catalog_invalid")
        val sdkMin = compatibility.optString("min", "").trim()
        val sdkMax = compatibility.optString("max", "").trim()
        if (!VERSION.matches(sdkMin) || !VERSION.matches(sdkMax)) {
            throw ModelCatalogException("Каталог моделей: неверный диапазон sdkCompatibility", "catalog_invalid")
        }
        val setsJson = root.optJSONArray("modelSets")
            ?: throw ModelCatalogException("Каталог моделей: нет modelSets", "catalog_invalid")
        if (setsJson.length() == 0) {
            throw ModelCatalogException("Каталог моделей: пустой список modelSets", "catalog_invalid")
        }
        val sets = ArrayList<ModelSet>()
        val seenSets = HashSet<String>()
        for (i in 0 until setsJson.length()) {
            val setJson = setsJson.optJSONObject(i)
                ?: throw ModelCatalogException("Каталог моделей: неверный modelSet #$i", "catalog_invalid")
            val id = setJson.optString("id", "").trim()
            val version = setJson.optString("version", "").trim()
            if (id.isEmpty() || version.isEmpty() || !seenSets.add(id)) {
                throw ModelCatalogException("Каталог моделей: неверный или повторный modelSet id", "catalog_invalid")
            }
            val partsJson = setJson.optJSONArray("parts")
                ?: throw ModelCatalogException("Каталог моделей: у комплекта $id нет parts", "catalog_invalid")
            if (partsJson.length() == 0) {
                throw ModelCatalogException("Каталог моделей: пустой parts у $id", "catalog_invalid")
            }
            val parts = ArrayList<CatalogPart>()
            val seenParts = HashSet<String>()
            val seenFiles = HashSet<String>()
            for (j in 0 until partsJson.length()) {
                val partJson = partsJson.optJSONObject(j)
                    ?: throw ModelCatalogException("Каталог моделей: неверный part #$j", "catalog_invalid")
                val partId = partJson.optString("id", "").trim()
                if (partId.isEmpty() || !PART_ID.matches(partId) || !seenParts.add(partId)) {
                    throw ModelCatalogException("Каталог моделей: неверный или повторный part id", "catalog_invalid")
                }
                val repo = partJson.optString("repo", "").trim()
                if (!REPO.matches(repo)) {
                    throw ModelCatalogException("Каталог моделей: неверный repo у $partId", "catalog_invalid")
                }
                val revision = partJson.optString("revision", "").trim()
                if (!isPinnedRevision(revision)) {
                    throw ModelCatalogException(
                        "Каталог моделей: revision для $partId не закреплена (нужен commit SHA или тег)",
                        "catalog_unpinned_revision",
                    )
                }
                val required = partJson.optBoolean("required", true)
                val filesJson = partJson.optJSONArray("files")
                    ?: throw ModelCatalogException("Каталог моделей: у $partId нет files", "catalog_invalid")
                if (filesJson.length() == 0) {
                    throw ModelCatalogException("Каталог моделей: пустой files у $partId", "catalog_invalid")
                }
                val files = ArrayList<CatalogFile>()
                for (k in 0 until filesJson.length()) {
                    val fileJson = filesJson.optJSONObject(k)
                        ?: throw ModelCatalogException("Каталог моделей: неверный file #$k у $partId", "catalog_invalid")
                    val path = fileJson.optString("path", "").trim()
                    if (!isSafeRelativePath(path)) {
                        throw ModelCatalogException("Каталог моделей: небезопасный путь '$path'", "catalog_unsafe_path")
                    }
                    if (!path.startsWith("$partId/")) {
                        throw ModelCatalogException("Каталог моделей: файл '$path' не относится к части $partId", "catalog_invalid")
                    }
                    if (!seenFiles.add(path)) {
                        throw ModelCatalogException("Каталог моделей: повторный файл '$path'", "catalog_invalid")
                    }
                    val size = fileJson.optLong("size", -1L)
                    if (size <= 0L) {
                        throw ModelCatalogException("Каталог моделей: неверный размер '$path'", "catalog_invalid")
                    }
                    val sha = fileJson.optString("sha256", "").trim().lowercase()
                    if (!SHA256.matches(sha) || sha.all { it == '0' }) {
                        throw ModelCatalogException("Каталог моделей: неверный SHA-256 для '$path'", "catalog_invalid_sha")
                    }
                    files.add(CatalogFile(path, size, sha))
                }
                parts.add(CatalogPart(partId, repo, revision, required, files))
            }
            sets.add(ModelSet(id, version, parts))
        }
        return ModelCatalog(schema, catalogVersion, sdkMin, sdkMax, sets)
    }

    fun checkSdkCompatibility(
        catalog: ModelCatalog,
        runtimeLibVersion: String = RUNTIME_LIB_VERSION,
    ): SdkCompatibilityResult {
        val runtime = parseMajorMinor(runtimeLibVersion)
        val min = parseMajorMinor(catalog.sdkMin)
        val max = parseMajorMinor(catalog.sdkMax)
        if (runtime == null || min == null || max == null || min.first != max.first || min.second > max.second) {
            return SdkCompatibilityResult(
                false, runtimeLibVersion, catalog.sdkMin, catalog.sdkMax,
                "Некорректный диапазон совместимости SDK в каталоге",
            )
        }
        val compatible = runtime.first == min.first &&
            runtime.second >= min.second && runtime.second <= max.second
        return SdkCompatibilityResult(
            compatible = compatible,
            runtimeVersion = runtimeLibVersion,
            requiredMin = catalog.sdkMin,
            requiredMax = catalog.sdkMax,
            message = if (compatible) null else
                "Каталог требует Giga Edge SDK ${catalog.sdkMin}–${catalog.sdkMax}, runtime $runtimeLibVersion",
        )
    }

    fun isPinnedRevision(revision: String): Boolean =
        PINNED_SHA.matches(revision) || (revision.isNotEmpty() && revision !in FORBIDDEN_REVISIONS && !revision.contains('/'))

    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith("/") || path.contains('\\') || !PATH.matches(path)) return false
        return path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }

    private fun parseMajorMinor(version: String): Pair<Int, Int>? {
        val parts = version.trim().split('.')
        if (parts.size != 2) return null
        val major = parts[0].toIntOrNull() ?: return null
        val minor = parts[1].toIntOrNull() ?: return null
        return major to minor
    }
}
