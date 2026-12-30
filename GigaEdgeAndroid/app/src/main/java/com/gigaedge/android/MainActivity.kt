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
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import com.gigaedge.android.enhance.EnhanceState
import com.gigaedge.android.enhance.EnhanceTexts
import com.gigaedge.android.history.CommandHistoryActivity
import com.gigaedge.android.history.CommandHistoryRepository
import com.gigaedge.android.models.ModelStorage
import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.settings.AssistantSettingsRepository
import com.gigaedge.android.settings.ReplyOutputMode
import com.gigaedge.android.settings.ReplyStyle
import com.gigaedge.android.settings.RoomSettingsActivity
import com.gigaedge.android.settings.SettingsActivity
import com.gigaedge.android.settings.VoiceSettingsActivity
import com.gigaedge.android.settings.WakeSensitivityPreset
import com.gigaedge.android.settings.WakeWordSettingsActivity
import org.json.JSONObject

/** Компактный главный экран: состояние ассистента, одно основное действие и быстрые переходы. */
class MainActivity : Activity() {

    private enum class ShellState { IDLE, LOADING, RUNNING, PAUSED, ERROR }

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var wakeIndicatorText: TextView
    private lateinit var statusProgress: ProgressBar
    private lateinit var modelModeText: TextView
    private lateinit var integrationText: TextView
    private lateinit var levelRow: View
    private lateinit var engineLevelBar: ProgressBar
    private lateinit var engineLevelText: TextView
    private lateinit var primaryActionButton: Button
    private lateinit var pausedHintText: TextView
    private lateinit var errorText: TextView
    private lateinit var errorDetailsButton: Button
    private lateinit var enhanceWarningText: TextView
    private lateinit var quickRoomValue: TextView
    private lateinit var quickReplyValue: TextView
    private lateinit var quickWakeValue: TextView
    private lateinit var transcriptText: TextView
    private lateinit var replyText: TextView
    private lateinit var continuationStatusText: TextView

    private var assistantService: AssistantService? = null
    private var serviceBound = false
    private var state: ShellState = ShellState.IDLE
    private var errorMessage: String? = null
    private var lastEnhanceState: EnhanceState? = null
    private var wakeDetected = false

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
            applySnapshot(AssistantService.Snapshot())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ModelStorage.recoverIfNeeded(this)
        val saved = AssistantSettingsRepository.load(this)
        if (saved.commandHistoryEnabled) {
            CommandHistoryRepository.getInstance(applicationContext)
                .enforceRetentionAsync(saved.commandHistoryRetentionDays)
        }

        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        wakeIndicatorText = findViewById(R.id.wakeIndicatorText)
        statusProgress = findViewById(R.id.statusProgress)
        modelModeText = findViewById(R.id.modelModeText)
        integrationText = findViewById(R.id.integrationText)
        levelRow = findViewById(R.id.levelRow)
        engineLevelBar = findViewById(R.id.engineLevelBar)
        engineLevelText = findViewById(R.id.engineLevelText)
        primaryActionButton = findViewById(R.id.primaryActionButton)
        pausedHintText = findViewById(R.id.pausedHintText)
        errorText = findViewById(R.id.errorText)
        errorDetailsButton = findViewById(R.id.errorDetailsButton)
        enhanceWarningText = findViewById(R.id.enhanceWarningText)
        quickRoomValue = findViewById(R.id.quickRoomValue)
        quickReplyValue = findViewById(R.id.quickReplyValue)
        quickWakeValue = findViewById(R.id.quickWakeValue)
        transcriptText = findViewById(R.id.transcriptText)
        replyText = findViewById(R.id.replyText)
        continuationStatusText = findViewById(R.id.continuationStatusText)

