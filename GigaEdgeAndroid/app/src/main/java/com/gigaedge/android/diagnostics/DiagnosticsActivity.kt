package com.gigaedge.android.diagnostics

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.gigaedge.android.AssistantService
import com.gigaedge.android.AudioProbeController
import com.gigaedge.android.BottomNavHelper
import com.gigaedge.android.R
import com.gigaedge.android.enhance.EnhanceTexts
import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.settings.AssistantSettingsRepository
import com.gigaedge.android.settings.ReplyOutputMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Экран «Диагностика» (ТЗ 0.7.0, раздел 6 / этап 5):
 *  - системные метрики (PSS, Java/native heap, CPU с нормализацией по ядрам, thermal, батарея, uptime,
 *    состояние AudioRecord/AudioTrack/Runtime) с sampling 2.5 с только при открытом экране;
 *  - live-график CPU/PSS по in-memory истории;
 *  - задержки этапов (p50/p95/mean/min/max/count) из typed DiagnosticsRecorder;
 *  - последние диагностические события и коды ошибок;
 *  - очистка и безопасный JSON-экспорт через системный Sharesheet после preview категорий.
 */
class DiagnosticsActivity : Activity(), AssistantService.UiListener {

    private lateinit var systemMetricsText: TextView
    private lateinit var systemChart: DiagnosticsChartView
    private lateinit var latencyText: TextView
    private lateinit var eventsText: TextView
    private lateinit var statusText: TextView
    private lateinit var refreshButton: Button
    private lateinit var clearButton: Button
    private lateinit var exportButton: Button
    private lateinit var micStatusText: TextView
    private lateinit var audioLevelBar: ProgressBar
    private lateinit var audioMetricsText: TextView
    private lateinit var recordButton: Button
    private lateinit var toneStatusText: TextView
    private lateinit var playToneButton: Button
    private lateinit var micDetailsContainer: View
    private lateinit var micDetailsChevron: ImageView
    private lateinit var audioProbeLockedText: TextView
    private lateinit var audioController: AudioProbeController

