package com.gigaedge.android.settings

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.BottomNavHelper
import com.gigaedge.android.HomeAssistantSettings
import com.gigaedge.android.HomeAssistantSettingsActivity
import com.gigaedge.android.R
import com.gigaedge.android.SettingsRowHelper
import com.gigaedge.android.TestMcpSettings
import com.gigaedge.android.diagnostics.DiagnosticsActivity
import com.gigaedge.android.history.CommandHistoryActivity
import com.gigaedge.android.models.ModelsActivity

/** Хаб настроек: три группы коротких кликабельных строк-переходов. */
class SettingsActivity : AssistantBoundActivity() {

    private lateinit var behaviorGroup: LinearLayout
    private lateinit var connectionsGroup: LinearLayout
    private lateinit var systemGroup: LinearLayout
    private lateinit var resetButton: Button
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        behaviorGroup = findViewById(R.id.settingsBehaviorGroup)
        connectionsGroup = findViewById(R.id.settingsConnectionsGroup)
        systemGroup = findViewById(R.id.settingsSystemGroup)
        resetButton = findViewById(R.id.settingsResetButton)
        statusText = findViewById(R.id.settingsStatusText)
        resetButton.setOnClickListener { confirmResetSettings() }
        BottomNavHelper.bind(this, BottomNavHelper.Tab.SETTINGS)
    }

    override fun onResume() {
        super.onResume()
        if (::behaviorGroup.isInitialized) renderRows()
    }

    private fun renderRows() {
        val settings = AssistantSettingsRepository.load(this)
        behaviorGroup.removeAllViews()
        connectionsGroup.removeAllViews()
        systemGroup.removeAllViews()

        SettingsRowHelper.addRow(
            behaviorGroup,
            R.drawable.ic_bell,
            getString(R.string.settings_row_voice),
            getString(replyModeLabel(settings.replyOutputMode)),
        ) { startActivity(Intent(this, VoiceSettingsActivity::class.java)) }

        SettingsRowHelper.addRow(
            behaviorGroup,
            R.drawable.ic_volume,
            getString(R.string.settings_row_audio),
            getString(audioSummaryRes(settings)),
        ) { startActivity(Intent(this, AudioSettingsActivity::class.java)) }

        SettingsRowHelper.addRow(
            behaviorGroup,
            R.drawable.ic_waveform,
            getString(R.string.settings_row_wake),
            getString(R.string.summary_wake_format, wakePresetLabel(settings.wakeSensitivity)),
        ) { startActivity(Intent(this, WakeWordSettingsActivity::class.java)) }

        val continuation = if (settings.conversationContinuationEnabled) {
            getString(R.string.summary_continuation_on, settings.conversationWindowSeconds)
        } else {
            getString(R.string.summary_continuation_off)
        }
        SettingsRowHelper.addRow(
            behaviorGroup,
            R.drawable.ic_chat,
            getString(R.string.settings_row_dialog),
            getString(
                R.string.summary_dialog_format,
                getString(styleLabel(settings.replyStyle)),
                continuation,
            ),
        ) { startActivity(Intent(this, DialogSettingsActivity::class.java)) }

        SettingsRowHelper.addRow(
            behaviorGroup,
            R.drawable.ic_home,
            getString(R.string.settings_row_room),
            settings.roomName?.takeIf { it.isNotBlank() } ?: getString(R.string.quick_room_none),
        ) { startActivity(Intent(this, RoomSettingsActivity::class.java)) }

        val haSummary = when {
            !HomeAssistantSettings.isEnabled(this) -> getString(R.string.summary_off)
            !HomeAssistantSettings.hasToken(this) -> getString(R.string.summary_ha_no_token)
            !HomeAssistantSettings.isHttpUrl(HomeAssistantSettings.displayUrl(this)) ->
                getString(R.string.summary_invalid_url)
            else -> getString(R.string.summary_on)
        }
        SettingsRowHelper.addRow(
            connectionsGroup,
            R.drawable.ic_hub,
            getString(R.string.settings_row_ha),
            haSummary,
        ) { startActivity(Intent(this, HomeAssistantSettingsActivity::class.java)) }

        val testMcpSummary = when {
            !TestMcpSettings.isEnabled(this) -> getString(R.string.summary_off)
            !TestMcpSettings.isHttpUrl(TestMcpSettings.url(this)) ->
                getString(R.string.summary_invalid_url)
            else -> getString(R.string.summary_on)
        }
        SettingsRowHelper.addRow(
            connectionsGroup,
            R.drawable.ic_flask,
            getString(R.string.settings_row_test_mcp),
            testMcpSummary,
        ) { startActivity(Intent(this, TestMcpSettingsActivity::class.java)) }

        SettingsRowHelper.addRow(
            systemGroup,
            R.drawable.ic_memory,
            getString(R.string.settings_row_models),
            getString(R.string.summary_models),
        ) { startActivity(Intent(this, ModelsActivity::class.java)) }

        SettingsRowHelper.addRow(
            systemGroup,
            R.drawable.ic_activity,
            getString(R.string.settings_row_diagnostics),
            getString(R.string.summary_diagnostics),
        ) { startActivity(Intent(this, DiagnosticsActivity::class.java)) }

        val historySummary = if (settings.commandHistoryEnabled) {
            getString(R.string.summary_history_on, settings.commandHistoryRetentionDays)
        } else {
            getString(R.string.summary_history_off)
        }
        SettingsRowHelper.addRow(
            systemGroup,
            R.drawable.ic_history,
            getString(R.string.settings_row_history),
            historySummary,
        ) { startActivity(Intent(this, CommandHistoryActivity::class.java)) }

        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        SettingsRowHelper.addRow(
            systemGroup,
            R.drawable.ic_info,
            getString(R.string.settings_row_about),
            getString(R.string.summary_about_format, versionName),
        ) { startActivity(Intent(this, AboutActivity::class.java)) }
    }

    private fun replyModeLabel(mode: ReplyOutputMode): Int = when (mode) {
        ReplyOutputMode.VOICE -> R.string.reply_mode_voice_short
        ReplyOutputMode.BEEP -> R.string.reply_mode_beep_short
        ReplyOutputMode.SILENT -> R.string.reply_mode_silent_short
    }

    private fun audioSummaryRes(settings: AssistantSettings): Int = when {
        settings.noiseSuppressionEnabled && settings.volumeNormalizationEnabled -> R.string.summary_audio_both
        settings.noiseSuppressionEnabled -> R.string.summary_audio_noise
        settings.volumeNormalizationEnabled -> R.string.summary_audio_norm
        else -> R.string.summary_audio_off
    }

    private fun wakePresetLabel(preset: WakeSensitivityPreset): String = getString(
        when (preset) {
            WakeSensitivityPreset.LOW -> R.string.preset_low_short
            WakeSensitivityPreset.NORMAL -> R.string.preset_normal_short
            WakeSensitivityPreset.HIGH -> R.string.preset_high_short
        }
    )

    private fun styleLabel(style: ReplyStyle): Int = when (style) {
        ReplyStyle.SHORT -> R.string.settings_style_short
        ReplyStyle.NORMAL -> R.string.settings_style_normal
        ReplyStyle.DETAILED -> R.string.settings_style_detailed
    }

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
            assistantService?.applyNoiseSuppressionSetting(false)
            assistantService?.applyVolumeNormalizationSetting(false)
            renderRows()
            statusText.text = getString(
                if (isAssistantActive) R.string.settings_reset_done_active
                else R.string.settings_reset_done_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "settings reset failed: ${error.javaClass.simpleName}")
            statusText.text = getString(
                R.string.settings_reset_error,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    companion object {
        private const val TAG = "GigaEdgeSettings"
    }
}
