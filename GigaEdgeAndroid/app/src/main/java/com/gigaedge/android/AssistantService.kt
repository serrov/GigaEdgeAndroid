package com.gigaedge.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.gigaedge.android.audio.BeepPlayer
import com.gigaedge.android.audio.ReplyOutputController
import com.gigaedge.android.diagnostics.DiagnosticEvent
import com.gigaedge.android.diagnostics.DiagnosticEventKind
import com.gigaedge.android.diagnostics.DiagnosticMetrics
import com.gigaedge.android.diagnostics.DiagnosticsRecorder
import com.gigaedge.android.diagnostics.DiagnosticsSnapshot
import com.gigaedge.android.dialogue.ConversationWindowController
import com.gigaedge.android.dialogue.ReplyOutcome
import com.gigaedge.android.enhance.EnhanceModelInfo
import com.gigaedge.android.enhance.EnhanceState
import com.gigaedge.android.history.CommandHistoryEntry
import com.gigaedge.android.history.CommandHistoryRepository
import com.gigaedge.android.history.CommandHistorySanitizer
import com.gigaedge.android.history.HistoryExecutionMode
import com.gigaedge.android.history.HistoryResultType
import com.gigaedge.android.history.HistoryWakeSource
import com.gigaedge.android.homeassistant.RuntimeConfigOverrides
import com.gigaedge.android.models.ModelCatalogException
import com.gigaedge.android.models.ModelCatalogParser
import com.gigaedge.android.models.ModelIntegrityChecker
import com.gigaedge.android.models.ModelStorage
import com.gigaedge.android.settings.AssistantSettings
import com.gigaedge.android.settings.AssistantSettingsRepository
import com.gigaedge.android.settings.ReplyOutputMode
import com.gigaedge.android.wake.WakeSensitivityThresholds
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Этап 10: foreground-сервис с типом `microphone` для непрерывного прослушивания.
 *
 * Запускается только из видимой MainActivity (после разрешения RECORD_AUDIO) через
 * startForegroundService(ACTION_START). Сразу после старта показывает постоянное
 * уведомление с действием «Остановить». Держит native Giga Edge runtime, AudioRecord
 * (16 кГц), AudioTrack (TTS), частичный WakeLock и аудио-фокус, пока идёт прослушивание.
 *
 * Режим движка определяется явными настройками, Test MCP и Home Assistant
 * взаимоисключающие:
 *   * оба выключены (по умолчанию) — локальный диалог этапа 7, без инструментов и без сети;
 *   * включён Test MCP (TestMcpSettings) — тестовый MCP virtual_house по LAN, без токена;
 *   * включён Home Assistant (HomeAssistantSettings) — настоящий Home Assistant MCP Server
 *     по Streamable HTTP/HTTPS с Long-Lived Access Token в заголовке Authorization
 *     (токен расшифровывается из Android Keystore только здесь и в логи не попадает).
 */
class AssistantService : Service(), NativeRuntimeController.Listener {

    enum class Phase { IDLE, LOADING, RUNNING, PAUSED, ERROR }

    enum class TtsPhase { IDLE, PLAYING, DONE }

    /** Снимок состояния для UI; обновляется только в главном потоке. */
    data class Snapshot(
        val phase: Phase = Phase.IDLE,
        val error: String? = null,
        val wakeDetected: Boolean = false,
        val transcript: String? = null,
        val reply: String? = null,
        val ttsPhase: TtsPhase = TtsPhase.IDLE,
        val ttsRate: Int = 0,
        val micLevel: Int = 0,
        val replyOutcome: ReplyOutcome? = null,
        val continuationRemainingSeconds: Int? = null,
        val replyOutputMode: ReplyOutputMode = ReplyOutputMode.VOICE,
        val roomName: String? = null,
        val noiseSuppressionEnabled: Boolean = false,
        val volumeNormalizationEnabled: Boolean = false,
        val enhanceState: EnhanceState? = null,
    )

    fun interface UiListener {
        fun onSnapshot(snapshot: Snapshot)
    }

    inner class LocalBinder : Binder() {
        fun getService(): AssistantService = this@AssistantService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<UiListener>()
    private val engineLock = Any()
    private val stopping = AtomicBoolean(false)
    private val engineExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeAssistantService").apply { isDaemon = true }
    }
    private val beepPlayer = BeepPlayer()
    private val replyOutputController = ReplyOutputController(beepPlayer)
    private val serviceCreatedAtMs = SystemClock.elapsedRealtime()
    private val diagnosticsRecorder = DiagnosticsRecorder { SystemClock.elapsedRealtime() }
    private val historyRepository by lazy { CommandHistoryRepository.getInstance(applicationContext) }
    private val conversationWindow = ConversationWindowController {
        SystemClock.elapsedRealtime()
    }
    @Volatile
    private var activeSettings: AssistantSettings? = null
    @Volatile
    private var lastReplyOutcome: ReplyOutcome? = null
    @Volatile
    private var activeExecutionMode: HistoryExecutionMode = HistoryExecutionMode.LOCAL

    // Состояние текущего interaction record для opt-in журнала команд (только главный поток).
    private var historyTurnActive = false
    private var historyWakeSource: HistoryWakeSource = HistoryWakeSource.WAKE_WORD
    private var historyRoomName: String? = null
    private var historyStartedAtNs = 0L
    private var historyTranscript: String? = null
    private var historyAssistantText: String? = null
    private var historyAsrMs: Long? = null
    private var historyLlmMs: Long? = null
    private var historyMcpTotalMs = 0.0
    private var historyHasMcp = false
    private val historyToolNames = LinkedHashSet<String>()
    private var historyErrorCode: String? = null
    private var pendingHistoryEntry: CommandHistoryEntry? = null
    private var pendingHistoryOutcomeAtNs = 0L
    private var pendingHistoryMode: ReplyOutputMode? = null
    private var clarificationFollowUpUntilNs = 0L
    private var awaitingContinuationWake = false
    private val historyOutputFallback = Runnable { finalizePendingHistory(null) }
    private val delayedContinuationOpen = Runnable { openContinuationWindowIfEligible() }
    private val continuationTickRunnable = object : Runnable {
        override fun run() {
            updateContinuationWindow()
        }
    }

