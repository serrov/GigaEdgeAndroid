package com.gigaedge.android.settings

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Switch
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper
import com.gigaedge.android.enhance.EnhanceModelInfo
import com.gigaedge.android.enhance.EnhanceModelStatus
import com.gigaedge.android.enhance.EnhanceState
import com.gigaedge.android.enhance.EnhanceTexts
import java.util.Locale

class AudioSettingsActivity : AssistantBoundActivity() {

    private lateinit var noiseSuppressionSwitch: Switch
    private lateinit var volumeNormalizationSwitch: Switch
    private lateinit var modelStatusText: TextView
    private lateinit var telemetryText: TextView
    private lateinit var warningText: TextView
    private lateinit var actionStatusText: TextView

    private var savedSettings = AssistantSettings()
    private var loadingAudio = false
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() {
            updateEnhanceUi()
            statusHandler.postDelayed(this, STATUS_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_audio_settings)
        ScreenHeaderHelper.bind(this, R.string.settings_row_audio)
        noiseSuppressionSwitch = findViewById(R.id.noiseSuppressionSwitch)
        volumeNormalizationSwitch = findViewById(R.id.volumeNormalizationSwitch)
        modelStatusText = findViewById(R.id.enhanceModelStatusText)
        telemetryText = findViewById(R.id.enhanceTelemetryText)
        warningText = findViewById(R.id.enhanceWarningText)
        actionStatusText = findViewById(R.id.enhanceActionStatusText)

        savedSettings = AssistantSettingsRepository.load(this)
        renderAudio()
        noiseSuppressionSwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingAudio) saveNoiseSuppression(checked)
        }
        volumeNormalizationSwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingAudio) saveVolumeNormalization(checked)
        }
    }

    override fun onStart() {
        super.onStart()
        statusHandler.removeCallbacks(statusTick)
        statusHandler.post(statusTick)
    }

    override fun onStop() {
        statusHandler.removeCallbacks(statusTick)
        super.onStop()
    }

    override fun onAssistantSnapshot(snapshot: com.gigaedge.android.AssistantService.Snapshot) {
        if (::telemetryText.isInitialized) updateEnhanceUi()
    }

    private fun renderAudio() {
        loadingAudio = true
        noiseSuppressionSwitch.isChecked = savedSettings.noiseSuppressionEnabled
        volumeNormalizationSwitch.isChecked = savedSettings.volumeNormalizationEnabled
        loadingAudio = false
        updateEnhanceUi()
    }

    private fun saveNoiseSuppression(enabled: Boolean) {
        val updated = savedSettings.copy(noiseSuppressionEnabled = enabled)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            assistantService?.applyNoiseSuppressionSetting(enabled)
            actionStatusText.setText(
                if (isAssistantActive) R.string.settings_audio_saved_active
                else R.string.settings_audio_saved_offline
            )
            updateEnhanceUi()
        } catch (error: Exception) {
            Log.e(TAG, "noise suppression save failed: ${error.javaClass.simpleName}")
            renderAudio()
            actionStatusText.text = getString(
                R.string.settings_audio_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun saveVolumeNormalization(enabled: Boolean) {
        val updated = savedSettings.copy(volumeNormalizationEnabled = enabled)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            assistantService?.applyVolumeNormalizationSetting(enabled)
            actionStatusText.setText(
                if (isAssistantActive) R.string.settings_audio_saved_active
                else R.string.settings_audio_saved_offline
            )
            updateEnhanceUi()
        } catch (error: Exception) {
            Log.e(TAG, "volume normalization save failed: ${error.javaClass.simpleName}")
            renderAudio()
            actionStatusText.text = getString(
                R.string.settings_audio_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun updateEnhanceUi() {
        if (!::modelStatusText.isInitialized) return
        val state = assistantService?.currentEnhanceState() ?: EnhanceState(
            requestedNoiseSuppression = savedSettings.noiseSuppressionEnabled,
            requestedNormalization = savedSettings.volumeNormalizationEnabled,
            modelStatus = EnhanceModelInfo.detect(this),
        )
        val model = when (state.modelStatus) {
            EnhanceModelStatus.INSTALLED -> getString(
                R.string.settings_audio_model_installed,
                EnhanceModelInfo.sizeLabel(),
            )
            EnhanceModelStatus.MISSING -> getString(R.string.settings_audio_model_missing)
            EnhanceModelStatus.ERROR -> getString(R.string.settings_audio_model_error)
        }
        if (modelStatusText.text.toString() != model) modelStatusText.text = model

        val telemetry = when {
            state.fallbackActive -> getString(
                R.string.settings_audio_telemetry_bypass,
                EnhanceTexts.fallbackReason(this, state),
                state.lowPerformanceCount,
            )
            state.active -> {
                val mean = state.processingMeanMs
                if (mean == null) {
                    getString(R.string.settings_audio_telemetry_warmup, state.lowPerformanceCount)
                } else {
                    getString(
                        R.string.settings_audio_telemetry_active,
                        String.format(Locale.US, "%.2f", mean),
                        state.lowPerformanceCount,
                    )
                }
            }
            state.requestedActive -> getString(R.string.settings_audio_telemetry_pending)
            else -> getString(R.string.settings_audio_telemetry_idle)
        }
        if (telemetryText.text.toString() != telemetry) telemetryText.text = telemetry

        if (state.fallbackActive) {
            warningText.text = EnhanceTexts.warning(this, state)
            warningText.visibility = View.VISIBLE
        } else {
            warningText.text = ""
            warningText.visibility = View.GONE
        }
    }

    companion object {
        private const val TAG = "GigaEdgeSettings"
        private const val STATUS_INTERVAL_MS = 1_000L
    }
}
