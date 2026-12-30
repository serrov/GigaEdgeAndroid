package com.gigaedge.android.wake

import org.json.JSONObject

/**
 * Снимок диагностики реального spotter Giga Edge (output `events_spotter`).
 *
 * SDK отдаёт только score последнего события класса `wake` и его тип; аудио и
 * история не сохраняются. Если output недоступен, `available=false`.
 */
data class WakeDiagnostics(
    val available: Boolean,
    val hasValue: Boolean,
    val score: Float? = null,
    val event: String? = null,
    val ageMs: Long? = null,
) {
    fun isFresh(maxAgeMs: Long = MAX_FRESH_AGE_MS): Boolean =
        hasValue && ageMs != null && ageMs <= maxAgeMs

    companion object {
        const val MAX_FRESH_AGE_MS = 5_000L

        fun parse(json: String): WakeDiagnostics? {
            val trimmed = json.trim()
            if (trimmed.isEmpty() || trimmed == "{}") return null
            return try {
                val root = JSONObject(trimmed)
                val available = root.optBoolean("available", false)
                val hasValue = root.optBoolean("has_value", false)
                WakeDiagnostics(
                    available = available,
                    hasValue = available && hasValue,
                    score = if (hasValue && root.has("score")) root.optDouble("score").toFloat() else null,
                    event = if (hasValue) root.optString("event").takeIf { it.isNotBlank() } else null,
                    ageMs = if (hasValue && root.has("age_ms")) root.optLong("age_ms") else null,
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