    private var assistantService: AssistantService? = null
    private var serviceBound = false
    private var lastPhase: AssistantService.Phase? = null
    private var lastTtsPhase: AssistantService.TtsPhase? = null
    private var audioDetailsExpanded = false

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
            updateAudioControls()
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
            updateAudioControls()
        }

        override fun onRecordingError(message: String?) {
            if (audioController.isRecording) audioController.stopRecording()
            showMicError(message)
        }

        override fun onToneStarted(sampleRate: Int) {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.text = getString(R.string.tone_status_playing, sampleRate)
            updateAudioControls()
        }

        override fun onToneCompleted(sampleRate: Int) {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.text = getString(R.string.tone_status_done, sampleRate)
            updateAudioControls()
        }

        override fun onToneStopped() {
            toneStatusText.setTextColor(getColor(R.color.on_surface))
            toneStatusText.setText(R.string.tone_status_stopped)
            updateAudioControls()
        }

        override fun onToneError(message: String?) {
            toneStatusText.setTextColor(getColor(R.color.status_error))
            toneStatusText.text = if (message.isNullOrBlank()) {
                getString(R.string.tone_error_init)
            } else {
                getString(R.string.tone_error_format, message)
            }
            updateAudioControls()
        }
    }

    @Volatile
    private var destroyed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sampling = AtomicBoolean(false)
    private val sampleExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeDiagnostics").apply { isDaemon = true }
    }
    private var metricsCollector: SystemMetricsCollector? = null

    private val sampleRunnable = object : Runnable {
        override fun run() {
            sampleNow()
            if (!destroyed && !isFinishing) {
                mainHandler.postDelayed(this, SAMPLE_INTERVAL_MS)
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AssistantService.LocalBinder ?: return
            val assistant = binder.getService()
            assistantService = assistant
            serviceBound = true
            assistant.addListener(this@DiagnosticsActivity)
            lastPhase = null
            lastTtsPhase = null
            onSnapshot(assistant.currentSnapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            assistantService?.removeListener(this@DiagnosticsActivity)
            assistantService = null
            serviceBound = false
            lastPhase = null
            lastTtsPhase = null
            renderDiagnostics()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)

        systemMetricsText = findViewById(R.id.systemMetricsText)
        systemChart = findViewById(R.id.systemChart)
        latencyText = findViewById(R.id.latencyText)
        eventsText = findViewById(R.id.eventsText)
        statusText = findViewById(R.id.diagnosticsStatusText)
        refreshButton = findViewById(R.id.diagnosticsRefreshButton)
        clearButton = findViewById(R.id.diagnosticsClearButton)
        exportButton = findViewById(R.id.diagnosticsExportButton)
        micStatusText = findViewById(R.id.micStatusText)
        audioLevelBar = findViewById(R.id.audioLevelBar)
        audioMetricsText = findViewById(R.id.audioMetricsText)
        recordButton = findViewById(R.id.recordButton)
        toneStatusText = findViewById(R.id.toneStatusText)
        playToneButton = findViewById(R.id.playToneButton)
        micDetailsContainer = findViewById(R.id.audioMetricsText)
        micDetailsChevron = findViewById(R.id.micDetailsChevron)
        audioProbeLockedText = findViewById(R.id.audioProbeLockedText)

        metricsCollector = SystemMetricsCollector(applicationContext)
        audioController = AudioProbeController(audioListener)

        refreshButton.setOnClickListener { sampleNow() }
        clearButton.setOnClickListener { confirmClear() }
        exportButton.setOnClickListener { showExportPreview() }
        recordButton.setOnClickListener { onRecordButtonClick() }
        playToneButton.setOnClickListener { onPlayToneClick() }
        findViewById<View>(R.id.micDetailsToggle).setOnClickListener { toggleAudioDetails() }
        BottomNavHelper.bind(this, BottomNavHelper.Tab.DIAGNOSTICS)

        setAudioDetailsExpanded(false)
        updateAudioControls()
        renderDiagnostics()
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
        mainHandler.removeCallbacks(sampleRunnable)
        mainHandler.post(sampleRunnable)
    }

    override fun onStop() {
        mainHandler.removeCallbacks(sampleRunnable)
        audioController.stopAll()
        if (serviceBound) {
            assistantService?.removeListener(this@DiagnosticsActivity)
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
        destroyed = true
        audioController.shutdown()
        mainHandler.removeCallbacksAndMessages(null)
        sampleExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onSnapshot(snapshot: AssistantService.Snapshot) {
        if (snapshot.phase != lastPhase || snapshot.ttsPhase != lastTtsPhase) {
            lastPhase = snapshot.phase
            lastTtsPhase = snapshot.ttsPhase
            if (isAssistantActivePhase(snapshot.phase)) {
                audioController.stopAll()
            }
            updateAudioControls()
            renderDiagnostics()
        }
    }

    private fun isAssistantActivePhase(phase: AssistantService.Phase?): Boolean =
        phase == AssistantService.Phase.LOADING ||
            phase == AssistantService.Phase.RUNNING ||
            phase == AssistantService.Phase.PAUSED

    private fun updateAudioControls() {
        if (!::recordButton.isInitialized) return
        val assistantActive = isAssistantActivePhase(lastPhase)
        audioProbeLockedText.visibility = if (assistantActive) View.VISIBLE else View.GONE
        val probeEnabled = !assistantActive
        recordButton.isEnabled = probeEnabled && !audioController.isTonePlaying
        playToneButton.isEnabled = probeEnabled && !audioController.isRecording && !audioController.isTonePlaying
        recordButton.text = getString(
            if (audioController.isRecording) R.string.action_stop_recording
            else R.string.action_start_recording
        )
    }

    private fun toggleAudioDetails() {
        setAudioDetailsExpanded(!audioDetailsExpanded)
    }

    private fun setAudioDetailsExpanded(expanded: Boolean) {
        audioDetailsExpanded = expanded
        micDetailsContainer.visibility = if (expanded) View.VISIBLE else View.GONE
        micDetailsChevron.rotation = if (expanded) 90f else 0f
    }

    private fun onRecordButtonClick() {
        if (isAssistantActivePhase(lastPhase)) return
        if (audioController.isRecording) {
            audioController.stopRecording()
        } else {
            requestMicPermissionForProbe()
        }
    }

    private fun onPlayToneClick() {
        if (isAssistantActivePhase(lastPhase)) return
        if (audioController.isRecording || audioController.isTonePlaying) return
        toneStatusText.setTextColor(getColor(R.color.on_surface))
        toneStatusText.setText(R.string.tone_status_preparing)
        if (!audioController.playTestTone()) {
            toneStatusText.setText(R.string.tone_status_idle)
        }
        updateAudioControls()
    }

    private fun requestMicPermissionForProbe() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            audioController.startRecording()
            updateAudioControls()
            return
        }
        val prefs = getSharedPreferences(PROBE_PREFS_NAME, MODE_PRIVATE)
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
        if (requestCode == REQUEST_CODE_RECORD_AUDIO) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                audioController.startRecording()
                updateAudioControls()
            } else {
                showMicError(getString(R.string.mic_permission_denied))
            }
        }
    }

    private fun showMicError(message: String?) {
        micStatusText.setTextColor(getColor(R.color.status_error))
        micStatusText.text = if (message.isNullOrBlank()) {
            getString(R.string.mic_error_init)
        } else {
            getString(R.string.mic_error_format, message)
        }
        updateAudioControls()
    }

    private fun sampleNow() {
        if (destroyed || !sampling.compareAndSet(false, true)) return
        val collector = metricsCollector
        if (collector == null) {
            sampling.set(false)
            return
        }
        try {
            sampleExecutor.execute {
                try {
                    val sample = collector.sample()
                    SystemMetricsStore.add(sample)
                } catch (error: Exception) {
                    Log.w(TAG, "system metrics sample failed: ${error.javaClass.simpleName}")
                } finally {
                    sampling.set(false)
                }
                mainHandler.post {
                    if (!destroyed && !isFinishing) renderDiagnostics()
                }
            }
        } catch (error: Exception) {
            sampling.set(false)
            Log.w(TAG, "diagnostics sampler rejected: ${error.javaClass.simpleName}")
        }
    }

    private fun renderDiagnostics() {
        if (destroyed || !::systemMetricsText.isInitialized) return
        val settings = assistantService?.activeSettingsSnapshot() ?: AssistantSettingsRepository.load(this)
        val snapshot = assistantService?.currentSnapshot()
        val diagnostics = assistantService?.diagnosticsSnapshot() ?: DiagnosticsSnapshot.empty()
        val latest = SystemMetricsStore.latest()
        val summary = SystemMetricsStore.summary()
        val history = SystemMetricsStore.history()

        systemMetricsText.text = buildSystemMetricsText(settings, snapshot, latest, summary)
        systemChart.setSeries(
            history.map { it.cpuPercent },
            history.map { it.pssKb?.toDouble() },
        )
        latencyText.text = buildLatencyText(diagnostics)
        eventsText.text = buildEventsText(diagnostics)
    }

    private fun buildSystemMetricsText(
        settings: AssistantSettings,
        snapshot: AssistantService.Snapshot?,
        latest: SystemMetrics?,
        summary: SystemSummary,
    ): String {
        val lines = ArrayList<String>()
        val na = getString(R.string.diagnostics_na)
        lines += getString(R.string.diagnostics_line_pss, DiagnosticsFormatter.formatKbAsMb(latest?.pssKb))
        lines += getString(
            R.string.diagnostics_line_java_heap,
            DiagnosticsFormatter.formatBytesAsMb(latest?.javaHeapUsedBytes),
            DiagnosticsFormatter.formatBytesAsMb(latest?.javaHeapMaxBytes),
        )
        lines += getString(
            R.string.diagnostics_line_native_heap,
            DiagnosticsFormatter.formatBytesAsMb(latest?.nativeHeapAllocatedBytes),
        )
        val cores = latest?.cpuCores ?: Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpu = latest?.cpuPercent
        if (cpu != null) {
            lines += getString(
                R.string.diagnostics_line_cpu_active,
                String.format(Locale.US, "%.1f%%", cpu),
                cores,
            )
        } else {
            lines += getString(R.string.diagnostics_line_cpu_waiting, cores)
        }
        lines += getString(R.string.diagnostics_line_thermal, latest?.thermalStatus ?: na)
        lines += getString(
            R.string.diagnostics_line_battery,
            latest?.batteryPercent?.let { "$it%" } ?: na,
        )
        val currentUa = latest?.batteryCurrentMicroAmp
        if (currentUa != null) {
            lines += getString(
                R.string.diagnostics_line_battery_current,
                String.format(Locale.US, "%.1f мА (%d мкА)", currentUa / 1000.0, currentUa),
            )
        } else {
            lines += getString(R.string.diagnostics_line_battery_current_na)
        }
        val delta = latest?.batteryDeltaPercent
        val interval = latest?.batteryIntervalSeconds
        if (delta != null && interval != null) {
            lines += getString(R.string.diagnostics_line_battery_delta, delta, interval)
        } else {
            lines += getString(R.string.diagnostics_line_battery_delta_na)
        }
        lines += getString(
            R.string.diagnostics_line_process_uptime,
            DiagnosticsFormatter.formatUptime(latest?.processUptimeMs),
        )
        val service = assistantService
        lines += getString(
            R.string.diagnostics_line_service_uptime,
            service?.let { DiagnosticsFormatter.formatUptime(it.diagnosticsServiceUptimeMs()) }
                ?: getString(R.string.diagnostics_service_na),
        )
        val phase = snapshot?.phase ?: AssistantService.Phase.IDLE
        val runtimeLabel = when (phase) {
            AssistantService.Phase.IDLE -> R.string.diagnostics_runtime_idle
            AssistantService.Phase.LOADING -> R.string.diagnostics_runtime_loading
            AssistantService.Phase.RUNNING -> R.string.diagnostics_runtime_running
            AssistantService.Phase.PAUSED -> R.string.diagnostics_runtime_paused
            AssistantService.Phase.ERROR -> R.string.diagnostics_runtime_error
        }
        lines += getString(R.string.diagnostics_line_runtime, getString(runtimeLabel))
        val recordState = if (phase == AssistantService.Phase.RUNNING) {
            getString(R.string.diagnostics_state_record_active)
        } else {
            getString(R.string.diagnostics_state_record_inactive)
        }
        lines += getString(R.string.diagnostics_line_audio_record, recordState)
        val mode = settings.replyOutputMode
        val trackState = when {
            mode != ReplyOutputMode.VOICE -> getString(R.string.diagnostics_state_track_disabled, mode.name)
            snapshot?.ttsPhase == AssistantService.TtsPhase.PLAYING ->
                getString(R.string.diagnostics_state_track_playing)
            else -> getString(R.string.diagnostics_state_track_inactive)
        }
        lines += getString(R.string.diagnostics_line_audio_track, trackState)
        lines += getString(
            R.string.diagnostics_line_input_audio,
            getString(R.string.diagnostics_input_audio_format),
        )
        lines += getString(R.string.diagnostics_line_output_mode, mode.name)
        val enhance = service?.currentEnhanceState() ?: snapshot?.enhanceState
        val noiseText = when {
            enhance == null || !enhance.requestedActive -> getString(R.string.diagnostics_noise_off)
            enhance.fallbackActive -> getString(
                R.string.diagnostics_noise_bypass,
                EnhanceTexts.fallbackReason(this, enhance),
            )
            enhance.active && enhance.requestedNoiseSuppression -> getString(R.string.diagnostics_noise_active)
            enhance.requestedNoiseSuppression -> getString(R.string.diagnostics_noise_on)
            else -> getString(R.string.diagnostics_noise_normalization_only)
        }
        lines += getString(R.string.diagnostics_line_noise, noiseText)
        if (enhance != null && enhance.requestedActive) {
            val meanText = enhance.processingMeanMs?.let {
                String.format(Locale.US, "%.2f", it)
            } ?: na
            lines += getString(
                R.string.diagnostics_line_enhance_telemetry,
                meanText,
                enhance.lowPerformanceCount,
            )
        }
        val windowSeconds = String.format(Locale.US, "%.1f", summary.windowSeconds ?: 0.0)
        lines += getString(
            R.string.diagnostics_line_history,
            summary.sampleCount,
            windowSeconds,
            formatPercent(summary.avgCpuPercent),
            formatPercent(summary.maxCpuPercent),
            formatKbDoubleAsMb(summary.avgPssKb),
            formatKbDoubleAsMb(summary.maxPssKb),
        )
        return lines.joinToString("\n")
    }

    private fun buildLatencyText(snapshot: DiagnosticsSnapshot): String {
        val sb = StringBuilder()
        val seen = HashSet<String>()
        for (name in DiagnosticMetrics.ORDERED) {
            seen += name
            val aggregate = snapshot.metric(name)
            if (aggregate != null) {
                sb.append(measuredLine(aggregate))
            } else {
                val reason = DiagnosticMetrics.unavailableReason(name)
                    ?: getString(R.string.diagnostics_latency_no_samples)
                sb.append(getString(R.string.diagnostics_latency_missing, name, reason))
            }
            sb.append('\n')
        }
        for (aggregate in snapshot.metrics.filter { it.name !in seen }.sortedBy { it.name }) {
            sb.append(measuredLine(aggregate)).append('\n')
        }
        return sb.toString().trimEnd()
    }

    private fun measuredLine(aggregate: MetricAggregate): String = getString(
        R.string.diagnostics_latency_measured,
        aggregate.name,
        DiagnosticsFormatter.formatMetricValue(aggregate.p50Ms),
        DiagnosticsFormatter.formatMetricValue(aggregate.p95Ms),
        DiagnosticsFormatter.formatMetricValue(aggregate.meanMs),
        DiagnosticsFormatter.formatMetricValue(aggregate.minMs),
        DiagnosticsFormatter.formatMetricValue(aggregate.maxMs),
        aggregate.count,
    )

    private fun buildEventsText(snapshot: DiagnosticsSnapshot): String {
        val sb = StringBuilder()
        val errors = snapshot.errorCounts
        if (errors.isEmpty()) {
            sb.append(getString(R.string.diagnostics_errors_none))
        } else {
            val summary = errors.entries.joinToString(", ") { "${it.key} × ${it.value}" }
            sb.append(getString(R.string.diagnostics_errors_line, summary))
        }
        sb.append('\n')
        val recent = snapshot.recentEvents.takeLast(12).reversed()
        if (recent.isEmpty()) {
            sb.append(getString(R.string.diagnostics_events_empty))
        } else {
            for (event in recent) {
                val time = String.format(Locale.US, "%.1f", event.recordedAtMs / 1000.0)
                val value = if (event.kind == DiagnosticEventKind.LATENCY && event.valueMs != null) {
                    getString(
                        R.string.diagnostics_event_value,
                        DiagnosticsFormatter.formatMetricValue(event.valueMs),
                    )
                } else {
                    ""
                }
                val meta = if (event.meta.isNotEmpty()) {
                    " " + event.meta.entries.joinToString(",") { "${it.key}=${it.value}" }
                } else {
                    ""
                }
                sb.append(
                    getString(
                        R.string.diagnostics_event_line,
                        time,
                        event.source,
                        event.kind.wire,
                        event.name,
                        value,
                        meta,
                    )
                ).append('\n')
            }
        }
        return sb.toString().trimEnd()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.diagnostics_clear_title)
            .setMessage(R.string.diagnostics_clear_message)
            .setPositiveButton(R.string.diagnostics_clear_confirm) { _, _ -> clearDiagnostics() }
            .setNegativeButton(R.string.diagnostics_cancel, null)
            .show()
    }

    private fun clearDiagnostics() {
        assistantService?.clearDiagnostics()
        SystemMetricsStore.clear()
        metricsCollector?.resetBaseline()
        try {
            DiagnosticsExportProvider.exportDirectory(this).deleteRecursively()
        } catch (_: Exception) {
        }
        statusText.text = getString(R.string.diagnostics_cleared)
        sampleNow()
    }

    private fun showExportPreview() {
        AlertDialog.Builder(this)
            .setTitle(R.string.diagnostics_export_preview_title)
            .setMessage(R.string.diagnostics_export_preview_message)
            .setPositiveButton(R.string.diagnostics_export_confirm) { _, _ -> exportDiagnostics() }
            .setNegativeButton(R.string.diagnostics_cancel, null)
            .show()
    }

    private fun exportDiagnostics() {
        statusText.text = getString(R.string.diagnostics_export_preparing)
        val appContext = applicationContext
        val service = assistantService
        val settings = service?.activeSettingsSnapshot() ?: AssistantSettingsRepository.load(this)
        val integrationInfo = service?.integrationInfo().orEmpty()
        val diagnostics = service?.diagnosticsSnapshot() ?: DiagnosticsSnapshot.empty()
        val serviceUptimeMs = service?.diagnosticsServiceUptimeMs()
        val runtimeState = (service?.currentSnapshot()?.phase ?: AssistantService.Phase.IDLE).name
        val collector = metricsCollector
        try {
            sampleExecutor.execute {
                try {
                    val fresh = try {
                        collector?.sample()?.also { SystemMetricsStore.add(it) }
                    } catch (_: Exception) {
                        null
                    }
                    val input = ExportInput(
                        generatedAtUtc = DiagnosticsInfoCollector.utcTimestampNow(),
                        app = DiagnosticsInfoCollector.appInfo(appContext),
                        device = DiagnosticsInfoCollector.deviceInfo(),
                        model = ModelManifestReader.read(DiagnosticsInfoCollector.modelRoot(appContext)),
                        feature = DiagnosticsInfoCollector.featureConfig(
                            settings,
                            DiagnosticsInfoCollector.mcpMode(appContext, integrationInfo),
                        ),
                        systemCurrent = fresh ?: SystemMetricsStore.latest(),
                        systemSummary = SystemMetricsStore.summary(),
                        systemMinutes = SystemMetricsStore.minuteAggregates(60),
                        runtimeState = runtimeState,
                        serviceUptimeMs = serviceUptimeMs,
                        latency = diagnostics,
                    )
                    val json = DiagnosticsExporter.buildJson(input)
                    val directory = DiagnosticsExportProvider.exportDirectory(appContext)
                    if (!directory.exists() && !directory.mkdirs()) {
                        throw IllegalStateException("export directory is not available")
                    }
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    val file = File(directory, "gigaedge-diagnostics-$stamp.json")
                    file.writeText(json, Charsets.UTF_8)
                    mainHandler.post {
                        if (destroyed || isFinishing) return@post
                        statusText.text = getString(R.string.diagnostics_export_ready, file.name)
                        shareExport(file)
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "diagnostics export failed: ${error.javaClass.simpleName}")
                    mainHandler.post {
                        if (destroyed || isFinishing) return@post
                        statusText.text = getString(
                            R.string.diagnostics_export_error,
                            error.javaClass.simpleName,
                        )
                    }
                }
            }
        } catch (error: Exception) {
            statusText.text = getString(R.string.diagnostics_export_error, error.javaClass.simpleName)
        }
    }

    private fun shareExport(file: File) {
        val uri = Uri.Builder()
            .scheme("content")
            .authority(DiagnosticsExportProvider.AUTHORITY)
            .appendPath(DiagnosticsExportProvider.PATH_EXPORT)
            .appendPath(file.name)
            .build()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.diagnostics_export_subject))
            clipData = ClipData.newUri(contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.diagnostics_export_share_title)))
        } catch (_: ActivityNotFoundException) {
            statusText.text = getString(R.string.diagnostics_export_share_error)
        }
    }

    private fun formatPercent(value: Double?): String =
        if (value == null || !value.isFinite()) "N/A" else String.format(Locale.US, "%.1f%%", value)

    private fun formatKbDoubleAsMb(value: Double?): String =
        if (value == null || !value.isFinite()) "N/A" else String.format(Locale.US, "%.1f МБ", value / 1024.0)

    companion object {
        private const val TAG = "GigaEdgeDiagnostics"
        private const val SAMPLE_INTERVAL_MS = 2_500L
        private const val PROBE_PREFS_NAME = "audio_probe_prefs"
        private const val KEY_MIC_REQUESTED = "mic_permission_requested"
        private const val REQUEST_CODE_RECORD_AUDIO = 1001
    }
}
