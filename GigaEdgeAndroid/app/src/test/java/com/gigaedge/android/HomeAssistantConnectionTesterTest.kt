package com.gigaedge.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantConnectionTesterTest {

    private val url = "http://192.168.1.222:30027/api/mcp/assist"
    private val token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." +
        "eyJzdWIiOiJhYmNkZWZnaGlqa2xtbm9wcXJzdHV2d3h5eiJ9." +
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ"

    private data class Request(
        val url: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class FakeTransport(
        private val handler: (index: Int, headers: Map<String, String>, body: String) -> McpHttpResponse,
    ) : McpHttpTransport {
        val requests = mutableListOf<Request>()

        override fun post(url: String, headers: Map<String, String>, body: String): McpHttpResponse {
            val index = requests.size
            requests += Request(url, headers.toMap(), body)
            return handler(index, headers, body)
        }
    }

    private fun initializeOk(bodyOverride: String? = null, contentType: String? = "application/json"): McpHttpResponse {
        val body = bodyOverride ?: JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 1)
            put(
                "result",
                JSONObject().apply {
                    put("protocolVersion", "2025-11-25")
                    put(
                        "serverInfo",
                        JSONObject().apply {
                            put("name", "home-assistant")
                            put("version", "2026.12.3")
                        }
                    )
                    put("capabilities", JSONObject())
                }
            )
        }.toString()
        return McpHttpResponse(
            code = 200,
            contentType = contentType,
            sessionId = "sess-1",
            body = body,
        )
    }

    private fun toolsOk(bodyOverride: String? = null, contentType: String? = "application/json"): McpHttpResponse {
        val body = bodyOverride ?: JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 2)
            put(
                "result",
                JSONObject().apply {
                    put(
                        "tools",
                        org.json.JSONArray().apply {
                            put(JSONObject().put("name", "GetLiveContext"))
                            put(JSONObject().put("name", "HassTurnOn"))
                        }
                    )
                }
            )
        }.toString()
        return McpHttpResponse(code = 200, contentType = contentType, body = body)
    }

    private fun notificationOk(): McpHttpResponse = McpHttpResponse(code = 202, body = "")

    @Test
    fun successfulHandshakeSendsAuthAndSessionAndParsesTools() {
        val transport = FakeTransport { index, _, _ ->
            when (index) {
                0 -> initializeOk()
                1 -> notificationOk()
                else -> toolsOk()
            }
        }
        val result = HomeAssistantConnectionTester.test(url, token, transport)

        assertTrue(result.success)
        assertEquals("home-assistant", result.serverName)
        assertEquals("2026.12.3", result.serverVersion)
        assertEquals("2025-11-25", result.protocolVersion)
        assertEquals(2, result.toolsCount)
        assertEquals(null, result.error)
        assertEquals(3, transport.requests.size)

        val init = transport.requests[0]
        assertEquals(url, init.url)
        assertEquals("Bearer $token", init.headers["Authorization"])
        assertEquals("application/json, text/event-stream", init.headers["Accept"])
        val initJson = JSONObject(init.body)
        assertEquals("initialize", initJson.getString("method"))
        assertEquals(1, initJson.getInt("id"))
        assertEquals("2025-11-25", initJson.getJSONObject("params").getString("protocolVersion"))

        val initialized = transport.requests[1]
        assertEquals("Bearer $token", initialized.headers["Authorization"])
        assertEquals("sess-1", initialized.headers["Mcp-Session-Id"])
        assertEquals("2025-11-25", initialized.headers["MCP-Protocol-Version"])
        val notificationJson = JSONObject(initialized.body)
        assertEquals("notifications/initialized", notificationJson.getString("method"))
        assertFalse(notificationJson.has("id"))

        val tools = transport.requests[2]
        assertEquals("sess-1", tools.headers["Mcp-Session-Id"])
        val toolsJson = JSONObject(tools.body)
        assertEquals("tools/list", toolsJson.getString("method"))
        assertEquals(2, toolsJson.getInt("id"))
        assertFalse(result.toString().contains(token))
    }

    @Test
    fun parsesSseResponsesForInitializeAndTools() {
        val sseInit = "event: message\n" +
            "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-11-25\"," +
            "\"serverInfo\":{\"name\":\"ha\",\"version\":\"1.0\"}}}\n\n"
        val sseTools = "event: message\n" +
            "data: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"t1\"}]}}\n\n"
        val transport = FakeTransport { index, _, _ ->
            when (index) {
                0 -> initializeOk(bodyOverride = sseInit, contentType = "text/event-stream")
                1 -> notificationOk()
                else -> toolsOk(bodyOverride = sseTools, contentType = "text/event-stream")
            }
        }
        val result = HomeAssistantConnectionTester.test(url, token, transport)
        assertTrue(result.success)
        assertEquals("ha", result.serverName)
        assertEquals("1.0", result.serverVersion)
        assertEquals(1, result.toolsCount)
    }

    @Test
    fun reportsHttpAuthNotFoundRedirectAndServerErrors() {
        fun oneCall(response: McpHttpResponse): Pair<HaConnectionTestResult, FakeTransport> {
            val transport = FakeTransport { _, _, _ -> response }
            return HomeAssistantConnectionTester.test(url, token, transport) to transport
        }

        val (unauthorized, uTransport) = oneCall(
            McpHttpResponse(code = 401, body = "{\"error\":\"invalid_token\"}")
        )
        assertFalse(unauthorized.success)
        assertEquals(HaConnectionTestError.HTTP_UNAUTHORIZED, unauthorized.error)
        assertEquals(401, unauthorized.httpStatus)
        assertEquals(1, uTransport.requests.size)
        assertTrue(unauthorized.detail.orEmpty().contains("invalid_token"))

        val (forbidden, _) = oneCall(McpHttpResponse(code = 403, body = "Forbidden"))
        assertEquals(HaConnectionTestError.HTTP_FORBIDDEN, forbidden.error)
        assertEquals(403, forbidden.httpStatus)

        val (notFound, _) = oneCall(McpHttpResponse(code = 404, body = "Not Found"))
        assertEquals(HaConnectionTestError.HTTP_NOT_FOUND, notFound.error)
        assertEquals(404, notFound.httpStatus)

        val (redirect, _) = oneCall(McpHttpResponse(code = 302, body = ""))
        assertEquals(HaConnectionTestError.REDIRECT, redirect.error)
        assertEquals(302, redirect.httpStatus)

        val (serverError, _) = oneCall(McpHttpResponse(code = 500, body = "internal error"))
        assertEquals(HaConnectionTestError.HTTP_ERROR, serverError.error)
        assertEquals(500, serverError.httpStatus)
        assertTrue(serverError.detail.orEmpty().contains("internal error"))
    }

    @Test
    fun reportsJsonRpcErrorsForInitializeAndToolsList() {
        val initError = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("error", JSONObject().apply {
                put("code", -32601)
                put("message", "Method not found")
            })
        }.toString()
        val t1 = FakeTransport { _, _, _ -> initializeOk(bodyOverride = initError) }
        val initResult = HomeAssistantConnectionTester.test(url, token, t1)
        assertEquals(HaConnectionTestError.MCP_ERROR, initResult.error)
        assertTrue(initResult.detail.orEmpty().contains("Method not found"))
        assertTrue(initResult.detail.orEmpty().contains("-32601"))

        val toolsError = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 2)
            put("error", JSONObject().apply {
                put("code", -32000)
                put("message", "tools unavailable")
            })
        }.toString()
        val t2 = FakeTransport { index, _, _ ->
            when (index) {
                0 -> initializeOk()
                1 -> notificationOk()
                else -> toolsOk(bodyOverride = toolsError)
            }
        }
        val toolsResult = HomeAssistantConnectionTester.test(url, token, t2)
        assertEquals(HaConnectionTestError.TOOLS_LIST_FAILED, toolsResult.error)
        assertTrue(toolsResult.detail.orEmpty().contains("tools unavailable"))
    }

    @Test
    fun reportsInvalidResponseAndTransportErrors() {
        val t1 = FakeTransport { _, _, _ -> McpHttpResponse(code = 200, body = "<html>not mcp</html>") }
        assertEquals(
            HaConnectionTestError.INVALID_RESPONSE,
            HomeAssistantConnectionTester.test(url, token, t1).error,
        )

        val tTimeout = FakeTransport { _, _, _ -> McpHttpResponse(code = -1, error = "timeout", timedOut = true) }
        val timeout = HomeAssistantConnectionTester.test(url, token, tTimeout)
        assertEquals(HaConnectionTestError.TIMEOUT, timeout.error)

        val tTls = FakeTransport { _, _, _ ->
            McpHttpResponse(code = -1, error = "SSLHandshakeException: trust failed", tlsError = true)
        }
        val tls = HomeAssistantConnectionTester.test(url, token, tTls)
        assertEquals(HaConnectionTestError.TLS_ERROR, tls.error)
        assertTrue(tls.detail.orEmpty().contains("trust failed"))

        val tNetwork = FakeTransport { _, _, _ ->
            McpHttpResponse(code = -1, error = "ConnectException: refused")
        }
        val network = HomeAssistantConnectionTester.test(url, token, tNetwork)
        assertEquals(HaConnectionTestError.NETWORK_ERROR, network.error)
        assertTrue(network.detail.orEmpty().contains("refused"))
    }

    @Test
    fun rejectsInvalidUrlOrBlankTokenWithoutRequests() {
        val transport = FakeTransport { _, _, _ -> initializeOk() }
        val invalidUrl = HomeAssistantConnectionTester.test("ftp://bad", token, transport)
        assertEquals(HaConnectionTestError.INVALID_URL, invalidUrl.error)
        val blankToken = HomeAssistantConnectionTester.test(url, "   ", transport)
        assertEquals(HaConnectionTestError.TOKEN_UNAVAILABLE, blankToken.error)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun redactsTokenFromServerSuppliedDetails() {
        val transport = FakeTransport { _, _, _ ->
            McpHttpResponse(code = 401, body = "{\"error\":\"token $token rejected\"}")
        }
        val result = HomeAssistantConnectionTester.test(url, token, transport)
        assertEquals(HaConnectionTestError.HTTP_UNAUTHORIZED, result.error)
        assertNotNull(result.detail)
        assertFalse(result.toString().contains(token))
        assertTrue(result.detail.orEmpty().contains("[redacted]"))
    }
}
