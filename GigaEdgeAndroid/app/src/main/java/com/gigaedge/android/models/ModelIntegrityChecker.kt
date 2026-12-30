package com.gigaedge.android.models

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

enum class ModelState {
    NOT_INSTALLED,
    INSTALLED,
    UPDATE_AVAILABLE,
    CORRUPTED,
    INCOMPATIBLE,
}

data class ModelPartReport(
    val id: String,
    val required: Boolean,
    val fileCount: Int,
    val sizeBytes: Long,
    val state: ModelState,
    val configVersion: String?,
    val error: String? = null,
)

data class ModelIntegrityReport(
    val state: ModelState,
    val usable: Boolean,
    val modelSetId: String,
    val catalogVersion: String,
    val availableVersion: String,
    val installedVersion: String?,
    val installedAtUtc: String?,
    val installedBytes: Long,
    val installedFileCount: Int,
    val catalogBytes: Long,
    val catalogFileCount: Int,
    val checkedFiles: Int,
    val verifiedFiles: Int,
    val parts: List<ModelPartReport>,
    val errors: List<String>,
    val hasInstallManifest: Boolean,
    val usedCatalogFallback: Boolean,
) {
    fun summary(): String = when (state) {
        ModelState.NOT_INSTALLED -> "Модели не установлены"
        ModelState.INSTALLED -> "Модели установлены"
        ModelState.UPDATE_AVAILABLE -> "Доступно обновление"
        ModelState.CORRUPTED -> "Модели повреждены"
        ModelState.INCOMPATIBLE -> "Модели несовместимы с Runtime"
    }
}

/**
 * Файловая/manifest-проверка установленного или подготовленного комплекта (ТЗ 5.6).
 * Не запускает инференс. Полная проверка (verifyHashes=true) читает все файлы и сверяет SHA-256
 * по локальному install manifest (или по pinned-каталогу для legacy-установки без manifest).
 */
object ModelIntegrityChecker {
    private val LIB_VERSION = Regex("(?m)^lib_version:\\s*([^\\r\\n#]+)")
    private val VERSION = Regex("(?m)^version:\\s*([^\\r\\n#]+)")

