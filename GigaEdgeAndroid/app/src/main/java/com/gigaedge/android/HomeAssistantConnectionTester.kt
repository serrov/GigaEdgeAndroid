package com.gigaedge.android

import org.json.JSONObject

data class McpHttpResponse(
    val code: Int,
    val contentType: String? = null,
    val sessionId: String? = null,
    val body: String = "",
    val error: String? = null,
    val timedOut: Boolean = false,
    val tlsError: Boolean = false,
)

fun interface McpHttpTransport {
    fun post(url: String, headers: Map<String, String>, body: String): McpHttpResponse
}

enum class HaConnectionTestError {
    INVALID_URL,
    TOKEN_UNAVAILABLE,
    NETWORK_ERROR,
    TIMEOUT,
    TLS_ERROR,
    HTTP_UNAUTHORIZED,
    HTTP_FORBIDDEN,
    HTTP_NOT_FOUND,
    REDIRECT,
    HTTP_ERROR,
    INVALID_RESPONSE,
    MCP_ERROR,
    TOOLS_LIST_FAILED,
}

data class HaConnectionTestResult(
    val success: Boolean,
    val error: HaConnectionTestError? = null,
    val httpStatus: Int? = null,
    val serverName: String? = null,
    val serverVersion: String? = null,
    val protocolVersion: String? = null,
    val toolsCount: Int? = null,
    val detail: String? = null,
)

/**
 * Проверка подключения к Home Assistant MCP Server по Streamable HTTP (JSON-RPC 2.0):
 * initialize -> notifications/initialized -> tools/list. Используется кнопкой
 * «Проверить подключение» в настройках HA; не требует запуска голосового движка.
 *
 * Чистый Kotlin с injectable [McpHttpTransport] — протокол и ошибки покрываются JVM unit-тестами.
 * Токен передаётся только в заголовке Authorization и никогда не попадает в результат/логи.
 */
object HomeAssistantConnectionTester {
    const val PROTOCOL_VERSION = "2025-11-25"
    private const val MAX_DETAIL_LENGTH = 200

    fun test(
        url: String,
        token: String,
        transport: McpHttpTransport,
        protocolVersion: String = PROTOCOL_VERSION,
        clientVersion: String = "0.7.0",
    ): HaConnectionTestResult {
        val trimmedToken = token.trim()
        val result = testInternal(url, trimmedToken, transport, protocolVersion, clientVersion)
        return redact(result, trimmedToken)
    }

