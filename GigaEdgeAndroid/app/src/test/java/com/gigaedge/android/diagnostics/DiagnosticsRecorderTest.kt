package com.gigaedge.android.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsRecorderTest {

    private var now = 1_000_000L
    private val recorder = DiagnosticsRecorder { now }

    @Test
    fun aggregatesLatencyPercentilesMeanMinMaxAndCount() {
        listOf(10.0, 20.0, 30.0, 40.0).forEach {
            recorder.recordLatency(DiagnosticMetrics.ASR, it, "native")
        }
        val aggregate = recorder.snapshot().metric(DiagnosticMetrics.ASR)
        assertNotNull(aggregate)
        assertEquals(4, aggregate!!.count)
        assertEquals(25.0, aggregate.meanMs, 1e-6)
        assertEquals(10.0, aggregate.minMs, 1e-6)
        assertEquals(40.0, aggregate.maxMs, 1e-6)
        assertEquals(25.0, aggregate.p50Ms, 1e-6)
        assertEquals(38.5, aggregate.p95Ms, 1e-6)
    }

    @Test
    fun recordsErrorCountsAndErrorEvents() {
        recorder.recordError("engine_error", "kotlin")
        recorder.recordError("engine_error", "kotlin")
        recorder.recordError("mcp_call_error_-2", "native", mapOf("tool" to "turn_on"))
        val snapshot = recorder.snapshot()
        assertEquals(2, snapshot.errorCounts["engine_error"])
        assertEquals(1, snapshot.errorCounts["mcp_call_error_-2"])
        assertEquals(3, snapshot.recentEvents.size)
        assertEquals(DiagnosticEventKind.ERROR, snapshot.recentEvents.last().kind)
        assertEquals("turn_on", snapshot.recentEvents.last().meta["tool"])
    }

    @Test
    fun eventsAreRetainedForFifteenMinutesButAggregatesStay() {
        recorder.recordLatency(DiagnosticMetrics.ASR, 12.0, "native")
        now += 15L * 60_000L - 1L
        assertEquals(1, recorder.snapshot().recentEvents.size)
        now += 2L
        val snapshot = recorder.snapshot()
        assertEquals(0, snapshot.recentEvents.size)
        assertEquals(1, snapshot.metric(DiagnosticMetrics.ASR)!!.count)
    }

    @Test
    fun minuteAggregatesAreGroupedByMinute() {
        recorder.recordLatency(DiagnosticMetrics.ASR, 10.0, "native")
        now += 60_000L
        recorder.recordLatency(DiagnosticMetrics.ASR, 30.0, "native")
        val minutes = recorder.snapshot().minuteAggregates
        assertEquals(2, minutes.size)
        assertEquals(10.0, minutes[0].sumMs, 1e-6)
        assertEquals(1, minutes[0].count)
        assertEquals(30.0, minutes[1].sumMs, 1e-6)
        assertEquals(30.0, minutes[1].maxMs, 1e-6)
    }

    @Test
    fun ignoresNegativeAndNonFiniteLatencies() {
        recorder.recordLatency(DiagnosticMetrics.REPLY_TOTAL, -1.0, "native")
        recorder.recordLatency(DiagnosticMetrics.REPLY_TOTAL, Double.NaN, "native")
        recorder.recordLatency(DiagnosticMetrics.REPLY_TOTAL, Double.POSITIVE_INFINITY, "native")
        val snapshot = recorder.snapshot()
        assertNull(snapshot.metric(DiagnosticMetrics.REPLY_TOTAL))
        assertTrue(snapshot.recentEvents.isEmpty())
    }

    @Test
    fun recordEventRoutesTypedNativeEvents() {
        recorder.recordEvent(
            DiagnosticEvent(
                kind = DiagnosticEventKind.LATENCY,
                name = DiagnosticMetrics.MCP_CONNECT,
                valueMs = 42.0,
                source = "native",
                meta = mapOf("mode" to "test_mcp"),
            )
        )
        recorder.recordEvent(
            DiagnosticEvent(
                kind = DiagnosticEventKind.ERROR,
                name = "mcp_connect_failed",
                source = "native",
            )
        )
        val snapshot = recorder.snapshot()
        assertEquals(42.0, snapshot.metric(DiagnosticMetrics.MCP_CONNECT)!!.meanMs, 1e-6)
        assertEquals(1, snapshot.errorCounts["mcp_connect_failed"])
    }

    @Test
    fun clearResetsMetricsErrorsEventsAndMinutes() {
        recorder.recordLatency(DiagnosticMetrics.ASR, 12.0, "native")
        recorder.recordError("engine_error", "kotlin")
        recorder.clear()
        val snapshot = recorder.snapshot()
        assertTrue(snapshot.metrics.isEmpty())
        assertTrue(snapshot.errorCounts.isEmpty())
        assertTrue(snapshot.recentEvents.isEmpty())
        assertTrue(snapshot.minuteAggregates.isEmpty())
    }
}
