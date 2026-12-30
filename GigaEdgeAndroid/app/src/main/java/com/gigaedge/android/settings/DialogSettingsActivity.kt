package com.gigaedge.android.settings

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper

class DialogSettingsActivity : AssistantBoundActivity() {

    private lateinit var replyStyleGroup: RadioGroup
    private lateinit var styleShortRadio: android.widget.RadioButton
    private lateinit var styleNormalRadio: android.widget.RadioButton
    private lateinit var styleDetailedRadio: android.widget.RadioButton
    private lateinit var replyStyleActionStatusText: TextView
    private lateinit var continuationSwitch: Switch
    private lateinit var continuationWindowSpinner: Spinner
    private lateinit var continuationActionStatusText: TextView

    private var savedSettings = AssistantSettings()
    private var loadingStyle = false
    private var loadingContinuation = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dialog_settings)
        ScreenHeaderHelper.bind(this, R.string.settings_row_dialog)
        replyStyleGroup = findViewById(R.id.replyStyleGroup)
        styleShortRadio = findViewById(R.id.styleShortRadio)
        styleNormalRadio = findViewById(R.id.styleNormalRadio)
        styleDetailedRadio = findViewById(R.id.styleDetailedRadio)
        replyStyleActionStatusText = findViewById(R.id.replyStyleActionStatusText)
        continuationSwitch = findViewById(R.id.continuationSwitch)
        continuationWindowSpinner = findViewById(R.id.continuationWindowSpinner)
        continuationActionStatusText = findViewById(R.id.continuationActionStatusText)

        savedSettings = AssistantSettingsRepository.load(this)
        renderStyle()
        renderContinuation()

        replyStyleGroup.setOnCheckedChangeListener { _, checkedId ->
            if (!loadingStyle) saveReplyStyle(checkedId)
        }
        continuationSwitch.setOnCheckedChangeListener { _, checked ->
            if (!loadingContinuation) saveContinuation(checked, selectedWindow())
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
    }

    private fun renderStyle() {
        loadingStyle = true
        replyStyleGroup.check(
            when (savedSettings.replyStyle) {
                ReplyStyle.SHORT -> R.id.styleShortRadio
                ReplyStyle.NORMAL -> R.id.styleNormalRadio
                ReplyStyle.DETAILED -> R.id.styleDetailedRadio
            }
        )
        loadingStyle = false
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
                if (isAssistantActive) R.string.settings_style_saved_restart
                else R.string.settings_style_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "style save failed: ${error.javaClass.simpleName}")
            renderStyle()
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

    private fun selectedWindow(): Int {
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
                if (isAssistantActive) R.string.settings_continuation_saved_restart
                else R.string.settings_continuation_saved_offline
            )
        } catch (error: Exception) {
            Log.e(TAG, "continuation save failed: ${error.javaClass.simpleName}")
            renderContinuation()
            continuationActionStatusText.text = getString(
                R.string.settings_continuation_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    companion object {
        private const val TAG = "GigaEdgeSettings"
        private val WINDOW_SECONDS = listOf(5, 10, 20)
    }
}
