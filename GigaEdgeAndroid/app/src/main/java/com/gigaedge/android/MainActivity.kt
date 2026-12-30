package com.gigaedge.android

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import com.gigaedge.android.enhance.EnhanceState
import com.gigaedge.android.enhance.EnhanceTexts
import com.gigaedge.android.settings.AssistantSettingsRepository
import com.gigaedge.android.settings.ReplyOutputMode
import java.util.Locale

/**
 * Этап 9: управление foreground-сервисом AssistantService (тип microphone).
 *
 * Start запускает сервис из видимой Activity после разрешений RECORD_AUDIO и
 * POST_NOTIFICATIONS. Сервис владеет native runtime, микрофоном, TTS, WakeLock и
 * аудио-фокусом; Activity только связывается с ним и отображает состояние.
 * Stop из Activity или уведомления освобождает микрофон и уничтожает runtime.
 *
 * Отдельная настройка «Test MCP (виртуальный дом)» по умолчанию выключена: тогда
 * сеть не используется, работает локальный диалог этапа 7. Если пользователь явно
 * включил её и указал http(s)-URL, сервис при запуске подключается к тестовому
 * MCP virtual_house по LAN (без токена, Home Assistant не используется).
 */
class MainActivity : Activity() {

    private enum class ShellState {
        IDLE,
        LOADING,
        RUNNING,
        PAUSED,
        ERROR,
    }

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var compactStatusText: TextView
    private lateinit var enhanceWarningText: TextView
    private lateinit var errorText: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private lateinit var modelText: TextView
    private lateinit var wakeText: TextView
    private lateinit var engineLevelBar: ProgressBar
    private lateinit var engineLevelText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var replyText: TextView
    private lateinit var continuationStatusText: TextView
    private lateinit var ttsText: TextView

    private lateinit var testMcpSwitch: CheckBox
    private lateinit var testMcpUrlInput: EditText
    private lateinit var testMcpStatusText: TextView
    private var loadingTestMcpFields = false

    private lateinit var haSummaryText: TextView
    private lateinit var haSettingsButton: Button
    private lateinit var assistantSettingsButton: Button
    private lateinit var diagnosticsButton: Button
    private lateinit var historyButton: Button
    private lateinit var modelsButton: Button

    private lateinit var micStatusText: TextView
    private lateinit var audioLevelBar: ProgressBar
    private lateinit var audioMetricsText: TextView
    private lateinit var recordButton: Button
    private lateinit var toneStatusText: TextView
    private lateinit var playToneButton: Button

    private lateinit var audioController: AudioProbeController

    private var assistantService: AssistantService? = null
    private var serviceBound = false
    private var state: ShellState = ShellState.IDLE
    private var errorMessage: String? = null
    private var lastEnhanceState: EnhanceState? = null

