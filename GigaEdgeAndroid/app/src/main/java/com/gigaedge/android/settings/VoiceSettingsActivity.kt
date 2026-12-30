package com.gigaedge.android.settings

import android.os.Bundle
import android.util.Log
import android.widget.RadioGroup
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper

class VoiceSettingsActivity : AssistantBoundActivity() {

    private lateinit var replyModeGroup: RadioGroup
    private lateinit var replyActionStatusText: TextView
    private lateinit var replyVoiceRadio: android.widget.RadioButton
    private lateinit var replyBeepRadio: android.widget.RadioButton
    private lateinit var replySilentRadio: android.widget.RadioButton
    private var savedSettings = AssistantSettings()
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_voice_settings)
        ScreenHeaderHelper.bind(this, R.string.settings_row_voice)
        replyModeGroup = findViewById(R.id.replyModeGroup)
        replyVoiceRadio = findViewById(R.id.replyVoiceRadio)
        replyBeepRadio = findViewById(R.id.replyBeepRadio)
        replySilentRadio = findViewById(R.id.replySilentRadio)
        replyActionStatusText = findViewById(R.id.replyActionStatusText)
        savedSettings = AssistantSettingsRepository.load(this)
        renderReplyMode()
        replyModeGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!loading) saveReplyMode(checkedId)
        }
    }

    private fun renderReplyMode() {
        loading = true
        replyModeGroup.check(
            when (savedSettings.replyOutputMode) {
                ReplyOutputMode.VOICE -> R.id.replyVoiceRadio
                ReplyOutputMode.BEEP -> R.id.replyBeepRadio
                ReplyOutputMode.SILENT -> R.id.replySilentRadio
            }
        )
        loading = false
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
                if (isAssistantActive) R.string.settings_reply_saved_restart
                else R.string.settings_reply_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "reply mode save failed: ${error.javaClass.simpleName}")
            renderReplyMode()
            replyActionStatusText.text = getString(
                R.string.settings_reply_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    companion object {
        private const val TAG = "GigaEdgeSettings"
    }
}