    fun check(
        modelDir: File,
        manifestFile: File?,
        catalog: ModelCatalog,
        modelSet: ModelSet,
        verifyHashes: Boolean,
        requireLocalOverrides: Boolean = true,
        onProgress: ((checked: Int, total: Int) -> Unit)? = null,
    ): ModelIntegrityReport {
        val catalogBytes = modelSet.totalBytes
        val catalogFiles = modelSet.fileCount
        val compatibility = ModelCatalogParser.checkSdkCompatibility(catalog)
        if (!compatibility.compatible) {
            val error = "incompatible: ${compatibility.message ?: "SDK несовместим"}"
            return reportIncompatible(catalog, modelSet, listOf(error))
        }
        if (!modelDir.isDirectory) {
            val parts = modelSet.parts.map {
                ModelPartReport(it.id, it.required, it.files.size, it.totalBytes, ModelState.NOT_INSTALLED, null)
            }
            return ModelIntegrityReport(
                state = ModelState.NOT_INSTALLED,
                usable = false,
                modelSetId = modelSet.id,
                catalogVersion = catalog.catalogVersion,
                availableVersion = modelSet.version,
                installedVersion = null,
                installedAtUtc = null,
                installedBytes = 0L,
                installedFileCount = 0,
                catalogBytes = catalogBytes,
                catalogFileCount = catalogFiles,
                checkedFiles = 0,
                verifiedFiles = 0,
                parts = parts,
                errors = emptyList(),
                hasInstallManifest = false,
                usedCatalogFallback = false,
            )
        }

        val errors = ArrayList<String>()
        val partErrors = HashMap<String, MutableList<String>>()
        fun addError(message: String, partId: String? = null) {
            errors.add(message)
            if (partId != null) partErrors.getOrPut(partId) { ArrayList() }.add(message)
        }

        val manifestExists = manifestFile != null && manifestFile.isFile
        val manifest = if (manifestExists) ModelInstallManifest.read(manifestFile!!) else null
        if (manifestExists && manifest == null) {
            addError("Локальный install manifest повреждён")
        }
        if (manifest != null && manifest.modelSetId != modelSet.id) {
            addError("Локальный install manifest относится к другому комплекту")
        }
        val useManifest = manifest != null && manifest.modelSetId == modelSet.id

        val expectedFiles: List<Pair<String, ExpectedFile>>
        if (useManifest) {
            expectedFiles = manifest!!.files.map { file ->
                file.path to ExpectedFile(file.size, file.sha256, partIdOf(file.path))
            }
        } else {
            val result = ArrayList<Pair<String, ExpectedFile>>()
            for (part in modelSet.parts) {
                for (file in part.files) {
                    result.add(file.path to ExpectedFile(file.size, file.sha256, part.id))
                }
            }
            expectedFiles = result
        }

        var checked = 0
        var verified = 0
        val totalToCheck = expectedFiles.size
        onProgress?.invoke(0, totalToCheck)
        for ((path, expected) in expectedFiles) {
            checked += 1
            val file = File(modelDir, path)
            if (!file.isFile) {
                addError("Файл отсутствует: $path", expected.partId)
            } else if (expected.size > 0 && file.length() != expected.size) {
                addError("Размер не совпадает: $path (${file.length()} вместо ${expected.size})", expected.partId)
            } else {
                if (verifyHashes && expected.sha256 != null) {
                    val actual = try {
                        ModelStorage.sha256Hex(file)
                    } catch (_: Exception) {
                        null
                    }
                    if (actual != expected.sha256) {
                        addError("SHA-256 не совпадает: $path", expected.partId)
                    } else {
                        verified += 1
                    }
                } else if (!verifyHashes && expected.sha256 != null) {
                    verified += 1
                }
            }
            if (checked == totalToCheck || checked % 8 == 0) onProgress?.invoke(checked, totalToCheck)
        }

        // Хеши overrides/meta в legacy-режиме не заданы каталогом — проверяем наличие и структуру.
        if (!useManifest) {
            for (override in ModelStorage.REQUIRED_OVERRIDES) {
                val file = File(modelDir, override)
                if (!file.isFile || file.length() <= 0L) {
                    addError("Отсутствует локальный override: $override", partIdOf(override))
                }
            }
        }

        validateStructure(modelDir, modelSet, requireLocalOverrides, ::addError)

        val installedVersion = if (useManifest) manifest!!.modelSetVersion else modelSet.version
        val installedAtUtc = if (useManifest) manifest!!.installedAtUtc else null
        val installedBytes = if (useManifest) manifest!!.files.sumOf { it.size } else {
            catalogBytes + ModelStorage.REQUIRED_OVERRIDES.sumOf { override ->
                File(modelDir, override).takeIf { it.isFile }?.length() ?: 0L
            } + (File(modelDir, "meta.json").takeIf { it.isFile }?.length() ?: 0L)
        }
        val installedFileCount = if (useManifest) manifest!!.files.size else catalogFiles + ModelStorage.REQUIRED_OVERRIDES.size + 1

        val state = when {
            errors.any { it.startsWith("incompatible:") } -> ModelState.INCOMPATIBLE
            errors.isNotEmpty() -> ModelState.CORRUPTED
            installedVersion != modelSet.version -> ModelState.UPDATE_AVAILABLE
            else -> ModelState.INSTALLED
        }
        val parts = modelSet.parts.map { part ->
            val partErrorList = partErrors[part.id]
            val partError = partErrorList?.firstOrNull()
            val partState = when {
                partError != null && partError.startsWith("incompatible:") -> ModelState.INCOMPATIBLE
                partError != null -> ModelState.CORRUPTED
                state == ModelState.INCOMPATIBLE -> ModelState.INCOMPATIBLE
                state == ModelState.UPDATE_AVAILABLE -> ModelState.UPDATE_AVAILABLE
                else -> ModelState.INSTALLED
            }
            val partFiles = catalogPartFiles(modelSet, part.id, useManifest, manifest)
            ModelPartReport(
                id = part.id,
                required = part.required,
                fileCount = partFiles.size,
                sizeBytes = partFiles.sumOf { it },
                state = partState,
                configVersion = readConfigVersion(modelDir, part.id),
                error = partError,
            )
        }
        val usable = state == ModelState.INSTALLED || state == ModelState.UPDATE_AVAILABLE
        return ModelIntegrityReport(
            state = state,
            usable = usable,
            modelSetId = modelSet.id,
            catalogVersion = catalog.catalogVersion,
            availableVersion = modelSet.version,
            installedVersion = installedVersion,
            installedAtUtc = installedAtUtc,
            installedBytes = installedBytes,
            installedFileCount = installedFileCount,
            catalogBytes = catalogBytes,
            catalogFileCount = catalogFiles,
            checkedFiles = checked,
            verifiedFiles = verified,
            parts = parts,
            errors = errors,
            hasInstallManifest = useManifest,
            usedCatalogFallback = !useManifest,
        )
    }

