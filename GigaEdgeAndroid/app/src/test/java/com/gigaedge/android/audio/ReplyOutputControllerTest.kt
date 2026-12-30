package com.gigaedge.android.audio

import com.gigaedge.android.dialogue.ReplyOutcome
import com.gigaedge.android.settings.ReplyOutputMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyOutputControllerTest {

    private class FakeBeepSink(private val durationMs: Long = 150L) : BeepSink {
        val outcomes = mutableListOf<ReplyOutcome>()
        var closed = false
        override fun play(outcome: ReplyOutcome): Long {
            outcomes.add(outcome)
            return if (outcome == ReplyOutcome.UNKNOWN) 0L else durationMs
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun voiceAndSilentDoNotPlayBeepOrMute() {
        for (mode in listOf(ReplyOutputMode.VOICE, ReplyOutputMode.SILENT)) {
            val sink = FakeBeepSink()
            val controller = ReplyOutputController(sink)
            controller.setMode(mode)
            val muteCalls = mutableListOf<Long>()
            controller.onReplyOutcome(ReplyOutcome.SUCCESS) { muteCalls.add(it) }
            assertTrue(sink.outcomes.isEmpty())
            assertTrue(muteCalls.isEmpty())
        }
    }

    @Test
    fun beepPlaysSignalAndMutesInputWithGrace() {
        val sink = FakeBeepSink(durationMs = 150L)
        val controller = ReplyOutputController(sink)
        controller.setMode(ReplyOutputMode.BEEP)
        val muteCalls = mutableListOf<Long>()
        val duration = controller.onReplyOutcome(ReplyOutcome.ERROR) { muteCalls.add(it) }
        assertEquals(150L, duration)
        assertEquals(listOf(ReplyOutcome.ERROR), sink.outcomes)
        assertEquals(listOf(200L), muteCalls)
    }

    @Test
    fun beepUnknownDoesNotPlayOrMute() {
        val sink = FakeBeepSink()
        val controller = ReplyOutputController(sink)
        controller.setMode(ReplyOutputMode.BEEP)
        val muteCalls = mutableListOf<Long>()
        val duration = controller.onReplyOutcome(ReplyOutcome.UNKNOWN) { muteCalls.add(it) }
        assertEquals(0L, duration)
        assertTrue(sink.outcomes.isEmpty())
        assertTrue(muteCalls.isEmpty())
    }

    @Test
    fun closeClosesSink() {
        val sink = FakeBeepSink()
        val controller = ReplyOutputController(sink)
        assertFalse(sink.closed)
        controller.close()
        assertTrue(sink.closed)
    }
}