    private val snapshotListener = AssistantService.UiListener { snapshot -> applySnapshot(snapshot) }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AssistantService.LocalBinder ?: return
            val assistant = binder.getService()
            assistantService = assistant
            serviceBound = true
            assistant.addListener(snapshotListener)
            applySnapshot(assistant.currentSnapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            assistantService?.removeListener(snapshotListener)
            assistantService = null
            serviceBound = false
            if (state != ShellState.ERROR && state != ShellState.IDLE) {
                applySnapshot(AssistantService.Snapshot())
            }
        }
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        com.gigaedge.android.models.ModelStorage.recoverIfNeeded(this)
        val historySettings = com.gigaedge.android.settings.AssistantSettingsRepository.load(this)
        if (historySettings.commandHistoryEnabled) {
            com.gigaedge.android.history.CommandHistoryRepository.getInstance(applicationContext)
                .enforceRetentionAsync(historySettings.commandHistoryRetentionDays)
        }

        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        compactStatusText = findViewById(R.id.compactStatusText)
        enhanceWarningText = findViewById(R.id.enhanceWarningText)
        errorText = findViewById(R.id.errorText)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)

        modelText = findViewById(R.id.modelText)
        wakeText = findViewById(R.id.wakeText)
        engineLevelBar = findViewById(R.id.engineLevelBar)
        engineLevelText = findViewById(R.id.engineLevelText)
        transcriptText = findViewById(R.id.transcriptText)
        replyText = findViewById(R.id.replyText)
        continuationStatusText = findViewById(R.id.continuationStatusText)
        ttsText = findViewById(R.id.ttsText)

        testMcpSwitch = findViewById(R.id.testMcpSwitch)
        testMcpUrlInput = findViewById(R.id.testMcpUrlInput)
        testMcpStatusText = findViewById(R.id.testMcpStatusText)
        setupTestMcpSettings()

        haSummaryText = findViewById(R.id.haSummaryText)
        haSettingsButton = findViewById(R.id.haSettingsButton)
        haSettingsButton.setOnClickListener {
            startActivity(Intent(this, HomeAssistantSettingsActivity::class.java))
        }
        assistantSettingsButton = findViewById(R.id.assistantSettingsButton)
        assistantSettingsButton.setOnClickListener {
            startActivity(Intent(this, com.gigaedge.android.settings.SettingsActivity::class.java))
        }
        diagnosticsButton = findViewById(R.id.diagnosticsButton)
        diagnosticsButton.setOnClickListener {
            startActivity(Intent(this, com.gigaedge.android.diagnostics.DiagnosticsActivity::class.java))
        }
        historyButton = findViewById(R.id.historyButton)
        historyButton.setOnClickListener {
            startActivity(Intent(this, com.gigaedge.android.history.CommandHistoryActivity::class.java))
        }
        modelsButton = findViewById(R.id.modelsButton)
        modelsButton.setOnClickListener {
            startActivity(Intent(this, com.gigaedge.android.models.ModelsActivity::class.java))
        }
        updateHaSummary()

        micStatusText = findViewById(R.id.micStatusText)
        audioLevelBar = findViewById(R.id.audioLevelBar)
        audioMetricsText = findViewById(R.id.audioMetricsText)
        recordButton = findViewById(R.id.recordButton)
        toneStatusText = findViewById(R.id.toneStatusText)
        playToneButton = findViewById(R.id.playToneButton)

        audioController = AudioProbeController(audioListener)

        if (savedInstanceState != null) {
            errorMessage = savedInstanceState.getString(ERROR_KEY)
            if (errorMessage != null) {
                state = ShellState.ERROR
                modelText.setText(R.string.model_error)
            }
        }

        startButton.setOnClickListener { onStartClick() }
        stopButton.setOnClickListener { onStopClick() }
        recordButton.setOnClickListener { onRecordButtonClick() }
        playToneButton.setOnClickListener { onPlayToneClick() }

        engineLevelText.text = getString(R.string.mic_level_format, 0)
        render()
    }

    override fun onStart() {
        super.onStart()
        if (!serviceBound) {
            val intent = Intent(this, AssistantService::class.java)
            try {
                serviceBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            } catch (error: Exception) {
                serviceBound = false
                showLocalError(error.message ?: error.javaClass.simpleName)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Настройки могли измениться на экране Home Assistant — перечитываем их из prefs.
        reloadTestMcpFields()
        updateHaSummary()
        if (::compactStatusText.isInitialized) updateCompactIndicator()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(ERROR_KEY, errorMessage)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (serviceBound) {
            assistantService?.removeListener(snapshotListener)
            try {
                unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            serviceBound = false
            assistantService = null
        }
        // Сервис продолжает работать в фоне; останавливается только диагностика этапа 5.
        audioController.stopAll()
        super.onStop()
    }

    override fun onDestroy() {
        audioController.shutdown()
        super.onDestroy()
    }

    private fun applySnapshot(snapshot: AssistantService.Snapshot) {
        state = when (snapshot.phase) {
            AssistantService.Phase.IDLE -> ShellState.IDLE
            AssistantService.Phase.LOADING -> ShellState.LOADING
            AssistantService.Phase.RUNNING -> ShellState.RUNNING
            AssistantService.Phase.PAUSED -> ShellState.PAUSED
            AssistantService.Phase.ERROR -> ShellState.ERROR
        }
        errorMessage = snapshot.error

        modelText.setText(
            when (state) {
                ShellState.IDLE -> R.string.model_idle
                ShellState.LOADING -> R.string.model_loading
                ShellState.RUNNING, ShellState.PAUSED -> R.string.model_ready
                ShellState.ERROR -> R.string.model_error
            }
        )
        wakeText.setText(
            when {
                state == ShellState.RUNNING && snapshot.wakeDetected -> R.string.wake_detected
                state == ShellState.RUNNING || state == ShellState.LOADING -> R.string.wake_waiting
                else -> R.string.wake_idle
            }
        )
        transcriptText.text = snapshot.transcript?.let {
            getString(R.string.transcript_format, it)
        } ?: getString(R.string.transcript_empty)
        replyText.text = snapshot.reply?.let {
            getString(R.string.reply_format, it)
        } ?: getString(R.string.reply_empty)
        val remaining = snapshot.continuationRemainingSeconds
        if (remaining != null) {
            continuationStatusText.text = getString(R.string.continuation_status_format, remaining)
            continuationStatusText.visibility = View.VISIBLE
        } else {
            continuationStatusText.text = ""
            continuationStatusText.visibility = View.GONE
        }
        ttsText.text = when (snapshot.ttsPhase) {
            AssistantService.TtsPhase.IDLE -> getString(R.string.tts_idle)
            AssistantService.TtsPhase.PLAYING -> getString(R.string.tts_playing, snapshot.ttsRate)
            AssistantService.TtsPhase.DONE -> getString(R.string.tts_done)
        }
        engineLevelBar.progress = snapshot.micLevel
        engineLevelText.text = getString(R.string.mic_level_format, snapshot.micLevel)
        lastEnhanceState = snapshot.enhanceState
        updateCompactIndicator()
        render()
    }

    private fun updateCompactIndicator() {
        val serviceActive = state == ShellState.LOADING ||
            state == ShellState.RUNNING ||
            state == ShellState.PAUSED
        val active = if (serviceActive) assistantService?.activeSettingsSnapshot() else null
        val settings = active ?: AssistantSettingsRepository.load(this)
        val modeLabel = getString(
            when (settings.replyOutputMode) {
                ReplyOutputMode.VOICE -> R.string.reply_mode_voice_short
                ReplyOutputMode.BEEP -> R.string.reply_mode_beep_short
                ReplyOutputMode.SILENT -> R.string.reply_mode_silent_short
            }
        )
        val roomLabel = settings.roomName?.takeIf { it.isNotBlank() }
            ?: getString(R.string.main_compact_room_none)
        val noiseLabel = getString(
            if (settings.noiseSuppressionEnabled) R.string.main_compact_on
            else R.string.main_compact_off
        )
        compactStatusText.text = getString(
            R.string.main_compact_status,
            modeLabel,
            roomLabel,
            noiseLabel,
        )
        val enhance = assistantService?.currentEnhanceState() ?: lastEnhanceState
        if (enhance?.fallbackActive == true) {
            enhanceWarningText.text = EnhanceTexts.warning(this, enhance)
            enhanceWarningText.visibility = View.VISIBLE
        } else {
            enhanceWarningText.text = ""
            enhanceWarningText.visibility = View.GONE
        }
    }

    private fun showLocalError(message: String) {
        applySnapshot(
            AssistantService.Snapshot(
                phase = AssistantService.Phase.ERROR,
                error = message
            )
        )
    }

    private fun setupTestMcpSettings() {
        reloadTestMcpFields()
        testMcpSwitch.setOnCheckedChangeListener { _, _ -> saveTestMcpSettings() }
        testMcpUrlInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { saveTestMcpSettings() }
        })
    }

    private fun reloadTestMcpFields() {
        if (!::testMcpSwitch.isInitialized) return
        loadingTestMcpFields = true
        testMcpSwitch.isChecked = TestMcpSettings.isEnabled(this)
        val savedUrl = TestMcpSettings.url(this)
        testMcpUrlInput.setText(savedUrl.ifEmpty { TestMcpSettings.DEFAULT_URL })
        loadingTestMcpFields = false
        updateTestMcpStatus()
    }

    private fun saveTestMcpSettings() {
        if (loadingTestMcpFields) return
        val enabled = testMcpSwitch.isChecked
        if (enabled && HomeAssistantSettings.isEnabled(this)) {
            // Test MCP и настоящий Home Assistant не должны быть включены одновременно.
            HomeAssistantSettings.disable(this)
        }
        TestMcpSettings.save(this, enabled, testMcpUrlInput.text.toString())
        updateTestMcpStatus()
        updateHaSummary()
    }

    private fun updateHaSummary() {
        if (!::haSummaryText.isInitialized) return
        val enabled = HomeAssistantSettings.isEnabled(this)
        val url = HomeAssistantSettings.displayUrl(this)
        val missingToken = enabled && !HomeAssistantSettings.hasToken(this)
        val badUrl = enabled && !HomeAssistantSettings.isHttpUrl(url)
        val text = when {
            !enabled -> getString(R.string.ha_summary_off)
            missingToken -> getString(R.string.ha_summary_no_token)
            badUrl -> getString(R.string.ha_summary_bad_url)
            else -> getString(R.string.ha_summary_on, url)
        }
        haSummaryText.text = text
        haSummaryText.setTextColor(
            getColor(if (missingToken || badUrl) R.color.status_error else R.color.on_surface_secondary)
        )
    }

    private fun updateTestMcpStatus() {
        val enabled = testMcpSwitch.isChecked
        val url = testMcpUrlInput.text.toString().trim()
        when {
            !enabled -> {
                testMcpStatusText.setText(R.string.test_mcp_status_off)
                testMcpStatusText.setTextColor(getColor(R.color.on_surface_secondary))
            }
            !TestMcpSettings.isHttpUrl(url) -> {
                testMcpStatusText.setText(R.string.test_mcp_status_bad_url)
                testMcpStatusText.setTextColor(getColor(R.color.status_error))
            }
            else -> {
                testMcpStatusText.text = getString(R.string.test_mcp_status_on, url)
                testMcpStatusText.setTextColor(getColor(R.color.on_surface))
            }
        }
    }

    private fun onStartClick() {
        if (state == ShellState.LOADING || state == ShellState.RUNNING || state == ShellState.PAUSED) return
        saveTestMcpSettings()
        if (testMcpSwitch.isChecked) {
            val url = testMcpUrlInput.text.toString().trim()
            if (!TestMcpSettings.isHttpUrl(url)) {
                showLocalError(getString(R.string.test_mcp_error_url))
                return
            }
        }
        if (HomeAssistantSettings.isEnabled(this)) {
            if (testMcpSwitch.isChecked) {
                showLocalError(getString(R.string.mcp_modes_conflict))
                return
            }
            if (!HomeAssistantSettings.isHttpUrl(HomeAssistantSettings.displayUrl(this))) {
                showLocalError(getString(R.string.ha_error_url))
                return
            }
            if (!HomeAssistantSettings.hasToken(this)) {
                showLocalError(getString(R.string.ha_error_token_required))
                return
            }
        }
        if (audioController.isRecording || audioController.isTonePlaying) {
            audioController.stopAll()
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ensureNotificationPermissionThenStart()
            return
        }
        requestMicPermission(PendingAction.START_ENGINE)
    }

    private fun onStopClick() {
        val assistant = assistantService
        if (assistant == null) {
            // Сервис ещё не привязан (например, локальная ошибка разрешения) — просто
            // сбрасываем UI; если сервис всё же запущен, попробуем послать ему Stop.
            if (state == ShellState.LOADING || state == ShellState.RUNNING || state == ShellState.PAUSED) {
                try {
                    startService(
                        Intent(this, AssistantService::class.java)
                            .setAction(AssistantService.ACTION_STOP)
                    )
                } catch (_: Exception) {
                }
            }
            applySnapshot(AssistantService.Snapshot())
            return
        }
        if (assistant.currentSnapshot().phase == AssistantService.Phase.IDLE) {
            applySnapshot(AssistantService.Snapshot())
            return
        }
        assistant.stopFromUi()
    }

    private fun ensureNotificationPermissionThenStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = PendingAction.START_ENGINE
            AlertDialog.Builder(this)
                .setTitle(R.string.notification_permission_title)
                .setMessage(R.string.notification_permission_rationale)
                .setPositiveButton(R.string.notification_permission_continue) { _, _ ->
                    requestPermissions(
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        REQUEST_CODE_NOTIFICATIONS
                    )
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    pendingAction = null
                    showLocalError(getString(R.string.notification_permission_denied))
                }
                .show()
            return
        }
        pendingAction = null
        startAssistantService()
    }

    private fun startAssistantService() {
        applySnapshot(AssistantService.Snapshot(phase = AssistantService.Phase.LOADING))
        val intent = Intent(this, AssistantService::class.java)
            .setAction(AssistantService.ACTION_START)
        try {
            startForegroundService(intent)
        } catch (error: Exception) {
            showLocalError(
                getString(
                    R.string.service_error_start_format,
                    error.message ?: error.javaClass.simpleName
                )
            )
        }
    }

    private fun render() {
        val isError = state == ShellState.ERROR

        statusText.setText(
            when (state) {
                ShellState.IDLE -> R.string.state_idle
                ShellState.LOADING -> R.string.state_loading
                ShellState.RUNNING -> R.string.state_running
                ShellState.PAUSED -> R.string.state_paused
                ShellState.ERROR -> R.string.state_error
            }
        )
        statusDot.backgroundTintList = ColorStateList.valueOf(
            getColor(
                when (state) {
                    ShellState.IDLE -> R.color.status_idle
                    ShellState.LOADING -> R.color.status_running
                    ShellState.RUNNING -> R.color.status_running
                    ShellState.PAUSED -> R.color.status_running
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
        val engineActive = state == ShellState.LOADING ||
            state == ShellState.RUNNING ||
            state == ShellState.PAUSED

        startButton.isEnabled = state == ShellState.IDLE || state == ShellState.ERROR
        stopButton.isEnabled = engineActive || state == ShellState.ERROR

        // Настройки Test MCP применяются при следующем запуске движка; на ходу не меняются.
        testMcpSwitch.isEnabled = !engineActive
        testMcpUrlInput.isEnabled = !engineActive
        updateTestMcpStatus()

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
            PendingAction.START_ENGINE -> ensureNotificationPermissionThenStart()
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
        when (requestCode) {
            REQUEST_CODE_RECORD_AUDIO -> {
                val granted = grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                val action = pendingAction
                pendingAction = null
                if (granted) {
                    when (action) {
                        PendingAction.START_ENGINE -> ensureNotificationPermissionThenStart()
                        PendingAction.START_PROBE -> audioController.startRecording()
                        null -> Unit
                    }
                } else {
                    micStatusText.setTextColor(getColor(R.color.status_error))
                    micStatusText.setText(R.string.mic_permission_denied)
                    if (action == PendingAction.START_ENGINE) {
                        showLocalError(getString(R.string.mic_permission_denied))
                    } else {
                        updateControls()
                    }
                }
            }
            REQUEST_CODE_NOTIFICATIONS -> {
                val granted = grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                val action = pendingAction
                pendingAction = null
                if (granted) {
                    if (action == PendingAction.START_ENGINE) {
                        startAssistantService()
                    }
                } else {
                    showLocalError(getString(R.string.notification_permission_denied))
                }
            }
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
        private const val REQUEST_CODE_NOTIFICATIONS = 1002
    }
}