    private data class ExpectedFile(val size: Long, val sha256: String?, val partId: String?)

    private fun catalogPartFiles(
        modelSet: ModelSet,
        partId: String,
        useManifest: Boolean,
        manifest: ModelInstallManifest?,
    ): List<Long> {
        if (!useManifest || manifest == null) {
            return modelSet.parts.firstOrNull { it.id == partId }?.files?.map { it.size } ?: emptyList()
        }
        return manifest.files.filter { partIdOf(it.path) == partId }.map { it.size }
    }

    private fun partIdOf(path: String): String? = path.substringBefore('/', "").takeIf { it.isNotEmpty() && it != "meta.json" }

    private fun reportIncompatible(catalog: ModelCatalog, modelSet: ModelSet, errors: List<String>): ModelIntegrityReport {
        val parts = modelSet.parts.map { part ->
            ModelPartReport(part.id, part.required, part.files.size, part.totalBytes, ModelState.INCOMPATIBLE, null, errors.firstOrNull())
        }
        return ModelIntegrityReport(
            state = ModelState.INCOMPATIBLE,
            usable = false,
            modelSetId = modelSet.id,
            catalogVersion = catalog.catalogVersion,
            availableVersion = modelSet.version,
            installedVersion = null,
            installedAtUtc = null,
            installedBytes = 0L,
            installedFileCount = 0,
            catalogBytes = modelSet.totalBytes,
            catalogFileCount = modelSet.fileCount,
            checkedFiles = 0,
            verifiedFiles = 0,
            parts = parts,
            errors = errors,
            hasInstallManifest = false,
            usedCatalogFallback = false,
        )
    }

    private fun validateStructure(
        modelDir: File,
        modelSet: ModelSet,
        requireLocalOverrides: Boolean,
        addError: (String, String?) -> Unit,
    ) {
        // Корневой meta.json — индекс частей модели.
        val rootMetaFile = File(modelDir, "meta.json")
        val rootParts = try {
            if (rootMetaFile.isFile) {
                val root = JSONObject(rootMetaFile.readText(Charsets.UTF_8))
                val parts = root.optJSONObject("parts")
                if (parts == null) {
                    addError("Корневой meta.json: нет объекта parts", null)
                    null
                } else {
                    val result = HashMap<String, String>()
                    val keys = parts.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        result[key] = parts.optString(key, "")
                    }
                    result
                }
            } else {
                addError("Отсутствует корневой meta.json", "core")
                null
            }
        } catch (_: Exception) {
            addError("Корневой meta.json повреждён", "core")
            null
        }
        if (rootParts != null) {
            for (part in modelSet.parts) {
                if (part.id == "core") continue
                if (rootParts[part.id] != part.id) {
                    addError("Корневой meta.json не содержит часть ${part.id}", part.id)
                }
            }
        }

