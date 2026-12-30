package com.gigaedge.android.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import com.gigaedge.android.AssistantService
import com.gigaedge.android.R
import com.gigaedge.android.enhance.EnhanceModelInfo
import com.gigaedge.android.enhance.EnhanceModelStatus
import com.gigaedge.android.enhance.EnhanceState
import com.gigaedge.android.enhance.EnhanceTexts
import com.gigaedge.android.history.CommandHistoryActivity
import com.gigaedge.android.history.CommandHistoryRepository
import com.gigaedge.android.homeassistant.RoomArea
import com.gigaedge.android.homeassistant.RoomCatalog
import com.gigaedge.android.wake.WakeDiagnostics
import com.gigaedge.android.wake.WakeSensitivityThresholds
import java.util.Locale

/**
 * Настройки ассистента (0.7.0). В Этапе 1 содержит выбор комнаты телефона;
 * последующие этапы добавляют сюда разделы ответов, Wake Word, аудио, истории и диагностики.
 */
class SettingsActivity : Activity(), AssistantService.UiListener {

    private data class RoomOption(val area: RoomArea?, val label: String)

    private lateinit var roomStatusText: TextView
    private lateinit var roomSavedText: TextView
    private lateinit var roomWarningText: TextView
    private lateinit var roomSpinner: Spinner
    private lateinit var roomRefreshButton: Button
    private lateinit var roomSaveButton: Button
    private lateinit var roomActionStatusText: TextView
    private lateinit var replyModeGroup: RadioGroup
    private lateinit var replyVoiceRadio: RadioButton
    private lateinit var replyBeepRadio: RadioButton
    private lateinit var replySilentRadio: RadioButton
    private lateinit var replyStyleGroup: RadioGroup
    private lateinit var styleShortRadio: RadioButton
    private lateinit var styleNormalRadio: RadioButton
    private lateinit var styleDetailedRadio: RadioButton
    private lateinit var replyStyleActionStatusText: TextView
    private lateinit var replyActionStatusText: TextView
    private lateinit var continuationSwitch: CheckBox
    private lateinit var continuationWindowSpinner: Spinner
    private lateinit var continuationActionStatusText: TextView
    private lateinit var wakeSensitivityGroup: RadioGroup
    private lateinit var wakeLowRadio: RadioButton
    private lateinit var wakeNormalRadio: RadioButton
    private lateinit var wakeHighRadio: RadioButton
    private lateinit var wakeThresholdText: TextView
    private lateinit var wakeSensitivityActionStatusText: TextView
    private lateinit var wakeDiagnosticsSwitch: CheckBox
    private lateinit var wakeDiagnosticsText: TextView
    private lateinit var historySwitch: CheckBox
    private lateinit var historyRetentionSpinner: Spinner
    private lateinit var historyOpenButton: Button
    private lateinit var historyActionStatusText: TextView
    private lateinit var noiseSuppressionSwitch: CheckBox
    private lateinit var volumeNormalizationSwitch: CheckBox
    private lateinit var enhanceModelStatusText: TextView
    private lateinit var enhanceTelemetryText: TextView
    private lateinit var enhanceWarningText: TextView
    private lateinit var enhanceActionStatusText: TextView
    private lateinit var resetButton: Button
    private lateinit var backButton: Button

    private var assistantService: AssistantService? = null
    private var serviceBound = false
    private var lastPhase: AssistantService.Phase? = null
    private var loadingReplyMode = false
    private var loadingReplyStyle = false
    private var loadingContinuation = false
    private var loadingWakeSensitivity = false
    private var loadingHistory = false
    private var loadingAudio = false
    private val historyRepository by lazy { CommandHistoryRepository.getInstance(applicationContext) }

    private val audioStatusHandler = Handler(Looper.getMainLooper())
    private val audioStatusTick = object : Runnable {
        override fun run() {
            updateEnhanceUi()
            audioStatusHandler.postDelayed(this, AUDIO_STATUS_INTERVAL_MS)
        }
    }

