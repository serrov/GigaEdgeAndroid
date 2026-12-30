package com.gigaedge.android.diagnostics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsExporterTest {

    private fun buildInput(): ExportInput {
        var now = 1_000_000L
        val recorder = DiagnosticsRecorder { now }
        recorder.recordLatency(DiagnosticMetrics.ASR, 100.0, "native")
        now += 1000L
        recorder.recordLatency(DiagnosticMetrics.ASR, 300.0, "native")
        now += 1000L
        recorder.recordLatency(DiagnosticMetrics.MCP_CALL, 42.5, "native", mapOf("tool" to "turn_on", "ok" to "true"))
        recorder.recordError("mcp_call_error_-2", "native", mapOf("tool" to "turn_on", "error_code" to "-2"))
        val snapshot = recorder.snapshot()
        val summary = SystemSummary(
            sampleCount = 2,
            windowSeconds = 2.5,
            avgCpuPercent = 12.5,
            minCpuPercent = 10.0,
            maxCpuPercent = 15.0,
            avgPssKb = 100_000.0,
            minPssKb = 90_000.0,
            maxPssKb = 110_000.0,
            avgNativeHeapAllocatedBytes = 500_000.0,
            maxNativeHeapAllocatedBytes = 600_000.0,
            minBatteryPercent = 79,
            maxBatteryPercent = 80,
            batteryDeltaPercent = -1,
            batteryIntervalSeconds = 2L,
        )
        return ExportInput(
            generatedAtUtc = "2026-12-30T12:00:00Z",
            app = ExportAppInfo("com.gigaedge.android", "0.7.0", 8L, true),
            device = ExportDeviceInfo("13", 33, "Xiaomi", "POCO", listOf("arm64-v8a")),
            model = ModelManifestInfo(
                corePart = "core",
                parts = mapOf("spotter" to "spotter"),
                optionalParts = listOf("tts"),
                coreRuntimeVersion = "core.local.1.0.0",
                coreLibVersion = "1.34",
                partInfo = mapOf("spotter" to PartManifestInfo(mapOf("spotter.gigaezh" to "config.yaml"), "spotter.gigaezh.1.0.0")),
            ),
            feature = ExportFeatureConfig(
                replyOutputMode = "VOICE",
                replyStyle = "NORMAL",
                wakeSensitivity = "HIGH",
                wakeThresholdEffective = 0.48,
                conversationContinuationEnabled = false,
                conversationWindowSeconds = 10,
                noiseSuppressionEnabled = false,
                mcpMode = "test_mcp",
                roomSelected = true,
                commandHistoryEnabled = false,
                commandHistoryRetentionDays = 7,
            ),
            systemCurrent = SystemMetrics(
                timestampMs = 5_000L,
                pssKb = 100_000L,
                javaHeapUsedBytes = 10_000_000L,
                javaHeapMaxBytes = 256_000_000L,
                nativeHeapAllocatedBytes = 500_000L,
                cpuPercent = 12.5,
                cpuCores = 8,
                thermalStatus = "Нормальная",
                batteryPercent = 80,
                batteryCurrentMicroAmp = null,
                batteryDeltaPercent = -1,
                batteryIntervalSeconds = 10L,
                processUptimeMs = 60_000L,
            ),
            systemSummary = summary,
            systemMinutes = listOf(
                SystemMinuteAggregate(16, 2, 12.5, 15.0, 100_000.0, 110_000.0, 500_000.0, 600_000.0, 79, 80)
            ),
            runtimeState = "RUNNING",
            serviceUptimeMs = 30_000L,
            latency = snapshot,
        )
    }

    @Test
    fun buildsSafeJsonReportWithVersionsLatencyErrorsAndSystemAggregates() {
        val jsonText = DiagnosticsExporter.buildJson(buildInput())
        val root = JSONObject(jsonText)

        assertEquals(1, root.getInt("schema_version"))
        assertEquals("2026-12-30T12:00:00Z", root.getString("generated_at_utc"))
        assertEquals("com.gigaedge.android", root.getJSONObject("app").getString("package_name"))
        assertEquals("0.7.0", root.getJSONObject("app").getString("version_name"))
        assertEquals("POCO", root.getJSONObject("device").getString("model"))
        assertEquals("core.local.1.0.0", root.getJSONObject("runtime").getJSONObject("model").getString("core_config_version"))
        assertEquals(
            "spotter.gigaezh.1.0.0",
            root.getJSONObject("runtime").getJSONObject("model")
                .getJSONObject("part_versions").getJSONObject("spotter").getString("config_version")
        )
        assertEquals("HIGH", root.getJSONObject("feature_config").getString("wake_sensitivity"))
        assertEquals("test_mcp", root.getJSONObject("feature_config").getString("mcp_mode"))
        assertEquals(false, root.getJSONObject("feature_config").getBoolean("volume_normalization_enabled"))

        val latency = root.getJSONObject("latency")
        val asr = latency.getJSONObject(DiagnosticMetrics.ASR)
        assertEquals(2, asr.getInt("count"))
        assertEquals(200.0, asr.getDouble("mean_ms"), 1e-6)
        assertEquals(100.0, asr.getDouble("min_ms"), 1e-6)
        assertEquals(300.0, asr.getDouble("max_ms"), 1e-6)
        assertEquals(200.0, asr.getDouble("p50_ms"), 1e-6)
        assertEquals(290.0, asr.getDouble("p95_ms"), 1e-6)
        // Недоступные метрики не выдумываются: count=0 и пояснение.
        val firstToken = latency.getJSONObject(DiagnosticMetrics.LLM_FIRST_TOKEN)
        assertEquals(0, firstToken.getInt("count"))
        assertTrue(firstToken.has("note"))
        assertTrue(latency.getJSONObject(DiagnosticMetrics.NOISE_PROCESSING).has("note"))
        assertEquals(0, latency.getJSONObject(DiagnosticMetrics.BEEP_PLAYBACK).getInt("count"))

        assertEquals(1, root.getJSONObject("errors").getInt("mcp_call_error_-2"))
        assertEquals(4, root.getJSONArray("recent_events").length())
        val system = root.getJSONObject("system")
        assertEquals(100_000, system.getJSONObject("current").getLong("pss_kb"))
        assertTrue(system.getJSONObject("current").isNull("battery_current_ua"))
        assertEquals(false, system.getJSONObject("current").getBoolean("battery_current_available"))
        assertEquals(12.5, system.getJSONObject("summary").getDouble("cpu_percent_avg"), 1e-6)
        assertEquals(1, system.getJSONArray("minute_aggregates").length())
    }

    @Test
    fun reportDoesNotContainSecretsAudioTranscriptOrMcpArguments() {
        val json = DiagnosticsExporter.buildJson(buildInput())
        val lower = json.lowercase()
        for (forbidden in listOf(
            "http://", "https://", "bearer", "authorization", "password",
            "wifi", "ssid", "mac_address", "serial",
            "transcript", "raw_text", "pcm", "wav", "arguments", "results",
        )) {
            assertFalse("unexpected forbidden fragment: $forbidden", lower.contains(forbidden))
        }
        val root = JSONObject(json)
        assertTrue(root.getJSONObject("system").isNull("current").not())
    }

    @Test
    fun nullSystemCurrentIsEncodedExplicitlyAndEmptyLatencyHasZeroCounts() {
        val input = buildInput().copy(
            systemCurrent = null,
            latency = DiagnosticsSnapshot.empty(nowMs = 1L),
        )
        val root = JSONObject(DiagnosticsExporter.buildJson(input))
        assertTrue(root.getJSONObject("system").isNull("current"))
        assertEquals(0, root.getJSONObject("latency").getJSONObject(DiagnosticMetrics.ASR).getInt("count"))
        assertEquals(0, root.getJSONArray("recent_events").length())
    }
}
