package com.gigaedge.android.diagnostics

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.wake.WakeSensitivityThresholds
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Собирает безопасные метаданные приложения/устройства/модели для JSON-экспорта (без секретов). */
object DiagnosticsInfoCollector {
    fun utcTimestampNow(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }

    fun modelRoot(context: Context): File = com.gigaedge.android.models.ModelStorage.modelDir(context)

    fun appInfo(context: Context): ExportAppInfo {
        return try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            ExportAppInfo(
                packageName = context.packageName,
                versionName = packageInfo.versionName ?: "unknown",
                versionCode = packageInfo.longVersionCode,
                debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            )
        } catch (_: Exception) {
            ExportAppInfo(context.packageName, "unknown", 0L, false)
        }
    }

    fun deviceInfo(): ExportDeviceInfo = ExportDeviceInfo(
        androidRelease = Build.VERSION.RELEASE ?: "unknown",
        apiLevel = Build.VERSION.SDK_INT,
        manufacturer = Build.MANUFACTURER ?: "unknown",
        model = Build.MODEL ?: "unknown",
        abis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
    )

    fun featureConfig(settings: AssistantSettings, mcpMode: String): ExportFeatureConfig {
        val threshold = WakeSensitivityThresholds.effectiveThreshold(settings)
        return ExportFeatureConfig(
            replyOutputMode = settings.replyOutputMode.name,
            replyStyle = settings.replyStyle.name,
            wakeSensitivity = settings.wakeSensitivity.name,
            wakeThresholdEffective = kotlin.math.round(threshold * 1000.0) / 1000.0,
            conversationContinuationEnabled = settings.conversationContinuationEnabled,
            conversationWindowSeconds = settings.conversationWindowSeconds,
            noiseSuppressionEnabled = settings.noiseSuppressionEnabled,
            mcpMode = mcpMode,
            roomSelected = !settings.roomName.isNullOrBlank(),
            commandHistoryEnabled = settings.commandHistoryEnabled,
            commandHistoryRetentionDays = settings.commandHistoryRetentionDays,
            volumeNormalizationEnabled = settings.volumeNormalizationEnabled,
        )
    }

    fun mcpMode(context: Context, integrationInfo: String): String {
        if (integrationInfo.isNotBlank()) {
            return try {
                val mode = org.json.JSONObject(integrationInfo).optString("mode", "")
                when (mode) {
                    "ha", "test_mcp", "local" -> mode
                    else -> "unknown"
                }
            } catch (_: Exception) {
                "unknown"
            }
        }
        // Сервис не запущен/не подключён: только режим по настройкам, без URL/токена.
        return if (com.gigaedge.android.HomeAssistantSettings.isEnabled(context)) {
            "ha_configured"
        } else if (com.gigaedge.android.TestMcpSettings.enabledUrl(context).isNotEmpty()) {
            "test_mcp_configured"
        } else {
            "local_configured"
        }
    }
}
