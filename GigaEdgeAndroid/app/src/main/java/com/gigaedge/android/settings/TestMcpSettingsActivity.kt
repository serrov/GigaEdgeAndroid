package com.gigaedge.android.settings

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import com.gigaedge.android.AssistantBoundActivity
import com.gigaedge.android.AssistantService
import com.gigaedge.android.HomeAssistantSettings
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper
import com.gigaedge.android.TestMcpSettings

class TestMcpSettingsActivity : AssistantBoundActivity() {

    private lateinit var testMcpSwitch: Switch
    private lateinit var testMcpUrlInput: EditText
    private lateinit var errorText: TextView
    private lateinit var statusText: TextView
    private lateinit var lockedText: TextView
    private lateinit var helpText: TextView
    private lateinit var helpChevron: ImageView

    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_test_mcp_settings)
        ScreenHeaderHelper.bind(this, R.string.settings_row_test_mcp)
        testMcpSwitch = findViewById(R.id.testMcpSwitch)
        testMcpUrlInput = findViewById(R.id.testMcpUrlInput)
        errorText = findViewById(R.id.testMcpErrorText)
        statusText = findViewById(R.id.testMcpStatusText)
        lockedText = findViewById(R.id.testMcpLockedText)
        helpText = findViewById(R.id.testMcpHelpText)
        helpChevron = findViewById(R.id.testMcpHelpChevron)

        renderFields()
        testMcpSwitch.setOnCheckedChangeListener { _, checked ->
            if (loading) return@setOnCheckedChangeListener
            if (checked && HomeAssistantSettings.isEnabled(this)) {
                // Home Assistant и тестовый MCP не могут быть включены одновременно.
                HomeAssistantSettings.disable(this)
            }
            TestMcpSettings.save(this, checked, testMcpUrlInput.text.toString())
            updateStatus()
        }
        testMcpUrlInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (loading) return
                val enabled = testMcpSwitch.isChecked
                if (enabled && HomeAssistantSettings.isEnabled(this@TestMcpSettingsActivity)) {
                    HomeAssistantSettings.disable(this@TestMcpSettingsActivity)
                }
                TestMcpSettings.save(this@TestMcpSettingsActivity, enabled, s?.toString().orEmpty())
                updateStatus()
            }
        })
        findViewById<View>(R.id.testMcpHelpToggle).setOnClickListener { toggleHelp() }
    }

    override fun onAssistantSnapshot(snapshot: AssistantService.Snapshot) {
        if (::testMcpSwitch.isInitialized) updateLockedState(isActive(snapshot))
    }

    private fun renderFields() {
        loading = true
        testMcpSwitch.isChecked = TestMcpSettings.isEnabled(this)
        val savedUrl = TestMcpSettings.url(this)
        testMcpUrlInput.setText(savedUrl.ifEmpty { TestMcpSettings.DEFAULT_URL })
        loading = false
        updateLockedState(isAssistantActive)
        updateStatus()
    }

    private fun updateLockedState(active: Boolean) {
        testMcpSwitch.isEnabled = !active
        testMcpUrlInput.isEnabled = !active
        lockedText.visibility = if (active) View.VISIBLE else View.GONE
    }

    private fun updateStatus() {
        val enabled = testMcpSwitch.isChecked
        val url = testMcpUrlInput.text.toString().trim()
        val valid = TestMcpSettings.isHttpUrl(url)
        val showError = !valid && (enabled || url.isNotEmpty())
        errorText.visibility = if (showError) View.VISIBLE else View.GONE
        when {
            !enabled -> {
                statusText.setText(R.string.test_mcp_status_off_short)
                statusText.setTextColor(getColor(R.color.on_surface_secondary))
            }
            !valid -> {
                statusText.setText(R.string.test_mcp_status_bad_url)
                statusText.setTextColor(getColor(R.color.status_error))
            }
            else -> {
                statusText.setText(R.string.test_mcp_status_enabled_short)
                statusText.setTextColor(getColor(R.color.on_surface))
            }
        }
    }

    private fun toggleHelp() {
        val show = helpText.visibility != View.VISIBLE
        helpText.visibility = if (show) View.VISIBLE else View.GONE
        helpChevron.rotation = if (show) 90f else 0f
    }

    private fun isActive(snapshot: AssistantService.Snapshot): Boolean =
        snapshot.phase == AssistantService.Phase.LOADING ||
            snapshot.phase == AssistantService.Phase.RUNNING ||
            snapshot.phase == AssistantService.Phase.PAUSED
}