    private fun testInternal(
        url: String,
        trimmedToken: String,
        transport: McpHttpTransport,
        protocolVersion: String,
        clientVersion: String,
    ): HaConnectionTestResult {
        val trimmedUrl = url.trim()
        if (!HomeAssistantInputValidator.isValidUrl(trimmedUrl)) {
            return HaConnectionTestResult(success = false, error = HaConnectionTestError.INVALID_URL)
        }
        if (trimmedToken.isEmpty()) {
            return HaConnectionTestResult(success = false, error = HaConnectionTestError.TOKEN_UNAVAILABLE)
        }

        val baseHeaders = linkedMapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json, text/event-stream",
            "Authorization" to "Bearer $trimmedToken",
        )
        val initializeBody = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "initialize")
            put(
                "params",
                JSONObject().apply {
                    put("protocolVersion", protocolVersion)
                    put("capabilities", JSONObject())
                    put(
                        "clientInfo",
                        JSONObject().apply {
                            put("name", "gigaedge-android")
                            put("version", clientVersion)
                        }
                    )
                }
            )
        }.toString()

        val initialize = transport.post(trimmedUrl, baseHeaders, initializeBody)
        transportError(initialize)?.let { return it }
        httpError(initialize, "initialize")?.let { return it }
        val initializeJson = extractJsonRpcResponse(initialize, expectedId = 1)
            ?: return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.INVALID_RESPONSE,
                httpStatus = initialize.code,
                detail = "initialize: ожидался JSON-RPC ответ",
            )
        jsonRpcError(initializeJson)?.let { detail ->
            return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.MCP_ERROR,
                httpStatus = initialize.code,
                detail = "initialize: $detail",
            )
        }
        val initializeResult = initializeJson.optJSONObject("result")
            ?: return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.INVALID_RESPONSE,
                httpStatus = initialize.code,
                detail = "initialize: нет result",
            )

        val serverInfo = initializeResult.optJSONObject("serverInfo")
        val serverName = serverInfo?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        val serverVersion = serverInfo?.optString("version")?.trim()?.takeIf { it.isNotEmpty() }
        val negotiatedProtocol = initializeResult.optString("protocolVersion")
            .trim()
            .ifEmpty { protocolVersion }
        val sessionId = initialize.sessionId?.trim()?.takeIf { it.isNotEmpty() }

        val sessionHeaders = LinkedHashMap(baseHeaders)
        if (sessionId != null) sessionHeaders["Mcp-Session-Id"] = sessionId
        sessionHeaders["MCP-Protocol-Version"] = negotiatedProtocol

        val initializedNotification = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
            put("params", JSONObject())
        }.toString()
        val notification = transport.post(trimmedUrl, sessionHeaders, initializedNotification)
        transportError(notification)?.let { return it }
        httpError(notification, "notifications/initialized")?.let { return it }

        val toolsBody = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 2)
            put("method", "tools/list")
            put("params", JSONObject())
        }.toString()
        val toolsResponse = transport.post(trimmedUrl, sessionHeaders, toolsBody)
        transportError(toolsResponse)?.let { return it }
        httpError(toolsResponse, "tools/list")?.let { return it }
        val toolsJson = extractJsonRpcResponse(toolsResponse, expectedId = 2)
            ?: return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.INVALID_RESPONSE,
                httpStatus = toolsResponse.code,
                serverName = serverName,
                serverVersion = serverVersion,
                protocolVersion = negotiatedProtocol,
                detail = "tools/list: ожидался JSON-RPC ответ",
            )
        jsonRpcError(toolsJson)?.let { detail ->
            return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.TOOLS_LIST_FAILED,
                httpStatus = toolsResponse.code,
                serverName = serverName,
                serverVersion = serverVersion,
                protocolVersion = negotiatedProtocol,
                detail = "tools/list: $detail",
            )
        }
        val toolsResult = toolsJson.optJSONObject("result")
            ?: return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.TOOLS_LIST_FAILED,
                httpStatus = toolsResponse.code,
                serverName = serverName,
                serverVersion = serverVersion,
                protocolVersion = negotiatedProtocol,
                detail = "tools/list: нет result",
            )
        val tools = toolsResult.optJSONArray("tools")
            ?: return HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.TOOLS_LIST_FAILED,
                httpStatus = toolsResponse.code,
                serverName = serverName,
                serverVersion = serverVersion,
                protocolVersion = negotiatedProtocol,
                detail = "tools/list: нет массива tools",
            )

        return HaConnectionTestResult(
            success = true,
            httpStatus = toolsResponse.code,
            serverName = serverName,
            serverVersion = serverVersion,
            protocolVersion = negotiatedProtocol,
            toolsCount = tools.length(),
        )
    }

    private fun redact(result: HaConnectionTestResult, token: String): HaConnectionTestResult {
        if (token.isEmpty()) return result
        fun clean(value: String?): String? = value?.replace(token, "[redacted]")
        return result.copy(
            serverName = clean(result.serverName),
            serverVersion = clean(result.serverVersion),
            protocolVersion = clean(result.protocolVersion),
            detail = clean(result.detail),
        )
    }

    private fun transportError(response: McpHttpResponse): HaConnectionTestResult? {
        if (response.error == null && response.code >= 0) return null
        val detail = sanitizeDetail(response.error)
        return when {
            response.timedOut -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.TIMEOUT,
                detail = detail,
            )
            response.tlsError -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.TLS_ERROR,
                detail = detail,
            )
            else -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.NETWORK_ERROR,
                detail = detail ?: "нет ответа",
            )
        }
    }

    private fun httpError(response: McpHttpResponse, step: String): HaConnectionTestResult? {
        val code = response.code
        if (code in 200..299) return null
        val detail = httpErrorDetail(response.body, step)
        return when {
            code == 401 -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.HTTP_UNAUTHORIZED,
                httpStatus = code,
                detail = detail,
            )
            code == 403 -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.HTTP_FORBIDDEN,
                httpStatus = code,
                detail = detail,
            )
            code == 404 -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.HTTP_NOT_FOUND,
                httpStatus = code,
                detail = detail,
            )
            code in 300..399 -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.REDIRECT,
                httpStatus = code,
                detail = detail,
            )
            else -> HaConnectionTestResult(
                success = false,
                error = HaConnectionTestError.HTTP_ERROR,
                httpStatus = code,
                detail = detail,
            )
        }
    }

    private fun extractJsonRpcResponse(response: McpHttpResponse, expectedId: Int): JSONObject? {
        val body = response.body.trim()
        if (body.isEmpty()) return null
        val candidates = ArrayList<JSONObject>()
        val isSse = response.contentType?.contains("text/event-stream", ignoreCase = true) == true ||
            body.lineSequence().any { it.trim().startsWith("data:") }
        if (isSse) {
            for (line in body.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) continue
                val payload = trimmed.removePrefix("data:").trim()
                if (!payload.startsWith("{")) continue
                parseObject(payload)?.let { candidates.add(it) }
            }
        }
        if (candidates.isEmpty()) {
            parseObject(body)?.let { candidates.add(it) }
        }
        return candidates.firstOrNull { json ->
            json.optInt("id", Int.MIN_VALUE) == expectedId && (json.has("result") || json.has("error"))
        } ?: candidates.firstOrNull { json -> json.optInt("id", Int.MIN_VALUE) == expectedId }
    }

    private fun parseObject(text: String): JSONObject? = try {
        JSONObject(text)
    } catch (_: Exception) {
        null
    }

    private fun jsonRpcError(json: JSONObject): String? {
        val error = json.optJSONObject("error") ?: return null
        val code = error.optInt("code", 0)
        val message = sanitizeDetail(error.optString("message"))
        return when {
            !message.isNullOrBlank() -> "$message (code=$code)"
            else -> "code=$code"
        }
    }

    private fun httpErrorDetail(body: String, step: String): String? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        val json = if (trimmed.startsWith("{")) parseObject(trimmed) else null
        if (json != null) {
            for (key in listOf("error_description", "message", "error")) {
                val raw = json.opt(key)
                val text = when (raw) {
                    is String -> raw
                    is JSONObject -> raw.optString("message", "")
                    else -> ""
                }
                sanitizeDetail(text)?.let { return "$step: $it" }
            }
        }
        // Не показываем HTML/произвольное тело целиком; только короткий безопасный фрагмент.
        val compact = sanitizeDetail(trimmed)
        return compact?.take(120)?.let { "$step: $it" }
    }

    private fun sanitizeDetail(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = buildString {
            for (ch in raw) {
                when {
                    ch == '\n' || ch == '\r' || ch == '\t' -> append(' ')
                    ch.isISOControl() -> Unit
                    else -> append(ch)
                }
            }
        }.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return null
        return cleaned.take(MAX_DETAIL_LENGTH)
    }
}
