package com.gigaedge.android.wake

import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.settings.WakeSensitivityPreset

/**
 * Реальные значения threshold/sub_threshold класса wake в spotter/model/config.yaml.
 *
 * NORMAL — точное значение upstream-модели 0.518 (поведение 0.6.1).
 * LOW/HIGH — предварительно откалиброванные значения (диапазон score детектора [0, 1]).
 * На POCO при фоновом шуме порог 0.44 давал частые ложные activation, 0.46 — единичные,
 * 0.48–0.518 за 24–26 с наблюдения — ни одной; поэтому HIGH=0.48. Полная калибровка
 * (30 попыток на пресет в тишине и с шумом) требует ручного голосового теста.
 */
object WakeSensitivityThresholds {
    const val LOW = 0.60f
    const val NORMAL = 0.518f
    const val HIGH = 0.48f

    fun thresholdFor(preset: WakeSensitivityPreset): Float = when (preset) {
        WakeSensitivityPreset.LOW -> LOW
        WakeSensitivityPreset.NORMAL -> NORMAL
        WakeSensitivityPreset.HIGH -> HIGH
    }

    fun effectiveThreshold(settings: AssistantSettings): Float {
        val override = settings.wakeThresholdOverride
        if (override != null && override.isFinite() && override > 0f) {
            return override
        }
        return thresholdFor(settings.wakeSensitivity)
    }
}
