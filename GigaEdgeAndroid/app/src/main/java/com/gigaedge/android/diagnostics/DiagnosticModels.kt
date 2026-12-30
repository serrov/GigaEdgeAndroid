package com.gigaedge.android.diagnostics

import org.json.JSONObject

/** Имена реально измеряемых задержек этапов голосового цикла (мс). */
object DiagnosticMetrics {
    const val WAKE_WORD_EVENT_DELIVERY = "wake_word_event_delivery_ms"
    const val ASR = "asr_ms"
    const val LLM_TOTAL = "llm_total_ms"
    const val LLM_FIRST_TOKEN = "llm_first_token_ms"
    const val MCP_CONNECT = "mcp_connect_ms"
    const val MCP_CALL = "mcp_call_ms"
    const val REPLY_TOTAL = "reply_total_ms"
    const val TTS_PREPARE = "tts_prepare_ms"
    const val TTS_PLAYBACK = "tts_playback_ms"
    const val BEEP_PLAYBACK = "beep_playback_ms"
    const val NOISE_PROCESSING = "noise_processing_ms"

    val ORDERED: List<String> = listOf(
        WAKE_WORD_EVENT_DELIVERY,
        ASR,
        LLM_TOTAL,
        LLM_FIRST_TOKEN,
        MCP_CONNECT,
        MCP_CALL,
        REPLY_TOTAL,
        TTS_PREPARE,
        TTS_PLAYBACK,
        BEEP_PLAYBACK,
        NOISE_PROCESSING,
    )

    /** Причина, по которой метрика пока не измеряется (для N/A в UI и пояснения в экспорте). */
    fun unavailableReason(metric: String): String? = when (metric) {
        LLM_FIRST_TOKEN -> "SDK не отдаёт timestamp первого токена"
        NOISE_PROCESSING -> "Enhance выключен или ещё нет замеров"
        else -> null
    }
}

enum class DiagnosticEventKind(val wire: String) {
    LATENCY("latency"),
    ERROR("error"),
}

/**
 * Типизированное диагностическое событие. Для native-событий [valueMs] уже измерено в C++
 * (`std::chrono::steady_clock`), для kotlin-событий — в `SystemClock.elapsedRealtimeNanos()`.
 * Абсолютные метки времени двух доменов не сравниваются: длительности считаются в одном домене.
 */
data class DiagnosticEvent(
    val kind: DiagnosticEventKind,
    val name: String,
    val valueMs: Double? = null,
    val source: String,
    val nativeTimestampMs: Long? = null,
    val meta: Map<String, String> = emptyMap(),
)

/**
 * Парсер JSON из native event queue (kind="diag", text=JSON).
 * Формат: {"type":"latency"|"error","name":"...","value":123.4,"unit":"ms","ts_ms":123,"meta":{...}}.
 * Никаких сообщений/транскриптов/аргументов MCP в metadata не допускается.
 */
object NativeDiagnosticParser {
    private const val MAX_NAME_LENGTH = 64
    private const val MAX_META_ENTRIES = 8
    private const val MAX_META_KEY_LENGTH = 32
    private const val MAX_META_VALUE_LENGTH = 96

    fun parse(json: String): DiagnosticEvent? {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val root = JSONObject(trimmed)
            val type = root.optString("type", "")
            val name = sanitizeToken(root.optString("name", ""), MAX_NAME_LENGTH)
            if (name.isEmpty()) return null
            val ts = if (root.has("ts_ms")) root.optLong("ts_ms") else null
            val meta = parseMeta(root.optJSONObject("meta"))
            when (type) {
                "latency" -> {
                    if (!root.has("value")) return null
                    val value = root.optDouble("value", Double.NaN)
                    if (!value.isFinite() || value < 0.0) return null
                    DiagnosticEvent(
                        kind = DiagnosticEventKind.LATENCY,
                        name = name,
                        valueMs = value,
                        source = "native",
                        nativeTimestampMs = ts,
                        meta = meta,
                    )
                }
                "error" -> DiagnosticEvent(
                    kind = DiagnosticEventKind.ERROR,
                    name = name,
                    valueMs = null,
                    source = "native",
                    nativeTimestampMs = ts,
                    meta = meta,
                )
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseMeta(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        val result = LinkedHashMap<String, String>()
        val keys = json.keys()
        while (keys.hasNext() && result.size < MAX_META_ENTRIES) {
            val rawKey = keys.next()
            val key = sanitizeToken(rawKey, MAX_META_KEY_LENGTH)
            if (key.isEmpty()) continue
            val raw = json.opt(rawKey) ?: continue
            val value = when (raw) {
                is String -> raw
                is Number, is Boolean -> raw.toString()
                else -> continue
            }
            val clean = sanitizeValue(value, MAX_META_VALUE_LENGTH)
            result[key] = clean
        }
        return result
    }

    private fun sanitizeToken(value: String, maxLength: Int): String {
        val out = StringBuilder()
        for (ch in value.trim()) {
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == ':') {
                out.append(ch)
            }
            if (out.length >= maxLength) break
        }
        return out.toString()
    }

    private fun sanitizeValue(value: String, maxLength: Int): String {
        val out = StringBuilder()
        for (ch in value.trim()) {
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == ':' || ch == ' ') {
                out.append(ch)
            }
            if (out.length >= maxLength) break
        }
        return out.toString().trim()
    }
}
