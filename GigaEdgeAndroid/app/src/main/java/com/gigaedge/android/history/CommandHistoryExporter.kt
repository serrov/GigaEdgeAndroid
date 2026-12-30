package com.gigaedge.android.history

import org.json.JSONArray
import org.json.JSONObject

/** JSON/CSV экспорт журнала команд (только по явному действию пользователя). */
object CommandHistoryExporter {
    const val SCHEMA_VERSION = 1

    private val CSV_HEADER = listOf(
        "id",
        "timestamp_utc",
        "result_type",
        "execution_mode",
        "room_name",
        "wake_source",
        "total_latency_ms",
        "asr_latency_ms",
        "llm_latency_ms",
        "mcp_latency_ms",
        "output_latency_ms",
        "tool_names",
        "error_code",
        "user_text",
        "assistant_text",
    )

    fun buildJson(entries: List<CommandHistoryEntry>, exportedAtUtc: String): String {
        val root = JSONObject()
        root.put("schema_version", SCHEMA_VERSION)
        root.put("exported_at_utc", exportedAtUtc)
        root.put("entries", JSONArray().apply { entries.forEach { put(entryJson(it)) } })
        return root.toString(2)
    }

    fun buildCsv(entries: List<CommandHistoryEntry>): String {
        val sb = StringBuilder()
        sb.append(CSV_HEADER.joinToString(",")).append('\n')
        for (entry in entries) {
            val fields = listOf(
                entry.id.toString(),
                entry.timestampUtcMs.toString(),
                entry.resultType.name,
                entry.executionMode.name,
                entry.roomName.orEmpty(),
                entry.wakeSource.name,
                entry.totalLatencyMs?.toString().orEmpty(),
                entry.asrLatencyMs?.toString().orEmpty(),
                entry.llmLatencyMs?.toString().orEmpty(),
                entry.mcpLatencyMs?.toString().orEmpty(),
                entry.outputLatencyMs?.toString().orEmpty(),
                entry.toolNames.joinToString("; "),
                entry.errorCode.orEmpty(),
                entry.userText,
                entry.assistantText,
            )
            sb.append(fields.joinToString(",") { csvEscape(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun entryJson(entry: CommandHistoryEntry): JSONObject = JSONObject().apply {
        put("id", entry.id)
        put("timestamp_utc_ms", entry.timestampUtcMs)
        put("result_type", entry.resultType.name)
        put("execution_mode", entry.executionMode.name)
        putNullable("room_name", entry.roomName)
        put("wake_source", entry.wakeSource.name)
        putNullable("total_latency_ms", entry.totalLatencyMs)
        putNullable("asr_latency_ms", entry.asrLatencyMs)
        putNullable("llm_latency_ms", entry.llmLatencyMs)
        putNullable("mcp_latency_ms", entry.mcpLatencyMs)
        putNullable("output_latency_ms", entry.outputLatencyMs)
        put("tool_names", JSONArray().apply { entry.toolNames.forEach { put(it) } })
        putNullable("error_code", entry.errorCode)
        put("user_text", entry.userText)
        put("assistant_text", entry.assistantText)
    }

    private fun JSONObject.putNullable(key: String, value: Any?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun csvEscape(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
