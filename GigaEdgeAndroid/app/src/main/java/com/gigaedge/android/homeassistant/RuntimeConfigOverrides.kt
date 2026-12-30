package com.gigaedge.android.homeassistant

import java.io.File

/**
 * Генерирует app-managed runtime-конфиги рядом с исходными конфигами модели.
 *
 * Исходные `config.yaml` / override-файлы из репозитория и поставки модели не изменяются:
 * - `function_calling/model/config.gigaedge.mcp.yaml` — копия upstream `config.yaml`
 *   с подставленным `ha_catalog.current_room`.
 */
object RuntimeConfigOverrides {
    const val MCP_ROOM_CONFIG_NAME = "config.gigaedge.mcp.yaml"

    /**
     * Создаёт/обновляет `config.gigaedge.mcp.yaml` с выбранной комнатой.
     * `roomName == null` или пустая строка означают «не задавать комнату» (`current_room: ""`).
     *
     * @throws IllegalStateException если отсутствует upstream `config.yaml` или в нём нет `ha_catalog.current_room`.
     */
    fun ensureMcpRoomConfig(modelDir: File, roomName: String?): File {
        val source = File(modelDir, "function_calling/model/config.yaml")
        if (!source.isFile) {
            throw IllegalStateException(
                "function_calling/model/config.yaml не найден в каталоге модели: ${source.absolutePath}"
            )
        }
        val original = source.readText(Charsets.UTF_8)
        val updated = applyCurrentRoom(original, roomName)
        val target = File(source.parentFile, MCP_ROOM_CONFIG_NAME)
        if (!target.isFile || target.readText(Charsets.UTF_8) != updated) {
            val tmp = File(source.parentFile, "$MCP_ROOM_CONFIG_NAME.tmp")
            tmp.writeText(updated, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(updated, Charsets.UTF_8)
                tmp.delete()
            }
        }
        return target
    }

    /**
     * Заменяет только `current_room:` внутри узла `- name: ha_catalog`.
     * Остальной текст конфигурации сохраняется без изменений.
     */
    fun applyCurrentRoom(configText: String, roomName: String?): String {
        val lines = configText.split("\n").toMutableList()
        var haCatalogIndent = -1
        var inParams = false
        var paramsIndent = -1
        var replaced = false
        for (index in lines.indices) {
            val raw = lines[index]
            val trimmed = raw.trim()
            val indent = raw.takeWhile { it == ' ' || it == '\t' }.length

            if (trimmed.startsWith("- name:")) {
                val nodeName = trimmed.removePrefix("- name:").trim().trim('"', '\'')
                if (haCatalogIndent >= 0 && indent <= haCatalogIndent) {
                    haCatalogIndent = -1
                    inParams = false
                }
                if (nodeName == "ha_catalog") {
                    haCatalogIndent = indent
                    inParams = false
                }
                continue
            }
            if (haCatalogIndent < 0) continue
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            if (trimmed == "params:" || trimmed.startsWith("params: ")) {
                inParams = true
                paramsIndent = indent
                continue
            }
            // Inside the node, a non-parameter top-level key (type/inputs/outputs) closes params.
            if (inParams && indent <= paramsIndent) {
                inParams = false
            }
            // There are two `current_room:` lines in upstream config: the outputs mapping
            // (`current_room: speaker_room`) and the param value. Replace only the param one.
            if (inParams && trimmed.startsWith("current_room:")) {
                val prefix = raw.substring(0, raw.indexOf("current_room:"))
                lines[index] = prefix + "current_room: " + yamlDoubleQuoted(roomName?.trim().orEmpty())
                replaced = true
                inParams = false
            }
        }
        if (!replaced) {
            throw IllegalStateException("в function_calling/model/config.yaml не найден ha_catalog.current_room")
        }
        return lines.joinToString("\n")
    }

    private fun yamlDoubleQuoted(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }
}