        findViewById<ImageButton>(R.id.settingsIconButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.quickRoomRow).setOnClickListener {
            startActivity(Intent(this, RoomSettingsActivity::class.java))
        }
        findViewById<View>(R.id.quickReplyRow).setOnClickListener {
            startActivity(Intent(this, VoiceSettingsActivity::class.java))
        }
        findViewById<View>(R.id.quickWakeRow).setOnClickListener {
            startActivity(Intent(this, WakeWordSettingsActivity::class.java))
        }
        findViewById<View>(R.id.historyLink).setOnClickListener {
            startActivity(Intent(this, CommandHistoryActivity::class.java))
        }
        primaryActionButton.setOnClickListener {
            when (state) {
                ShellState.IDLE, ShellState.ERROR -> onStartClick()
                ShellState.RUNNING, ShellState.PAUSED -> onStopClick()
                ShellState.LOADING -> Unit
            }
        }
        errorDetailsButton.setOnClickListener { showErrorDetails() }
        BottomNavHelper.bind(this, BottomNavHelper.Tab.ASSISTANT)

        if (savedInstanceState != null) {
            errorMessage = savedInstanceState.getString(ERROR_KEY)
            if (errorMessage != null) {
                state = ShellState.ERROR
            }
        }
        engineLevelText.text = getString(R.string.mic_level_format, 0)
        applySnapshot(AssistantService.Snapshot(phase = if (state == ShellState.ERROR) AssistantService.Phase.ERROR else AssistantService.Phase.IDLE, error = errorMessage))
    }

    override fun onStart() {
        super.onStart()
        if (!serviceBound) {
            try {
                serviceBound = bindService(
                    Intent(this, AssistantService::class.java),
                    serviceConnection,
                    Context.BIND_AUTO_CREATE
                )
            } catch (error: Exception) {
                serviceBound = false
                showLocalError(error.message ?: error.javaClass.simpleName)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshFromSettings()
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
        super.onStop()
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
        wakeDetected = snapshot.wakeDetected

        transcriptText.text = snapshot.transcript?.takeIf { it.isNotBlank() }
            ?: getString(R.string.activity_command_empty)
        replyText.text = snapshot.reply?.takeIf { it.isNotBlank() }
            ?: getString(R.string.activity_reply_empty)
        val remaining = snapshot.continuationRemainingSeconds
        if (remaining != null) {
            continuationStatusText.text = getString(R.string.continuation_status_format, remaining)
            continuationStatusText.visibility = View.VISIBLE
        } else {
            continuationStatusText.text = ""
            continuationStatusText.visibility = View.GONE
        }
        engineLevelBar.progress = snapshot.micLevel
        engineLevelText.text = getString(R.string.mic_level_format, snapshot.micLevel)
        lastEnhanceState = snapshot.enhanceState
        updateEnhanceWarning()
        render()
    }

    private fun refreshFromSettings() {
        if (!::quickRoomValue.isInitialized) return
        updateQuickValues()
        updateEnhanceWarning()
        updateIntegrationStatus()
    }

    private fun updateQuickValues() {
        val active = isActiveState()
        val settings = if (active) assistantService?.activeSettingsSnapshot() else null
        val s = settings ?: AssistantSettingsRepository.load(this)
        quickRoomValue.text = s.roomName?.takeIf { it.isNotBlank() } ?: getString(R.string.quick_room_none)
        val modeLabel = getString(
            when (s.replyOutputMode) {
                ReplyOutputMode.VOICE -> R.string.reply_mode_voice_short
                ReplyOutputMode.BEEP -> R.string.reply_mode_beep_short
                ReplyOutputMode.SILENT -> R.string.reply_mode_silent_short
            }
        )
        val styleLabel = getString(
            when (s.replyStyle) {
                ReplyStyle.SHORT -> R.string.settings_style_short
                ReplyStyle.NORMAL -> R.string.settings_style_normal
                ReplyStyle.DETAILED -> R.string.settings_style_detailed
            }
        )
        val continuationLabel = if (s.conversationContinuationEnabled) {
            getString(R.string.summary_continuation_on, s.conversationWindowSeconds)
        } else {
            getString(R.string.summary_continuation_off)
        }
        quickReplyValue.text = getString(
            R.string.summary_voice_format,
            modeLabel,
            styleLabel,
            continuationLabel,
        )
        quickWakeValue.text = getString(R.string.quick_wake_format, wakePresetLabel(s.wakeSensitivity))
    }

    private fun wakePresetLabel(preset: WakeSensitivityPreset): String = getString(
        when (preset) {
            WakeSensitivityPreset.LOW -> R.string.preset_low_short
            WakeSensitivityPreset.NORMAL -> R.string.preset_normal_short
            WakeSensitivityPreset.HIGH -> R.string.preset_high_short
        }
    )

    private fun updateIntegrationStatus() {
        val phase = assistantService?.currentSnapshot()?.phase
        val info = parseIntegrationInfo(assistantService?.integrationInfo().orEmpty())
        val mode = info?.optString("mode").orEmpty()
        val connected = info?.optBoolean("connected", false) ?: false
        val haEnabled = HomeAssistantSettings.isEnabled(this)
        val testEnabled = TestMcpSettings.isEnabled(this)
        val text = when {
            haEnabled -> when {
                phase == AssistantService.Phase.RUNNING && mode == "ha" && connected ->
                    getString(R.string.integration_ha_on)
                phase == AssistantService.Phase.ERROR -> getString(R.string.integration_ha_error)
                else -> getString(R.string.integration_ha_off)
            }
            testEnabled -> when {
                phase == AssistantService.Phase.RUNNING && mode == "test_mcp" && connected ->
                    getString(R.string.integration_test_mcp_on)
                phase == AssistantService.Phase.ERROR -> getString(R.string.integration_test_mcp_error)
                else -> getString(R.string.integration_test_mcp_off)
            }
            else -> getString(R.string.integration_local)
        }
        integrationText.text = text
    }

    private fun parseIntegrationInfo(json: String): JSONObject? {
        if (json.isBlank()) return null
        return try {
            JSONObject(json)
        } catch (_: Exception) {
            null
        }
    }

    private fun updateEnhanceWarning() {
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
        applySnapshot(AssistantService.Snapshot(phase = AssistantService.Phase.ERROR, error = message))
    }

    private fun showErrorDetails() {
        val message = errorMessage?.takeIf { it.isNotBlank() } ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.error_details_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun onStartClick() {
        if (state == ShellState.LOADING || state == ShellState.RUNNING || state == ShellState.PAUSED) return
        val testUrl = TestMcpSettings.enabledUrl(this)
        val haEnabled = HomeAssistantSettings.isEnabled(this)
        if (testUrl.isNotEmpty() && haEnabled) {
            showLocalError(getString(R.string.mcp_modes_conflict))
            return
        }
        if (testUrl.isNotEmpty() && !TestMcpSettings.isHttpUrl(testUrl)) {
            showLocalError(getString(R.string.test_mcp_error_url))
            return
        }
        if (haEnabled) {
            if (!HomeAssistantSettings.isHttpUrl(HomeAssistantSettings.displayUrl(this))) {
                showLocalError(getString(R.string.ha_error_url))
                return
            }
            if (!HomeAssistantSettings.hasToken(this)) {
                showLocalError(getString(R.string.ha_error_token_required))
                return
            }
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ensureNotificationPermissionThenStart()
            return
        }
        requestMicPermissionForStart()
    }

    private fun onStopClick() {
        val assistant = assistantService
        if (assistant == null) {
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
                    showLocalError(getString(R.string.notification_permission_denied))
                }
                .show()
            return
        }
        startAssistantService()
    }

    private fun startAssistantService() {
        applySnapshot(AssistantService.Snapshot(phase = AssistantService.Phase.LOADING))
        val intent = Intent(this, AssistantService::class.java).setAction(AssistantService.ACTION_START)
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
        val (statusRes, dotColor, modelRes) = when (state) {
            ShellState.IDLE -> Triple(R.string.status_stopped, R.color.status_idle, R.string.model_state_idle)
            ShellState.LOADING -> Triple(R.string.status_loading_short, R.color.accent, R.string.model_state_loading)
            ShellState.RUNNING -> Triple(R.string.status_listening, R.color.status_running, R.string.model_state_ready)
            ShellState.PAUSED -> Triple(R.string.status_paused_short, R.color.status_warning, R.string.model_state_ready)
            ShellState.ERROR -> Triple(R.string.status_error_short, R.color.status_error, R.string.model_state_error)
        }
        statusText.setText(statusRes)
        statusDot.backgroundTintList = ColorStateList.valueOf(getColor(dotColor))
        wakeIndicatorText.visibility = if (state == ShellState.RUNNING && wakeDetected) {
            View.VISIBLE
        } else {
            View.GONE
        }
        modelModeText.setText(modelRes)
        statusProgress.visibility = if (state == ShellState.LOADING) View.VISIBLE else View.GONE
        pausedHintText.visibility = if (state == ShellState.PAUSED) View.VISIBLE else View.GONE
        levelRow.visibility = if (state == ShellState.LOADING || state == ShellState.RUNNING || state == ShellState.PAUSED) {
            View.VISIBLE
        } else {
            View.GONE
        }

        val hasError = state == ShellState.ERROR && !errorMessage.isNullOrBlank()
        if (hasError) {
            errorText.text = errorMessage
            errorText.visibility = View.VISIBLE
            errorDetailsButton.visibility = View.VISIBLE
        } else {
            errorText.text = ""
            errorText.visibility = View.GONE
            errorDetailsButton.visibility = View.GONE
        }

        when (state) {
            ShellState.IDLE, ShellState.ERROR -> {
                primaryActionButton.isEnabled = true
                primaryActionButton.setText(if (state == ShellState.ERROR) R.string.primary_action_retry else R.string.primary_action_start)
                setPrimaryIcon(R.drawable.ic_play)
            }
            ShellState.LOADING -> {
                primaryActionButton.isEnabled = false
                primaryActionButton.setText(R.string.primary_action_loading)
                setPrimaryIcon(0)
            }
            ShellState.RUNNING, ShellState.PAUSED -> {
                primaryActionButton.isEnabled = true
                primaryActionButton.setText(R.string.primary_action_stop)
                setPrimaryIcon(R.drawable.ic_stop)
            }
        }
        updateQuickValues()
        updateIntegrationStatus()
        updateEnhanceWarning()
    }

    private fun setPrimaryIcon(iconRes: Int) {
        if (iconRes == 0) {
            primaryActionButton.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            return
        }
        primaryActionButton.setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
        primaryActionButton.compoundDrawablePadding = (8 * resources.displayMetrics.density).toInt()
        primaryActionButton.compoundDrawableTintList = ColorStateList.valueOf(getColor(R.color.on_surface))
    }

    private fun isActiveState(): Boolean =
        state == ShellState.LOADING || state == ShellState.RUNNING || state == ShellState.PAUSED

    private fun requestMicPermissionForStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ensureNotificationPermissionThenStart()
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
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_CODE_RECORD_AUDIO)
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
                    showLocalError(getString(R.string.mic_error_settings_unavailable))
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
                val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    ensureNotificationPermissionThenStart()
                } else {
                    showLocalError(getString(R.string.mic_permission_denied))
                }
            }
            REQUEST_CODE_NOTIFICATIONS -> {
                val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    startAssistantService()
                } else {
                    showLocalError(getString(R.string.notification_permission_denied))
                }
            }
        }
    }

    companion object {
        private const val ERROR_KEY = "shell_error"
        private const val PREFS_NAME = "audio_probe_prefs"
        private const val KEY_MIC_REQUESTED = "mic_permission_requested"
        private const val REQUEST_CODE_RECORD_AUDIO = 1001
        private const val REQUEST_CODE_NOTIFICATIONS = 1002
    }
}