    @Volatile
    private var controller: NativeRuntimeController? = null

    private var snapshot = Snapshot()
    private var notificationManager: NotificationManager? = null
    private var audioManager: AudioManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var foregroundStarted = false
    private var pausedForFocus = false

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)
        createNotificationChannel()
        ModelStorage.recoverIfNeeded(this)
        beepPlayer.onPlaybackFinished = { outcome, durationMs ->
            mainHandler.post {
                diagnosticsRecorder.recordLatency(
                    DiagnosticMetrics.BEEP_PLAYBACK,
                    durationMs,
                    "kotlin",
                    mapOf("outcome" to outcome.name)
                )
                finalizePendingHistoryOnOutput(ReplyOutputMode.BEEP)
            }
        }
        val historySettings = AssistantSettingsRepository.load(this)
        if (historySettings.commandHistoryEnabled) {
            historyRepository.enforceRetentionAsync(historySettings.commandHistoryRetentionDays)
        }
        snapshot = savedCompactSnapshot(Phase.IDLE)
        Log.i(TAG, "service created")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStartRequest()
            ACTION_STOP -> requestStop("notification_action")
            else -> {
                // START_NOT_STICKY: после перезапуска процесса система не должна
                // поднимать микрофонный сервис без явного действия пользователя.
                Log.i(TAG, "start without ACTION_START: stopSelf")
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "task removed: foreground service keeps listening")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        Log.i(TAG, "service destroyed")
        stopping.set(true)
        finalizePendingHistory(null)
        resetHistoryTurnState()
        mainHandler.removeCallbacksAndMessages(null)
        listeners.clear()
        synchronized(engineLock) {
            val current = controller
            controller = null
            if (current != null) {
                try {
                    current.destroy()
                } catch (error: Exception) {
                    Log.w(TAG, "native destroy failed: ${error.message}")
                }
            }
        }
        closeContinuationWindow(cancelSession = false)
        activeSettings = null
        lastReplyOutcome = null
        releaseWakeLock()
        abandonAudioFocus()
        replyOutputController.close()
        mainHandler.removeCallbacksAndMessages(null)
        engineExecutor.shutdownNow()
        super.onDestroy()
    }

    // ---- API для Activity (главный поток) ----

    fun addListener(listener: UiListener) {
        listeners.add(listener)
        listener.onSnapshot(snapshot)
    }

    fun removeListener(listener: UiListener) {
        listeners.remove(listener)
    }

    fun currentSnapshot(): Snapshot = snapshot

    fun stopFromUi() {
        if (snapshot.phase == Phase.IDLE) return
        requestStop("ui_stop_button")
    }

    /** Остановка движка при смене/отключении интеграции (экран Home Assistant). */
    fun stopForIntegrationChange() {
        if (snapshot.phase == Phase.IDLE) return
        requestStop("integration_changed")
    }

    /** Техническая сводка MCP-интеграции для экрана настроек (JSON, без токена); пусто, если движок не запущен. */
    fun integrationInfo(): String = controller?.integrationInfo().orEmpty()

    /** Диагностика spotter (JSON, без аудио); пустая строка, если движок не запущен. */
    fun wakeDiagnostics(): String = controller?.wakeDiagnostics().orEmpty()

    /** Этап 8: текущее состояние Enhance для экрана настроек/диагностики (без аудио). */
    fun currentEnhanceState(): EnhanceState {
        controller?.let { return it.currentEnhanceState() }
        return snapshot.enhanceState ?: EnhanceState(
            requestedNoiseSuppression = snapshot.noiseSuppressionEnabled,
            requestedNormalization = snapshot.volumeNormalizationEnabled,
            modelStatus = EnhanceModelInfo.detect(this),
        )
    }

    /** Живое применение переключателя шумоподавления (настройка уже сохранена в prefs). */
    fun applyNoiseSuppressionSetting(enabled: Boolean) {
        val active = activeSettings != null
        activeSettings = activeSettings?.copy(noiseSuppressionEnabled = enabled)
        controller?.setNoiseSuppressionEnabled(enabled)
        Log.i(TAG, "Enhance setting applied: noise_suppression=$enabled (engine_active=$active)")
        updateSnapshot { current ->
            current.copy(
                noiseSuppressionEnabled = enabled,
                enhanceState = (current.enhanceState ?: currentEnhanceState())
                    .copy(requestedNoiseSuppression = enabled),
            )
        }
    }

    /** Живое применение переключателя нормализации громкости Enhance. */
    fun applyVolumeNormalizationSetting(enabled: Boolean) {
        val active = activeSettings != null
        activeSettings = activeSettings?.copy(volumeNormalizationEnabled = enabled)
        controller?.setNormalizationEnabled(enabled)
        Log.i(TAG, "Enhance setting applied: volume_normalization=$enabled (engine_active=$active)")
        updateSnapshot { current ->
            current.copy(
                volumeNormalizationEnabled = enabled,
                enhanceState = (current.enhanceState ?: currentEnhanceState())
                    .copy(requestedNormalization = enabled),
            )
        }
    }

    /** Снимок in-memory диагностики задержек/ошибок/событий (только пока живёт сервис). */
    fun diagnosticsSnapshot(): DiagnosticsSnapshot = diagnosticsRecorder.snapshot()

    fun clearDiagnostics() {
        diagnosticsRecorder.clear()
    }

    fun diagnosticsServiceUptimeMs(): Long =
        (SystemClock.elapsedRealtime() - serviceCreatedAtMs).coerceAtLeast(0L)

    fun activeSettingsSnapshot(): AssistantSettings? = activeSettings

    // ---- Запуск / остановка ----

    private fun handleStartRequest() {
        val phase = snapshot.phase
        if (phase == Phase.LOADING || phase == Phase.RUNNING || phase == Phase.PAUSED) {
            Log.i(TAG, "start ignored: already active (phase=$phase)")
            return
        }

        stopping.set(false)
        Log.i(TAG, "start requested")
        pausedForFocus = false
        closeContinuationWindow(cancelSession = false)
        lastReplyOutcome = null
        val loadingSnapshot = savedCompactSnapshot(Phase.LOADING)
        updateSnapshot { loadingSnapshot }
        val foregroundOk = startForegroundWithNotification(
            buildNotification(getString(R.string.notif_text_loading))
        )
        if (!foregroundOk) return
        engineExecutor.execute { startEngineOnWorker() }
    }

    private fun requestStop(reason: String) {
        if (!stopping.compareAndSet(false, true)) return
        Log.i(TAG, "stop requested: reason=$reason")
        engineExecutor.execute {
            teardownEngine()
            mainHandler.post {
                val idleSnapshot = savedCompactSnapshot(Phase.IDLE)
                updateSnapshot { idleSnapshot }
                stopForegroundAndSelf()
                Log.i(TAG, "service stopped")
            }
        }
    }

    private fun startEngineOnWorker() {
        if (stopping.get()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            failEngine(getString(R.string.service_error_mic_permission))
            return
        }
        if (!acquireWakeLock()) {
            failEngine(getString(R.string.service_error_wake_lock))
            return
        }
        if (!requestAudioFocus()) {
            releaseWakeLock()
            failEngine(getString(R.string.service_error_audio_focus))
            return
        }

        // Этап 7: не запускаем Runtime на отсутствующем/частичном/несовместимом комплекте моделей.
        ModelStorage.recoverIfNeeded(this)
        try {
            val catalog = ModelCatalogParser.loadFromAssets(this)
            val modelSet = catalog.primaryModelSet()
            val modelReport = ModelIntegrityChecker.check(
                modelDir = ModelStorage.modelDir(this),
                manifestFile = ModelStorage.installManifestFile(this),
                catalog = catalog,
                modelSet = modelSet,
                verifyHashes = false,
                requireLocalOverrides = true,
            )
            if (!modelReport.usable) {
                val reason = modelReport.errors.firstOrNull() ?: modelReport.summary()
                releaseWakeLock()
                abandonAudioFocus()
                failEngine(getString(R.string.models_start_preflight_error, reason))
                return
            }
        } catch (catalogError: ModelCatalogException) {
            releaseWakeLock()
            abandonAudioFocus()
            failEngine(getString(R.string.models_start_catalog_error, catalogError.message ?: catalogError.code))
            return
        } catch (checkError: Exception) {
            releaseWakeLock()
            abandonAudioFocus()
            failEngine(getString(R.string.models_start_catalog_error, checkError.javaClass.simpleName))
            return
        }

        // Этап 10: MCP-режим включается только явной настройкой пользователя.
        // Test MCP (virtual_house, без токена) и Home Assistant (реальный HA, токен)
        // взаимоисключающие; по умолчанию оба выключены — локальный диалог без сети.
        val testMcpUrl = TestMcpSettings.enabledUrl(this)
        val testMcpOn = testMcpUrl.isNotEmpty()
        val haEnabled = HomeAssistantSettings.isEnabled(this)
        if (testMcpOn && haEnabled) {
            releaseWakeLock()
            abandonAudioFocus()
            failEngine(getString(R.string.mcp_modes_conflict))
            return
        }
        if (testMcpOn && !TestMcpSettings.isHttpUrl(testMcpUrl)) {
            releaseWakeLock()
            abandonAudioFocus()
            failEngine(getString(R.string.test_mcp_error_url))
            return
        }
        var haUrl = ""
        var haToken = ""
        var caInfoPath = ""
        if (haEnabled) {
            haUrl = HomeAssistantSettings.displayUrl(this)
            if (!HomeAssistantSettings.isHttpUrl(haUrl)) {
                releaseWakeLock()
                abandonAudioFocus()
                failEngine(getString(R.string.ha_error_url))
                return
            }
            val token = HomeAssistantSettings.loadToken(this)
            if (token.isNullOrEmpty()) {
                releaseWakeLock()
                abandonAudioFocus()
                failEngine(getString(R.string.ha_error_token_load))
                return
            }
            haToken = token
            val caPath = CaBundle.ensure(this)
            if (caPath.isNullOrEmpty()) {
                releaseWakeLock()
                abandonAudioFocus()
                failEngine(getString(R.string.ha_error_ca_bundle))
                return
            }
            caInfoPath = caPath
        }
        val settings = AssistantSettingsRepository.load(this)
        try {
            val modelRoot = ModelStorage.modelDir(this)
            if (testMcpOn || haEnabled) {
                RuntimeConfigOverrides.ensureMcpConfig(modelRoot, settings.roomName, settings.replyStyle)
            } else {
                RuntimeConfigOverrides.ensureLocalStyleConfig(modelRoot, settings.replyStyle)
            }
            RuntimeConfigOverrides.ensureContinuationConfig(
                modelRoot,
                if (settings.conversationContinuationEnabled) settings.conversationWindowSeconds else null
            )
            val wakeThreshold = WakeSensitivityThresholds.effectiveThreshold(settings)
            RuntimeConfigOverrides.ensureSpotterSensitivityConfig(modelRoot, wakeThreshold)
            Log.i(
                TAG,
                "runtime configs prepared: room_selected=${!settings.roomName.isNullOrBlank()}, " +
                    "reply_style=${settings.replyStyle.name}, " +
                    "continuation=${settings.conversationContinuationEnabled}, " +
                    "wake_sensitivity=${settings.wakeSensitivity.name}, " +
                    "wake_threshold=${String.format(Locale.US, "%.3f", wakeThreshold)}"
            )
        } catch (error: Exception) {
            Log.e(TAG, "runtime configs failed: ${error.javaClass.simpleName}")
            releaseWakeLock()
            abandonAudioFocus()
            failEngine(
                getString(
                    R.string.assistant_runtime_config_error,
                    error.message ?: error.javaClass.simpleName
                )
            )
            return
        }
        activeExecutionMode = when {
            haEnabled -> HistoryExecutionMode.HA_MCP
            testMcpOn -> HistoryExecutionMode.TEST_MCP
            else -> HistoryExecutionMode.LOCAL
        }
        activeSettings = settings
        lastReplyOutcome = null
        replyOutputController.setMode(settings.replyOutputMode)
        Log.i(
            TAG,
            "engine start: test_mcp=${if (testMcpOn) "on" else "off"}, " +
                "home_assistant=${if (haEnabled) "on" else "off"}, " +
                "reply_mode=${settings.replyOutputMode.name}, " +
                "noise_suppression=${settings.noiseSuppressionEnabled}, " +
                "volume_normalization=${settings.volumeNormalizationEnabled}"
        )
        updateSnapshot { current ->
            current.copy(
                replyOutputMode = settings.replyOutputMode,
                roomName = settings.roomName,
                noiseSuppressionEnabled = settings.noiseSuppressionEnabled,
                volumeNormalizationEnabled = settings.volumeNormalizationEnabled,
                enhanceState = EnhanceState(
                    requestedNoiseSuppression = settings.noiseSuppressionEnabled,
                    requestedNormalization = settings.volumeNormalizationEnabled,
                    modelStatus = EnhanceModelInfo.detect(this@AssistantService),
                ),
            )
        }

        val runtime = NativeRuntimeController(applicationContext, this)
        val accepted = synchronized(engineLock) {
            if (stopping.get() || controller != null) {
                false
            } else {
                controller = runtime
                true
            }
        }
        if (!accepted) {
            runtime.destroy()
            releaseWakeLock()
            abandonAudioFocus()
            return
        }
        runtime.start(
            modelDir = ModelStorage.modelDir(this).absolutePath,
            testMcpUrl = testMcpUrl,
            haUrl = haUrl,
            haToken = haToken,
            caInfoPath = caInfoPath,
            replyOutputMode = settings.replyOutputMode,
            noiseSuppressionEnabled = settings.noiseSuppressionEnabled,
            volumeNormalizationEnabled = settings.volumeNormalizationEnabled,
        )
    }

    /** Освобождает native runtime, микрофон, динамик, WakeLock и аудио-фокус. */
    private fun teardownEngine() {
        closeContinuationWindow(cancelSession = false)
        activeSettings = null
        lastReplyOutcome = null
        stopController()
        releaseWakeLock()
        abandonAudioFocus()
    }

    private fun stopController() {
        val current = synchronized(engineLock) {
            val c = controller
            controller = null
            c
        }
        if (current == null) return
        try {
            current.stop()
        } catch (error: Exception) {
            Log.w(TAG, "native stop failed: ${error.message}")
        }
        try {
            current.destroy()
        } catch (error: Exception) {
            Log.w(TAG, "native destroy failed: ${error.message}")
        }
    }

    private fun failEngine(message: String) {
        if (stopping.get()) return
        diagnosticsRecorder.recordError("engine_error", "kotlin")
        closeContinuationWindow(cancelSession = false)
        activeSettings = null
        lastReplyOutcome = null
        Log.e(TAG, "engine failure: $message")
        val apply = Runnable {
            val errorSnapshot = savedCompactSnapshot(Phase.ERROR, message)
            updateSnapshot { errorSnapshot }
            updateNotification(getString(R.string.notif_text_error, message))
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else mainHandler.post(apply)
        engineExecutor.execute { teardownEngine() }
    }

    private fun stopForegroundAndSelf() {
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            Log.i(TAG, "foreground stopped: notification removed")
        }
        stopSelf()
    }

    // ---- Уведомление и foreground ----

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_description)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
        }
        notificationManager?.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            flags
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            flags
        )
        val stopIcon = Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_assistant)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(stopIcon, getString(R.string.notif_action_stop), stopIntent).build())
            .build()
    }

    private fun startForegroundWithNotification(notification: Notification): Boolean {
        if (foregroundStarted) {
            notificationManager?.notify(NOTIFICATION_ID, notification)
            return true
        }
        return try {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            foregroundStarted = true
            Log.i(TAG, "startForeground: id=$NOTIFICATION_ID type=microphone")
            true
        } catch (error: Exception) {
            Log.e(TAG, "startForeground failed: ${error.javaClass.simpleName}: ${error.message}")
            failEngine(getString(R.string.service_error_foreground))
            false
        }
    }

    private fun updateNotification(text: String) {
        if (!foregroundStarted) return
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    // ---- WakeLock и аудио-фокус ----

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock(): Boolean {
        return try {
            val powerManager = getSystemService(PowerManager::class.java)
            val lock = wakeLock ?: powerManager
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            if (!lock.isHeld) {
                lock.acquire()
                Log.i(TAG, "wake lock acquired: partial")
            }
            true
        } catch (error: Exception) {
            Log.e(TAG, "wake lock acquire failed: ${error.message}")
            false
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        try {
            if (lock.isHeld) {
                lock.release()
                Log.i(TAG, "wake lock released")
            }
        } catch (error: Exception) {
            Log.w(TAG, "wake lock release failed: ${error.message}")
        }
    }

    private fun requestAudioFocus(): Boolean {
        val manager = audioManager ?: return false
        // Повторный запрос после паузы: старый запрос больше не нужен.
        abandonAudioFocus()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change ->
                mainHandler.post { handleAudioFocusChange(change) }
            }
            .build()
        focusRequest = request
        val result = try {
            manager.requestAudioFocus(request)
        } catch (error: Exception) {
            Log.e(TAG, "audio focus request failed: ${error.message}")
            AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }
        Log.i(TAG, "audio focus request result=$result")
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        val request = focusRequest ?: return
        focusRequest = null
        try {
            audioManager?.abandonAudioFocusRequest(request)
            Log.i(TAG, "audio focus abandoned")
        } catch (error: Exception) {
            Log.w(TAG, "audio focus abandon failed: ${error.message}")
        }
    }

    private fun handleAudioFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.i(TAG, "audio focus gained")
                if (pausedForFocus && !stopping.get()) {
                    pausedForFocus = false
                    updateSnapshot { it.copy(phase = Phase.LOADING, ttsPhase = TtsPhase.IDLE) }
                    updateNotification(getString(R.string.notif_text_loading))
                    engineExecutor.execute { startEngineOnWorker() }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                Log.i(TAG, "audio focus lost: transient")
                if (!stopping.get() && !pausedForFocus) {
                    pausedForFocus = true
                    updateSnapshot { it.copy(phase = Phase.PAUSED, ttsPhase = TtsPhase.IDLE) }
                    updateNotification(getString(R.string.notif_text_paused))
                    engineExecutor.execute {
                        stopController()
                        releaseWakeLock()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                Log.i(TAG, "audio focus lost: permanent")
                requestStop("audio_focus_loss")
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.i(TAG, "audio focus duck requested: continue listening")
            }
            else -> Log.i(TAG, "audio focus changed: $change")
        }
    }

    // ---- Колбэки NativeRuntimeController (главный поток) ----

    override fun onEngineLoading() {
        updateSnapshot { it.copy(phase = Phase.LOADING, ttsPhase = TtsPhase.IDLE) }
        updateNotification(getString(R.string.notif_text_loading))
    }

    override fun onEngineReady() {
        Log.i(TAG, "engine ready: continuous listening active")
        val settings = activeSettings
        updateSnapshot {
            it.copy(
                phase = Phase.RUNNING,
                error = null,
                wakeDetected = false,
                ttsPhase = TtsPhase.IDLE,
                replyOutcome = null,
                continuationRemainingSeconds = null,
                replyOutputMode = settings?.replyOutputMode ?: it.replyOutputMode,
                roomName = settings?.roomName ?: it.roomName,
                noiseSuppressionEnabled = settings?.noiseSuppressionEnabled ?: it.noiseSuppressionEnabled,
                volumeNormalizationEnabled = settings?.volumeNormalizationEnabled
                    ?: it.volumeNormalizationEnabled,
            )
        }
        lastReplyOutcome = null
        val historySettings = AssistantSettingsRepository.load(this)
        if (historySettings.commandHistoryEnabled) {
            historyRepository.enforceRetentionAsync(historySettings.commandHistoryRetentionDays)
        }
        updateNotification(getString(R.string.notif_text_listening))
    }

    override fun onEngineError(message: String) {
        finalizePendingHistory(null)
        resetHistoryTurnState()
        failEngine(message)
    }

    override fun onEngineStopped() {
        if (stopping.get() || pausedForFocus || snapshot.phase == Phase.ERROR) return
        finalizePendingHistory(null)
        resetHistoryTurnState()
        closeContinuationWindow(cancelSession = false)
        activeSettings = null
        lastReplyOutcome = null
        updateSnapshot {
            it.copy(
                phase = Phase.IDLE,
                ttsPhase = TtsPhase.IDLE,
                wakeDetected = false,
                continuationRemainingSeconds = null,
                enhanceState = it.enhanceState?.copy(
                    active = false,
                    modelStatus = EnhanceModelInfo.detect(this@AssistantService),
                    fallbackActive = false,
                    fallbackReason = null,
                    fallbackDetail = null,
                    processingMeanMs = null,
                    warmupRemainingChunks = 0,
                ),
            )
        }
        updateNotification(getString(R.string.notif_text_loading))
    }

    override fun onWakeWord(manual: Boolean) {
        if (!manual) {
            closeContinuationWindow(cancelSession = false)
        }
        val source = resolveHistoryWakeSource(manual)
        beginHistoryTurn(source, SystemClock.elapsedRealtimeNanos())
        updateSnapshot { it.copy(wakeDetected = true) }
    }

    override fun onTranscript(text: String) {
        val hadContinuationWake = awaitingContinuationWake
        closeContinuationWindow(cancelSession = false)
        val nowNs = SystemClock.elapsedRealtimeNanos()
        if (!historyTurnActive) {
            val source = when {
                hadContinuationWake -> {
                    awaitingContinuationWake = false
                    HistoryWakeSource.FOLLOW_UP
                }
                clarificationFollowUpUntilNs > 0L && nowNs <= clarificationFollowUpUntilNs -> {
                    clarificationFollowUpUntilNs = 0L
                    HistoryWakeSource.FOLLOW_UP
                }
                else -> HistoryWakeSource.MANUAL
            }
            beginHistoryTurn(source, nowNs)
        }
        if (text.isNotBlank()) historyTranscript = text
        updateSnapshot { it.copy(transcript = text) }
    }

    override fun onReply(text: String) {
        closeContinuationWindow(cancelSession = false)
        if (historyTurnActive) historyAssistantText = text
        updateSnapshot { it.copy(reply = text) }
    }

    override fun onReplyOutcome(outcome: ReplyOutcome) {
        lastReplyOutcome = outcome
        closeContinuationWindow(cancelSession = false)
        updateSnapshot { it.copy(replyOutcome = outcome) }
        val activeController = controller
        val settings = activeSettings
        val beepDuration = replyOutputController.onReplyOutcome(outcome) { durationMs ->
            activeController?.suppressInputFor(durationMs)
        }
        handleHistoryReplyOutcome(outcome, settings, beepDuration)
        if (outcome == ReplyOutcome.CLARIFICATION) {
            clarificationFollowUpUntilNs =
                SystemClock.elapsedRealtimeNanos() + CLARIFICATION_FOLLOW_UP_WINDOW_NS
        }
        if (outcome == ReplyOutcome.SUCCESS && settings?.conversationContinuationEnabled == true) {
            when (settings.replyOutputMode) {
                ReplyOutputMode.SILENT -> scheduleContinuationOpen(0L)
                ReplyOutputMode.BEEP -> scheduleContinuationOpen(
                    beepDuration.coerceAtLeast(0L) + BEEP_TO_CONTINUATION_DELAY_MS
                )
                ReplyOutputMode.VOICE -> Unit // ждём завершения TTS (onTtsStopped)
            }
        }
    }

    override fun onTtsStarted(sampleRate: Int) {
        updateSnapshot { it.copy(ttsPhase = TtsPhase.PLAYING, ttsRate = sampleRate) }
    }

    override fun onTtsPlaybackCompleted(durationMs: Double) {
        diagnosticsRecorder.recordLatency(DiagnosticMetrics.TTS_PLAYBACK, durationMs, "kotlin")
        finalizePendingHistoryOnOutput(ReplyOutputMode.VOICE)
    }

    override fun onDiagnosticEvent(event: DiagnosticEvent) {
        diagnosticsRecorder.recordEvent(event)
        captureHistoryDiagnosticEvent(event)
    }

    override fun onTtsStopped() {
        updateSnapshot { it.copy(ttsPhase = TtsPhase.DONE) }
        finalizePendingHistoryOnOutput(ReplyOutputMode.VOICE)
        val settings = activeSettings
        if (!stopping.get() &&
            snapshot.phase == Phase.RUNNING &&
            lastReplyOutcome == ReplyOutcome.SUCCESS &&
            settings?.conversationContinuationEnabled == true &&
            settings.replyOutputMode == ReplyOutputMode.VOICE
        ) {
            scheduleContinuationOpen(0L)
        }
    }

    private fun scheduleContinuationOpen(delayMs: Long) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { scheduleContinuationOpen(delayMs) }
            return
        }
        mainHandler.removeCallbacks(delayedContinuationOpen)
        if (delayMs <= 0L) {
            openContinuationWindowIfEligible()
        } else {
            mainHandler.postDelayed(delayedContinuationOpen, delayMs)
        }
    }

    private fun openContinuationWindowIfEligible() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { openContinuationWindowIfEligible() }
            return
        }
        val settings = activeSettings ?: return
        if (stopping.get() || !settings.conversationContinuationEnabled) return
        if (lastReplyOutcome != ReplyOutcome.SUCCESS) return
        if (snapshot.phase != Phase.RUNNING) return
        val activeController = controller ?: return
        if (conversationWindow.isOpen) return
        if (!conversationWindow.open(settings.conversationWindowSeconds)) return
        awaitingContinuationWake = true
        activeController.requestManualActivation()
        Log.i(TAG, "conversation window opened: seconds=${settings.conversationWindowSeconds}")
        updateSnapshot { it.copy(continuationRemainingSeconds = conversationWindow.remainingSeconds()) }
        mainHandler.removeCallbacks(continuationTickRunnable)
        mainHandler.postDelayed(continuationTickRunnable, CONTINUATION_TICK_MS)
    }

    private fun updateContinuationWindow() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updateContinuationWindow() }
            return
        }
        if (!conversationWindow.isOpen) {
            if (snapshot.continuationRemainingSeconds != null) {
                updateSnapshot { it.copy(continuationRemainingSeconds = null) }
            }
            return
        }
        if (conversationWindow.consumeExpired()) {
            awaitingContinuationWake = false
            controller?.requestCancelSession()
            Log.i(TAG, "conversation window expired: cancel_session requested")
            updateSnapshot { it.copy(continuationRemainingSeconds = null) }
            return
        }
        val remaining = conversationWindow.remainingSeconds().coerceAtLeast(1)
        if (snapshot.continuationRemainingSeconds != remaining) {
            updateSnapshot { it.copy(continuationRemainingSeconds = remaining) }
        }
        mainHandler.removeCallbacks(continuationTickRunnable)
        mainHandler.postDelayed(continuationTickRunnable, CONTINUATION_TICK_MS)
    }

    private fun closeContinuationWindow(cancelSession: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { closeContinuationWindow(cancelSession) }
            return
        }
        mainHandler.removeCallbacks(delayedContinuationOpen)
        mainHandler.removeCallbacks(continuationTickRunnable)
        val wasOpen = conversationWindow.isOpen
        conversationWindow.close()
        awaitingContinuationWake = false
        if (cancelSession && wasOpen) {
            controller?.requestCancelSession()
        }
        if (snapshot.continuationRemainingSeconds != null) {
            updateSnapshot { it.copy(continuationRemainingSeconds = null) }
        }
    }

    private fun resolveHistoryWakeSource(manual: Boolean): HistoryWakeSource {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val fromContinuation = manual && awaitingContinuationWake
        if (fromContinuation) awaitingContinuationWake = false
        val clarificationActive = clarificationFollowUpUntilNs > 0L && nowNs <= clarificationFollowUpUntilNs
        if (clarificationActive) clarificationFollowUpUntilNs = 0L
        return when {
            fromContinuation -> HistoryWakeSource.FOLLOW_UP
            clarificationActive && !manual -> HistoryWakeSource.FOLLOW_UP
            manual -> HistoryWakeSource.MANUAL
            else -> HistoryWakeSource.WAKE_WORD
        }
    }

    private fun beginHistoryTurn(source: HistoryWakeSource, startNs: Long) {
        finalizePendingHistory(null)
        historyTurnActive = true
        historyWakeSource = source
        historyRoomName = activeSettings?.roomName
        historyStartedAtNs = startNs
        historyTranscript = null
        historyAssistantText = null
        historyAsrMs = null
        historyLlmMs = null
        historyMcpTotalMs = 0.0
        historyHasMcp = false
        historyToolNames.clear()
        historyErrorCode = null
    }

    private fun resetHistoryTurnState() {
        mainHandler.removeCallbacks(historyOutputFallback)
        pendingHistoryEntry = null
        pendingHistoryMode = null
        pendingHistoryOutcomeAtNs = 0L
        historyTurnActive = false
        historyTranscript = null
        historyAssistantText = null
        historyAsrMs = null
        historyLlmMs = null
        historyMcpTotalMs = 0.0
        historyHasMcp = false
        historyToolNames.clear()
        historyErrorCode = null
        awaitingContinuationWake = false
        clarificationFollowUpUntilNs = 0L
    }

    private fun captureHistoryDiagnosticEvent(event: DiagnosticEvent) {
        if (historyTurnActive) {
            when (event.kind) {
                DiagnosticEventKind.LATENCY -> when (event.name) {
                    DiagnosticMetrics.ASR -> event.valueMs?.let {
                        historyAsrMs = Math.round(it).coerceAtLeast(0L)
                    }
                    DiagnosticMetrics.LLM_TOTAL -> event.valueMs?.let {
                        historyLlmMs = Math.round(it).coerceAtLeast(0L)
                    }
                    DiagnosticMetrics.MCP_CALL -> {
                        event.valueMs?.let {
                            historyMcpTotalMs += it
                            historyHasMcp = true
                        }
                        addHistoryTool(event.meta["tool"])
                    }
                }
                DiagnosticEventKind.ERROR -> {
                    addHistoryTool(event.meta["tool"])
                    val code = CommandHistorySanitizer.normalizeErrorCode(event.name)
                    if (code != null && historyErrorCode == null) historyErrorCode = code
                }
            }
            return
        }
        // События того же тика могут прийти после semantic outcome (например, llm_total_ms):
        // докидываем их в ещё не записанную pending-запись.
        val pending = pendingHistoryEntry ?: return
        var updated = pending
        when (event.kind) {
            DiagnosticEventKind.LATENCY -> when (event.name) {
                DiagnosticMetrics.ASR -> event.valueMs?.let {
                    updated = updated.copy(asrLatencyMs = Math.round(it).coerceAtLeast(0L))
                }
                DiagnosticMetrics.LLM_TOTAL -> event.valueMs?.let {
                    updated = updated.copy(llmLatencyMs = Math.round(it).coerceAtLeast(0L))
                }
                DiagnosticMetrics.MCP_CALL -> {
                    event.valueMs?.let {
                        val total = (updated.mcpLatencyMs ?: 0L) + Math.round(it).coerceAtLeast(0L)
                        updated = updated.copy(mcpLatencyMs = total)
                    }
                    val tool = event.meta["tool"]
                    if (!tool.isNullOrBlank()) {
                        val tools = updated.toolNames.toMutableList()
                        val clean = CommandHistorySanitizer.sanitizeToolNames(listOf(tool)).firstOrNull()
                        if (clean != null && tools.size < CommandHistorySanitizer.MAX_TOOL_NAMES && clean !in tools) {
                            tools.add(clean)
                            updated = updated.copy(toolNames = tools)
                        }
                    }
                }
            }
            DiagnosticEventKind.ERROR -> {
                val tool = event.meta["tool"]
                if (!tool.isNullOrBlank()) {
                    val tools = updated.toolNames.toMutableList()
                    val clean = CommandHistorySanitizer.sanitizeToolNames(listOf(tool)).firstOrNull()
                    if (clean != null && tools.size < CommandHistorySanitizer.MAX_TOOL_NAMES && clean !in tools) {
                        tools.add(clean)
                        updated = updated.copy(toolNames = tools)
                    }
                }
                val code = CommandHistorySanitizer.normalizeErrorCode(event.name)
                if (code != null && updated.errorCode == null) {
                    updated = updated.copy(errorCode = code)
                }
            }
        }
        pendingHistoryEntry = updated
    }

    private fun addHistoryTool(raw: String?) {
        if (raw.isNullOrBlank() || historyToolNames.size >= CommandHistorySanitizer.MAX_TOOL_NAMES) return
        val clean = CommandHistorySanitizer.sanitizeToolNames(listOf(raw)).firstOrNull() ?: return
        historyToolNames.add(clean)
    }

    private fun handleHistoryReplyOutcome(
        outcome: ReplyOutcome,
        settings: AssistantSettings?,
        beepDuration: Long,
    ) {
        val turnActive = historyTurnActive
        val transcript = historyTranscript
        val nowNs = SystemClock.elapsedRealtimeNanos()
        historyTurnActive = false
        if (!turnActive || transcript.isNullOrBlank()) return
        val resultType = when (outcome) {
            ReplyOutcome.SUCCESS -> HistoryResultType.SUCCESS
            ReplyOutcome.ERROR -> HistoryResultType.ERROR
            ReplyOutcome.CLARIFICATION -> HistoryResultType.CLARIFICATION
            ReplyOutcome.UNKNOWN -> HistoryResultType.UNKNOWN
        }
        val totalMs = if (historyStartedAtNs > 0L && nowNs >= historyStartedAtNs) {
            (nowNs - historyStartedAtNs) / 1_000_000L
        } else {
            null
        }
        val mcpMs = if (historyHasMcp) Math.round(historyMcpTotalMs).coerceAtLeast(0L) else null
        val errorCode = historyErrorCode ?: if (outcome == ReplyOutcome.ERROR) "reply_error" else null
        val entry = CommandHistoryEntry(
            timestampUtcMs = System.currentTimeMillis(),
            userText = transcript,
            assistantText = historyAssistantText.orEmpty(),
            resultType = resultType,
            executionMode = activeExecutionMode,
            roomName = historyRoomName,
            wakeSource = historyWakeSource,
            totalLatencyMs = totalMs,
            asrLatencyMs = historyAsrMs,
            llmLatencyMs = historyLlmMs,
            mcpLatencyMs = mcpMs,
            outputLatencyMs = null,
            toolNames = historyToolNames.toList(),
            errorCode = errorCode,
        )
        val outputMode = settings?.replyOutputMode ?: ReplyOutputMode.VOICE
        pendingHistoryEntry = entry
        pendingHistoryOutcomeAtNs = nowNs
        pendingHistoryMode = outputMode
        val waitForOutput = when (outputMode) {
            ReplyOutputMode.SILENT -> false
            ReplyOutputMode.BEEP -> beepDuration > 0L
            ReplyOutputMode.VOICE -> true
        }
        mainHandler.removeCallbacks(historyOutputFallback)
        if (waitForOutput) {
            mainHandler.postDelayed(historyOutputFallback, HISTORY_OUTPUT_FALLBACK_MS)
        } else {
            // Короткая задержка нужна, чтобы поймать diagnostic-события того же тика
            // (llm_total_ms и т.п.), которые могут прийти после outcome.
            mainHandler.postDelayed(historyOutputFallback, HISTORY_SETTLE_DELAY_MS)
        }
    }

    private fun finalizePendingHistoryOnOutput(outputMode: ReplyOutputMode) {
        if (pendingHistoryEntry == null || pendingHistoryMode != outputMode) return
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val elapsedMs = if (pendingHistoryOutcomeAtNs > 0L && nowNs >= pendingHistoryOutcomeAtNs) {
            (nowNs - pendingHistoryOutcomeAtNs) / 1_000_000L
        } else {
            null
        }
        finalizePendingHistory(elapsedMs)
    }

    private fun finalizePendingHistory(outputLatencyMs: Long?) {
        val pending = pendingHistoryEntry ?: return
        pendingHistoryEntry = null
        pendingHistoryMode = null
        pendingHistoryOutcomeAtNs = 0L
        mainHandler.removeCallbacks(historyOutputFallback)
        val entry = if (outputLatencyMs != null) pending.copy(outputLatencyMs = outputLatencyMs) else pending
        val settings = AssistantSettingsRepository.load(this)
        if (!settings.commandHistoryEnabled) return
        historyRepository.recordAsync(entry, settings.commandHistoryRetentionDays)
    }

    override fun onMicLevel(percent: Int) {
        updateSnapshot { it.copy(micLevel = percent) }
    }

    override fun onEnhanceStateChanged(state: EnhanceState) {
        val previous = snapshot.enhanceState
        if (state.telemetrySequence > (previous?.telemetrySequence ?: 0L)) {
            val meanMs = state.processingMeanMs
            if (meanMs != null) {
                diagnosticsRecorder.recordLatency(
                    DiagnosticMetrics.NOISE_PROCESSING,
                    meanMs,
                    "enhance",
                    mapOf(
                        "model" to state.modelName,
                        "noise" to state.requestedNoiseSuppression.toString(),
                        "normalization" to state.requestedNormalization.toString(),
                    ),
                )
            }
        }
        if (state.lowPerformanceCount > (previous?.lowPerformanceCount ?: 0)) {
            diagnosticsRecorder.recordError("enhance_low_performance", "enhance")
            Log.w(
                TAG,
                "Enhance low performance: count=${state.lowPerformanceCount} " +
                    "latency_s=${state.lastLowPerformanceLatencySeconds} " +
                    "mean_ms=${state.lastLowPerformanceMeanProcessingMs}"
            )
        }
        if (state.fallbackActive && previous?.fallbackActive != true) {
            diagnosticsRecorder.recordError("enhance_fallback", "enhance")
            Log.w(
                TAG,
                "Enhance fallback to bypass: reason=${state.fallbackReason?.wire} " +
                    "detail=${state.fallbackDetail.orEmpty()}"
            )
        }
        if (state.active != previous?.active ||
            state.fallbackActive != previous?.fallbackActive ||
            state.modelStatus != previous?.modelStatus ||
            state.requestedNoiseSuppression != previous?.requestedNoiseSuppression ||
            state.requestedNormalization != previous?.requestedNormalization
        ) {
            Log.i(
                TAG,
                "Enhance state: active=${state.active} noise=${state.requestedNoiseSuppression} " +
                    "normalization=${state.requestedNormalization} model=${state.modelName} " +
                    "status=${state.modelStatus} fallback=${state.fallbackReason?.wire ?: "none"} " +
                    "low_perf=${state.lowPerformanceCount}"
            )
        }
        updateSnapshot {
            it.copy(
                enhanceState = state,
                noiseSuppressionEnabled = state.requestedNoiseSuppression,
                volumeNormalizationEnabled = state.requestedNormalization,
            )
        }
    }

    private fun savedCompactSnapshot(phase: Phase, error: String? = null): Snapshot {
        val settings = AssistantSettingsRepository.load(this)
        return Snapshot(
            phase = phase,
            error = error,
            replyOutputMode = settings.replyOutputMode,
            roomName = settings.roomName,
            noiseSuppressionEnabled = settings.noiseSuppressionEnabled,
            volumeNormalizationEnabled = settings.volumeNormalizationEnabled,
            enhanceState = EnhanceState(
                requestedNoiseSuppression = settings.noiseSuppressionEnabled,
                requestedNormalization = settings.volumeNormalizationEnabled,
                modelStatus = EnhanceModelInfo.detect(this),
            ),
        )
    }

    private fun updateSnapshot(transform: (Snapshot) -> Snapshot) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updateSnapshot(transform) }
            return
        }
        val updated = transform(snapshot)
        snapshot = updated
        for (listener in listeners.toList()) {
            listener.onSnapshot(updated)
        }
    }

    companion object {
        const val ACTION_START = "com.gigaedge.android.action.START"
        const val ACTION_STOP = "com.gigaedge.android.action.STOP"

        private const val TAG = "GigaEdgeService"
        private const val CHANNEL_ID = "gigaedge_assistant"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TAG = "GigaEdge:Assistant"
        private const val BEEP_TO_CONTINUATION_DELAY_MS = 50L
        private const val CONTINUATION_TICK_MS = 250L
        private const val HISTORY_OUTPUT_FALLBACK_MS = 20_000L
        private const val HISTORY_SETTLE_DELAY_MS = 250L
        private const val CLARIFICATION_FOLLOW_UP_WINDOW_NS = 60_000_000_000L
    }
}
