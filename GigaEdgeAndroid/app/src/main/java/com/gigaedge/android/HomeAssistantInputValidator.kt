package com.gigaedge.android

import java.net.URI
import java.net.URISyntaxException

enum class HomeAssistantInputError {
    URL_EMPTY,
    URL_TOO_LONG,
    URL_INVALID,
    TOKEN_TOO_LONG,
    TOKEN_BEARER_PREFIX,
    TOKEN_FORMAT,
}

/**
 * Проверка MCP URL и Long-Lived Access Token Home Assistant до сохранения.
 *
 * Чистый Kotlin (java.net.URI), без Android-зависимостей — покрывается JVM unit-тестами.
 * Токен не логируется и не включается в текст ошибок.
 */
object HomeAssistantInputValidator {
    const val MAX_URL_LENGTH = 2048
    const val MAX_TOKEN_LENGTH = 4096

    private val WHITESPACE_OR_CONTROL = Regex("[\\s\\u0000-\\u001F\\u007F]")
    private val JWT_SEGMENT = Regex("[A-Za-z0-9_-]+={0,2}")

    /** Возвращает ошибку или null, если URL допустим. */
    fun validateUrl(value: String): HomeAssistantInputError? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return HomeAssistantInputError.URL_EMPTY
        if (trimmed.length > MAX_URL_LENGTH) return HomeAssistantInputError.URL_TOO_LONG
        if (WHITESPACE_OR_CONTROL.containsMatchIn(trimmed)) return HomeAssistantInputError.URL_INVALID

        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return HomeAssistantInputError.URL_INVALID
        }
        val scheme = uri.scheme?.lowercase() ?: return HomeAssistantInputError.URL_INVALID
        if (scheme != "http" && scheme != "https") return HomeAssistantInputError.URL_INVALID
        if (uri.rawUserInfo != null) return HomeAssistantInputError.URL_INVALID
        if (uri.host.isNullOrBlank()) return HomeAssistantInputError.URL_INVALID
        val port = uri.port
        if (port != -1 && (port < 1 || port > 65535)) return HomeAssistantInputError.URL_INVALID
        if (uri.rawFragment != null) return HomeAssistantInputError.URL_INVALID
        val path = uri.rawPath
        if (path.isNullOrBlank() || !path.startsWith("/")) return HomeAssistantInputError.URL_INVALID
        return null
    }

    /**
     * Long-Lived Access Token Home Assistant — JWT из трёх base64url-сегментов через точку.
     * Пробелы/переводы строк, префикс "Bearer " и произвольные строки отклоняются.
     */
    fun validateToken(value: String): HomeAssistantInputError? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return HomeAssistantInputError.TOKEN_FORMAT
        if (trimmed.length > MAX_TOKEN_LENGTH) return HomeAssistantInputError.TOKEN_TOO_LONG
        if (trimmed.startsWith("Bearer ", ignoreCase = true) ||
            trimmed.startsWith("Bearer\u00A0", ignoreCase = true)
        ) {
            return HomeAssistantInputError.TOKEN_BEARER_PREFIX
        }
        if (WHITESPACE_OR_CONTROL.containsMatchIn(trimmed)) return HomeAssistantInputError.TOKEN_FORMAT
        if (trimmed.length < 32) return HomeAssistantInputError.TOKEN_FORMAT
        val parts = trimmed.split('.')
        if (parts.size != 3) return HomeAssistantInputError.TOKEN_FORMAT
        if (parts.any { it.length < 4 || !JWT_SEGMENT.matches(it) }) {
            return HomeAssistantInputError.TOKEN_FORMAT
        }
        // JWT header — base64url от JSON-объекта, всегда начинается с "eyJ".
        if (!parts[0].startsWith("eyJ")) return HomeAssistantInputError.TOKEN_FORMAT
        return null
    }

    fun isValidUrl(value: String): Boolean = validateUrl(value) == null

    fun isValidToken(value: String): Boolean = validateToken(value) == null
}
