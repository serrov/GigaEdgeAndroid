package com.gigaedge.android

import android.content.Context

/**
 * Этап 9: отдельная настройка Test MCP URL (виртуальный дом virtual_house).
 *
 * По умолчанию выключена: движок работает как на этапе 7/8 — локальный диалог без
 * инструментов и без сети. Токен не хранится и не используется: тестовый
 * virtual_house не требует аутентификации. URL и переключатель хранятся в
 * SharedPreferences приложения и читаются сервисом при запуске движка.
 */
object TestMcpSettings {
    const val PREFS_NAME = "test_mcp_prefs"
    const val KEY_ENABLED = "enabled"
    const val KEY_URL = "url"

    /**
     * Подставка по умолчанию: адрес виртуального дома на LAN-IP ноутбука (порт 8124).
     * IP зависит от общей Wi‑Fi сети (на этапе 9 тест шёл в сети HomeWiFi: 192.168.1.50;
     * в сети OtherWiFi это 192.168.1.50), поэтому пользователь может изменить URL.
     */
    const val DEFAULT_URL = "http://192.168.1.50:8124/api/mcp/assist"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun url(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_URL, null)
            ?.trim()
            .orEmpty()

    fun save(context: Context, enabled: Boolean, url: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_URL, url.trim())
            .apply()
    }

    /** URL для запуска движка: пустая строка, если настройка выключена. */
    fun enabledUrl(context: Context): String =
        if (isEnabled(context)) url(context) else ""

    /**
     * Проверка URL: только http:// или https:// с хостом и непустым путём.
     * Логин/пароль в URL (user@host) не допускаются — токены на этом этапе не используются.
     */
    fun isHttpUrl(value: String): Boolean {
        val trimmed = value.trim()
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val rest = trimmed.substringAfter("://")
        val hostPort = rest.substringBefore("/")
        if (hostPort.isEmpty() || rest.contains("@")) return false
        if (hostPort.any { it.isWhitespace() }) return false
        return rest.length > hostPort.length
    }
}
