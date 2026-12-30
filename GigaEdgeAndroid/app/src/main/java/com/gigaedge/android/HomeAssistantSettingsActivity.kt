package com.gigaedge.android

import android.app.Activity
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
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Этап 10: отдельный экран настроек и Connect/Disconnect для настоящего Home Assistant MCP.
 *
 * Здесь пользователь вводит MCP URL и Long-Lived Access Token, явно включает
 * «Connect to Home Assistant» и может отключить интеграцию (с удалением токена).
 * Токен шифруется ключом Android Keystore ([HomeAssistantSettings]) и никогда не
 * пишется в лог, не выводится обратно в поле и не попадает в Intent/снимки состояния.
 * Экран показывает живое состояние подключения, каталог tools и сущности из
 * context-snapshot, которые вернул Home Assistant.
 */
class HomeAssistantSettingsActivity : Activity(), AssistantService.UiListener {

    private lateinit var haConnectSwitch: Switch
    private lateinit var haUrlInput: EditText
    private lateinit var haTokenInput: EditText
    private lateinit var haTokenStateText: TextView
    private lateinit var haStatusIcon: ImageView
    private lateinit var haTestButton: Button
    private lateinit var haSaveButton: Button
    private lateinit var haDisconnectButton: Button
    private lateinit var haActionStatusText: TextView
    private lateinit var haConnectionText: TextView
    private lateinit var haToolsToggle: View
    private lateinit var haToolsChevron: ImageView
    private lateinit var haToolsContainer: View
    private lateinit var haToolsTitleText: TextView
    private lateinit var haToolsText: TextView
    private lateinit var haEntitiesText: TextView
    private var toolsExpanded = false

    private var assistantService: AssistantService? = null
    private var serviceBound = false
    private var connectionTestRunning = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshConnectionState()
            mainHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AssistantService.LocalBinder ?: return
            val assistant = binder.getService()
            assistantService = assistant
            serviceBound = true
            assistant.addListener(this@HomeAssistantSettingsActivity)
            applySnapshot(assistant.currentSnapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            assistantService?.removeListener(this@HomeAssistantSettingsActivity)
            assistantService = null
            serviceBound = false
            refreshConnectionState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Токен не должен попадать в скриншоты и недавние приложения.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_ha_settings)
        ScreenHeaderHelper.bind(this, R.string.ha_title)

        haConnectSwitch = findViewById(R.id.haConnectSwitch)
        haUrlInput = findViewById(R.id.haUrlInput)
        haTokenInput = findViewById(R.id.haTokenInput)
        haTokenStateText = findViewById(R.id.haTokenStateText)
        haStatusIcon = findViewById(R.id.haStatusIcon)
        haTestButton = findViewById(R.id.haTestButton)
        haSaveButton = findViewById(R.id.haSaveButton)
        haDisconnectButton = findViewById(R.id.haDisconnectButton)
        haActionStatusText = findViewById(R.id.haActionStatusText)
        haConnectionText = findViewById(R.id.haConnectionText)
        haToolsToggle = findViewById(R.id.haToolsToggle)
        haToolsChevron = findViewById(R.id.haToolsChevron)
        haToolsContainer = findViewById(R.id.haToolsContainer)
        haToolsTitleText = findViewById(R.id.haToolsTitleText)
        haToolsText = findViewById(R.id.haToolsText)
        haEntitiesText = findViewById(R.id.haEntitiesText)
        haToolsToggle.setOnClickListener { setToolsExpanded(!toolsExpanded) }
        setToolsExpanded(false)

        // Поле токена не сохраняется/восстанавливается системой (поворот экрана и т. п.).
        haTokenInput.setSaveEnabled(false)
        haTokenInput.setText("")

        haConnectSwitch.isChecked = HomeAssistantSettings.isEnabled(this)
        haUrlInput.setText(HomeAssistantSettings.displayUrl(this))
        updateTokenState()

        haTestButton.setOnClickListener { testConnection() }
        haSaveButton.setOnClickListener { saveSettings() }
        haDisconnectButton.setOnClickListener { disconnectIntegration() }

