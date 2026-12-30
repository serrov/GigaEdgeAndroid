package com.gigaedge.android.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeDiagnosticsTest {

    @Test
    fun parsesAvailableScoreEventAndAge() {
        val parsed = WakeDiagnostics.parse(
            """{"available":true,"has_value":true,"score":0.612,"event":"ACTIVATION","age_ms":350}"""
        )
        assertNotNull(parsed)
        assertEquals(true, parsed!!.available)
        assertEquals(true, parsed.hasValue)
        assertEquals(0.612f, parsed.score!!, 0.0001f)
        assertEquals("ACTIVATION", parsed.event)
        assertEquals(350L, parsed.ageMs)
    }

    @Test
    fun parsesAvailableWithoutEvents() {
        val parsed = WakeDiagnostics.parse("""{"available":true,"has_value":false}""")
        assertNotNull(parsed)
        assertTrue(parsed!!.available)
        assertFalse(parsed.hasValue)
        assertNull(parsed.score)
        assertNull(parsed.ageMs)
    }

    @Test
    fun parsesUnavailableDetector() {
        val parsed = WakeDiagnostics.parse("""{"available":false,"has_value":false}""")
        assertNotNull(parsed)
        assertFalse(parsed!!.available)
        assertFalse(parsed.hasValue)
    }

    @Test
    fun blankOrInvalidJsonReturnsNull() {
        assertNull(WakeDiagnostics.parse(""))
        assertNull(WakeDiagnostics.parse("{}"))
        assertNull(WakeDiagnostics.parse("not json"))
    }

    @Test
    fun freshnessUsesAgeLimit() {
        val fresh = WakeDiagnostics(available = true, hasValue = true, score = 0.5f, event = "ACTIVATION", ageMs = 1000L)
        val stale = fresh.copy(ageMs = 10_000L)
        assertTrue(fresh.isFresh())
        assertFalse(stale.isFresh())
        assertFalse(fresh.copy(hasValue = false).isFresh())
    }
}
