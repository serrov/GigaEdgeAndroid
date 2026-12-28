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
import java.io.File
import java.util.Locale

/**
 * Этап 6: локальный Giga Edge runtime через JNI.
 *
 * Start загружает модель из app-private storage, запускает wake word/ASR/TTS.
 * Stop освобождает микрофон и динамик и уничтожает runtime.
 * Home Assistant, MCP и сеть не используются.
 */
class MainActivity : Activity() {

    private enum class ShellState {
        IDLE,
        LOADING,
        RUNNING,
        ERROR,
    }

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var errorText: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private lateinit var modelText: TextView
    private lateinit var wakeText: TextView
    private lateinit var engineLevelBar: ProgressBar
    private lateinit var engineLevelText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var replyText: TextView
    private lateinit var ttsText: TextView

    private lateinit var micStatusText: TextView
    private lateinit var audioLevelBar: ProgressBar
    private lateinit var audioMetricsText: TextView
    private lateinit var recordButton: Button
    private lateinit var toneStatusText: TextView
    private lateinit var playToneButton: Button

    private lateinit var audioController: AudioProbeController
    private lateinit var runtimeController: NativeRuntimeController

    private var state: ShellState = ShellState.IDLE
    private var errorMessage: String? = null

    private val modelDir: String by lazy {
        val root = getExternalFilesDir(null) ?: filesDir
        File(root, "model").absolutePath
    }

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
            updateControls()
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
            updateControls()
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
            updateControls()
        }

        override fun onToneCompleted(sampleRate: Int) {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.text = getString(R.string.tone_status_done, sampleRate)
            updateControls()
        }

        override fun onToneStopped() {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.setText(R.string.tone_status_stopped)
            updateControls()
        }

        override fun onToneError(message: String?) {
            toneStatusText.setTextColor(getColor(R.color.status_error))
            toneStatusText.text = if (message.isNullOrBlank()) {
                getString(R.string.tone_error_init)
            } else {
                getString(R.string.tone_error_format, message)
            }
            updateControls()
        }
    }

    private val runtimeListener = object : NativeRuntimeController.Listener {
        override fun onEngineLoading() {
            state = ShellState.LOADING
            errorMessage = null
            modelText.setText(R.string.model_loading)
            wakeText.setText(R.string.wake_waiting)
            engineLevelBar.progress = 0
            render()
        }

        override fun onEngineReady() {
            state = ShellState.RUNNING
            errorMessage = null
            modelText.setText(R.string.model_ready)
            wakeText.setText(R.string.wake_waiting)
            ttsText.setText(R.string.tts_idle)
            render()
        }

        override fun onEngineError(message: String) {
            state = ShellState.ERROR
            errorMessage = message
            modelText.setText(R.string.model_error)
            render()
            runtimeController.stop()
        }

        override fun onEngineStopped() {
            // An error keeps its state and message until the user presses Stop or Start again.
            if (state != ShellState.ERROR) {
                state = ShellState.IDLE
                modelText.setText(R.string.model_idle)
                wakeText.setText(R.string.wake_idle)
                ttsText.setText(R.string.tts_idle)
                engineLevelBar.progress = 0
                engineLevelText.text = getString(R.string.mic_level_format, 0)
            }
            render()
        }

        override fun onWakeWord() {
            wakeText.setText(R.string.wake_detected)
        }

        override fun onTranscript(text: String) {
            transcriptText.text = getString(R.string.transcript_format, text)
        }

        override fun onReply(text: String) {
            replyText.text = if (text.isBlank()) {
                getString(R.string.reply_empty)
            } else {
                getString(R.string.reply_format, text)
            }
        }

        override fun onTtsStarted(sampleRate: Int) {
            ttsText.text = getString(R.string.tts_playing, sampleRate)
        }

        override fun onTtsStopped() {
            ttsText.setText(R.string.tts_done)
        }

        override fun onMicLevel(percent: Int) {
            engineLevelBar.progress = percent
            engineLevelText.text = getString(R.string.mic_level_format, percent)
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

        modelText = findViewById(R.id.modelText)
        wakeText = findViewById(R.id.wakeText)
        engineLevelBar = findViewById(R.id.engineLevelBar)
        engineLevelText = findViewById(R.id.engineLevelText)
        transcriptText = findViewById(R.id.transcriptText)
        replyText = findViewById(R.id.replyText)
        ttsText = findViewById(R.id.ttsText)

        micStatusText = findViewById(R.id.micStatusText)
        audioLevelBar = findViewById(R.id.audioLevelBar)
        audioMetricsText = findViewById(R.id.audioMetricsText)
        recordButton = findViewById(R.id.recordButton)
        toneStatusText = findViewById(R.id.toneStatusText)
        playToneButton = findViewById(R.id.playToneButton)

        audioController = AudioProbeController(audioListener)
        runtimeController = NativeRuntimeController(runtimeListener)

        if (savedInstanceState != null) {
            errorMessage = savedInstanceState.getString(ERROR_KEY)
            if (errorMessage != null) {
                state = ShellState.ERROR
            }
        }

        startButton.setOnClickListener { onStartClick() }
        stopButton.setOnClickListener { onStopClick() }
        recordButton.setOnClickListener { onRecordButtonClick() }
        playToneButton.setOnClickListener { onPlayToneClick() }

        engineLevelText.text = getString(R.string.mic_level_format, 0)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(ERROR_KEY, errorMessage)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        runtimeController.stop()
        audioController.stopAll()
        super.onStop()
    }

    override fun onDestroy() {
        runtimeController.destroy()
        audioController.shutdown()
        super.onDestroy()
    }

    private fun onStartClick() {
        if (state == ShellState.LOADING || state == ShellState.RUNNING) return
        if (audioController.isRecording || audioController.isTonePlaying) {
            audioController.stopAll()
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runtimeController.start(modelDir)
            return
        }
        requestMicPermission(PendingAction.START_ENGINE)
    }

    private fun onStopClick() {
        runtimeController.stop()
        state = ShellState.IDLE
        render()
    }

    private fun render() {
        val isError = state == ShellState.ERROR

        statusText.setText(
            when (state) {
                ShellState.IDLE -> R.string.state_idle
                ShellState.LOADING -> R.string.state_loading
                ShellState.RUNNING -> R.string.state_running
                ShellState.ERROR -> R.string.state_error
            }
        )
        statusDot.backgroundTintList = ColorStateList.valueOf(
            getColor(
                when (state) {
                    ShellState.IDLE -> R.color.status_idle
                    ShellState.LOADING -> R.color.status_running
                    ShellState.RUNNING -> R.color.status_running
                    ShellState.ERROR -> R.color.status_error
                }
            )
        )

        if (isError) {
            errorText.text = getString(R.string.error_detail, errorMessage ?: getString(R.string.error_unknown))
            errorText.visibility = View.VISIBLE
        } else {
            errorText.text = ""
            errorText.visibility = View.GONE
        }

        updateControls()
    }

    private fun updateControls() {
        val engineActive = state == ShellState.LOADING || state == ShellState.RUNNING

        startButton.isEnabled = state == ShellState.IDLE || state == ShellState.ERROR
        stopButton.isEnabled = engineActive || state == ShellState.ERROR

        val probeEnabled = state == ShellState.IDLE
        recordButton.isEnabled = probeEnabled && !audioController.isTonePlaying
        playToneButton.isEnabled = probeEnabled && !audioController.isRecording && !audioController.isTonePlaying
        recordButton.text = getString(
            if (audioController.isRecording) R.string.action_stop_recording
            else R.string.action_start_recording
        )
    }

    private fun onRecordButtonClick() {
        if (state != ShellState.IDLE) return
        if (audioController.isRecording) {
            audioController.stopRecording()
        } else {
            requestMicPermission(PendingAction.START_PROBE)
        }
    }

    private enum class PendingAction { START_ENGINE, START_PROBE }

    private var pendingAction: PendingAction? = null

    private fun requestMicPermission(action: PendingAction) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            performPending(action)
            return
        }

        pendingAction = action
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

    private fun performPending(action: PendingAction) {
        pendingAction = null
        when (action) {
            PendingAction.START_ENGINE -> runtimeController.start(modelDir)
            PendingAction.START_PROBE -> audioController.startRecording()
        }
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
            pendingAction?.let { performPending(it) }
        } else {
            pendingAction = null
            micStatusText.setTextColor(getColor(R.color.status_error))
            micStatusText.setText(R.string.mic_permission_denied)
            updateControls()
        }
    }

    private fun onPlayToneClick() {
        if (state != ShellState.IDLE) return
        if (audioController.isRecording || audioController.isTonePlaying) return

        toneStatusText.setTextColor(getColor(R.color.on_surface))
        toneStatusText.setText(R.string.tone_status_preparing)
        if (!audioController.playTestTone()) {
            toneStatusText.setText(R.string.tone_status_idle)
        }
        updateControls()
    }

    private fun showMicError(message: String?) {
        micStatusText.setTextColor(getColor(R.color.status_error))
        micStatusText.text = if (message.isNullOrBlank()) {
            getString(R.string.mic_error_init)
        } else {
            getString(R.string.mic_error_format, message)
        }
        updateControls()
    }

    companion object {
        private const val ERROR_KEY = "shell_error"

        private const val PREFS_NAME = "audio_probe_prefs"
        private const val KEY_MIC_REQUESTED = "mic_permission_requested"
        private const val REQUEST_CODE_RECORD_AUDIO = 1001
    }
}