    private val diagnosticsHandler = Handler(Looper.getMainLooper())
    private val diagnosticsTick = object : Runnable {
        override fun run() {
            updateWakeDiagnostics()
            if (wakeDiagnosticsSwitch.isChecked) {
                diagnosticsHandler.postDelayed(this, WAKE_DIAGNOSTICS_INTERVAL_MS)
            }
        }
    }

    private var savedSettings: AssistantSettings = AssistantSettings()
    private var roomOptions: List<RoomOption> = emptyList()
    private var catalogAvailable = false
    private var catalogAreas: List<RoomArea> = emptyList()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AssistantService.LocalBinder ?: return
            val assistant = binder.getService()
            assistantService = assistant
            serviceBound = true
            assistant.addListener(this@SettingsActivity)
            onSnapshot(assistant.currentSnapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            assistantService?.removeListener(this@SettingsActivity)
            assistantService = null
            serviceBound = false
            lastPhase = null
            refreshRoomCatalog()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        roomStatusText = findViewById(R.id.roomStatusText)
        roomSavedText = findViewById(R.id.roomSavedText)
        roomWarningText = findViewById(R.id.roomWarningText)
        roomSpinner = findViewById(R.id.roomSpinner)
        roomRefreshButton = findViewById(R.id.roomRefreshButton)
        roomSaveButton = findViewById(R.id.roomSaveButton)
        roomActionStatusText = findViewById(R.id.roomActionStatusText)
        replyModeGroup = findViewById(R.id.replyModeGroup)
        replyVoiceRadio = findViewById(R.id.replyVoiceRadio)
        replyBeepRadio = findViewById(R.id.replyBeepRadio)
        replySilentRadio = findViewById(R.id.replySilentRadio)
        replyStyleGroup = findViewById(R.id.replyStyleGroup)
        styleShortRadio = findViewById(R.id.styleShortRadio)
        styleNormalRadio = findViewById(R.id.styleNormalRadio)
        styleDetailedRadio = findViewById(R.id.styleDetailedRadio)
        replyStyleActionStatusText = findViewById(R.id.replyStyleActionStatusText)
        replyActionStatusText = findViewById(R.id.replyActionStatusText)
        continuationSwitch = findViewById(R.id.continuationSwitch)
        continuationWindowSpinner = findViewById(R.id.continuationWindowSpinner)
        continuationActionStatusText = findViewById(R.id.continuationActionStatusText)
        wakeSensitivityGroup = findViewById(R.id.wakeSensitivityGroup)
        wakeLowRadio = findViewById(R.id.wakeLowRadio)
        wakeNormalRadio = findViewById(R.id.wakeNormalRadio)
        wakeHighRadio = findViewById(R.id.wakeHighRadio)
        wakeThresholdText = findViewById(R.id.wakeThresholdText)
        wakeSensitivityActionStatusText = findViewById(R.id.wakeSensitivityActionStatusText)
        wakeDiagnosticsSwitch = findViewById(R.id.wakeDiagnosticsSwitch)
        wakeDiagnosticsText = findViewById(R.id.wakeDiagnosticsText)
        historySwitch = findViewById(R.id.historySwitch)
        historyRetentionSpinner = findViewById(R.id.historyRetentionSpinner)
        historyOpenButton = findViewById(R.id.historyOpenButton)
        historyActionStatusText = findViewById(R.id.historyActionStatusText)
        noiseSuppressionSwitch = findViewById(R.id.noiseSuppressionSwitch)
        volumeNormalizationSwitch = findViewById(R.id.volumeNormalizationSwitch)
        enhanceModelStatusText = findViewById(R.id.enhanceModelStatusText)
        enhanceTelemetryText = findViewById(R.id.enhanceTelemetryText)
        enhanceWarningText = findViewById(R.id.enhanceWarningText)
        enhanceActionStatusText = findViewById(R.id.enhanceActionStatusText)
        resetButton = findViewById(R.id.settingsResetButton)
        backButton = findViewById(R.id.settingsBackButton)

        savedSettings = AssistantSettingsRepository.load(this)
        refreshRoomCatalog()
        renderReplyMode()
        renderReplyStyle()
        renderContinuation()
        renderWakeSensitivity()
        renderHistory()
        renderAudio()
        wakeDiagnosticsSwitch.isChecked = savedInstanceState?.getBoolean(KEY_WAKE_DIAGNOSTICS, false) == true
        updateWakeDiagnostics()
        replyModeGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!loadingReplyMode) saveReplyMode(checkedId)
        }
        replyStyleGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!loadingReplyStyle) saveReplyStyle(checkedId)
        }
        continuationSwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingContinuation) saveContinuation(checked, selectedContinuationWindow())
        }
        continuationWindowSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val window = WINDOW_SECONDS[position.coerceIn(0, WINDOW_SECONDS.lastIndex)]
                if (!loadingContinuation &&
                    (window != savedSettings.conversationWindowSeconds ||
                        continuationSwitch.isChecked != savedSettings.conversationContinuationEnabled)
                ) {
                    saveContinuation(continuationSwitch.isChecked, window)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        wakeSensitivityGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!loadingWakeSensitivity) saveWakeSensitivity(checkedId)
        }
        wakeDiagnosticsSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked) startWakeDiagnostics() else stopWakeDiagnostics()
            updateWakeDiagnostics()
        }
        historySwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingHistory) onHistorySwitchChanged(checked)
        }
        historyRetentionSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (loadingHistory) return
                val days = RETENTION_DAYS.getOrElse(position) { 7 }
                if (days != savedSettings.commandHistoryRetentionDays) saveHistoryRetention(days)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        historyOpenButton.setOnClickListener {
            startActivity(Intent(this, CommandHistoryActivity::class.java))
        }
        noiseSuppressionSwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingAudio) saveNoiseSuppression(checked)
        }
        volumeNormalizationSwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingAudio) saveVolumeNormalization(checked)
        }

        roomRefreshButton.setOnClickListener { refreshRoomCatalog() }
        roomSaveButton.setOnClickListener { saveRoomSelection() }
        resetButton.setOnClickListener { confirmResetSettings() }
        backButton.setOnClickListener { finish() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_WAKE_DIAGNOSTICS, wakeDiagnosticsSwitch.isChecked)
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
                Log.w(TAG, "bindService failed: ${error.javaClass.simpleName}")
            }
        }
        if (wakeDiagnosticsSwitch.isChecked) startWakeDiagnostics()
        audioStatusHandler.removeCallbacks(audioStatusTick)
        audioStatusHandler.post(audioStatusTick)
    }

    override fun onStop() {
        stopWakeDiagnostics()
        audioStatusHandler.removeCallbacks(audioStatusTick)
        if (serviceBound) {
            assistantService?.removeListener(this)
            try {
                unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            serviceBound = false
            assistantService = null
        }
        super.onStop()
    }

    override fun onSnapshot(snapshot: AssistantService.Snapshot) {
        if (snapshot.phase != lastPhase) {
            lastPhase = snapshot.phase
            refreshRoomCatalog()
            if (wakeDiagnosticsSwitch.isChecked) updateWakeDiagnostics()
        }
        if (::enhanceTelemetryText.isInitialized) updateEnhanceUi()
    }

    private fun refreshRoomCatalog() {
        val info = RoomCatalog.parseInfo(assistantService?.integrationInfo().orEmpty())
        val mcpActive = info != null &&
            (info.mode == "test_mcp" || info.mode == "ha") &&
            info.connected
        catalogAvailable = mcpActive
        catalogAreas = if (mcpActive) info?.areas.orEmpty() else emptyList()
        renderRoomSection()
    }

    private fun renderRoomSection() {
        val savedName = savedSettings.roomName?.trim().orEmpty()
        val savedArea = savedName.takeIf { it.isNotEmpty() }?.let {
            RoomArea(
                id = savedSettings.roomId?.trim()?.takeIf { id -> id.isNotEmpty() }
                    ?: RoomCatalog.normalizeId(it),
                name = it,
                stableId = false,
            )
        }

        val options = mutableListOf<RoomOption>()
        options += RoomOption(null, getString(R.string.settings_room_none))
        var savedMissing = false
        if (catalogAvailable) {
            for (area in catalogAreas) {
                options += RoomOption(area, area.name)
            }
            savedMissing = savedArea != null && catalogAreas.none { sameArea(it, savedArea) }
            if (savedMissing && savedArea != null) {
                options += RoomOption(
                    savedArea,
                    getString(R.string.settings_room_saved_missing_option, savedArea.name)
                )
            }
            roomStatusText.text = if (catalogAreas.isEmpty()) {
                getString(R.string.settings_room_status_empty_catalog)
            } else {
                getString(R.string.settings_room_status_catalog, catalogAreas.size)
            }
        } else {
            if (savedArea != null) {
                options += RoomOption(savedArea, savedArea.name)
            }
            roomStatusText.text = if (savedArea != null) {
                getString(R.string.settings_room_status_no_mcp)
            } else {
                getString(R.string.settings_room_status_no_saved)
            }
        }

        roomSavedText.text = if (savedName.isNotEmpty()) {
            getString(R.string.settings_room_saved_name, savedName)
        } else {
            ""
        }
        if (savedMissing && savedArea != null) {
            roomWarningText.text = getString(R.string.settings_room_warning_missing, savedArea.name)
            roomWarningText.visibility = View.VISIBLE
        } else {
            roomWarningText.text = ""
            roomWarningText.visibility = View.GONE
        }

        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            options.map { it.label }
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        roomSpinner.adapter = adapter
        roomOptions = options
        val selectedIndex = when {
            savedArea == null -> 0
            else -> options.indexOfFirst { option ->
                option.area != null && sameArea(option.area, savedArea)
            }.takeIf { it >= 0 } ?: 0
        }
        roomSpinner.setSelection(selectedIndex, false)
    }

    private fun saveRoomSelection() {
        val position = roomSpinner.selectedItemPosition
        val selected = roomOptions.getOrNull(position)?.area
        val updated = savedSettings.copy(
            roomId = selected?.id,
            roomName = selected?.name,
        )
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            roomSavedText.text = if (selected != null) {
                getString(R.string.settings_room_saved_name, selected.name)
            } else {
                ""
            }
            roomActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_room_saved_restart
                else R.string.settings_room_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "room setting save failed: ${error.javaClass.simpleName}")
            roomActionStatusText.text = getString(
                R.string.settings_room_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun renderReplyMode() {
        loadingReplyMode = true
        replyModeGroup.check(
            when (savedSettings.replyOutputMode) {
                ReplyOutputMode.VOICE -> R.id.replyVoiceRadio
                ReplyOutputMode.BEEP -> R.id.replyBeepRadio
                ReplyOutputMode.SILENT -> R.id.replySilentRadio
            }
        )
        loadingReplyMode = false
    }

    private fun saveReplyMode(checkedId: Int) {
        val mode = when (checkedId) {
            R.id.replyVoiceRadio -> ReplyOutputMode.VOICE
            R.id.replyBeepRadio -> ReplyOutputMode.BEEP
            R.id.replySilentRadio -> ReplyOutputMode.SILENT
            else -> return
        }
        val updated = savedSettings.copy(replyOutputMode = mode)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            replyActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_reply_saved_restart
                else R.string.settings_reply_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "reply mode save failed: ${error.javaClass.simpleName}")
            replyActionStatusText.text = getString(
                R.string.settings_reply_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun renderReplyStyle() {
        loadingReplyStyle = true
        replyStyleGroup.check(
            when (savedSettings.replyStyle) {
                ReplyStyle.SHORT -> R.id.styleShortRadio
                ReplyStyle.NORMAL -> R.id.styleNormalRadio
                ReplyStyle.DETAILED -> R.id.styleDetailedRadio
            }
        )
        loadingReplyStyle = false
    }

    private fun saveReplyStyle(checkedId: Int) {
        val style = when (checkedId) {
            R.id.styleShortRadio -> ReplyStyle.SHORT
            R.id.styleNormalRadio -> ReplyStyle.NORMAL
            R.id.styleDetailedRadio -> ReplyStyle.DETAILED
            else -> return
        }
        val updated = savedSettings.copy(replyStyle = style)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            replyStyleActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_style_saved_restart
                else R.string.settings_style_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "reply style save failed: ${error.javaClass.simpleName}")
            replyStyleActionStatusText.text = getString(
                R.string.settings_style_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun renderContinuation() {
        loadingContinuation = true
        continuationSwitch.isChecked = savedSettings.conversationContinuationEnabled
        val labels = WINDOW_SECONDS.map { seconds ->
            when (seconds) {
                5 -> getString(R.string.settings_continuation_window_5)
                10 -> getString(R.string.settings_continuation_window_10)
                else -> getString(R.string.settings_continuation_window_20)
            }
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        continuationWindowSpinner.adapter = adapter
        val index = WINDOW_SECONDS.indexOf(savedSettings.conversationWindowSeconds)
            .takeIf { it >= 0 } ?: WINDOW_SECONDS.indexOf(10)
        continuationWindowSpinner.setSelection(index, false)
        continuationWindowSpinner.isEnabled = savedSettings.conversationContinuationEnabled
        loadingContinuation = false
    }

    private fun selectedContinuationWindow(): Int {
        val position = continuationWindowSpinner.selectedItemPosition
        return WINDOW_SECONDS.getOrElse(position) { 10 }
    }

    private fun saveContinuation(enabled: Boolean, windowSeconds: Int) {
        val normalizedWindow = if (windowSeconds in WINDOW_SECONDS) windowSeconds else 10
        val updated = savedSettings.copy(
            conversationContinuationEnabled = enabled,
            conversationWindowSeconds = normalizedWindow,
        )
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            continuationWindowSpinner.isEnabled = enabled
            continuationActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_continuation_saved_restart
                else R.string.settings_continuation_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "continuation setting save failed: ${error.javaClass.simpleName}")
            continuationActionStatusText.text = getString(
                R.string.settings_continuation_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun renderWakeSensitivity() {
        loadingWakeSensitivity = true
        wakeSensitivityGroup.check(
            when (savedSettings.wakeSensitivity) {
                WakeSensitivityPreset.LOW -> R.id.wakeLowRadio
                WakeSensitivityPreset.NORMAL -> R.id.wakeNormalRadio
                WakeSensitivityPreset.HIGH -> R.id.wakeHighRadio
            }
        )
        loadingWakeSensitivity = false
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
        val updated = savedSettings.copy(
            wakeSensitivity = preset,
            wakeThresholdOverride = null,
        )
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            renderWakeSensitivity()
            wakeSensitivityActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_wake_saved_restart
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

    private fun startWakeDiagnostics() {
        diagnosticsHandler.removeCallbacks(diagnosticsTick)
        diagnosticsHandler.post(diagnosticsTick)
    }

    private fun stopWakeDiagnostics() {
        diagnosticsHandler.removeCallbacks(diagnosticsTick)
    }

    private fun updateWakeDiagnostics() {
        if (!::wakeDiagnosticsText.isInitialized) return
        if (!wakeDiagnosticsSwitch.isChecked) {
            setWakeDiagnosticsText(getString(R.string.settings_wake_diag_idle))
            return
        }
        val threshold = formatThreshold(WakeSensitivityThresholds.effectiveThreshold(savedSettings))
        val phase = assistantService?.currentSnapshot()?.phase
        if (phase != AssistantService.Phase.RUNNING) {
            setWakeDiagnosticsText(getString(R.string.settings_wake_diag_engine_off))
            return
        }
        val diagnostics = WakeDiagnostics.parse(assistantService?.wakeDiagnostics().orEmpty())
        if (diagnostics == null || !diagnostics.available) {
            setWakeDiagnosticsText(getString(R.string.settings_wake_diag_unsupported))
            return
        }
        if (!diagnostics.hasValue) {
            setWakeDiagnosticsText(getString(R.string.settings_wake_diag_waiting, threshold))
            return
        }
        val score = String.format(Locale.US, "%.3f", diagnostics.score ?: 0f)
        val ageSeconds = (diagnostics.ageMs ?: 0L) / 1000L
        setWakeDiagnosticsText(
            getString(
                R.string.settings_wake_diag_event,
                diagnostics.event ?: "UNKNOWN",
                score,
                ageSeconds,
                threshold
            )
        )
    }

    private fun setWakeDiagnosticsText(text: String) {
        if (wakeDiagnosticsText.text.toString() != text) {
            wakeDiagnosticsText.text = text
        }
    }

    private fun formatThreshold(value: Float): String = String.format(Locale.US, "%.3f", value)

    private fun confirmResetSettings() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_reset_title)
            .setMessage(R.string.settings_reset_message)
            .setPositiveButton(R.string.settings_reset_confirm) { _, _ -> resetAllSettings() }
            .setNegativeButton(R.string.settings_reset_cancel, null)
            .show()
    }

    private fun resetAllSettings() {
        try {
            AssistantSettingsRepository.reset(this)
            savedSettings = AssistantSettingsRepository.load(this)
            assistantService?.applyNoiseSuppressionSetting(false)
            assistantService?.applyVolumeNormalizationSetting(false)
            refreshRoomCatalog()
            renderReplyMode()
            renderReplyStyle()
            renderContinuation()
            renderWakeSensitivity()
            renderHistory()
            renderAudio()
            enhanceActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_reset_done_active
                else R.string.settings_reset_done_offline
            )
            updateWakeDiagnostics()
        } catch (error: Exception) {
            Log.e(TAG, "settings reset failed: ${error.javaClass.simpleName}")
            enhanceActionStatusText.text = getString(
                R.string.settings_reset_error,
                error.message ?: error.javaClass.simpleName
            )
        }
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
            enhanceActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_audio_saved_active
                else R.string.settings_audio_saved_offline
            )
            val service = assistantService
            if (service != null) {
                updateEnhanceUi()
            } else {
                renderAudio()
            }
        } catch (error: Exception) {
            Log.e(TAG, "noise suppression save failed: ${error.javaClass.simpleName}")
            renderAudio()
            enhanceActionStatusText.text = getString(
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
            enhanceActionStatusText.text = getString(
                if (isEngineActive()) R.string.settings_audio_saved_active
                else R.string.settings_audio_saved_offline
            )
            val service = assistantService
            if (service != null) {
                updateEnhanceUi()
            } else {
                renderAudio()
            }
        } catch (error: Exception) {
            Log.e(TAG, "volume normalization save failed: ${error.javaClass.simpleName}")
            renderAudio()
            enhanceActionStatusText.text = getString(
                R.string.settings_audio_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun updateEnhanceUi() {
        if (!::enhanceModelStatusText.isInitialized) return
        val state = assistantService?.currentEnhanceState() ?: EnhanceState(
            requestedNoiseSuppression = savedSettings.noiseSuppressionEnabled,
            requestedNormalization = savedSettings.volumeNormalizationEnabled,
            modelStatus = EnhanceModelInfo.detect(this),
        )
        val modelText = when (state.modelStatus) {
            EnhanceModelStatus.INSTALLED -> getString(
                R.string.settings_audio_model_installed,
                EnhanceModelInfo.sizeLabel(),
            )
            EnhanceModelStatus.MISSING -> getString(R.string.settings_audio_model_missing)
            EnhanceModelStatus.ERROR -> getString(R.string.settings_audio_model_error)
        }
        if (enhanceModelStatusText.text.toString() != modelText) {
            enhanceModelStatusText.text = modelText
        }

        val telemetryText = when {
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
        if (enhanceTelemetryText.text.toString() != telemetryText) {
            enhanceTelemetryText.text = telemetryText
        }

        if (state.fallbackActive) {
            enhanceWarningText.text = EnhanceTexts.warning(this, state)
            enhanceWarningText.visibility = View.VISIBLE
        } else {
            enhanceWarningText.text = ""
            enhanceWarningText.visibility = View.GONE
        }
    }

    private fun renderHistory() {
        loadingHistory = true
        historySwitch.isChecked = savedSettings.commandHistoryEnabled
        val labels = RETENTION_DAYS.map { retentionLabel(it) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        historyRetentionSpinner.adapter = adapter
        val index = RETENTION_DAYS.indexOf(savedSettings.commandHistoryRetentionDays)
            .takeIf { it >= 0 } ?: RETENTION_DAYS.indexOf(7)
        historyRetentionSpinner.setSelection(index, false)
        loadingHistory = false
    }

    private fun retentionLabel(days: Int): String = getString(
        when (days) {
            1 -> R.string.settings_history_retention_1
            30 -> R.string.settings_history_retention_30
            else -> R.string.settings_history_retention_7
        }
    )

    private fun selectedHistoryRetentionDays(): Int {
        val position = historyRetentionSpinner.selectedItemPosition
        return RETENTION_DAYS.getOrElse(position) { 7 }
    }

    private fun onHistorySwitchChanged(checked: Boolean) {
        if (checked && !savedSettings.commandHistoryEnabled) {
            val days = selectedHistoryRetentionDays()
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_history_enable_title)
                .setMessage(getString(R.string.settings_history_enable_message, days))
                .setPositiveButton(R.string.settings_history_enable_confirm) { _, _ -> saveHistoryEnabled(true) }
                .setNegativeButton(R.string.settings_history_cancel) { _, _ -> renderHistory() }
                .setOnCancelListener { renderHistory() }
                .show()
            return
        }
        if (!checked && savedSettings.commandHistoryEnabled) {
            saveHistoryEnabled(false)
        } else {
            renderHistory()
        }
    }

    private fun saveHistoryEnabled(enabled: Boolean) {
        val updated = savedSettings.copy(commandHistoryEnabled = enabled)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            renderHistory()
            historyActionStatusText.text = getString(
                if (enabled) R.string.settings_history_saved_on else R.string.settings_history_saved_off
            )
            if (enabled) {
                historyRepository.enforceRetentionAsync(updated.commandHistoryRetentionDays)
            }
        } catch (error: Exception) {
            Log.e(TAG, "history setting save failed: ${error.javaClass.simpleName}")
            renderHistory()
            historyActionStatusText.text = getString(
                R.string.settings_history_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun saveHistoryRetention(days: Int) {
        val normalized = if (days in RETENTION_DAYS) days else 7
        val updated = savedSettings.copy(commandHistoryRetentionDays = normalized)
        try {
            AssistantSettingsRepository.save(this, updated)
            savedSettings = updated
            renderHistory()
            historyActionStatusText.text = getString(
                R.string.settings_history_retention_saved,
                retentionLabel(normalized)
            )
            if (updated.commandHistoryEnabled) {
                historyRepository.enforceRetentionAsync(normalized)
            }
        } catch (error: Exception) {
            Log.e(TAG, "history retention save failed: ${error.javaClass.simpleName}")
            renderHistory()
            historyActionStatusText.text = getString(
                R.string.settings_history_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun isEngineActive(): Boolean {
        val phase = assistantService?.currentSnapshot()?.phase
        return phase == AssistantService.Phase.LOADING ||
            phase == AssistantService.Phase.RUNNING ||
            phase == AssistantService.Phase.PAUSED
    }

    private fun sameArea(left: RoomArea, right: RoomArea): Boolean =
        left.id == right.id || left.name == right.name

    companion object {
        private const val TAG = "GigaEdgeSettings"
        private const val KEY_WAKE_DIAGNOSTICS = "wake_diagnostics_visible"
        private const val WAKE_DIAGNOSTICS_INTERVAL_MS = 500L
        private const val AUDIO_STATUS_INTERVAL_MS = 1_000L
        private val WINDOW_SECONDS = listOf(5, 10, 20)
        private val RETENTION_DAYS = listOf(1, 7, 30)
    }
}
