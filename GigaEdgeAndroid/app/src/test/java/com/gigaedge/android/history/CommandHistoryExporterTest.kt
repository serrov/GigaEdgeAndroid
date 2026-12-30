package com.gigaedge.android.history

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandHistoryExporterTest {

    private val entry = CommandHistoryEntry(
        id = 7L,
        timestampUtcMs = 1_700_000_000_000L,
        userText = "Включи свет, \"кухня\"\nпожалуйста",
        assistantText = "Готово, \"свет\" включён",
        resultType = HistoryResultType.SUCCESS,
        executionMode = HistoryExecutionMode.HA_MCP,
        roomName = "Кухня",
        wakeSource = HistoryWakeSource.FOLLOW_UP,
        totalLatencyMs = 2500L,
        asrLatencyMs = 300L,
        llmLatencyMs = 1800L,
        mcpLatencyMs = 120L,
        outputLatencyMs = null,
        toolNames = listOf("intent.HassTurnOn", "light.HassLightSet"),
        errorCode = null,
    )

    @Test
    fun jsonExportContainsOnlyExpectedFieldsAndNulls() {
        val json = CommandHistoryExporter.buildJson(listOf(entry), "2026-12-30T12:00:00Z")
        val root = JSONObject(json)
        assertEquals(1, root.getInt("schema_version"))
        assertEquals("2026-12-30T12:00:00Z", root.getString("exported_at_utc"))
        val entries = root.getJSONArray("entries")
        assertEquals(1, entries.length())
        val item = entries.getJSONObject(0)
        assertEquals(7L, item.getLong("id"))
        assertEquals(1_700_000_000_000L, item.getLong("timestamp_utc_ms"))
        assertEquals("SUCCESS", item.getString("result_type"))
        assertEquals("HA_MCP", item.getString("execution_mode"))
        assertEquals("Кухня", item.getString("room_name"))
        assertEquals("FOLLOW_UP", item.getString("wake_source"))
        assertEquals(2500L, item.getLong("total_latency_ms"))
        assertTrue(item.isNull("output_latency_ms"))
        assertTrue(item.isNull("error_code"))
        assertEquals(2, item.getJSONArray("tool_names").length())
        assertEquals(entry.userText, item.getString("user_text"))
        assertEquals(entry.assistantText, item.getString("assistant_text"))
        val keys = item.keys().asSequence().toSet()
        assertEquals(
            setOf(
                "id", "timestamp_utc_ms", "result_type", "execution_mode", "room_name",
                "wake_source", "total_latency_ms", "asr_latency_ms", "llm_latency_ms",
                "mcp_latency_ms", "output_latency_ms", "tool_names", "error_code",
                "user_text", "assistant_text",
            ),
            keys,
        )
        for (forbidden in listOf("token", "authorization", "http://", "https://", "raw_arguments", "raw_result")) {
            assertFalse(json.lowercase().contains(forbidden))
        }
    }

    @Test
    fun csvExportQuotesCommasQuotesAndNewlines() {
        val csv = CommandHistoryExporter.buildCsv(listOf(entry))
        assertTrue(csv.startsWith("id,timestamp_utc,result_type,execution_mode,room_name,wake_source,"))
        assertTrue(
            csv.contains(
                "7,1700000000000,SUCCESS,HA_MCP,Кухня,FOLLOW_UP,2500,300,1800,120,," +
                    "intent.HassTurnOn; light.HassLightSet,,\"Включи свет, \"\"кухня\"\"\nпожалуйста\"," +
                    "\"Готово, \"\"свет\"\" включён\""
            )
        )
    }

    @Test
    fun emptyExportIsValidJsonAndCsv() {
        val json = JSONObject(CommandHistoryExporter.buildJson(emptyList(), "2026-12-30T12:00:00Z"))
        assertEquals(0, json.getJSONArray("entries").length())
        val csv = CommandHistoryExporter.buildCsv(emptyList())
        assertEquals(1, csv.trim().split("\n").size)
        assertTrue(csv.startsWith("id,timestamp_utc,"))
    }
}
