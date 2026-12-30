package com.gigaedge.android.settings

enum class ReplyOutputMode { VOICE, BEEP, SILENT }

enum class ReplyStyle { SHORT, NORMAL, DETAILED }

enum class NoiseSuppressionMode { OFF, ON }

enum class WakeSensitivityPreset { LOW, NORMAL, HIGH }

/**
 * Единая модель пользовательских настроек ассистента (GigaEdgeAndroid 0.7.0).
 *
 * Секреты (HA token) сюда не входят и остаются в [com.gigaedge.android.HomeAssistantSettings].
 * Значения по умолчанию сохраняют поведение 0.6.1, кроме явно выбранных пользователем функций:
 * продолжение диалога по умолчанию выключено, стиль ответов — NORMAL.
 */
data class AssistantSettings(
    val replyOutputMode: ReplyOutputMode = ReplyOutputMode.VOICE,
    val roomId: String? = null,
    val roomName: String? = null,
    val wakeSensitivity: WakeSensitivityPreset = WakeSensitivityPreset.NORMAL,
    val wakeThresholdOverride: Float? = null,
    val conversationContinuationEnabled: Boolean = false,
    val conversationWindowSeconds: Int = 10,
    val replyStyle: ReplyStyle = ReplyStyle.NORMAL,
    val commandHistoryEnabled: Boolean = false,
    val commandHistoryRetentionDays: Int = 7,
    val noiseSuppressionEnabled: Boolean = false,
    val volumeNormalizationEnabled: Boolean = false,
)
