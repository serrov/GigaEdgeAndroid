package com.gigaedge.android.diagnostics

import org.json.JSONObject
import java.io.File

data class PartManifestInfo(
    val metaVersions: Map<String, String>,
    val configVersion: String?,
)

data class ModelManifestInfo(
    val corePart: String? = null,
    val parts: Map<String, String> = emptyMap(),
    val optionalParts: List<String> = emptyList(),
    val coreRuntimeVersion: String? = null,
    val coreLibVersion: String? = null,
    val stage6RuntimeVersion: String? = null,
    val stage6LibVersion: String? = null,
    val partInfo: Map<String, PartManifestInfo> = emptyMap(),
)

/**
 * Читает только безопасные версии из локального manifest модели:
 * корневой meta.json, core/config*.yaml (version/lib_version) и <part>/meta.json + версию конфига.
 * Абсолютные пути и содержимое конфигов наружу не попадают.
 */
object ModelManifestReader {
    private val PART_NAME = Regex("[A-Za-z0-9_.-]+")
    private val VERSION_LINE = Regex("(?m)^version:\\s*[\"']?([^\\s\"'#]+)")
    private val LIB_VERSION_LINE = Regex("(?m)^lib_version:\\s*[\"']?([^\\s\"'#]+)")
    private const val MAX_CONFIG_BYTES = 512 * 1024

    fun read(modelRoot: File): ModelManifestInfo {
        if (!modelRoot.isDirectory) return ModelManifestInfo()
        return try {
            val rootMeta = readJson(File(modelRoot, "meta.json"))
            val corePart = rootMeta?.optString("core")?.takeIf { isSafePartName(it) }
            val parts = LinkedHashMap<String, String>()
            rootMeta?.optJSONObject("parts")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = obj.optString(key, "")
                    if (isSafePartName(key) && isSafePartName(value)) {
                        parts[key] = value
                    }
                }
            }
            val optional = ArrayList<String>()
            rootMeta?.optJSONArray("optional_parts")?.let { array ->
                for (i in 0 until array.length()) {
                    val value = array.optString(i, "")
                    if (isSafePartName(value)) optional.add(value)
                }
            }

            val coreYaml = readCoreVersions(File(modelRoot, "core/config.yaml"))
            val stage6Yaml = readCoreVersions(File(modelRoot, "core/config.stage6.yaml"))

            val partInfo = LinkedHashMap<String, PartManifestInfo>()
            for (partName in parts.values.distinct()) {
                val partDir = File(modelRoot, partName)
                val meta = try {
                    readJson(File(partDir, "meta.json"))
                } catch (_: Exception) {
                    null
                }
                val metaVersions = LinkedHashMap<String, String>()
                meta?.optJSONObject("versions")?.let { obj ->
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = obj.optString(key, "")
                        if (key.isNotBlank() && value.isNotBlank() && value.length <= 128) {
                            metaVersions[key] = value
                        }
                    }
                }
                val defaultConfig = File(partDir, "model/config.yaml")
                val configFile = if (defaultConfig.isFile) {
                    defaultConfig
                } else {
                    metaVersions.values.firstOrNull()?.let { File(partDir, "model/$it") }
                }
                val configVersion = configFile?.let { readVersionFromConfig(it) }
                partInfo[partName] = PartManifestInfo(metaVersions, configVersion)
            }

            ModelManifestInfo(
                corePart = corePart,
                parts = parts,
                optionalParts = optional,
                coreRuntimeVersion = coreYaml?.first,
                coreLibVersion = coreYaml?.second,
                stage6RuntimeVersion = stage6Yaml?.first,
                stage6LibVersion = stage6Yaml?.second,
                partInfo = partInfo,
            )
        } catch (_: Exception) {
            ModelManifestInfo()
        }
    }

    private fun isSafePartName(value: String): Boolean =
        value.isNotEmpty() && value.length <= 64 && value != "." && value != ".." && PART_NAME.matches(value)

    private fun readJson(file: File): JSONObject? {
        if (!file.isFile || file.length() > MAX_CONFIG_BYTES) return null
        return try {
            JSONObject(file.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun readCoreVersions(file: File): Pair<String?, String?>? {
        if (!file.isFile || file.length() > MAX_CONFIG_BYTES) return null
        return try {
            val text = file.readText(Charsets.UTF_8)
            VERSION_LINE.find(text)?.groupValues?.get(1) to LIB_VERSION_LINE.find(text)?.groupValues?.get(1)
        } catch (_: Exception) {
            null
        }
    }

    private fun readVersionFromConfig(file: File): String? {
        if (!file.isFile || file.length() > MAX_CONFIG_BYTES) return null
        return try {
            VERSION_LINE.find(file.readText(Charsets.UTF_8))?.groupValues?.get(1)
        } catch (_: Exception) {
            null
        }
    }
}
