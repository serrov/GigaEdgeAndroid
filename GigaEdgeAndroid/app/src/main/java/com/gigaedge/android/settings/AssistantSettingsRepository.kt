package com.gigaedge.android.settings

import android.content.Context
import android.util.Log

/** Хранилище настроек ассистента в отдельном `assistant_prefs` (HA-токен и Test MCP не затрагиваются). */
object AssistantSettingsRepository {
    private const val TAG = "GigaEdgeSettings"

    fun load(context: Context): AssistantSettings {
        val prefs = context.getSharedPreferences(SettingsMigration.PREFS_NAME, Context.MODE_PRIVATE)
        val values = LinkedHashMap<String, String?>()
        for (key in SettingsMigration.ALL_KEYS) {
            values[key] = prefs.getString(key, null)
        }
        return SettingsMigration.decode(values) { key ->
            Log.w(TAG, "invalid assistant setting ignored: key=$key")
        }
    }

    fun save(context: Context, settings: AssistantSettings) {
        val editor = context.getSharedPreferences(SettingsMigration.PREFS_NAME, Context.MODE_PRIVATE).edit()
        for ((key, value) in SettingsMigration.encode(settings)) {
            if (value == null) editor.remove(key) else editor.putString(key, value)
        }
        editor.apply()
    }

    /** Возврат только настроек ассистента к defaults; `ha_prefs`, `test_mcp_prefs` и токен не трогаются. */
    fun reset(context: Context) {
        context.getSharedPreferences(SettingsMigration.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
