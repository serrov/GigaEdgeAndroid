package com.gigaedge.android.settings

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.CheckBox
import android.widget.RadioGroup
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper
import com.gigaedge.android.wake.WakeDiagnostics
import com.gigaedge.android.wake.WakeSensitivityThresholds
import java.util.Locale

class WakeWordSettingsActivity : AssistantBoundActivity() {

    private lateinit var wakeSensitivityGroup: RadioGroup
    private lateinit var wakeLowRadio: android.widget.RadioButton
    private lateinit var wakeNormalRadio: android.widget.RadioButton
    private lateinit var wakeHighRadio: android.widget.RadioButton
    private lateinit var wakeThresholdText: TextView
    private lateinit var wakeSensitivityActionStatusText: TextView
    private lateinit var wakeDiagnosticsSwitch: CheckBox
    private lateinit var wakeDiagnosticsText: TextView

    private var savedSettings = AssistantSettings()
    private var loadingWake = false
    private val diagnosticsHandler = Handler(Looper.getMainLooper())
    private val diagnosticsTick = object : Runnable {
        override fun run() {
            updateWakeDiagnostics()
            if (wakeDiagnosticsSwitch.isChecked) {
                diagnosticsHandler.postDelayed(this, DIAGNOSTICS_INTERVAL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_wake_settings)
        ScreenHeaderHelper.bind(this, R.string.settings_row_wake)
        wakeSensitivityGroup = findViewById(R.id.wakeSensitivityGroup)
        wakeLowRadio = findViewById(R.id.wakeLowRadio)
        wakeNormalRadio = findViewById(R.id.wakeNormalRadio)
        wakeHighRadio = findViewById(R.id.wakeHighRadio)
        wakeThresholdText = findViewById(R.id.wakeThresholdText)
        wakeSensitivityActionStatusText = findViewById(R.id.wakeSensitivityActionStatusText)
        wakeDiagnosticsSwitch = findViewById(R.id.wakeDiagnosticsSwitch)
        wakeDiagnosticsText = findViewById(R.id.wakeDiagnosticsText)

        savedSettings = AssistantSettingsRepository.load(this)
        renderWakeSensitivity()
        wakeDiagnosticsSwitch.isChecked = savedInstanceState?.getBoolean(KEY_DIAGNOSTICS, false) == true
        updateWakeDiagnostics()
        wakeSensitivityGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!loadingWake) saveWakeSensitivity(checkedId)
        }
        wakeDiagnosticsSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked) startDiagnostics() else stopDiagnostics()
            updateWakeDiagnostics()
        }
    }

    override fun onStart() {
        super.onStart()
        if (wakeDiagnosticsSwitch.isChecked) startDiagnostics()
    }

    override fun onStop() {
        stopDiagnostics()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_DIAGNOSTICS, wakeDiagnosticsSwitch.isChecked)
    }

    override fun onAssistantSnapshot(snapshot: com.gigaedge.android.AssistantService.Snapshot) {
        if (wakeDiagnosticsSwitch.isChecked) updateWakeDiagnostics()
    }

    private fun renderWakeSensitivity() {
        loadingWake = true
        wakeSensitivityGroup.check(
            when (savedSettings.wakeSensitivity) {
                WakeSensitivityPreset.LOW -> R.id.wakeLowRadio
                WakeSensitivityPreset.NORMAL -> R.id.wakeNormalRadio
                WakeSensitivityPreset.HIGH -> R.id.wakeHighRadio
            }
        )
        loadingWake = false
        wakeThresholdText.text = getString(
            R.string.settings_wake_thresholds,
            formatThreshold(WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.LOW)),
            formatThreshold(WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.NORMAL)),
            formatThreshold(WakeSensitivityThresholds.thresholdFor(WakeSensitivityPreset.HIGH)),
            formatThreshold(WakeSensitivityThresholds.effectiveThreshold(savedSettings))
        )
    }

    private fun saveWakeSensitivity(checkedId: Int) {
        val preset = when (checkedId) {
            R.id.wakeLowRadio -> WakeSensitivityPreset.LOW
            R.id.wakeNormalRadio -> WakeSensitivityPreset.NORMAL
            R.id.wakeHighRadio -> WakeSensitivityPreset.HIGH
            else -> return
        }
        val updated = savedSettings.copy(wakeSensitivity = preset, wakeThresholdOverride = null)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            renderWakeSensitivity()
            wakeSensitivityActionStatusText.text = getString(
                if (isAssistantActive) R.string.settings_wake_saved_restart
                else R.string.settings_wake_saved_offline
            )
            if (wakeDiagnosticsSwitch.isChecked) updateWakeDiagnostics()
        } catch (error: Exception) {
            Log.e(TAG, "wake sensitivity save failed: ${error.javaClass.simpleName}")
            renderWakeSensitivity()
            wakeSensitivityActionStatusText.text = getString(
                R.string.settings_wake_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun startDiagnostics() {
        diagnosticsHandler.removeCallbacks(diagnosticsTick)
        diagnosticsHandler.post(diagnosticsTick)
    }

    private fun stopDiagnostics() {
        diagnosticsHandler.removeCallbacks(diagnosticsTick)
    }

    private fun updateWakeDiagnostics() {
        if (!::wakeDiagnosticsText.isInitialized) return
        if (!wakeDiagnosticsSwitch.isChecked) {
            setDiagnosticsText(getString(R.string.settings_wake_diag_idle))
            return
        }
        val threshold = formatThreshold(WakeSensitivityThresholds.effectiveThreshold(savedSettings))
        val phase = assistantService?.currentSnapshot()?.phase
        if (phase != com.gigaedge.android.AssistantService.Phase.RUNNING) {
            setDiagnosticsText(getString(R.string.settings_wake_diag_engine_off))
            return
        }
        val diagnostics = WakeDiagnostics.parse(assistantService?.wakeDiagnostics().orEmpty())
        if (diagnostics == null || !diagnostics.available) {
            setDiagnosticsText(getString(R.string.settings_wake_diag_unsupported))
            return
        }
        if (!diagnostics.hasValue) {
            setDiagnosticsText(getString(R.string.settings_wake_diag_waiting, threshold))
            return
        }
        val score = String.format(Locale.US, "%.3f", diagnostics.score ?: 0f)
        val ageSeconds = (diagnostics.ageMs ?: 0L) / 1000L
        setDiagnosticsText(
            getString(
                R.string.settings_wake_diag_event,
                diagnostics.event ?: "UNKNOWN",
                score,
                ageSeconds,
                threshold
            )
        )
    }

    private fun setDiagnosticsText(text: String) {
        if (wakeDiagnosticsText.text.toString() != text) wakeDiagnosticsText.text = text
    }

    private fun formatThreshold(value: Float): String = String.format(Locale.US, "%.3f", value)

    companion object {
        private const val TAG = "GigaEdgeSettings"
        private const val KEY_DIAGNOSTICS = "wake_diagnostics_visible"
        private const val DIAGNOSTICS_INTERVAL_MS = 500L
    }
}
