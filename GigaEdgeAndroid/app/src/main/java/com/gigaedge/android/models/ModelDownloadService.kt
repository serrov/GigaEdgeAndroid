package com.gigaedge.android.models

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.gigaedge.android.MainActivity
import com.gigaedge.android.R
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Foreground-сервис загрузки model set (ТЗ 5.3–5.5): dataSync, progress и Cancel в уведомлении,
 * staging → SHA-256/структурная проверка → атомарная установка с backup для отката.
 * Запускается только явным действием пользователя из ModelsActivity при остановленном AssistantService.
 */
class ModelDownloadService : Service() {

    private val cancelRequested = AtomicBoolean(false)
    private val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeModelDownload").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var workerStarted = false
    private var lastNotificationMs = 0L
    private var lastProgressStateMs = 0L
    private var speedWindowStartMs = 0L
    private var speedWindowBytes = 0L
    private var lastNotifiedStatus: ModelDownloadStatus? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                if (ModelDownloadState.snapshot().active) {
                    cancelRequested.set(true)
                    Log.i(TAG, "model download cancel requested")
                }
            }
            else -> startDownloadIfNeeded()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelRequested.set(true)
        workerExecutor.shutdownNow()
        releaseWakeLock()
        Log.i(TAG, "model download service destroyed")
        super.onDestroy()
    }

    private fun startDownloadIfNeeded() {
        if (ModelDownloadState.snapshot().active || workerStarted) return
        workerStarted = true
        cancelRequested.set(false)
        val total = runCatching {
            ModelCatalogParser.loadFromAssets(this).primaryModelSet().totalBytes
        }.getOrDefault(0L)
        ModelDownloadState.set(
            ModelDownloadSnapshot(
                status = ModelDownloadStatus.RUNNING,
                totalBytes = total,
                message = getString(R.string.models_download_starting),
            )
        )
        if (!startForegroundCompat(buildNotification(ModelDownloadState.snapshot()))) {
            workerStarted = false
            return
        }
        acquireWakeLock()
        workerExecutor.execute {
            try {
                runDownload()
            } catch (error: ModelCancelledException) {
                ModelDownloadState.update {
                    it.copy(
                        status = ModelDownloadStatus.CANCELLED,
                        speedBytesPerSecond = 0L,
                        message = getString(R.string.models_download_cancelled),
                        errorCode = null,
                    )
                }
                Log.i(TAG, "model download cancelled; partial files kept for resume")
            } catch (error: ModelDownloadException) {
                ModelDownloadState.update {
                    it.copy(
                        status = ModelDownloadStatus.ERROR,
                        speedBytesPerSecond = 0L,
                        message = error.message ?: getString(R.string.models_download_error_generic),
                        errorCode = error.code,
                    )
                }
                Log.w(TAG, "model download failed: ${error.code}")
            } catch (error: ModelInstallException) {
                ModelDownloadState.update {
                    it.copy(
                        status = ModelDownloadStatus.ERROR,
                        speedBytesPerSecond = 0L,
                        message = error.message ?: getString(R.string.models_install_error_generic),
                        errorCode = error.code,
                    )
                }
                Log.w(TAG, "model install failed: ${error.code}")
            } catch (error: Exception) {
                ModelDownloadState.update {
                    it.copy(
                        status = ModelDownloadStatus.ERROR,
                        speedBytesPerSecond = 0L,
                        message = getString(R.string.models_download_error_generic),
                        errorCode = "internal_error",
                    )
                }
                Log.w(TAG, "model download failed: ${error.javaClass.simpleName}")
            } finally {
                releaseWakeLock()
                mainHandler.post { finishService() }
            }
        }
    }

    private fun runDownload() {
        val catalog = ModelCatalogParser.loadFromAssets(this)
        val compatibility = ModelCatalogParser.checkSdkCompatibility(catalog)
        if (!compatibility.compatible) {
            throw ModelDownloadException(
                compatibility.message ?: getString(R.string.models_incompatible_sdk),
                "incompatible_sdk",
            )
        }
        val modelSet = catalog.primaryModelSet()
        val stagingFiles = ModelStorage.stagingFilesDir(this)
        stagingFiles.mkdirs()
        val files = modelSet.allFiles()

        // Проверка свободного места с запасом на staging/манифесты.
        var remainingBytes = 0L
        for ((_, file) in files) {
            val finalFile = File(stagingFiles, file.path)
            if (finalFile.isFile && finalFile.length() == file.size) continue
            val part = File(finalFile.parentFile, "${finalFile.name}.part")
            val partSize = if (part.isFile) part.length().coerceIn(0L, file.size) else 0L
            remainingBytes += (file.size - partSize).coerceAtLeast(0L)
        }
        val needed = remainingBytes + SPACE_SAFETY_MARGIN_BYTES
        val available = ModelStorage.availableBytes(stagingFiles)
        if (available < needed) {
            throw ModelDownloadException(
                getString(
                    R.string.models_insufficient_space,
                    formatMegabytes(needed),
                    formatMegabytes(available),
                ),
                "insufficient_space",
            )
        }

        val client = ModelRepositoryClient()
        val totalBytes = modelSet.totalBytes
        var completedBytes = 0L
        speedWindowStartMs = SystemClock.elapsedRealtime()
        speedWindowBytes = 0L
        updateProgress(completedBytes, totalBytes, null, null, force = true)

        for ((part, file) in files) {
            checkCancelled()
            val finalFile = File(stagingFiles, file.path)
            finalFile.parentFile?.mkdirs()
            val partFile = File(finalFile.parentFile, "${finalFile.name}.part")

            if (finalFile.isFile) {
                if (finalFile.length() == file.size && ModelStorage.sha256Hex(finalFile) == file.sha256) {
                    completedBytes += file.size
                    updateProgress(completedBytes, totalBytes, part.id, file.path, force = true)
                    continue
                }
                finalFile.delete()
            }
            if (partFile.isFile) {
                if (partFile.length() == file.size && ModelStorage.sha256Hex(partFile) == file.sha256) {
                    ModelStorage.atomicMove(partFile, finalFile)
                    completedBytes += file.size
                    updateProgress(completedBytes, totalBytes, part.id, file.path, force = true)
                    continue
                }
                if (partFile.length() == file.size || partFile.length() > file.size) {
                    partFile.delete()
                }
            }

            updateProgress(completedBytes, totalBytes, part.id, file.path, force = true, currentBytes = partFile.length().coerceAtMost(file.size))
            val baseBytes = completedBytes
            client.downloadFile(
                catalogFile = file,
                repo = part.repo,
                revision = part.revision,
                destination = finalFile,
                isCancelled = { cancelRequested.get() },
                onBytes = { fileBytes ->
                    checkCancelled()
                    val current = baseBytes + fileBytes.coerceIn(0L, file.size)
                    updateProgress(current, totalBytes, part.id, file.path, force = false)
                },
            )
            checkCancelled()

            ModelDownloadState.update {
                it.copy(
                    status = ModelDownloadStatus.VERIFYING,
                    downloadedBytes = completedBytes,
                    currentPart = part.id,
                    currentFile = file.path,
                    message = getString(R.string.models_verifying_file, file.path),
                )
            }
            updateNotification(ModelDownloadState.snapshot(), force = true)
            val actualSha = ModelStorage.sha256Hex(partFile)
            if (actualSha != file.sha256) {
                partFile.delete()
                throw ModelDownloadException(
                    getString(R.string.models_sha_mismatch, file.path),
                    "sha256_mismatch",
                )
            }
            if (partFile.length() != file.size) {
                partFile.delete()
                throw ModelDownloadException(
                    getString(R.string.models_size_mismatch, file.path),
                    "size_mismatch",
                )
            }
            ModelStorage.atomicMove(partFile, finalFile)
            completedBytes += file.size
            ModelDownloadState.update {
                it.copy(
                    status = ModelDownloadStatus.RUNNING,
                    downloadedBytes = completedBytes,
                    message = getString(R.string.models_downloading),
                )
            }
            updateProgress(completedBytes, totalBytes, part.id, file.path, force = true)
        }

        checkCancelled()
        ModelDownloadState.update {
            it.copy(
                status = ModelDownloadStatus.INSTALLING,
                downloadedBytes = totalBytes,
                speedBytesPerSecond = 0L,
                message = getString(R.string.models_preparing_install),
            )
        }
        updateNotification(ModelDownloadState.snapshot(), force = true)

        ModelInstaller.prepareOverridesAndMeta(this, modelSet, stagingFiles)
        val stagedReport = ModelIntegrityChecker.check(
            modelDir = stagingFiles,
            manifestFile = null,
            catalog = catalog,
            modelSet = modelSet,
            verifyHashes = false,
            requireLocalOverrides = true,
        )
        if (!stagedReport.usable) {
            throw ModelDownloadException(
                getString(
                    R.string.models_validation_failed,
                    stagedReport.errors.firstOrNull() ?: stagedReport.summary(),
                ),
                "validation_failed",
            )
        }
        ModelInstaller.installStaged(this, catalog.catalogVersion, modelSet)
        ModelDownloadState.update {
            it.copy(
                status = ModelDownloadStatus.SUCCESS,
                totalBytes = totalBytes,
                downloadedBytes = totalBytes,
                speedBytesPerSecond = 0L,
                currentPart = null,
                currentFile = null,
                message = getString(R.string.models_installed_success, modelSet.version),
                errorCode = null,
            )
        }
        Log.i(TAG, "model set installed successfully: ${modelSet.version}")
    }

    private fun checkCancelled() {
        if (cancelRequested.get()) throw ModelCancelledException()
    }

    private fun updateProgress(
        downloadedBytes: Long,
        totalBytes: Long,
        partId: String?,
        filePath: String?,
        force: Boolean,
        currentBytes: Long? = null,
    ) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastProgressStateMs < PROGRESS_THROTTLE_MS) return
        lastProgressStateMs = now
        val bytes = currentBytes ?: downloadedBytes
        if (speedWindowStartMs == 0L) {
            speedWindowStartMs = now
            speedWindowBytes = bytes
        }
        val elapsed = now - speedWindowStartMs
        if (force || elapsed >= SPEED_WINDOW_MS) {
            val delta = max(0L, bytes - speedWindowBytes)
            val speed = if (elapsed > 0L) (delta * 1000L / elapsed) else 0L
            if (elapsed >= SPEED_WINDOW_MS) {
                speedWindowStartMs = now
                speedWindowBytes = bytes
            }
            val snapshot = ModelDownloadState.update {
                it.copy(
                    status = ModelDownloadStatus.RUNNING,
                    totalBytes = totalBytes,
                    downloadedBytes = downloadedBytes.coerceAtLeast(0L),
                    speedBytesPerSecond = speed,
                    currentPart = partId,
                    currentFile = filePath,
                    message = getString(R.string.models_downloading),
                    errorCode = null,
                )
            }
            updateNotification(snapshot, force = force)
        } else {
            val snapshot = ModelDownloadState.update {
                it.copy(
                    status = ModelDownloadStatus.RUNNING,
                    totalBytes = totalBytes,
                    downloadedBytes = downloadedBytes.coerceAtLeast(0L),
                    currentPart = partId,
                    currentFile = filePath,
                    message = getString(R.string.models_downloading),
                    errorCode = null,
                )
            }
            updateNotification(snapshot, force = false)
        }
    }

    private fun updateNotification(snapshot: ModelDownloadSnapshot, force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotificationMs < NOTIFICATION_THROTTLE_MS) return
        lastNotificationMs = now
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(snapshot))
    }

    private fun buildNotification(snapshot: ModelDownloadSnapshot): Notification {
        val text = when (snapshot.status) {
            ModelDownloadStatus.RUNNING -> if (snapshot.currentFile != null) {
                getString(
                    R.string.notif_model_download_progress,
                    snapshot.percent,
                    formatMegabytes(snapshot.downloadedBytes),
                    formatMegabytes(snapshot.totalBytes),
                    formatSpeed(snapshot.speedBytesPerSecond),
                )
            } else {
                getString(R.string.models_download_starting)
            }
            ModelDownloadStatus.VERIFYING -> getString(R.string.models_verifying)
            ModelDownloadStatus.INSTALLING -> getString(R.string.models_preparing_install)
            else -> snapshot.message ?: getString(R.string.models_download_generic)
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ModelDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIcon = Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel)
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_assistant)
            .setContentTitle(getString(R.string.notif_model_download_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(
                Notification.Action.Builder(cancelIcon, getString(R.string.models_cancel_download), cancelIntent).build()
            )
        if (snapshot.totalBytes > 0L) {
            val max = 1000
            builder.setProgress(max, (snapshot.percent.coerceIn(0, 100) * max) / 100, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            true
        } catch (error: Exception) {
            Log.e(TAG, "startForeground failed: ${error.javaClass.simpleName}")
            ModelDownloadState.update {
                it.copy(
                    status = ModelDownloadStatus.ERROR,
                    message = getString(R.string.models_download_error_generic),
                    errorCode = "foreground_failed",
                )
            }
            cancelRequested.set(true)
            stopSelf()
            false
        }
    }

    private fun finishService() {
        workerStarted = false
        val snapshot = ModelDownloadState.snapshot()
        val manager = getSystemService(NotificationManager::class.java)
        if (snapshot.status == ModelDownloadStatus.SUCCESS) {
            // Короткое финальное уведомление не требуется: результат показывается в ModelsActivity.
            manager?.cancel(NOTIFICATION_ID)
        } else {
            manager?.notify(NOTIFICATION_ID, buildNotification(snapshot).let { notification ->
                Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_assistant)
                    .setContentTitle(getString(R.string.notif_model_download_title))
                    .setContentText(snapshot.message ?: snapshot.status.name)
                    .setStyle(Notification.BigTextStyle().bigText(snapshot.message ?: snapshot.status.name))
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(
                        PendingIntent.getActivity(
                            this,
                            0,
                            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        )
                    )
                    .build()
            })
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        if (snapshot.status == ModelDownloadStatus.SUCCESS) manager?.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            val lock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GigaEdge:ModelDownload")
            lock?.setReferenceCounted(false)
            lock?.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
        } catch (error: Exception) {
            Log.w(TAG, "wake lock acquire failed: ${error.javaClass.simpleName}")
        }
    }

    private fun releaseWakeLock() {
        try {
            val lock = wakeLock
            wakeLock = null
            if (lock?.isHeld == true) lock.release()
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_model_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_model_channel_description)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun formatMegabytes(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0))

    private fun formatSpeed(bytesPerSecond: Long): String =
        String.format(java.util.Locale.US, "%.1f МБ/с", bytesPerSecond / (1024.0 * 1024.0))

    companion object {
        const val ACTION_START = "com.gigaedge.android.models.action.START_DOWNLOAD"
        const val ACTION_CANCEL = "com.gigaedge.android.models.action.CANCEL_DOWNLOAD"
        private const val TAG = "GigaEdgeModels"
        private const val CHANNEL_ID = "gigaedge_model_download"
        private const val NOTIFICATION_ID = 2001
        private const val WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1000L
        private const val SPACE_SAFETY_MARGIN_BYTES = 32L * 1024L * 1024L
        private const val PROGRESS_THROTTLE_MS = 150L
        private const val NOTIFICATION_THROTTLE_MS = 500L
        private const val SPEED_WINDOW_MS = 1000L
    }
}