        for (part in modelSet.parts) {
            val partDir = File(modelDir, part.id)
            if (!partDir.isDirectory) {
                addError("Отсутствует каталог части: ${part.id}", part.id)
                continue
            }
            if (part.id != "core") {
                val metaFile = File(partDir, "meta.json")
                if (!metaFile.isFile) {
                    addError("Отсутствует ${part.id}/meta.json", part.id)
                } else {
                    try {
                        val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
                        val versions = meta.optJSONObject("versions")
                        if (versions == null || versions.length() == 0) {
                            addError("${part.id}/meta.json: пустой versions", part.id)
                        } else {
                            val keys = versions.keys()
                            while (keys.hasNext()) {
                                val key = keys.next()
                                val config = versions.optString(key, "")
                                if (config.isEmpty() || !ModelCatalogParser.isSafeRelativePath(config) ||
                                    !File(partDir, "model/$config").isFile
                                ) {
                                    addError("${part.id}/meta.json ссылается на отсутствующий конфиг '$config'", part.id)
                                }
                            }
                        }
                    } catch (_: Exception) {
                        addError("${part.id}/meta.json повреждён", part.id)
                    }
                }
            }
        }

        if (requireLocalOverrides) {
            for (override in ModelStorage.REQUIRED_OVERRIDES) {
                val file = File(modelDir, override)
                if (!file.isFile || file.length() <= 0L) {
                    addError("Отсутствует локальный override: $override", partIdOf(override))
                }
            }
        }

        val gguf = File(modelDir, "function_calling/model/function_calling.gguf")
        if (!gguf.isFile || gguf.length() < 4L) {
            addError("Отсутствует или повреждён GGUF: function_calling/model/function_calling.gguf", "function_calling")
        } else {
            val magic = try {
                RandomAccessFile(gguf, "r").use { raf ->
                    val bytes = ByteArray(4)
                    raf.readFully(bytes)
                    String(bytes, Charsets.US_ASCII)
                }
            } catch (_: Exception) {
                ""
            }
            if (magic != "GGUF") {
                addError("Файл не является GGUF: function_calling/model/function_calling.gguf", "function_calling")
            }
        }

        // lib_version всех конфигов должен быть совместим с собранным Runtime (правило SDK CheckIfCompatible).
        val runtime = ModelCatalogParser.RUNTIME_LIB_VERSION.split('.')
        val runtimeMajor = runtime.getOrNull(0)?.toIntOrNull() ?: 1
        val runtimeMinor = runtime.getOrNull(1)?.toIntOrNull() ?: 0
        modelDir.walkTopDown()
            .filter { it.isFile && (it.extension == "yaml" || it.extension == "yml") }
            .forEach { file ->
                val relative = file.relativeTo(modelDir).invariantSeparatorsPath
                val text = try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    addError("Не удалось прочитать конфиг: $relative", relative.substringBefore('/'))
                    return@forEach
                }
                val match = LIB_VERSION.find(text) ?: return@forEach
                val value = match.groupValues[1].trim().trim('"', '\'', ' ')
                val parts = value.split('.')
                val major = parts.getOrNull(0)?.toIntOrNull()
                val minor = parts.getOrNull(1)?.toIntOrNull()
                if (parts.size != 2 || major == null || minor == null ||
                    major != runtimeMajor || minor > runtimeMinor
                ) {
                    addError(
                        "incompatible: lib_version '$value' в $relative несовместим с Runtime ${ModelCatalogParser.RUNTIME_LIB_VERSION}",
                        relative.substringBefore('/'),
                    )
                }
            }
    }

    private fun readConfigVersion(modelDir: File, partId: String): String? {
        val file = if (partId == "core") {
            File(modelDir, "core/config.yaml")
        } else {
            File(modelDir, "$partId/model/config.yaml")
        }
        if (!file.isFile || file.length() > 512 * 1024) return null
        return try {
            val match = VERSION.find(file.readText(Charsets.UTF_8)) ?: return null
            match.groupValues[1].trim().trim('"', '\'', ' ')
        } catch (_: Exception) {
            null
        }
    }
}
