package com.gigaedge.android.homeassistant

import com.gigaedge.android.dialogue.ReplyStylePrompts
import com.gigaedge.android.settings.ReplyStyle
import java.io.File
import java.util.Locale

/**
 * Генерирует app-managed runtime-конфиги рядом с исходными конфигами модели.
 * Исходные `config.yaml` / `config.local_dialogue.yaml` не изменяются.
 *
 *  - `function_calling/model/config.gigaedge.mcp.yaml` — upstream config с current_room и ReplyStyle;
 *  - `function_calling/model/config.gigaedge.local.yaml` — local_dialogue с ReplyStyle;
 *  - `offline_assistant/model/config.gigaedge.continuation.yaml` — session_timer под окно продолжения.
 */
object RuntimeConfigOverrides {
    const val MCP_ROOM_CONFIG_NAME = "config.gigaedge.mcp.yaml"
    const val LOCAL_STYLE_CONFIG_NAME = "config.gigaedge.local.yaml"
    const val CONTINUATION_CONFIG_NAME = "config.gigaedge.continuation.yaml"
    const val SPOTTER_CONFIG_NAME = "config.gigaedge.spotter.yaml"

    /**
     * Создаёт/обновляет MCP-конфиг с выбранной комнатой и стилем ответа.
     * `roomName == null` означает «не задавать комнату» (`current_room: ""`).
     */
    fun ensureMcpConfig(modelDir: File, roomName: String?, style: ReplyStyle): File {
        val source = File(modelDir, "function_calling/model/config.yaml")
        if (!source.isFile) {
            throw IllegalStateException(
                "function_calling/model/config.yaml не найден в каталоге модели: ${source.absolutePath}"
            )
        }
        val original = source.readText(Charsets.UTF_8)
        val updated = applyMcpStylePrompt(applyCurrentRoom(original, roomName), style)
        val target = File(source.parentFile, MCP_ROOM_CONFIG_NAME)
        writeIfChanged(target, updated)
        return target
    }

    /** Создаёт/обновляет local-конфиг с системной инструкцией ReplyStyle. */
    fun ensureLocalStyleConfig(modelDir: File, style: ReplyStyle): File {
        val source = File(modelDir, "function_calling/model/config.local_dialogue.yaml")
        if (!source.isFile) {
            throw IllegalStateException(
                "function_calling/model/config.local_dialogue.yaml не найден в каталоге модели: ${source.absolutePath}"
            )
        }
        val original = source.readText(Charsets.UTF_8)
        val updated = applyLocalStylePrompt(original, style)
        val target = File(source.parentFile, LOCAL_STYLE_CONFIG_NAME)
        writeIfChanged(target, updated)
        return target
    }

    /**
     * Создаёт/обновляет override таймера сессии offline_assistant для окна продолжения.
     * `windowSeconds == null` (продолжение выключено) удаляет ранее созданный override,
     * чтобы native использовал исходный config.yaml с session_timer=140.
     */
    fun ensureContinuationConfig(modelDir: File, windowSeconds: Int?): File? {
        val source = File(modelDir, "offline_assistant/model/config.yaml")
        val target = File(source.parentFile, CONTINUATION_CONFIG_NAME)
        if (windowSeconds == null) {
            if (target.exists()) target.delete()
            return null
        }
        if (!source.isFile) {
            throw IllegalStateException(
                "offline_assistant/model/config.yaml не найден в каталоге модели: ${source.absolutePath}"
            )
        }
        val original = source.readText(Charsets.UTF_8)
        val updated = applyContinuationTimer(original, windowSeconds)
        writeIfChanged(target, updated)
        return target
    }

    /** Создаёт/обновляет spotter-конфиг с реальным threshold/sub_threshold класса wake. */
    fun ensureSpotterSensitivityConfig(modelDir: File, threshold: Float): File {
        val source = File(modelDir, "spotter/model/config.yaml")
        if (!source.isFile) {
            throw IllegalStateException(
                "spotter/model/config.yaml не найден в каталоге модели: ${source.absolutePath}"
            )
        }
        val original = source.readText(Charsets.UTF_8)
        val updated = applySpotterThresholds(original, threshold)
        val target = File(source.parentFile, SPOTTER_CONFIG_NAME)
        writeIfChanged(target, updated)
        return target
    }

