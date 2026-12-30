package com.gigaedge.android.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeDiagnosticParserTest {

    @Test
    fun parsesLatencyEventWithSafeMeta() {
        val event = NativeDiagnosticParser.parse(
            """{"type":"latency","name":"asr_ms","value":123.4,"unit":"ms","ts_ms":55,"meta":{"tool":"turn_on","ok":true,"error_code":-2}}"""
        )
        assertNotNull(event)
        assertEquals(DiagnosticEventKind.LATENCY, event!!.kind)
        assertEquals("asr_ms", event.name)
        assertEquals(123.4, event.valueMs!!, 1e-6)
        assertEquals("native", event.source)
        assertEquals(55L, event.nativeTimestampMs)
        assertEquals("turn_on", event.meta["tool"])
        assertEquals("true", event.meta["ok"])
        assertEquals("-2", event.meta["error_code"])
    }

    @Test
    fun parsesErrorEventWithoutValue() {
        val event = NativeDiagnosticParser.parse(
            """{"type":"error","name":"mcp_call_error_-2","ts_ms":100,"meta":{"tool":"light.turn_on"}}"""
        )
        assertNotNull(event)
        assertEquals(DiagnosticEventKind.ERROR, event!!.kind)
        assertEquals("mcp_call_error_-2", event.name)
        assertNull(event.valueMs)
        assertNull(event.meta["error_code"])
    }

    @Test
    fun invalidOrUnsupportedEventsReturnNull() {
        assertNull(NativeDiagnosticParser.parse(""))
        assertNull(NativeDiagnosticParser.parse("not json"))
        assertNull(NativeDiagnosticParser.parse("""{"type":"latency","name":"asr_ms","value":-5}"""))
        assertNull(NativeDiagnosticParser.parse("""{"type":"latency","name":"","value":5}"""))
        assertNull(NativeDiagnosticParser.parse("""{"type":"latency","name":"asr_ms"}"""))
        assertNull(NativeDiagnosticParser.parse("""{"type":"unknown","name":"asr_ms","value":5}"""))
    }

    @Test
    fun metaIsSanitizedAndCapped() {
        val sanitized = NativeDiagnosticParser.parse(
            """{"type":"latency","name":"mcp_call_ms","value":10,"meta":{"tool":"turn on; rm -rf /","note":"a\nb","nested":{"x":1}}}"""
        )
        assertNotNull(sanitized)
        assertEquals("turn on rm -rf", sanitized!!.meta["tool"])
        assertEquals("ab", sanitized.meta["note"])
        assertNull(sanitized.meta["nested"])

        val many = (1..12).joinToString(",") { "\"k$it\":\"v$it\"" }
        val capped = NativeDiagnosticParser.parse(
            """{"type":"latency","name":"mcp_call_ms","value":10,"meta":{$many}}"""
        )
        assertNotNull(capped)
        assertTrue(capped!!.meta.size <= 8)
    }
}
