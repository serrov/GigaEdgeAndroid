package com.gigaedge.android.wake

import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.settings.WakeSensitivityPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeSensitivityThresholdsTest {

    @Test
    fun normalPresetMatchesUpstreamModelThreshold() {
        assertEquals(0.518f, WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.NORMAL), 0.0001f)
        assertEquals(0.518f, WakeSensitivityThresholds.effectiveThreshold(AssistantSettings()), 0.0001f)
    }

    @Test
    fun lowThresholdIsHigherThanNormalAndHighIsLower() {
        val low = WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.LOW)
        val normal = WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.NORMAL)
        val high = WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.HIGH)
        assertTrue(low > normal)
        assertTrue(normal > high)
        assertTrue(high > 0f)
    }

    @Test
    fun explicitOverrideWinsOverPreset() {
        val settings = AssistantSettings(
            wakeSensitivity = WakeSensitivityPreset.LOW,
            wakeThresholdOverride = 0.47f,
        )
        assertEquals(0.47f, WakeSensitivityThresholds.effectiveThreshold(settings), 0.0001f)
    }

    @Test
    fun nonPositiveOrNonFiniteOverrideIsIgnored() {
        val base = AssistantSettings(wakeSensitivity = WakeSensitivityPreset.HIGH)
        val high = WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.HIGH)
        assertEquals(0.48f, high, 0.0001f)
        assertEquals(
            high,
            WakeSensitivityThresholds.effectiveThreshold(base.copy(wakeThresholdOverride = 0f)),
            0.0001f
        )
        assertEquals(
            high,
            WakeSensitivityThresholds.effectiveThreshold(base.copy(wakeThresholdOverride = -1f)),
            0.0001f
        )
        assertEquals(
            high,
            WakeSensitivityThresholds.effectiveThreshold(base.copy(wakeThresholdOverride = Float.NaN)),
            0.0001f
        )
    }
}