    /** Меняет threshold и sub_threshold только у класса `hotword: wake` узла `event_generator`. */
    fun applySpotterThresholds(configText: String, threshold: Float): String {
        val thresholdText = formatThreshold(threshold)
        val lines = configText.split("\n").toMutableList()
        var nodeIndent = -1
        var wakeClassIndent = -1
        var replacedThreshold = false
        var replacedSubThreshold = false

        for (index in lines.indices) {
            val raw = lines[index]
            val trimmed = raw.trim()
            val indent = raw.takeWhile { it == ' ' || it == '\t' }.length

            if (trimmed.startsWith("- type:")) {
                val nodeType = trimmed.removePrefix("- type:").trim().trim('"', '\'')
                if (nodeIndent >= 0 && indent <= nodeIndent) {
                    nodeIndent = -1
                    wakeClassIndent = -1
                }
                if (nodeType == "event_generator") {
                    nodeIndent = indent
                    wakeClassIndent = -1
                }
                continue
            }
            if (nodeIndent < 0) continue
            if (trimmed.startsWith("- name:") && indent <= nodeIndent) {
                nodeIndent = -1
                wakeClassIndent = -1
                continue
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            if (trimmed.startsWith("- hotword:")) {
                if (wakeClassIndent >= 0 && indent <= wakeClassIndent) {
                    wakeClassIndent = -1
                }
                val hotword = trimmed.removePrefix("- hotword:").trim().trim('"', '\'')
                if (hotword == "wake") {
                    wakeClassIndent = indent
                }
                continue
            }
            if (wakeClassIndent >= 0 && indent > wakeClassIndent) {
                when {
                    trimmed.startsWith("threshold:") -> {
                        val prefix = raw.substring(0, raw.indexOf("threshold:"))
                        lines[index] = prefix + "threshold: " + thresholdText
                        replacedThreshold = true
                    }
                    trimmed.startsWith("sub_threshold:") -> {
                        val prefix = raw.substring(0, raw.indexOf("sub_threshold:"))
                        lines[index] = prefix + "sub_threshold: " + thresholdText
                        replacedSubThreshold = true
                    }
                }
            }
        }
        if (!replacedThreshold) {
            throw IllegalStateException("в spotter/model/config.yaml не найден threshold класса wake")
        }
        if (!replacedSubThreshold) {
            throw IllegalStateException("в spotter/model/config.yaml не найден sub_threshold класса wake")
        }
        return lines.joinToString("\n")
    }

    private fun formatThreshold(value: Float): String {
        val formatted = String.format(Locale.US, "%.3f", value)
        return formatted.trimEnd('0').trimEnd('.')
    }

    /** Заменяет только `current_room:` внутри params узла `- name: ha_catalog`. */
    fun applyCurrentRoom(configText: String, roomName: String?): String =
        replaceParamInNode(
            configText = configText,
            nodeName = "ha_catalog",
            paramName = "current_room",
            newValue = yamlDoubleQuoted(roomName?.trim().orEmpty()),
        )

    /** Заменяет `request.params.system_prompt` в local dialogue конфиге. */
    fun applyLocalStylePrompt(configText: String, style: ReplyStyle): String =
        replaceParamInNode(
            configText = configText,
            nodeName = "request",
            paramName = "system_prompt",
            newValue = yamlDoubleQuoted(ReplyStylePrompts.forStyle(style)),
        )

    /** Меняет `session_timer.params.timer` (в тиках 50 мс) с запасом на окно продолжения. */
    fun applyContinuationTimer(configText: String, windowSeconds: Int): String {
        val ticks = maxOf(140, windowSeconds * 20 + 140)
        return replaceParamInNode(
            configText = configText,
            nodeName = "session_timer",
            paramName = "timer",
            newValue = ticks.toString(),
        )
    }

    /**
     * Добавляет инструкцию стиля к `default` и ко всем `params.prompts` узла persona_system_prompt
     * (MCP/HA config). Исходные строки не теряются.
     */
    fun applyMcpStylePrompt(configText: String, style: ReplyStyle): String {
        val styleText = ReplyStylePrompts.forStyle(style)
        val lines = configText.split("\n").toMutableList()
        var nodeIndent = -1
        var inParams = false
        var paramsIndent = -1
        var inPrompts = false
        var promptsIndent = -1
        var changed = false

        for (index in lines.indices) {
            val raw = lines[index]
            val trimmed = raw.trim()
            val indent = raw.takeWhile { it == ' ' || it == '\t' }.length

            if (trimmed.startsWith("- name:")) {
                val nodeName = trimmed.removePrefix("- name:").trim().trim('"', '\'')
                if (nodeIndent >= 0 && indent <= nodeIndent) {
                    nodeIndent = -1
                    inParams = false
                    inPrompts = false
                }
                if (nodeName == "persona_system_prompt") {
                    nodeIndent = indent
                    inParams = false
                    inPrompts = false
                }
                continue
            }
            if (nodeIndent < 0 || trimmed.isEmpty() || trimmed.startsWith("#")) continue

            if (trimmed == "params:" || trimmed.startsWith("params: ")) {
                inParams = true
                paramsIndent = indent
                inPrompts = false
                continue
            }
            if (inParams && indent <= paramsIndent) {
                inParams = false
                inPrompts = false
            }
            if (!inParams) continue

            if (trimmed == "prompts:" || trimmed.startsWith("prompts:")) {
                inPrompts = true
                promptsIndent = indent
                continue
            }
            if (inPrompts && indent <= promptsIndent) {
                inPrompts = false
            }
            if (inPrompts) {
                val colon = raw.indexOf(':')
                if (colon < 0) continue
                val keyPrefix = raw.substring(0, colon)
                val existing = parseYamlScalar(raw.substring(colon + 1))
                val combined = if (existing.isEmpty()) styleText else "$existing $styleText"
                lines[index] = "$keyPrefix: ${yamlDoubleQuoted(combined)}"
                changed = true
                continue
            }
            if (trimmed.startsWith("default:")) {
                val prefix = raw.substring(0, raw.indexOf("default:"))
                lines[index] = prefix + "default: " + yamlDoubleQuoted(styleText)
                changed = true
            }
        }
        if (!changed) {
            throw IllegalStateException(
                "в function_calling/model/config.yaml не найден persona_system_prompt.params.default/prompts"
            )
        }
        return lines.joinToString("\n")
    }

    private fun replaceParamInNode(
        configText: String,
        nodeName: String,
        paramName: String,
        newValue: String,
    ): String {
        val lines = configText.split("\n").toMutableList()
        var nodeIndent = -1
        var inParams = false
        var paramsIndent = -1
        var replaced = false
        val paramPrefix = "$paramName:"
        for (index in lines.indices) {
            val raw = lines[index]
            val trimmed = raw.trim()
            val indent = raw.takeWhile { it == ' ' || it == '\t' }.length

            if (trimmed.startsWith("- name:")) {
                val currentNode = trimmed.removePrefix("- name:").trim().trim('"', '\'')
                if (nodeIndent >= 0 && indent <= nodeIndent) {
                    nodeIndent = -1
                    inParams = false
                }
                if (currentNode == nodeName) {
                    nodeIndent = indent
                    inParams = false
                }
                continue
            }
            if (nodeIndent < 0 || trimmed.isEmpty() || trimmed.startsWith("#")) continue

            if (trimmed == "params:" || trimmed.startsWith("params: ")) {
                inParams = true
                paramsIndent = indent
                continue
            }
            if (inParams && indent <= paramsIndent) {
                inParams = false
            }
            if (inParams && trimmed.startsWith(paramPrefix)) {
                val prefix = raw.substring(0, raw.indexOf(paramPrefix))
                lines[index] = prefix + paramPrefix + " " + newValue
                replaced = true
                inParams = false
            }
        }
        if (!replaced) {
            throw IllegalStateException("в конфиге не найден параметр $nodeName.params.$paramName")
        }
        return lines.joinToString("\n")
    }

    private fun writeIfChanged(target: File, content: String) {
        if (target.isFile && target.readText(Charsets.UTF_8) == content) return
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun parseYamlScalar(raw: String): String {
        val value = raw.trim()
        if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            val inner = value.substring(1, value.length - 1)
            val out = StringBuilder(inner.length)
            var i = 0
            while (i < inner.length) {
                val ch = inner[i]
                if (ch == '\\' && i + 1 < inner.length) {
                    when (val next = inner[i + 1]) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        else -> out.append(next)
                    }
                    i += 2
                } else {
                    out.append(ch)
                    i++
                }
            }
            return out.toString()
        }
        if (value.length >= 2 && value.startsWith("'") && value.endsWith("'")) {
            return value.substring(1, value.length - 1).replace("''", "'")
        }
        return value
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
