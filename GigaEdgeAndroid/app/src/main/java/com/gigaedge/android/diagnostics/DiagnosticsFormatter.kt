package com.gigaedge.android.diagnostics

import java.util.Locale

object DiagnosticsFormatter {
    fun formatMs(value: Double?): String =
        if (value == null || !value.isFinite()) "N/A" else String.format(Locale.US, "%.1f мс", value)

    fun formatMetricValue(value: Double?): String =
        if (value == null || !value.isFinite()) "N/A" else String.format(Locale.US, "%.1f", value)

    fun formatKbAsMb(kb: Long?): String =
        if (kb == null) "N/A" else String.format(Locale.US, "%.1f МБ", kb / 1024.0)

    fun formatBytesAsMb(bytes: Long?): String =
        if (bytes == null) "N/A" else String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0))

    fun formatUptime(ms: Long?): String {
        if (ms == null || ms < 0L) return "N/A"
        val totalSeconds = ms / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> String.format(Locale.US, "%d ч %02d мин %02d с", hours, minutes, seconds)
            minutes > 0L -> String.format(Locale.US, "%d мин %02d с", minutes, seconds)
            else -> String.format(Locale.US, "%d с", seconds)
        }
    }
}
