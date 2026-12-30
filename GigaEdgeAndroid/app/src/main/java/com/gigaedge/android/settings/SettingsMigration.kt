package com.gigaedge.android.settings

/** Ключи и кодеки `assistant_prefs`. Значения хранятся строками, чтобы миграции были явными. */
object SettingsMigration {
    const val PREFS_NAME = "assistant_prefs"
    const val KEY_SCHEMA_VERSION = "settings_schema_version"
    const val CURRENT_SCHEMA_VERSION = 1

    const val KEY_REPLY_OUTPUT_MODE = "reply_output_mode"
    const val KEY_ROOM_ID = "room_id"
    const val KEY_ROOM_NAME = "room_name"
    const val KEY_WAKE_SENSITIVITY = "wake_sensitivity"
    const val KEY_WAKE_THRESHOLD_OVERRIDE = "wake_threshold_override"
    const val KEY_CONVERSATION_CONTINUATION_ENABLED = "conversation_continuation_enabled"
    const val KEY_CONVERSATION_WINDOW_SECONDS = "conversation_window_seconds"
    const val KEY_REPLY_STYLE = "reply_style"
    const val KEY_COMMAND_HISTORY_ENABLED = "command_history_enabled"
    const val KEY_COMMAND_HISTORY_RETENTION_DAYS = "command_history_retention_days"
    const val KEY_NOISE_SUPPRESSION_ENABLED = "noise_suppression_enabled"
    const val KEY_VOLUME_NORMALIZATION_ENABLED = "volume_normalization_enabled"

    val CONTENT_KEYS: List<String> = listOf(
        KEY_REPLY_OUTPUT_MODE,
        KEY_ROOM_ID,
        KEY_ROOM_NAME,
        KEY_WAKE_SENSITIVITY,
        KEY_WAKE_THRESHOLD_OVERRIDE,
        KEY_CONVERSATION_CONTINUATION_ENABLED,
        KEY_CONVERSATION_WINDOW_SECONDS,
        KEY_REPLY_STYLE,
        KEY_COMMAND_HISTORY_ENABLED,
        KEY_COMMAND_HISTORY_RETENTION_DAYS,
        KEY_NOISE_SUPPRESSION_ENABLED,
        KEY_VOLUME_NORMALIZATION_ENABLED,
    )

    val ALL_KEYS: List<String> = CONTENT_KEYS + KEY_SCHEMA_VERSION

    private val ALLOWED_WINDOWS = setOf(5, 10, 20)
    private val ALLOWED_RETENTION_DAYS = setOf(1, 7, 30)

