package com.gigaedge.android.history

enum class HistoryResultType {
    SUCCESS, ERROR, CLARIFICATION, UNKNOWN;

    companion object {
        fun fromStored(value: String?): HistoryResultType =
            entries.firstOrNull { it.name == value } ?: UNKNOWN
    }
}

enum class HistoryExecutionMode {
    LOCAL, TEST_MCP, HA_MCP;

    companion object {
        fun fromStored(value: String?): HistoryExecutionMode =
            entries.firstOrNull { it.name == value } ?: LOCAL
    }
}

enum class HistoryWakeSource {
    WAKE_WORD, MANUAL, FOLLOW_UP;

    companion object {
        fun fromStored(value: String?): HistoryWakeSource =
            entries.firstOrNull { it.name == value } ?: WAKE_WORD
    }
}

/**
 * Локальная запись журнала команд (ТЗ 0.7.0, раздел 12.2).
 * Никаких токенов, URL, аудио, raw MCP arguments/results и имён устройств здесь нет и быть не должно.
 */
data class CommandHistoryEntry(
    val id: Long = 0L,
    val timestampUtcMs: Long,
    val userText: String,
    val assistantText: String,
    val resultType: HistoryResultType,
    val executionMode: HistoryExecutionMode,
    val roomName: String? = null,
    val wakeSource: HistoryWakeSource,
    val totalLatencyMs: Long? = null,
    val asrLatencyMs: Long? = null,
    val llmLatencyMs: Long? = null,
    val mcpLatencyMs: Long? = null,
    val outputLatencyMs: Long? = null,
    val toolNames: List<String> = emptyList(),
    val errorCode: String? = null,
)

data class CommandHistoryFilter(
    val resultType: HistoryResultType? = null,
    val executionMode: HistoryExecutionMode? = null,
)

object CommandHistorySanitizer {
    const val MAX_USER_TEXT = 512
    const val MAX_ASSISTANT_TEXT = 1024
    const val MAX_ROOM_NAME = 200
    const val MAX_TOOL_NAMES = 10
    const val MAX_TOOL_NAME = 64
    const val MAX_ERROR_CODE = 64
    const val RETENTION_DAYS_MIN = 1
    const val RETENTION_DAYS_MAX = 30
    const val MAX_RECORDS = 5000

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun truncateText(value: String, maxLength: Int): String {
        val normalized = value.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "").trim()
        if (normalized.length <= maxLength) return normalized
        if (maxLength <= 1) return "…"
        return normalized.take(maxLength - 1).trimEnd() + "…"
    }

    fun normalizeErrorCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (trimmed.length > MAX_ERROR_CODE) return null
        val allowed = trimmed.all { ch ->
            ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == ':'
        }
        return trimmed.takeIf { allowed && it.isNotEmpty() }
    }

    fun sanitizeToolNames(names: Collection<String>): List<String> {
        val result = ArrayList<String>()
        for (raw in names) {
            if (result.size >= MAX_TOOL_NAMES) break
            val out = StringBuilder()
            for (ch in raw.trim()) {
                if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == ':') {
                    out.append(ch)
                }
                if (out.length >= MAX_TOOL_NAME) break
            }
            val clean = out.toString()
            if (clean.isNotEmpty() && clean !in result) result.add(clean)
        }
        return result
    }

    fun sanitizeEntry(entry: CommandHistoryEntry): CommandHistoryEntry = entry.copy(
        userText = truncateText(entry.userText, MAX_USER_TEXT),
        assistantText = truncateText(entry.assistantText, MAX_ASSISTANT_TEXT),
        roomName = entry.roomName?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { truncateText(it, MAX_ROOM_NAME) },
        toolNames = sanitizeToolNames(entry.toolNames),
        errorCode = normalizeErrorCode(entry.errorCode),
        totalLatencyMs = entry.totalLatencyMs?.coerceAtLeast(0L),
        asrLatencyMs = entry.asrLatencyMs?.coerceAtLeast(0L),
        llmLatencyMs = entry.llmLatencyMs?.coerceAtLeast(0L),
        mcpLatencyMs = entry.mcpLatencyMs?.coerceAtLeast(0L),
        outputLatencyMs = entry.outputLatencyMs?.coerceAtLeast(0L),
    )

    fun retentionCutoffMs(nowMs: Long, retentionDays: Int): Long {
        val days = retentionDays.coerceIn(RETENTION_DAYS_MIN, RETENTION_DAYS_MAX)
        return nowMs - days * DAY_MS
    }
}
