package com.gigaedge.android.models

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
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.gigaedge.android.AssistantService
import com.gigaedge.android.R
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Экран «Менеджер моделей» (ТЗ 5.1–5.8, этап 7):
 * список компонентов с состоянием/размером/версией, Проверить (полный SHA-256),
 * Скачать/Обновить/Восстановить через foreground ModelDownloadService с progress и Cancel,
 * Откатиться на предыдущий комплект, Удалить модели и свободное место.
 */
class ModelsActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var errorsText: TextView
    private lateinit var backupText: TextView
    private lateinit var progressCard: View
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var partsContainer: LinearLayout
    private lateinit var checkButton: Button
    private lateinit var downloadButton: Button
    private lateinit var cancelButton: Button
    private lateinit var rollbackButton: Button
    private lateinit var deleteButton: Button
    private lateinit var actionStatusText: TextView
    private lateinit var backButton: Button

    private var assistantService: AssistantService? = null
    private var serviceBound = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val backgroundExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeModelsUi").apply { isDaemon = true }
    }

    @Volatile
    private var destroyed = false
    private var catalog: ModelCatalog? = null
    private var modelSet: ModelSet? = null
    private var catalogError: String? = null
    private var report: ModelIntegrityReport? = null
    private var checking = false
    private var checkingFull = false
    private var checkProgressChecked = 0
    private var checkProgressTotal = 0
    private var lastServiceStatus: ModelDownloadStatus? = null

    private var waitingForStop = false
    private var pendingAfterStop: (() -> Unit)? = null
    private var stopWaitStartedMs = 0L

    private val statePollRunnable = object : Runnable {
        override fun run() {
            if (destroyed) return
            pollDownloadState()
            mainHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private val stopPollRunnable = object : Runnable {
        override fun run() {
            if (!waitingForStop) return
            val phase = assistantService?.currentSnapshot()?.phase
            if (assistantService == null || phase == AssistantService.Phase.IDLE ||
                phase == AssistantService.Phase.ERROR
            ) {
                waitingForStop = false
                val action = pendingAfterStop
                pendingAfterStop = null
                action?.invoke()
            } else if (SystemClock.elapsedRealtime() - stopWaitStartedMs > STOP_TIMEOUT_MS) {
                waitingForStop = false
                pendingAfterStop = null
                actionStatusText.text = getString(R.string.models_stop_timeout)
            } else {
                mainHandler.postDelayed(this, STOP_POLL_MS)
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AssistantService.LocalBinder ?: return
            assistantService = binder.getService()
            serviceBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            assistantService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_models)

        statusText = findViewById(R.id.modelsStatusText)
        errorsText = findViewById(R.id.modelsErrorsText)
        backupText = findViewById(R.id.modelsBackupText)
        progressCard = findViewById(R.id.modelsProgressCard)
        progressBar = findViewById(R.id.modelsProgressBar)
        progressText = findViewById(R.id.modelsProgressText)
        partsContainer = findViewById(R.id.modelsPartsContainer)
        checkButton = findViewById(R.id.modelsCheckButton)
        downloadButton = findViewById(R.id.modelsDownloadButton)
        cancelButton = findViewById(R.id.modelsCancelButton)
        rollbackButton = findViewById(R.id.modelsRollbackButton)
        deleteButton = findViewById(R.id.modelsDeleteButton)
        actionStatusText = findViewById(R.id.modelsActionStatusText)
        backButton = findViewById(R.id.modelsBackButton)

        checkButton.setOnClickListener { runFullCheck() }
        downloadButton.setOnClickListener { prepareDownloadOrUpdate() }
        cancelButton.setOnClickListener { cancelDownload() }
        rollbackButton.setOnClickListener { confirmRollback() }
        deleteButton.setOnClickListener { confirmDelete() }
        backButton.setOnClickListener { finish() }
    }

    override fun onStart() {
        super.onStart()
        ModelStorage.recoverIfNeeded(this)
        if (!serviceBound) {
            try {
                serviceBound = bindService(
                    Intent(this, AssistantService::class.java),
                    serviceConnection,
                    Context.BIND_AUTO_CREATE,
                )
            } catch (error: Exception) {
                serviceBound = false
                Log.w(TAG, "bindService failed: ${error.javaClass.simpleName}")
            }
        }
        lastServiceStatus = null
        val snap = ModelDownloadState.snapshot()
        if (!snap.active && actionStatusText.text.isNullOrEmpty()) {
            when (snap.status) {
                ModelDownloadStatus.SUCCESS,
                ModelDownloadStatus.CANCELLED,
                ModelDownloadStatus.ERROR -> actionStatusText.text = snap.message.orEmpty()
                else -> Unit
            }
        }
        mainHandler.removeCallbacks(statePollRunnable)
        mainHandler.post(statePollRunnable)
        loadStatus(false, false)
    }

    override fun onStop() {
        mainHandler.removeCallbacks(statePollRunnable)
        mainHandler.removeCallbacks(stopPollRunnable)
        waitingForStop = false
        pendingAfterStop = null
        if (serviceBound) {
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
        mainHandler.removeCallbacksAndMessages(null)
        backgroundExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun pollDownloadState() {
        val snap = ModelDownloadState.snapshot()
        val previous = lastServiceStatus
        lastServiceStatus = snap.status
        if (snap.active) {
            render()
            return
        }
        if (previous != null && previous != snap.status) {
            when (snap.status) {
                ModelDownloadStatus.SUCCESS -> {
                    actionStatusText.text = snap.message.orEmpty()
                    loadStatus(false, false)
                }
                ModelDownloadStatus.CANCELLED -> {
                    actionStatusText.text = snap.message ?: getString(R.string.models_download_cancelled)
                    render()
                }
                ModelDownloadStatus.ERROR -> {
                    actionStatusText.text = snap.message ?: getString(R.string.models_download_error_generic)
                    render()
                }
                else -> Unit
            }
        }
    }

    private fun loadStatus(fullHashes: Boolean, showResult: Boolean, afterActionMessage: String? = null) {
        if (destroyed) return
        if (ModelDownloadState.snapshot().active) {
            render()
            return
        }
        if (checking) return
        checking = true
        checkingFull = fullHashes
        checkProgressChecked = 0
        checkProgressTotal = 0
        render()
        val appContext = applicationContext
        backgroundExecutor.execute {
            var newCatalog = catalog
            var newSet = modelSet
            var error: String? = null
            var newReport: ModelIntegrityReport? = null
            try {
                if (newCatalog == null) {
                    newCatalog = ModelCatalogParser.loadFromAssets(appContext)
                    newSet = newCatalog.primaryModelSet()
                }
                newReport = ModelIntegrityChecker.check(
                    modelDir = ModelStorage.modelDir(appContext),
                    manifestFile = ModelStorage.installManifestFile(appContext),
                    catalog = newCatalog,
                    modelSet = newSet!!,
                    verifyHashes = fullHashes,
                    requireLocalOverrides = true,
                    onProgress = { checked, total ->
                        mainHandler.post {
                            if (!destroyed && checking) {
                                checkProgressChecked = checked
                                checkProgressTotal = total
                                if (checkingFull) renderProgressOnly()
                            }
                        }
                    },
                )
            } catch (catalogException: ModelCatalogException) {
                error = catalogException.message ?: catalogException.code
                newCatalog = null
                newSet = null
            } catch (exception: Exception) {
                error = exception.javaClass.simpleName
            }
            val resultCatalog = newCatalog
            val resultSet = newSet
            val resultError = error
            val resultReport = newReport
            mainHandler.post {
                if (destroyed) return@post
                checking = false
                catalog = resultCatalog
                modelSet = resultSet
                catalogError = resultError
                report = resultReport
                if (afterActionMessage != null) {
                    actionStatusText.text = afterActionMessage
                } else if (showResult && fullHashes && resultReport != null && resultReport.usable) {
                    actionStatusText.text = getString(
                        R.string.models_status_verified_full,
                        resultReport.verifiedFiles,
                        resultReport.checkedFiles,
                    )
                }
                render()
            }
        }
    }

    private fun runFullCheck() {
        if (checking || ModelDownloadState.snapshot().active) return
        catalog = null
        modelSet = null
        catalogError = null
        loadStatus(true, true)
    }

    private fun renderProgressOnly() {
        if (destroyed || !::progressText.isInitialized) return
        val snap = ModelDownloadState.snapshot()
        if (checking && !snap.active) {
            progressCard.visibility = View.VISIBLE
            if (checkProgressTotal > 0) {
                progressBar.isIndeterminate = false
                progressBar.progress = (checkProgressChecked * 100 / checkProgressTotal).coerceIn(0, 100)
                progressText.text = getString(R.string.models_check_progress, checkProgressChecked, checkProgressTotal)
            } else {
                progressBar.isIndeterminate = true
                progressText.text = getString(R.string.models_status_loading)
            }
        }
    }

    private fun render() {
        if (destroyed) return
        val snap = ModelDownloadState.snapshot()
        val active = snap.active
        val currentCatalog = catalog
        val currentSet = modelSet
        val currentReport = report

        if (catalogError != null) {
            statusText.text = getString(R.string.models_catalog_error, catalogError)
            errorsText.visibility = View.GONE
        } else if (currentReport == null) {
            statusText.text = getString(R.string.models_status_loading)
            errorsText.visibility = View.GONE
        } else {
            val stateText = stateLabel(currentReport.state).replaceFirstChar { it.uppercase() }
            val installedVersion = currentReport.installedVersion ?: getString(R.string.models_version_none)
            val installedAt = currentReport.installedAtUtc
            val totalFiles = if (currentReport.state == ModelState.NOT_INSTALLED) {
                currentReport.catalogFileCount
            } else {
                currentReport.installedFileCount
            }
            val totalBytes = if (currentReport.state == ModelState.NOT_INSTALLED) {
                currentReport.catalogBytes
            } else {
                currentReport.installedBytes
            }
            val freeBytes = ModelStorage.availableBytes(ModelStorage.rootDir(this))
            val summary = getString(
                R.string.models_status_summary,
                stateText,
                installedVersion,
                currentReport.availableVersion,
                ModelCatalogParser.RUNTIME_LIB_VERSION,
                currentCatalog?.sdkMin ?: "?",
                currentCatalog?.sdkMax ?: "?",
                totalFiles,
                formatMegabytes(totalBytes),
                formatMegabytes(freeBytes),
            )
            val extras = StringBuilder(summary)
            if (!installedAt.isNullOrBlank() && currentReport.state != ModelState.NOT_INSTALLED) {
                extras.append('\n').append(getString(R.string.models_installed_at, installedAt))
            }
            if (currentReport.usedCatalogFallback && currentReport.state != ModelState.NOT_INSTALLED && currentReport.state != ModelState.CORRUPTED) {
                extras.append('\n').append(getString(R.string.models_legacy_note))
            }
            extras.append('\n').append(
                getString(
                    R.string.models_enhance_summary,
                    com.gigaedge.android.enhance.EnhanceModelInfo.sizeLabel(),
                )
            )
            statusText.text = extras.toString()
            if (currentReport.errors.isNotEmpty()) {
                val shown = currentReport.errors.take(6).joinToString("\n")
                errorsText.text = getString(R.string.models_errors_title) + "\n" + shown
                errorsText.visibility = View.VISIBLE
            } else {
                errorsText.visibility = View.GONE
            }
        }

        val hasBackup = ModelStorage.hasBackup(this)
        backupText.text = if (hasBackup) getString(R.string.models_backup_available) else ""

        // Прогресс: загрузка сервиса или проверка Activity.
        if (active) {
            progressCard.visibility = View.VISIBLE
            when (snap.status) {
                ModelDownloadStatus.RUNNING -> {
                    if (snap.totalBytes > 0L) {
                        progressBar.isIndeterminate = false
                        progressBar.progress = snap.percent
                        val progressLine = if (snap.speedBytesPerSecond > 0L) {
                            getString(
                                R.string.models_download_progress,
                                snap.percent,
                                formatMegabytes(snap.downloadedBytes),
                                formatMegabytes(snap.totalBytes),
                                formatSpeed(snap.speedBytesPerSecond),
                            )
                        } else {
                            getString(
                                R.string.models_download_progress_no_speed,
                                snap.percent,
                                formatMegabytes(snap.downloadedBytes),
                                formatMegabytes(snap.totalBytes),
                            )
                        }
                        val current = snap.currentFile?.let { "\n" + getString(R.string.models_download_current, it) }.orEmpty()
                        progressText.text = progressLine + current
                    } else {
                        progressBar.isIndeterminate = true
                        progressText.text = getString(R.string.models_download_starting)
                    }
                }
                ModelDownloadStatus.VERIFYING -> {
                    progressBar.isIndeterminate = true
                    progressText.text = snap.message ?: getString(R.string.models_verifying)
                }
                ModelDownloadStatus.INSTALLING -> {
                    progressBar.isIndeterminate = true
                    progressText.text = snap.message ?: getString(R.string.models_preparing_install)
                }
                else -> Unit
            }
        } else if (checking) {
            progressCard.visibility = View.VISIBLE
            if (checkProgressTotal > 0) {
                progressBar.isIndeterminate = false
                progressBar.progress = (checkProgressChecked * 100 / checkProgressTotal).coerceIn(0, 100)
                progressText.text = getString(R.string.models_check_progress, checkProgressChecked, checkProgressTotal)
            } else {
                progressBar.isIndeterminate = true
                progressText.text = getString(R.string.models_status_loading)
            }
        } else {
            progressCard.visibility = View.GONE
        }

        // Кнопки.
        val catalogCompatible = currentCatalog?.let { ModelCatalogParser.checkSdkCompatibility(it).compatible } == true
        checkButton.isEnabled = !active && !checking && currentCatalog != null && catalogError == null
        val downloadAllowed = !active && !checking && currentCatalog != null && currentSet != null &&
            catalogError == null && catalogCompatible
        downloadButton.isEnabled = downloadAllowed
        val sizeText = formatMegabytes(currentSet?.totalBytes ?: 0L)
        downloadButton.text = when (currentReport?.state) {
            ModelState.NOT_INSTALLED, null -> if (currentSet != null) {
                getString(R.string.models_actions_download_format, sizeText)
            } else {
                getString(R.string.models_actions_download)
            }
            ModelState.UPDATE_AVAILABLE -> getString(R.string.models_actions_update_format, sizeText)
            ModelState.INSTALLED -> getString(R.string.models_actions_reinstall_format, sizeText)
            ModelState.CORRUPTED, ModelState.INCOMPATIBLE ->
                getString(R.string.models_actions_repair_format, sizeText)
        }
        cancelButton.visibility = if (active) View.VISIBLE else View.GONE
        cancelButton.isEnabled = snap.status == ModelDownloadStatus.RUNNING
        rollbackButton.visibility = if (hasBackup && !active && !checking) View.VISIBLE else View.GONE
        rollbackButton.isEnabled = hasBackup && !active && !checking
        val modelDir = ModelStorage.modelDir(this)
        val hasFiles = modelDir.exists() || hasBackup || ModelStorage.stagingDir(this).exists()
        deleteButton.isEnabled = !active && !checking && hasFiles

        renderParts(currentReport, currentSet, snap, active)
    }

    private fun renderParts(
        currentReport: ModelIntegrityReport?,
        currentSet: ModelSet?,
        snap: ModelDownloadSnapshot,
        active: Boolean,
    ) {
        partsContainer.removeAllViews()
        if (checking && !active) {
            // Во время проверки показываем состав из отчёта/каталога со статусом «проверяется».
            val parts = currentReport?.parts ?: return
            val inflater = LayoutInflater.from(this)
            for (part in parts) {
                val row = inflater.inflate(R.layout.item_model_part, partsContainer, false)
                row.findViewById<TextView>(R.id.modelPartTitle).text = getString(
                    R.string.models_part_title,
                    part.id,
                    getString(R.string.models_state_checking),
                    formatMegabytes(part.sizeBytes),
                )
                row.findViewById<TextView>(R.id.modelPartStatus).text = partStatusSuffix(part, hideError = false)
                partsContainer.addView(row)
            }
            return
        }
        val parts = currentReport?.parts ?: currentSet?.parts?.map { part ->
            ModelPartReport(
                id = part.id,
                required = part.required,
                fileCount = part.files.size,
                sizeBytes = part.totalBytes,
                state = ModelState.NOT_INSTALLED,
                configVersion = null,
            )
        } ?: emptyList()
        val inflater = LayoutInflater.from(this)
        for (part in parts) {
            val row = inflater.inflate(R.layout.item_model_part, partsContainer, false)
            val stateText = when {
                active -> when (snap.status) {
                    ModelDownloadStatus.VERIFYING -> getString(R.string.models_state_checking)
                    ModelDownloadStatus.INSTALLING -> getString(R.string.models_state_installing)
                    else -> getString(R.string.models_state_downloading)
                }
                else -> stateLabel(part.state)
            }
            row.findViewById<TextView>(R.id.modelPartTitle).text = getString(
                R.string.models_part_title,
                part.id,
                stateText,
                formatMegabytes(part.sizeBytes),
            )
            row.findViewById<TextView>(R.id.modelPartStatus).text = partStatusSuffix(part, active)
            partsContainer.addView(row)
        }
    }

    private fun partStatusSuffix(part: ModelPartReport, hideError: Boolean): String {
        val required = getString(R.string.models_state_required)
        val version = part.configVersion?.let { " · " + getString(R.string.models_part_version_suffix, it) }.orEmpty()
        val error = part.error?.takeIf { !hideError }?.let { " · " + getString(R.string.models_part_error_suffix, it) }.orEmpty()
        return required + version + error
    }

    private fun stateLabel(state: ModelState): String = getString(
        when (state) {
            ModelState.NOT_INSTALLED -> R.string.models_state_not_installed
            ModelState.INSTALLED -> R.string.models_state_installed
            ModelState.UPDATE_AVAILABLE -> R.string.models_state_update_available
            ModelState.CORRUPTED -> R.string.models_state_corrupted
            ModelState.INCOMPATIBLE -> R.string.models_state_incompatible
        }
    )

    private fun prepareDownloadOrUpdate() {
        val currentCatalog = catalog ?: return
        val compatibility = ModelCatalogParser.checkSdkCompatibility(currentCatalog)
        if (!compatibility.compatible) {
            actionStatusText.text = getString(R.string.models_catalog_error, compatibility.message.orEmpty())
            return
        }
        runWhenAssistantStopped { startDownloadService() }
    }

    private fun startDownloadService() {
        try {
            val intent = Intent(this, ModelDownloadService::class.java)
                .setAction(ModelDownloadService.ACTION_START)
            startForegroundService(intent)
            lastServiceStatus = null
            actionStatusText.text = getString(R.string.models_download_starting)
            mainHandler.removeCallbacks(statePollRunnable)
            mainHandler.post(statePollRunnable)
            render()
        } catch (error: Exception) {
            actionStatusText.text = getString(R.string.models_action_failed, error.javaClass.simpleName)
        }
    }

    private fun cancelDownload() {
        try {
            val intent = Intent(this, ModelDownloadService::class.java)
                .setAction(ModelDownloadService.ACTION_CANCEL)
            startService(intent)
            actionStatusText.text = getString(R.string.models_cancelling)
        } catch (error: Exception) {
            actionStatusText.text = getString(R.string.models_action_failed, error.javaClass.simpleName)
        }
    }

    private fun confirmRollback() {
        if (!ModelStorage.hasBackup(this)) return
        AlertDialog.Builder(this)
            .setTitle(R.string.models_confirm_rollback_title)
            .setMessage(R.string.models_confirm_rollback_message)
            .setPositiveButton(R.string.models_confirm_rollback_positive) { _, _ ->
                runWhenAssistantStopped { doRollback() }
            }
            .setNegativeButton(R.string.models_cancel, null)
            .show()
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle(R.string.models_confirm_delete_title)
            .setMessage(R.string.models_confirm_delete_message)
            .setPositiveButton(R.string.models_confirm_delete_positive) { _, _ ->
                runWhenAssistantStopped { doDelete() }
            }
            .setNegativeButton(R.string.models_cancel, null)
            .show()
    }

    private fun runWhenAssistantStopped(onReady: () -> Unit) {
        val phase = assistantService?.currentSnapshot()?.phase
        if (phase == null || phase == AssistantService.Phase.IDLE || phase == AssistantService.Phase.ERROR) {
            onReady()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.models_confirm_stop_title)
            .setMessage(R.string.models_confirm_stop_message)
            .setPositiveButton(R.string.models_confirm_stop_positive) { _, _ -> stopAssistantAndRun(onReady) }
            .setNegativeButton(R.string.models_cancel, null)
            .show()
    }

    private fun stopAssistantAndRun(onReady: () -> Unit) {
        val service = assistantService
        val phase = service?.currentSnapshot()?.phase
        if (service == null || phase == AssistantService.Phase.IDLE || phase == AssistantService.Phase.ERROR) {
            onReady()
            return
        }
        actionStatusText.text = getString(R.string.models_stopping_assistant)
        service.stopFromUi()
        waitingForStop = true
        pendingAfterStop = onReady
        stopWaitStartedMs = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacks(stopPollRunnable)
        mainHandler.post(stopPollRunnable)
    }

    private fun doRollback() {
        actionStatusText.text = getString(R.string.models_rolling_back)
        val appContext = applicationContext
        backgroundExecutor.execute {
            var error: String? = null
            try {
                ModelInstaller.rollbackToBackup(appContext)
            } catch (installError: ModelInstallException) {
                error = installError.message ?: installError.code
            } catch (exception: Exception) {
                error = exception.javaClass.simpleName
            }
            mainHandler.post {
                if (destroyed) return@post
                if (error != null) {
                    actionStatusText.text = getString(R.string.models_action_failed, error)
                    render()
                } else {
                    if (!ModelDownloadState.snapshot().active) {
                        ModelDownloadState.set(ModelDownloadSnapshot())
                    }
                    loadStatus(false, false, getString(R.string.models_rollback_done))
                }
            }
        }
    }

    private fun doDelete() {
        actionStatusText.text = getString(R.string.models_deleting)
        val appContext = applicationContext
        backgroundExecutor.execute {
            var error: String? = null
            try {
                ModelInstaller.deleteInstalled(appContext)
            } catch (installError: ModelInstallException) {
                error = installError.message ?: installError.code
            } catch (exception: Exception) {
                error = exception.javaClass.simpleName
            }
            mainHandler.post {
                if (destroyed) return@post
                if (error != null) {
                    actionStatusText.text = getString(R.string.models_action_failed, error)
                    render()
                } else {
                    if (!ModelDownloadState.snapshot().active) {
                        ModelDownloadState.set(ModelDownloadSnapshot())
                    }
                    loadStatus(false, false, getString(R.string.models_deleted))
                }
            }
        }
    }

    private fun formatMegabytes(bytes: Long): String =
        String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0))

    private fun formatSpeed(bytesPerSecond: Long): String =
        String.format(Locale.US, "%.1f МБ/с", bytesPerSecond / (1024.0 * 1024.0))

    companion object {
        private const val TAG = "GigaEdgeModels"
        private const val POLL_INTERVAL_MS = 350L
        private const val STOP_POLL_MS = 150L
        private const val STOP_TIMEOUT_MS = 6_000L
    }
}
