package com.gigaedge.android.history

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.ListView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.gigaedge.android.R
import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.settings.AssistantSettingsRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Экран журнала команд (ТЗ 0.7.0, раздел 12.3): список, фильтры, детали, удаление
 * одной записи/всего журнала, очистка по retention и экспорт JSON/CSV через Sharesheet.
 */
class CommandHistoryActivity : Activity() {

    private enum class ExportFormat(val extension: String, val mime: String) {
        JSON("json", "application/json"),
        CSV("csv", "text/csv"),
    }

    private lateinit var statusText: TextView
    private lateinit var resultFilter: Spinner
    private lateinit var modeFilter: Spinner
    private lateinit var listView: ListView
    private lateinit var emptyText: TextView
    private lateinit var refreshButton: Button
    private lateinit var clearAllButton: Button
    private lateinit var exportJsonButton: Button
    private lateinit var exportCsvButton: Button
    private lateinit var backButton: Button
    private lateinit var historyEnableSwitch: Switch
    private lateinit var historyRetentionSpinner: Spinner
    private lateinit var historySettingsSummary: TextView
    private lateinit var historySettingsPanel: View
    private lateinit var historySettingsChevron: ImageView
    private var loadingHistorySettings = false
    private var historySettingsExpanded = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val repository by lazy { CommandHistoryRepository.getInstance(applicationContext) }
    private val exportExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeHistoryExport").apply { isDaemon = true }
    }
    private val adapter = HistoryAdapter()

    private val resultOptions = listOf(
        R.string.history_filter_all_results to null,
        R.string.history_filter_success to HistoryResultType.SUCCESS,
        R.string.history_filter_error to HistoryResultType.ERROR,
        R.string.history_filter_clarification to HistoryResultType.CLARIFICATION,
    )
    private val modeOptions = listOf(
        R.string.history_filter_all_modes to null,
        R.string.history_filter_local to HistoryExecutionMode.LOCAL,
        R.string.history_filter_test_mcp to HistoryExecutionMode.TEST_MCP,
        R.string.history_filter_ha_mcp to HistoryExecutionMode.HA_MCP,
    )

    private var initializing = false
    private var destroyed = false
    private var loadGeneration = 0
    private val rowFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
    private val detailUtcFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_command_history)

        statusText = findViewById(R.id.historyStatusText)
        resultFilter = findViewById(R.id.historyResultFilter)
        modeFilter = findViewById(R.id.historyModeFilter)
        listView = findViewById(R.id.historyList)
        emptyText = findViewById(R.id.historyEmptyText)
        refreshButton = findViewById(R.id.historyRefreshButton)
        clearAllButton = findViewById(R.id.historyClearAllButton)
        exportJsonButton = findViewById(R.id.historyExportJsonButton)
        exportCsvButton = findViewById(R.id.historyExportCsvButton)
        backButton = findViewById(R.id.historyBackButton)
        historyEnableSwitch = findViewById(R.id.historyEnableSwitch)
        historyRetentionSpinner = findViewById(R.id.historyRetentionSpinner)
        historySettingsSummary = findViewById(R.id.historySettingsSummary)
        historySettingsPanel = findViewById(R.id.historySettingsPanel)
        historySettingsChevron = findViewById(R.id.historySettingsChevron)

        findViewById<View>(R.id.historySettingsToggle).setOnClickListener {
            setHistorySettingsExpanded(!historySettingsExpanded)
        }
        setHistorySettingsExpanded(false)
        historyEnableSwitch.setOnCheckedChangeListener { _, checked ->
            if (loadingHistorySettings) return@setOnCheckedChangeListener
            val current = AssistantSettingsRepository.load(this).commandHistoryEnabled
            when {
                checked && !current -> {
                    val days = selectedRetentionDays()
                    AlertDialog.Builder(this)
                        .setTitle(R.string.settings_history_enable_title)
                        .setMessage(getString(R.string.settings_history_enable_message, days))
                        .setPositiveButton(R.string.settings_history_enable_confirm) { _, _ -> saveHistoryEnabled(true) }
                        .setNegativeButton(R.string.settings_history_cancel) { _, _ -> renderHistorySettings() }
                        .setOnCancelListener { renderHistorySettings() }
                        .show()
                }
                !checked && current -> saveHistoryEnabled(false)
                else -> renderHistorySettings()
            }
        }
        historyRetentionSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (loadingHistorySettings) return
                val days = RETENTION_DAYS.getOrElse(position) { 7 }
                if (days != AssistantSettingsRepository.load(this@CommandHistoryActivity).commandHistoryRetentionDays) {
                    saveHistoryRetention(days)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        listView.emptyView = emptyText
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            val entry = adapter.entries.getOrNull(position) ?: return@setOnItemClickListener
            showDetails(entry)
        }

        setupSpinners()
        renderHistorySettings()
        refreshButton.setOnClickListener { loadHistory() }
        clearAllButton.setOnClickListener { confirmClearAll() }
        exportJsonButton.setOnClickListener { showExportPreview(ExportFormat.JSON) }
        exportCsvButton.setOnClickListener { showExportPreview(ExportFormat.CSV) }
        backButton.setOnClickListener { finish() }
    }

    override fun onStart() {
        super.onStart()
        renderHistorySettings()
        loadHistory()
    }

    private fun setHistorySettingsExpanded(expanded: Boolean) {
        historySettingsExpanded = expanded
        historySettingsPanel.visibility = if (expanded) View.VISIBLE else View.GONE
        historySettingsChevron.rotation = if (expanded) 90f else 0f
    }

    private fun renderHistorySettings() {
        val settings = AssistantSettingsRepository.load(this)
        loadingHistorySettings = true
        historyEnableSwitch.isChecked = settings.commandHistoryEnabled
        val labels = RETENTION_DAYS.map { days ->
            getString(
                when (days) {
                    1 -> R.string.settings_history_retention_1
                    30 -> R.string.settings_history_retention_30
                    else -> R.string.settings_history_retention_7
                }
            )
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        historyRetentionSpinner.adapter = adapter
        val index = RETENTION_DAYS.indexOf(settings.commandHistoryRetentionDays)
            .takeIf { it >= 0 } ?: RETENTION_DAYS.indexOf(7)
        historyRetentionSpinner.setSelection(index, false)
        historySettingsSummary.text = if (settings.commandHistoryEnabled) {
            getString(R.string.history_settings_summary_on, settings.commandHistoryRetentionDays)
        } else {
            getString(R.string.history_settings_summary_off)
        }
        loadingHistorySettings = false
    }

    private fun selectedRetentionDays(): Int {
        val position = historyRetentionSpinner.selectedItemPosition
        return RETENTION_DAYS.getOrElse(position) { 7 }
    }

    private fun saveHistoryEnabled(enabled: Boolean) {
        val settings = AssistantSettingsRepository.load(this)
        val updated = settings.copy(commandHistoryEnabled = enabled)
        try {
            AssistantSettingsRepository.save(this, updated)
            renderHistorySettings()
            loadHistory()
            if (enabled) repository.enforceRetentionAsync(updated.commandHistoryRetentionDays)
        } catch (error: Exception) {
            Log.e(TAG, "history setting save failed: ${error.javaClass.simpleName}")
            renderHistorySettings()
            statusText.text = getString(
                R.string.settings_history_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun saveHistoryRetention(days: Int) {
        val normalized = if (days in RETENTION_DAYS) days else 7
        val settings = AssistantSettingsRepository.load(this)
        val updated = settings.copy(commandHistoryRetentionDays = normalized)
        try {
            AssistantSettingsRepository.save(this, updated)
            renderHistorySettings()
            loadHistory()
            if (updated.commandHistoryEnabled) repository.enforceRetentionAsync(normalized)
        } catch (error: Exception) {
            Log.e(TAG, "history retention save failed: ${error.javaClass.simpleName}")
            renderHistorySettings()
            statusText.text = getString(
                R.string.settings_history_error_save,
                error.message ?: error.javaClass.simpleName
            )
        }
    }

    override fun onDestroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        exportExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun setupSpinners() {
        initializing = true
        val resultLabels = resultOptions.map { getString(it.first) }
        val resultAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, resultLabels)
        resultAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        resultFilter.adapter = resultAdapter
        resultFilter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!initializing) loadHistory()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val modeLabels = modeOptions.map { getString(it.first) }
        val modeAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, modeLabels)
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        modeFilter.adapter = modeAdapter
        modeFilter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!initializing) loadHistory()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        initializing = false
    }

    private fun currentFilter(): CommandHistoryFilter = CommandHistoryFilter(
        resultType = resultOptions.getOrNull(resultFilter.selectedItemPosition)?.second,
        executionMode = modeOptions.getOrNull(modeFilter.selectedItemPosition)?.second,
    )

    private fun loadHistory() {
        if (destroyed) return
        val generation = ++loadGeneration
        val settings = AssistantSettingsRepository.load(this)
        val filter = currentFilter()
        val retentionDays = if (settings.commandHistoryEnabled) settings.commandHistoryRetentionDays else null
        repository.queryAsync(
            filter = filter,
            retentionDaysIfEnabled = retentionDays,
            limit = CommandHistoryRepository.DEFAULT_UI_LIMIT,
        ) { entries ->
            if (destroyed || generation != loadGeneration) return@queryAsync
            adapter.entries = entries
            adapter.notifyDataSetChanged()
            updateStatus(settings, entries.size)
        }
    }

    private fun updateStatus(settings: AssistantSettings, count: Int) {
        statusText.text = if (settings.commandHistoryEnabled) {
            getString(R.string.history_status_enabled, settings.commandHistoryRetentionDays, count)
        } else {
            getString(R.string.history_status_disabled) + "\n" + getString(R.string.history_status_count, count)
        }
    }

    private fun showDetails(entry: CommandHistoryEntry) {
        val na = getString(R.string.history_detail_na)
        val tools = if (entry.toolNames.isEmpty()) {
            getString(R.string.history_tools_none)
        } else {
            entry.toolNames.joinToString(", ")
        }
        val message = getString(
            R.string.history_detail_message,
            detailUtcFormat.format(Date(entry.timestampUtcMs)),
            resultLabel(entry.resultType),
            modeLabel(entry.executionMode),
            entry.roomName ?: na,
            wakeLabel(entry.wakeSource),
            latencyText(entry.totalLatencyMs),
            latencyText(entry.asrLatencyMs),
            latencyText(entry.llmLatencyMs),
            latencyText(entry.mcpLatencyMs),
            latencyText(entry.outputLatencyMs),
            tools,
            entry.errorCode ?: na,
            entry.userText.ifBlank { na },
            entry.assistantText.ifBlank { na },
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.history_detail_title)
            .setMessage(message)
            .setPositiveButton(R.string.history_delete_one) { _, _ -> deleteOne(entry) }
            .setNegativeButton(R.string.history_close, null)
            .show()
    }

    private fun deleteOne(entry: CommandHistoryEntry) {
        repository.deleteByIdAsync(entry.id) { deleted ->
            if (destroyed) return@deleteByIdAsync
            statusText.text = getString(
                if (deleted) R.string.history_deleted_one else R.string.history_delete_failed
            )
            loadHistory()
        }
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setTitle(R.string.history_clear_title)
            .setMessage(R.string.history_clear_message)
            .setPositiveButton(R.string.history_clear_confirm) { _, _ ->
                repository.deleteAllAsync { deleted ->
                    if (destroyed) return@deleteAllAsync
                    statusText.text = getString(R.string.history_deleted_count, deleted)
                    loadHistory()
                }
            }
            .setNegativeButton(R.string.history_clear_cancel, null)
            .show()
    }

    private fun showExportPreview(format: ExportFormat) {
        AlertDialog.Builder(this)
            .setTitle(R.string.history_export_preview_title)
            .setMessage(R.string.history_export_preview_message)
            .setPositiveButton(R.string.history_export_confirm) { _, _ -> exportHistory(format) }
            .setNegativeButton(R.string.history_clear_cancel, null)
            .show()
    }

    private fun exportHistory(format: ExportFormat) {
        statusText.text = getString(R.string.history_export_preparing)
        val appContext = applicationContext
        val settings = AssistantSettingsRepository.load(this)
        val retentionDays = if (settings.commandHistoryEnabled) settings.commandHistoryRetentionDays else null
        repository.queryAsync(
            filter = CommandHistoryFilter(),
            retentionDaysIfEnabled = retentionDays,
            limit = CommandHistoryRepository.EXPORT_LIMIT,
        ) { entries ->
            if (destroyed) return@queryAsync
            try {
                exportExecutor.execute {
                    try {
                        val content = when (format) {
                            ExportFormat.JSON -> CommandHistoryExporter.buildJson(
                                entries,
                                com.gigaedge.android.diagnostics.DiagnosticsInfoCollector.utcTimestampNow(),
                            )
                            ExportFormat.CSV -> CommandHistoryExporter.buildCsv(entries)
                        }
                        val directory = CommandHistoryExportProvider.exportDirectory(appContext)
                        if (!directory.exists() && !directory.mkdirs()) {
                            throw IllegalStateException("export directory is not available")
                        }
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        val file = File(directory, "gigaedge-history-$stamp.${format.extension}")
                        file.writeText(content, Charsets.UTF_8)
                        mainHandler.post {
                            if (destroyed || isFinishing) return@post
                            statusText.text = getString(R.string.history_export_ready, file.name)
                            shareExport(file, format.mime)
                        }
                    } catch (error: Exception) {
                        Log.w(TAG, "history export failed: ${error.javaClass.simpleName}")
                        mainHandler.post {
                            if (destroyed || isFinishing) return@post
                            statusText.text = getString(
                                R.string.history_export_error,
                                error.javaClass.simpleName,
                            )
                        }
                    }
                }
            } catch (error: Exception) {
                statusText.text = getString(R.string.history_export_error, error.javaClass.simpleName)
            }
        }
    }

    private fun shareExport(file: File, mime: String) {
        val uri = Uri.Builder()
            .scheme("content")
            .authority(CommandHistoryExportProvider.AUTHORITY)
            .appendPath(CommandHistoryExportProvider.PATH_EXPORT)
            .appendPath(file.name)
            .build()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.history_title))
            clipData = ClipData.newUri(contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.history_export_share_title)))
        } catch (_: ActivityNotFoundException) {
            statusText.text = getString(R.string.history_export_share_error)
        }
    }

    private fun latencyText(valueMs: Long?): String =
        if (valueMs == null) getString(R.string.history_detail_na)
        else getString(R.string.history_latency_ms, valueMs)

    private fun resultLabel(type: HistoryResultType): String = getString(
        when (type) {
            HistoryResultType.SUCCESS -> R.string.history_filter_success
            HistoryResultType.ERROR -> R.string.history_filter_error
            HistoryResultType.CLARIFICATION -> R.string.history_filter_clarification
            HistoryResultType.UNKNOWN -> R.string.history_result_unknown
        }
    )

    private fun modeLabel(mode: HistoryExecutionMode): String = getString(
        when (mode) {
            HistoryExecutionMode.LOCAL -> R.string.history_filter_local
            HistoryExecutionMode.TEST_MCP -> R.string.history_filter_test_mcp
            HistoryExecutionMode.HA_MCP -> R.string.history_filter_ha_mcp
        }
    )

    private fun wakeLabel(source: HistoryWakeSource): String = getString(
        when (source) {
            HistoryWakeSource.WAKE_WORD -> R.string.history_wake_wake_word
            HistoryWakeSource.MANUAL -> R.string.history_wake_manual
            HistoryWakeSource.FOLLOW_UP -> R.string.history_wake_follow_up
        }
    )

    private inner class HistoryAdapter : BaseAdapter() {
        var entries: List<CommandHistoryEntry> = emptyList()

        override fun getCount(): Int = entries.size

        override fun getItem(position: Int): Any = entries[position]

        override fun getItemId(position: Int): Long = entries[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(parent?.context ?: this@CommandHistoryActivity)
                .inflate(R.layout.item_command_history, parent, false)
            val entry = entries[position]
            val title = view.findViewById<TextView>(R.id.historyItemTitle)
            val text = view.findViewById<TextView>(R.id.historyItemText)
            val meta = view.findViewById<TextView>(R.id.historyItemMeta)
            title.text = getString(
                R.string.history_item_title_format,
                rowFormat.format(Date(entry.timestampUtcMs)),
                resultLabel(entry.resultType),
                modeLabel(entry.executionMode),
            )
            text.text = entry.userText.ifBlank { getString(R.string.history_detail_na) }
            val room = entry.roomName ?: getString(R.string.history_item_room_none)
            val latency = if (entry.totalLatencyMs != null) {
                getString(R.string.history_latency_ms, entry.totalLatencyMs)
            } else {
                getString(R.string.history_detail_na)
            }
            meta.text = getString(R.string.history_item_meta, room, latency)
            return view
        }
    }

    companion object {
        private const val TAG = "GigaEdgeHistory"
        private val RETENTION_DAYS = listOf(1, 7, 30)
    }
}
