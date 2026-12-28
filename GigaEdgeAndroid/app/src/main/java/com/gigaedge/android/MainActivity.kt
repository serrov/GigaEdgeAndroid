package com.gigaedge.android

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import java.util.Locale

/**
 * Android-shell этапа 4 + локальная проверка AudioRecord/AudioTrack этапа 5.
 *
 * Start/Stop управляют только локальным состоянием каркаса. Микрофон и
 * динамик проверяются отдельными кнопками по нажатию пользователя: без
 * Giga Edge, JNI, сети, Home Assistant и MCP.
 */
class MainActivity : Activity() {

    private enum class ShellState {
        IDLE,
        RUNNING,
        ERROR;

        companion object {
            fun fromStored(value: String?): ShellState =
                entries.firstOrNull { it.name == value } ?: ERROR
        }
    }

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var errorText: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private lateinit var micStatusText: TextView
    private lateinit var audioLevelBar: ProgressBar
    private lateinit var audioMetricsText: TextView
    private lateinit var recordButton: Button
    private lateinit var toneStatusText: TextView
    private lateinit var playToneButton: Button

    private lateinit var audioController: AudioProbeController

    private var state: ShellState = ShellState.IDLE
    private var errorMessage: String? = null

    private val audioListener = object : AudioProbeController.Listener {
        override fun onRecordingStarted(sampleRate: Int, usedFallbackRate: Boolean) {
            micStatusText.setTextColor(getColor(R.color.on_surface))
            micStatusText.text = getString(
                if (usedFallbackRate) R.string.mic_status_recording_fallback
                else R.string.mic_status_recording,
                sampleRate
            )
            audioLevelBar.progress = 0
            audioMetricsText.setText(R.string.audio_metrics_idle)
            updateAudioButtons()
        }

        override fun onRecordingProgress(
            levelPercent: Int,
            rms: Int,
            peak: Int,
            durationSeconds: Double,
        ) {
            audioLevelBar.progress = levelPercent
            val duration = String.format(Locale.getDefault(), "%.1f", durationSeconds)
            audioMetricsText.text = getString(
                R.string.audio_metrics_format,
                levelPercent,
                rms,
                peak,
                duration
            )
        }

        override fun onRecordingStopped() {
            micStatusText.setTextColor(getColor(R.color.on_surface))
            micStatusText.setText(R.string.mic_status_stopped)
            updateAudioButtons()
        }

        override fun onRecordingError(message: String?) {
            if (audioController.isRecording) {
                audioController.stopRecording()
            }
            showMicError(message)
        }

        override fun onToneStarted(sampleRate: Int) {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.text = getString(R.string.tone_status_playing, sampleRate)
            updateAudioButtons()
        }

        override fun onToneCompleted(sampleRate: Int) {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.text = getString(R.string.tone_status_done, sampleRate)
            updateAudioButtons()
        }

        override fun onToneStopped() {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.setText(R.string.tone_status_stopped)
            updateAudioButtons()
        }

        override fun onToneError(message: String?) {
            toneStatusText.setTextColor(getColor(R.color.status_error))
            toneStatusText.text = if (message.isNullOrBlank()) {
                getString(R.string.tone_error_init)
            } else {
                getString(R.string.tone_error_format, message)
            }
            updateAudioButtons()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        errorText = findViewById(R.id.errorText)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)

        micStatusText = findViewById(R.id.micStatusText)
        audioLevelBar = findViewById(R.id.audioLevelBar)
        audioMetricsText = findViewById(R.id.audioMetricsText)
        recordButton = findViewById(R.id.recordButton)
        toneStatusText = findViewById(R.id.toneStatusText)
        playToneButton = findViewById(R.id.playToneButton)

        audioController = AudioProbeController(audioListener)

        if (savedInstanceState != null) {
            state = ShellState.fromStored(savedInstanceState.getString(STATE_KEY))
            errorMessage = savedInstanceState.getString(ERROR_KEY)
        }

        startButton.setOnClickListener { transitionTo(ShellState.RUNNING) }
        stopButton.setOnClickListener { transitionTo(ShellState.IDLE) }
        recordButton.setOnClickListener { onRecordButtonClick() }
        playToneButton.setOnClickListener { onPlayToneClick() }

        render()
        updateAudioButtons()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_KEY, state.name)
        outState.putString(ERROR_KEY, errorMessage)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        audioController.stopAll()
        super.onStop()
    }

    override fun onDestroy() {
        audioController.shutdown()
        super.onDestroy()
    }

    private fun transitionTo(target: ShellState) {
        try {
            state = target
            errorMessage = null
            render()
        } catch (error: RuntimeException) {
            state = ShellState.ERROR
            errorMessage = error.message ?: error.javaClass.simpleName
            renderErrorFallback()
        }
    }

    private fun render() {
        val isRunning = state == ShellState.RUNNING
        val isError = state == ShellState.ERROR

        statusText.setText(
            when (state) {
                ShellState.IDLE -> R.string.state_idle
                ShellState.RUNNING -> R.string.state_running
                ShellState.ERROR -> R.string.state_error
            }
        )
        statusDot.backgroundTintList = ColorStateList.valueOf(
            getColor(
                when (state) {
                    ShellState.IDLE -> R.color.status_idle
                    ShellState.RUNNING -> R.color.status_running
                    ShellState.ERROR -> R.color.status_error
                }
            )
        )

        startButton.isEnabled = !isRunning && !isError
        stopButton.isEnabled = isRunning || isError

        if (isError) {
            errorText.text = getString(R.string.error_detail, errorMessage ?: getString(R.string.error_unknown))
            errorText.visibility = View.VISIBLE
        } else {
            errorText.text = ""
            errorText.visibility = View.GONE
        }
    }

    /** Последний безопасный рендер, если основной render() неожиданно завершился ошибкой. */
    private fun renderErrorFallback() {
        statusText.setText(R.string.state_error)
        statusDot.backgroundTintList = ColorStateList.valueOf(getColor(R.color.status_error))
        startButton.isEnabled = false
        stopButton.isEnabled = true
        errorText.text = getString(R.string.error_detail, errorMessage ?: getString(R.string.error_unknown))
        errorText.visibility = View.VISIBLE
    }

    private fun onRecordButtonClick() {
        if (audioController.isRecording) {
            audioController.stopRecording()
        } else {
            ensureMicPermissionAndStartRecording()
        }
    }

    private fun ensureMicPermissionAndStartRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            audioController.startRecording()
            return
        }

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val requestedBefore = prefs.getBoolean(KEY_MIC_REQUESTED, false)
        val shouldShowRationale = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)

        if (requestedBefore && !shouldShowRationale) {
            showMicPermissionSettingsDialog()
            return
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.mic_permission_title)
            .setMessage(R.string.mic_permission_rationale)
            .setPositiveButton(R.string.mic_permission_continue) { _, _ ->
                prefs.edit().putBoolean(KEY_MIC_REQUESTED, true).apply()
                requestPermissions(
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    REQUEST_CODE_RECORD_AUDIO
                )
            }
            .setNegativeButton(R.string.mic_permission_cancel, null)
            .show()
    }

    private fun showMicPermissionSettingsDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.mic_permission_settings_title)
            .setMessage(R.string.mic_permission_settings_message)
            .setPositiveButton(R.string.mic_permission_open_settings) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    showMicError(getString(R.string.mic_error_settings_unavailable))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE_RECORD_AUDIO) return

        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            audioController.startRecording()
        } else {
            micStatusText.setTextColor(getColor(R.color.status_error))
            micStatusText.setText(R.string.mic_permission_denied)
            updateAudioButtons()
        }
    }

    private fun onPlayToneClick() {
        if (audioController.isRecording || audioController.isTonePlaying) return

        toneStatusText.setTextColor(getColor(R.color.on_surface))
        toneStatusText.setText(R.string.tone_status_preparing)
        if (!audioController.playTestTone()) {
            toneStatusText.setText(R.string.tone_status_idle)
        }
        updateAudioButtons()
    }

    private fun showMicError(message: String?) {
        micStatusText.setTextColor(getColor(R.color.status_error))
        micStatusText.text = if (message.isNullOrBlank()) {
            getString(R.string.mic_error_init)
        } else {
            getString(R.string.mic_error_format, message)
        }
        updateAudioButtons()
    }

    private fun updateAudioButtons() {
        val isRecording = audioController.isRecording
        val isTonePlaying = audioController.isTonePlaying

        recordButton.text = getString(
            if (isRecording) R.string.action_stop_recording else R.string.action_start_recording
        )
        recordButton.isEnabled = !isTonePlaying
        playToneButton.isEnabled = !isRecording && !isTonePlaying
    }

    companion object {
        private const val STATE_KEY = "shell_state"
        private const val ERROR_KEY = "shell_error"

        private const val PREFS_NAME = "audio_probe_prefs"
        private const val KEY_MIC_REQUESTED = "mic_permission_requested"
        private const val REQUEST_CODE_RECORD_AUDIO = 1001
    }
}
