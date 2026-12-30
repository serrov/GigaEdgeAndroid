package com.gigaedge.android.audio

import com.gigaedge.android.dialogue.ReplyOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeepPatternsTest {

    @Test
    fun successIsSingleShortTone() {
        val pattern = BeepPatterns.forOutcome(ReplyOutcome.SUCCESS)
        assertNotNull(pattern)
        assertEquals(1, pattern!!.tones.size)
        assertTrue(pattern.totalDurationMs in 1..200)
    }

    @Test
    fun errorHasTwoDescendingLowTones() {
        val pattern = BeepPatterns.forOutcome(ReplyOutcome.ERROR)
        assertNotNull(pattern)
        assertEquals(2, pattern!!.tones.size)
        assertTrue(pattern.tones[0].frequencyHz > pattern.tones[1].frequencyHz)
        assertTrue(pattern.tones.all { it.frequencyHz <= 500 })
        assertTrue(pattern.totalDurationMs in 1..200)
    }

    @Test
    fun clarificationHasTwoRisingTones() {
        val pattern = BeepPatterns.forOutcome(ReplyOutcome.CLARIFICATION)
        assertNotNull(pattern)
        assertEquals(2, pattern!!.tones.size)
        assertTrue(pattern.tones[0].frequencyHz < pattern.tones[1].frequencyHz)
        assertTrue(pattern.totalDurationMs in 1..200)
    }

    @Test
    fun unknownHasNoSignal() {
        assertNull(BeepPatterns.forOutcome(ReplyOutcome.UNKNOWN))
    }

    @Test
    fun totalDurationCountsGaps() {
        val pattern = BeepPattern(
            tones = listOf(BeepTone(440, 60), BeepTone(330, 60)),
            gapMs = 30,
        )
        assertEquals(150, pattern.totalDurationMs)
    }
}