    /**
     * Декодирует значения из SharedPreferences или тестовой map.
     * Неизвестная/будущая схема и некорректные значения заменяются безопасными defaults;
     * callback получает только имя ключа (без значения), чтобы его можно было писать в лог.
     */
    fun decode(
        values: Map<String, String?>,
        onInvalidValue: (String) -> Unit = {},
    ): AssistantSettings {
        val defaults = AssistantSettings()
        val version = values[KEY_SCHEMA_VERSION]?.trim()?.toIntOrNull()
        if (version != null && version > CURRENT_SCHEMA_VERSION) {
            onInvalidValue(KEY_SCHEMA_VERSION)
            return defaults
        }

        fun parseBoolean(key: String, default: Boolean): Boolean {
            val raw = values[key]?.trim() ?: return default
            return when (raw.lowercase()) {
                "true" -> true
                "false" -> false
                else -> {
                    onInvalidValue(key)
                    default
                }
            }
        }

        fun parseEnum(key: String, default: String, allowed: Set<String>): String {
            val raw = values[key]?.trim() ?: return default
            return if (raw in allowed) raw else {
                onInvalidValue(key)
                default
            }
        }

        fun parseRoomField(key: String): String? {
            val raw = values[key]?.trim().orEmpty()
            if (raw.isEmpty()) return null
            if (raw.length > MAX_ROOM_VALUE_LENGTH) {
                onInvalidValue(key)
                return null
            }
            return raw
        }

        val roomName = parseRoomField(KEY_ROOM_NAME)
        val roomId = parseRoomField(KEY_ROOM_ID) ?: roomName

        val windowRaw = values[KEY_CONVERSATION_WINDOW_SECONDS]?.trim()
        val windowSeconds = if (windowRaw == null) {
            defaults.conversationWindowSeconds
        } else {
            val parsed = windowRaw.toIntOrNull()
            if (parsed != null && parsed in ALLOWED_WINDOWS) parsed else {
                onInvalidValue(KEY_CONVERSATION_WINDOW_SECONDS)
                defaults.conversationWindowSeconds
            }
        }

        val retentionRaw = values[KEY_COMMAND_HISTORY_RETENTION_DAYS]?.trim()
        val retentionDays = if (retentionRaw == null) {
            defaults.commandHistoryRetentionDays
        } else {
            val parsed = retentionRaw.toIntOrNull()
            if (parsed != null && parsed in ALLOWED_RETENTION_DAYS) parsed else {
                onInvalidValue(KEY_COMMAND_HISTORY_RETENTION_DAYS)
                defaults.commandHistoryRetentionDays
            }
        }

        val thresholdRaw = values[KEY_WAKE_THRESHOLD_OVERRIDE]?.trim().orEmpty()
        val thresholdOverride = if (thresholdRaw.isEmpty()) {
            null
        } else {
            val parsed = thresholdRaw.toFloatOrNull()
            if (parsed != null && parsed.isFinite()) parsed else {
                onInvalidValue(KEY_WAKE_THRESHOLD_OVERRIDE)
                null
            }
        }

        val replyMode = parseEnum(
            KEY_REPLY_OUTPUT_MODE,
            defaults.replyOutputMode.name,
            ReplyOutputMode.entries.map { it.name }.toSet(),
        )
        val replyStyle = parseEnum(
            KEY_REPLY_STYLE,
            defaults.replyStyle.name,
            ReplyStyle.entries.map { it.name }.toSet(),
        )
        val wakeSensitivity = parseEnum(
            KEY_WAKE_SENSITIVITY,
            defaults.wakeSensitivity.name,
            WakeSensitivityPreset.entries.map { it.name }.toSet(),
        )

        return AssistantSettings(
            replyOutputMode = ReplyOutputMode.valueOf(replyMode),
            roomId = roomId,
            roomName = roomName,
            wakeSensitivity = WakeSensitivityPreset.valueOf(wakeSensitivity),
            wakeThresholdOverride = thresholdOverride,
            conversationContinuationEnabled = parseBoolean(
                KEY_CONVERSATION_CONTINUATION_ENABLED,
                defaults.conversationContinuationEnabled,
            ),
            conversationWindowSeconds = windowSeconds,
            replyStyle = ReplyStyle.valueOf(replyStyle),
            commandHistoryEnabled = parseBoolean(
                KEY_COMMAND_HISTORY_ENABLED,
                defaults.commandHistoryEnabled,
            ),
            commandHistoryRetentionDays = retentionDays,
            noiseSuppressionEnabled = parseBoolean(
                KEY_NOISE_SUPPRESSION_ENABLED,
                defaults.noiseSuppressionEnabled,
            ),
            volumeNormalizationEnabled = parseBoolean(
                KEY_VOLUME_NORMALIZATION_ENABLED,
                defaults.volumeNormalizationEnabled,
            ),
        )
    }

    fun encode(settings: AssistantSettings): Map<String, String?> = linkedMapOf(
        KEY_SCHEMA_VERSION to CURRENT_SCHEMA_VERSION.toString(),
        KEY_REPLY_OUTPUT_MODE to settings.replyOutputMode.name,
        KEY_ROOM_ID to settings.roomId?.trim()?.takeIf { it.isNotEmpty() },
        KEY_ROOM_NAME to settings.roomName?.trim()?.takeIf { it.isNotEmpty() },
        KEY_WAKE_SENSITIVITY to settings.wakeSensitivity.name,
        KEY_WAKE_THRESHOLD_OVERRIDE to settings.wakeThresholdOverride
            ?.takeIf { it.isFinite() }
            ?.toString(),
        KEY_CONVERSATION_CONTINUATION_ENABLED to settings.conversationContinuationEnabled.toString(),
        KEY_CONVERSATION_WINDOW_SECONDS to settings.conversationWindowSeconds
            .takeIf { it in ALLOWED_WINDOWS }
            ?.toString(),
        KEY_REPLY_STYLE to settings.replyStyle.name,
        KEY_COMMAND_HISTORY_ENABLED to settings.commandHistoryEnabled.toString(),
        KEY_COMMAND_HISTORY_RETENTION_DAYS to settings.commandHistoryRetentionDays
            .takeIf { it in ALLOWED_RETENTION_DAYS }
            ?.toString(),
        KEY_NOISE_SUPPRESSION_ENABLED to settings.noiseSuppressionEnabled.toString(),
        KEY_VOLUME_NORMALIZATION_ENABLED to settings.volumeNormalizationEnabled.toString(),
    )

    private const val MAX_ROOM_VALUE_LENGTH = 200
}
