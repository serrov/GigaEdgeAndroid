package com.gigaedge.android.dialogue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationWindowControllerTest {

    private var now = 1_000L
    private val controller = ConversationWindowController { now }

    @Test
    fun openAndCountdownUseMonotonicDeadline() {
        assertTrue(controller.open(10))
        assertTrue(controller.isOpen)
        assertEquals(10_000L, controller.remainingMs())
        assertEquals(10, controller.remainingSeconds())

        now += 3_200L
        assertEquals(6_800L, controller.remainingMs())
        assertEquals(7, controller.remainingSeconds())
        assertFalse(controller.consumeExpired())
        assertTrue(controller.isOpen)
    }

    @Test
    fun expiryIsConsumedOnce() {
        controller.open(5)
        now += 4_999L
        assertFalse(controller.consumeExpired())
        now += 1L
        assertTrue(controller.consumeExpired())
        assertFalse(controller.isOpen)
        assertFalse(controller.consumeExpired())
        assertEquals(0, controller.remainingSeconds())
    }

    @Test
    fun closeDisablesDeadline() {
        controller.open(20)
        controller.close()
        assertFalse(controller.isOpen)
        now += 20_000L
        assertFalse(controller.consumeExpired())
    }

    @Test
    fun reopeningResetsDeadline() {
        controller.open(5)
        now += 4_000L
        assertTrue(controller.open(10))
        assertEquals(10_000L, controller.remainingMs())
    }

    @Test
    fun nonPositiveWindowIsRejected() {
        assertFalse(controller.open(0))
        assertFalse(controller.open(-5))
        assertFalse(controller.isOpen)
    }
}