        refreshConnectionState()
    }

    override fun onStart() {
        super.onStart()
        if (!serviceBound) {
            val intent = Intent(this, AssistantService::class.java)
            try {
                serviceBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            } catch (error: Exception) {
                serviceBound = false
                Log.w(TAG, "bindService failed: ${error.javaClass.simpleName}")
            }
        }
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.post(pollRunnable)
    }

    override fun onStop() {
        mainHandler.removeCallbacks(pollRunnable)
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

    override fun onDestroy() {
        // Стираем введённый, но ещё не сохранённый токен из поля при уходе с экрана.
        haTokenInput.setText("")
        super.onDestroy()
    }

    override fun onSnapshot(snapshot: AssistantService.Snapshot) {
        applySnapshot(snapshot)
    }

    private fun applySnapshot(snapshot: AssistantService.Snapshot) {
        // Снимок нужен только для refreshConnectionState (фаза, ошибка, сводка из native).
        @Suppress("UNUSED_VARIABLE")
        val ignored = snapshot
        refreshConnectionState()
    }

    // ---- Проверка подключения / сохранение / отключение ----

    private fun testConnection() {
        if (connectionTestRunning) return
        val url = haUrlInput.text.toString().trim()
        HomeAssistantInputValidator.validateUrl(url)?.let { error ->
            showActionStatus(getString(haInputErrorMessage(error)), true)
            return
        }
        val enteredToken = haTokenInput.text.toString().trim()
        if (enteredToken.isNotEmpty()) {
            HomeAssistantInputValidator.validateToken(enteredToken)?.let { error ->
                showActionStatus(getString(haInputErrorMessage(error)), true)
                return
            }
        }
        val hadSignedToken = HomeAssistantSettings.hasToken(this)
        val token = when {
            enteredToken.isNotEmpty() -> enteredToken
            hadSignedToken -> HomeAssistantSettings.loadToken(this)
            else -> null
        }
        if (token.isNullOrBlank()) {
            val messageRes = if (hadSignedToken) R.string.ha_error_token_load else R.string.ha_error_token_required
            showActionStatus(getString(messageRes), true)
            return
        }

        connectionTestRunning = true
        haTestButton.isEnabled = false
        showActionStatus(getString(R.string.ha_test_in_progress), false)
        val appContext = applicationContext
        Thread({
            val transport = AndroidMcpHttpTransport(appContext)
            val result = HomeAssistantConnectionTester.test(url, token, transport)
            Log.i(
                TAG,
                "HA connection check: success=${result.success} error=${result.error} " +
                    "http=${result.httpStatus} tools=${result.toolsCount} " +
                    "endpoint=${HomeAssistantSettings.safeEndpoint(url)}"
            )
            runOnUiThread {
                connectionTestRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                haTestButton.isEnabled = true
                showActionStatus(formatConnectionTestResult(result), !result.success)
            }
        }, "GigaEdgeHaCheck").apply {
            isDaemon = true
            start()
        }
    }

    private fun formatConnectionTestResult(result: HaConnectionTestResult): String {
        if (result.success) {
            val server = listOfNotNull(
                result.serverName?.takeIf { it.isNotBlank() },
                result.serverVersion?.takeIf { it.isNotBlank() },
            ).joinToString(" ").ifBlank { "MCP-сервер" }
            return getString(
                R.string.ha_test_success,
                server,
                result.protocolVersion ?: "?",
                result.toolsCount ?: 0,
            )
        }
        val detail = result.detail?.takeIf { it.isNotBlank() }
        val detailSuffix = detail?.let { " ($it)" }.orEmpty()
        return when (result.error) {
            HaConnectionTestError.INVALID_URL -> getString(R.string.ha_error_url)
            HaConnectionTestError.TOKEN_UNAVAILABLE -> getString(R.string.ha_test_error_token_unavailable)
            HaConnectionTestError.NETWORK_ERROR -> getString(R.string.ha_test_error_network, detailSuffix)
            HaConnectionTestError.TIMEOUT -> getString(R.string.ha_test_error_timeout, detailSuffix)
            HaConnectionTestError.TLS_ERROR -> getString(R.string.ha_test_error_tls, detailSuffix)
            HaConnectionTestError.HTTP_UNAUTHORIZED -> getString(R.string.ha_test_error_401, detailSuffix)
            HaConnectionTestError.HTTP_FORBIDDEN -> getString(R.string.ha_test_error_403, detailSuffix)
            HaConnectionTestError.HTTP_NOT_FOUND -> getString(R.string.ha_test_error_404, detailSuffix)
            HaConnectionTestError.REDIRECT -> getString(
                R.string.ha_test_error_redirect,
                result.httpStatus ?: 0,
                detailSuffix,
            )
            HaConnectionTestError.HTTP_ERROR -> getString(
                R.string.ha_test_error_http,
                result.httpStatus ?: 0,
                detail?.let { ": $it" }.orEmpty(),
            )
            HaConnectionTestError.INVALID_RESPONSE -> getString(
                R.string.ha_test_error_invalid_response,
                detailSuffix,
            )
            HaConnectionTestError.MCP_ERROR -> getString(
                R.string.ha_test_error_mcp,
                detail ?: getString(R.string.error_unknown),
            )
            HaConnectionTestError.TOOLS_LIST_FAILED -> getString(
                R.string.ha_test_error_tools,
                detail ?: getString(R.string.error_unknown),
            )
            null -> getString(R.string.error_unknown)
        }
    }

    private fun saveSettings() {
        val url = haUrlInput.text.toString().trim()
        val enabled = haConnectSwitch.isChecked
        val newToken = haTokenInput.text.toString().trim()
        val hadToken = HomeAssistantSettings.hasToken(this)

        // URL проверяется всегда при сохранении, даже если Connect to Home Assistant выключен.
        HomeAssistantInputValidator.validateUrl(url)?.let { error ->
            showActionStatus(getString(haInputErrorMessage(error)), true)
            return
        }
        if (newToken.isNotEmpty()) {
            HomeAssistantInputValidator.validateToken(newToken)?.let { error ->
                showActionStatus(getString(haInputErrorMessage(error)), true)
                return
            }
        }
        if (enabled && newToken.isEmpty() && !hadToken) {
            showActionStatus(getString(R.string.ha_error_token_required), true)
            return
        }

        if (newToken.isNotEmpty()) {
            if (!HomeAssistantSettings.saveToken(this, newToken)) {
                showActionStatus(getString(R.string.ha_error_token_store), true)
                return
            }
            haTokenInput.setText("")
        }

        HomeAssistantSettings.setUrl(this, url)
        HomeAssistantSettings.setEnabled(this, enabled)
        haUrlInput.setText(url)

        var testMcpWasDisabled = false
        if (enabled && TestMcpSettings.isEnabled(this)) {
            // Test MCP и настоящий Home Assistant не должны быть включены одновременно.
            TestMcpSettings.save(
                this,
                false,
                TestMcpSettings.url(this).ifEmpty { TestMcpSettings.DEFAULT_URL }
            )
            testMcpWasDisabled = true
        }

        Log.i(
            TAG,
            "HA settings saved: enabled=$enabled endpoint=${HomeAssistantSettings.safeEndpoint(url)} " +
                "token_present=${HomeAssistantSettings.hasToken(this)} test_mcp_disabled=$testMcpWasDisabled"
        )

        updateTokenState()
        val stopped = stopEngineIfRunning()
        val message = buildString {
            append(
                getString(
                    if (enabled && testMcpWasDisabled) R.string.ha_saved_test_disabled
                    else R.string.ha_saved_status
                )
            )
            if (stopped) {
                append(' ').append(getString(R.string.ha_saved_engine_stopped))
            } else if (enabled && serviceBound) {
                append(' ').append(getString(R.string.ha_saved_restart_hint))
            }
        }
        showActionStatus(message, false)
        refreshConnectionState()
    }

    private fun disconnectIntegration() {
        HomeAssistantSettings.clearIntegration(this)
        Log.i(TAG, "HA disconnected by user: integration disabled, token removed")
        haConnectSwitch.isChecked = false
        haTokenInput.setText("")
        updateTokenState()
        val stopped = stopEngineIfRunning()
        val message = getString(R.string.ha_disconnected_status) +
            if (stopped) " " + getString(R.string.ha_saved_engine_stopped) else ""
        showActionStatus(message, false)
        refreshConnectionState()
    }

    /** Останавливает работающий движок, чтобы новые настройки применились при следующем Start. */
    private fun haInputErrorMessage(error: HomeAssistantInputError): Int = when (error) {
        HomeAssistantInputError.URL_EMPTY -> R.string.ha_error_url_empty
        HomeAssistantInputError.URL_TOO_LONG -> R.string.ha_error_url_too_long
        HomeAssistantInputError.URL_INVALID -> R.string.ha_error_url
        HomeAssistantInputError.TOKEN_TOO_LONG -> R.string.ha_error_token_too_long
        HomeAssistantInputError.TOKEN_BEARER_PREFIX -> R.string.ha_error_token_bearer
        HomeAssistantInputError.TOKEN_FORMAT -> R.string.ha_error_token_format
    }

    private fun stopEngineIfRunning(): Boolean {
        val assistant = assistantService ?: return false
        if (assistant.currentSnapshot().phase == AssistantService.Phase.IDLE) return false
        assistant.stopForIntegrationChange()
        return true
    }

    private fun updateTokenState() {
        if (HomeAssistantSettings.hasToken(this)) {
            haTokenStateText.setText(R.string.ha_token_state_saved_short)
            haTokenStateText.setTextColor(getColor(R.color.status_running))
        } else {
            haTokenStateText.setText(R.string.ha_token_state_none_short)
            haTokenStateText.setTextColor(getColor(R.color.on_surface_secondary))
        }
    }

    private fun setToolsExpanded(expanded: Boolean) {
        toolsExpanded = expanded
        haToolsContainer.visibility = if (expanded) View.VISIBLE else View.GONE
        haToolsChevron.rotation = if (expanded) 90f else 0f
    }

    private fun showActionStatus(message: String, error: Boolean) {
        haActionStatusText.text = message
        haActionStatusText.setTextColor(getColor(if (error) R.color.status_error else R.color.on_surface))
    }

    // ---- Живое состояние подключения, tools и entities ----

    private fun refreshConnectionState() {
        if (!::haConnectionText.isInitialized) return
        val snapshot = assistantService?.currentSnapshot()
        val phase = snapshot?.phase
        val enabled = HomeAssistantSettings.isEnabled(this)
        val info = parseInfo(assistantService?.integrationInfo().orEmpty())
        val mode = info?.optString("mode").orEmpty()
        val connected = info?.optBoolean("connected", false) ?: false
        val endpoint = info?.optString("endpoint").orEmpty()

        val connectionText = when {
            phase == null || phase == AssistantService.Phase.IDLE -> {
                if (enabled) getString(R.string.ha_status_idle_on) else getString(R.string.ha_status_off)
            }
            phase == AssistantService.Phase.ERROR -> {
                val error = snapshot?.error?.trim()?.takeIf { it.isNotEmpty() }
                if (error != null) {
                    getString(R.string.ha_status_error) + ": " + error.take(120)
                } else {
                    getString(R.string.ha_status_error)
                }
            }
            phase == AssistantService.Phase.LOADING -> {
                if (enabled) getString(R.string.ha_status_loading) else getString(R.string.ha_engine_loading)
            }
            mode == "ha" && connected -> {
                val server = info?.optString("server").orEmpty().ifBlank { "Home Assistant" }
                getString(R.string.ha_status_connected, endpoint, server)
            }
            mode == "test_mcp" -> getString(R.string.ha_status_test_mcp)
            mode == "local" -> getString(R.string.ha_status_local)
            else -> if (enabled) getString(R.string.ha_status_idle_on) else getString(R.string.ha_status_off)
        }
        haConnectionText.text = connectionText
        val statusColorRes = when {
            phase == AssistantService.Phase.ERROR -> R.color.status_error
            mode == "ha" && connected -> R.color.status_running
            phase == AssistantService.Phase.LOADING -> R.color.accent
            else -> R.color.on_surface
        }
        haConnectionText.setTextColor(getColor(statusColorRes))
        haStatusIcon.setImageResource(
            when {
                phase == AssistantService.Phase.ERROR -> R.drawable.ic_error
                mode == "ha" && connected -> R.drawable.ic_check_circle
                else -> R.drawable.ic_hub
            }
        )
        haStatusIcon.setColorFilter(getColor(statusColorRes))

        val tools = info?.optJSONArray("tools")?.let { array -> stringList(array) }.orEmpty()
        val entities = info?.optJSONArray("entities")?.let { array -> stringList(array) }.orEmpty()
        haToolsTitleText.text = if (tools.isNotEmpty() || entities.isNotEmpty()) {
            getString(R.string.ha_tools_section_summary, tools.size, entities.size)
        } else {
            getString(R.string.ha_tools_section_title)
        }
        haToolsText.text = when {
            tools.isNotEmpty() -> getString(R.string.ha_tools_list, tools.size, tools.joinToString(", "))
            mode == "ha" && connected -> getString(R.string.ha_tools_pending)
            else -> getString(R.string.ha_tools_empty)
        }
        haEntitiesText.text = when {
            entities.isNotEmpty() -> getString(
                R.string.ha_entities_list,
                entities.size,
                entities.joinToString(", ")
            )
            mode == "ha" && connected -> getString(R.string.ha_entities_pending)
            else -> getString(R.string.ha_entities_empty)
        }
    }

    private fun parseInfo(json: String): JSONObject? {
        if (json.isBlank()) return null
        return try {
            JSONObject(json)
        } catch (_: Exception) {
            null
        }
    }

    private fun stringList(array: JSONArray): List<String> {
        val result = ArrayList<String>(array.length())
        for (index in 0 until array.length()) {
            val value = array.optString(index, "")
            if (value.isNotEmpty()) result.add(value)
        }
        return result
    }

    companion object {
        private const val TAG = "GigaEdgeHA"
        private const val POLL_INTERVAL_MS = 1000L
    }
}
