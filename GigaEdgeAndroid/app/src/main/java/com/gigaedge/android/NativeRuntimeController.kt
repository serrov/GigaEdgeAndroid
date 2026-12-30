package com.gigaedge.android

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.gigaedge.android.diagnostics.DiagnosticEvent
import com.gigaedge.android.diagnostics.NativeDiagnosticParser
import com.gigaedge.android.dialogue.ReplyOutcome
import com.gigaedge.android.enhance.AndroidEnhanceProcessorFactory
import com.gigaedge.android.enhance.EnhanceModelInfo
import com.gigaedge.android.enhance.EnhanceState
import com.gigaedge.android.enhance.NoiseSuppressionController
import com.gigaedge.android.settings.ReplyOutputMode
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Управляет нативным runtime Giga Edge и Android-аудио (этап 10: работает внутри AssistantService).
 *
 * [start] принимает параметры режима интеграции:
 *   * все пустые — локальный диалог этапа 7 без инструментов и сети;
 *   * [testMcpUrl] непустой — Stage 9 Test MCP (virtual_house) по LAN, без токена;
 *   * [haUrl], [haToken], [caInfoPath] непустые — Stage 10 Home Assistant MCP
 *     (токен уходит только в native и дальше в заголовок Authorization; в логи не пишется).
 * Test MCP и Home Assistant взаимоисключающие (проверяется в сервисе и native).
 *
 * Kotlin владеет AudioRecord/AudioTrack, нативная часть владеет графами SDK:
 *   микрофон -> PCM16 16 кГц -> nativePushAudio (тик 50 мс);
 *   nativePollTtsAudio -> PCM16 -> AudioTrack;
 *   nativePollEvent -> распознанный текст / ответ / wake word.
 *
 * Пока проигрывается ответ TTS, в native runtime подаётся тишина вместо микрофона,
 * чтобы собственный голос ассистента не вызвал повторное срабатывание wake word.
 *
 * Остановка сначала освобождает микрофон и динамик, затем уничтожает native runtime.
 */
class NativeRuntimeController(
    context: Context,
    private val listener: Listener,
) {

    private val appContext = context.applicationContext

    interface Listener {
        fun onEngineLoading()
        fun onEngineReady()
        fun onEngineError(message: String)
        fun onEngineStopped()
        fun onWakeWord(manual: Boolean)
        fun onTranscript(text: String)
        fun onReply(text: String)
        fun onReplyOutcome(outcome: ReplyOutcome)
        fun onTtsStarted(sampleRate: Int)
        fun onTtsStopped()
        fun onTtsPlaybackCompleted(durationMs: Double)
        fun onDiagnosticEvent(event: DiagnosticEvent)
        fun onMicLevel(percent: Int)
        fun onEnhanceStateChanged(state: EnhanceState)
    }

    private enum class State { IDLE, LOADING, RUNNING }

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var state = State.IDLE

    @Volatile
    private var handle = 0L

    @Volatile
    private var running = false

    private var cancelRequested = false

    @Volatile
    private var destroyed = false

    @Volatile
    private var activeRecord: AudioRecord? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var noiseSuppressionDesired = false

    @Volatile
    private var normalizationDesired = false

    @Volatile
    private var noiseController: NoiseSuppressionController? = null

    @Volatile
    private var enhanceState = EnhanceState()

    /** Этап 8: один Processor на audio session, создаётся/закрывается в micLoop. */
    private fun createNoiseController(): NoiseSuppressionController {
        val initialStatus = EnhanceModelInfo.detect(appContext)
        val controller = NoiseSuppressionController(
            processorFactory = AndroidEnhanceProcessorFactory(appContext),
            detectModelStatus = { EnhanceModelInfo.detect(appContext) },
            sampleRateHz = RECORD_RATE,
            chunkFrames = CHUNK_SAMPLES,
            initialNoiseSuppression = noiseSuppressionDesired,
            initialNormalization = normalizationDesired,
            onStateChanged = { state -> publishEnhanceState(state) },
        )
        enhanceState = enhanceState.copy(
            requestedNoiseSuppression = noiseSuppressionDesired,
            requestedNormalization = normalizationDesired,
            modelStatus = initialStatus,
        )
        return controller
    }

    private fun publishEnhanceState(state: EnhanceState) {
        enhanceState = state
        post { listener.onEnhanceStateChanged(state) }
    }

    fun currentEnhanceState(): EnhanceState = enhanceState

    /** Живое переключение шумоподавления: применяется на следующем 50-мс чанке micLoop. */
    fun setNoiseSuppressionEnabled(enabled: Boolean) {
        noiseSuppressionDesired = enabled
        val controller = noiseController
        if (controller != null) {
            controller.setNoiseSuppressionEnabled(enabled)
        } else {
            enhanceState = enhanceState.copy(requestedNoiseSuppression = enabled)
        }
    }

    /** Живое переключение нормализации громкости Enhance. */
    fun setNormalizationEnabled(enabled: Boolean) {
        normalizationDesired = enabled
        val controller = noiseController
        if (controller != null) {
            controller.setNormalizationEnabled(enabled)
        } else {
            enhanceState = enhanceState.copy(requestedNormalization = enabled)
        }
    }

    /** До этого момента (elapsedRealtime) микрофон в native runtime заменяется тишиной. */
    @Volatile
    private var suppressMicUntilMs = 0L

    private var micThread: Thread? = null
    private var ttsThread: Thread? = null
    private var eventThread: Thread? = null

    val isActive: Boolean
        get() = state != State.IDLE

    val isLoading: Boolean
        get() = state == State.LOADING

    fun start(
        modelDir: String,
        testMcpUrl: String = "",
        haUrl: String = "",
        haToken: String = "",
        caInfoPath: String = "",
        replyOutputMode: ReplyOutputMode = ReplyOutputMode.VOICE,
        noiseSuppressionEnabled: Boolean = false,
        volumeNormalizationEnabled: Boolean = false,
    ) {
        synchronized(lock) {
            if (state != State.IDLE) return
            state = State.LOADING
            cancelRequested = false
        }
        noiseSuppressionDesired = noiseSuppressionEnabled
        normalizationDesired = volumeNormalizationEnabled
        enhanceState = EnhanceState(
            requestedNoiseSuppression = noiseSuppressionEnabled,
            requestedNormalization = volumeNormalizationEnabled,
            modelStatus = EnhanceModelInfo.detect(appContext),
        )
        post { listener.onEnhanceStateChanged(enhanceState) }
        // start() может вызываться из фонового потока сервиса: все колбэки listener
        // должны приходить только в главный поток.
        post { listener.onEngineLoading() }
        Log.i(
            TAG,
            when {
                haUrl.isNotEmpty() -> "engine start: Stage 10 Home Assistant MCP enabled (token used, not logged)"
                testMcpUrl.isNotEmpty() -> "engine start: Stage 9 Test MCP enabled, no token"
                else -> "engine start: local dialogue, no MCP, no network"
            }
        )
        Log.i(TAG, "engine start: reply_mode=${replyOutputMode.name}")

        Thread(
            { loadAndRun(modelDir, testMcpUrl, haUrl, haToken, caInfoPath, replyOutputMode) },
            "GigaEdgeEngineLoad"
        ).apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Техническая сводка интеграции для экрана настроек Home Assistant (JSON, без токена).
     * Вызывается с главного потока; lock защищает handle от одновременного destroy().
     */
    fun integrationInfo(): String {
        synchronized(lock) {
            val current = handle
            if (current == 0L || state != State.RUNNING) return ""
            return try {
                NativeEngine.nativeIntegrationInfo(current)
            } catch (error: Exception) {
                Log.w(TAG, "nativeIntegrationInfo failed: ${error.message}")
                ""
            }
        }
    }

    /** Диагностика spotter (JSON); пустая строка, если движок не запущен. */
    fun wakeDiagnostics(): String {
        synchronized(lock) {
            val current = handle
            if (current == 0L || state != State.RUNNING) return ""
            return try {
                NativeEngine.nativeGetWakeDiagnostics(current)
            } catch (error: Exception) {
                Log.w(TAG, "nativeGetWakeDiagnostics failed: ${error.message}")
                ""
            }
        }
    }

    fun stop() {
        val currentHandle: Long
        val currentState: State
        synchronized(lock) {
            cancelRequested = true
            running = false
            currentHandle = handle
            handle = 0L
            currentState = state
            if (currentState == State.RUNNING) {
                state = State.IDLE
            }
        }

        // Loading owns the handle until it publishes it; it will destroy the runtime itself.
        if (currentState == State.LOADING) return
        if (currentHandle == 0L) return

        try {
            NativeEngine.nativeStop(currentHandle)
        } catch (error: Exception) {
            Log.w(TAG, "nativeStop failed: ${error.message}")
        }
        joinThread(micThread)
        joinThread(ttsThread)
        joinThread(eventThread)
        micThread = null
        ttsThread = null
        eventThread = null
        try {
            noiseController?.close()
        } catch (_: Throwable) {
        }
        noiseController = null
        releaseAudio()
        try {
            NativeEngine.nativeDestroy(currentHandle)
        } catch (error: Exception) {
            Log.w(TAG, "nativeDestroy failed: ${error.message}")
        }
        state = State.IDLE
        post { listener.onEngineStopped() }
    }

    fun destroy() {
        destroyed = true
        stop()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun loadAndRun(
        modelDir: String,
        testMcpUrl: String,
        haUrl: String,
        haToken: String,
        caInfoPath: String,
        replyOutputMode: ReplyOutputMode
    ) {
        val createdHandle = try {
            NativeEngine.nativeCreate(modelDir, testMcpUrl, haUrl, haToken, caInfoPath, replyOutputMode.name)
        } catch (error: Throwable) {
            // Не логируем аргументы/стек с токеном: только класс ошибки.
            Log.e(TAG, "nativeCreate threw: ${error.javaClass.simpleName}")
            0L
        }

        if (createdHandle == 0L) {
            val message = runCatching { NativeEngine.nativeLastError() }
                .getOrNull()
                .orEmpty()
                .ifBlank { "nativeCreate failed" }
            synchronized(lock) { state = State.IDLE }
            post { listener.onEngineError(message) }
            return
        }

        val accepted = synchronized(lock) {
            if (state == State.LOADING && !cancelRequested) {
                handle = createdHandle
                state = State.RUNNING
                true
            } else {
                false
            }
        }
        if (!accepted) {
            NativeEngine.nativeDestroy(createdHandle)
            synchronized(lock) { state = State.IDLE }
            post { listener.onEngineStopped() }
            return
        }

        val started = try {
            NativeEngine.nativeStart(createdHandle)
        } catch (error: Throwable) {
            Log.e(TAG, "nativeStart threw", error)
            false
        }
        if (!started) {
            val message = runCatching { NativeEngine.nativeLastError() }
                .getOrNull()
                .orEmpty()
                .ifBlank { "nativeStart failed" }
            synchronized(lock) {
                handle = 0L
                state = State.IDLE
            }
            NativeEngine.nativeDestroy(createdHandle)
            post { listener.onEngineError(message) }
            return
        }

        running = true
        post { listener.onEngineReady() }

        eventThread = Thread({ eventLoop(createdHandle) }, "GigaEdgeEvents").apply {
            isDaemon = true
            start()
        }
        if (replyOutputMode == ReplyOutputMode.VOICE) {
            ttsThread = Thread({ ttsLoop(createdHandle) }, "GigaEdgeTts").apply {
                isDaemon = true
                start()
            }
        } else {
            ttsThread = null
        }
        micThread = Thread({ micLoop(createdHandle) }, "GigaEdgeMic").apply {
            isDaemon = true
            start()
        }
    }

    @SuppressLint("MissingPermission") // RECORD_AUDIO проверяется в MainActivity до start().
    private fun micLoop(engineHandle: Long) {
        val record = openAudioRecord()
        if (record == null) {
            reportRuntimeError("не удалось инициализировать AudioRecord (16 кГц, моно, PCM16)")
            return
        }
        activeRecord = record

        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("AudioRecord не перешёл в состояние записи")
            }
            Log.i(TAG, "AudioRecord started: 16000 Hz, mono, PCM16")

            val controller = createNoiseController()
            noiseController = controller
            publishEnhanceState(controller.state)
            Log.i(
                TAG,
                "Enhance controller ready: noise=${noiseSuppressionDesired}, " +
                    "normalization=${normalizationDesired}, model_status=${controller.state.modelStatus}"
            )

            val chunk = ShortArray(CHUNK_SAMPLES)
            val silence = ShortArray(CHUNK_SAMPLES)
            var filled = 0
            var lastLevelMs = 0L
            var sumSquares = 0.0
            var counted = 0
            var micMutedLogged = false

            while (running && handle == engineHandle) {
                val read = record.read(chunk, filled, chunk.size - filled, AudioRecord.READ_BLOCKING)
                if (read < 0) {
                    throw IllegalStateException("AudioRecord.read() вернул $read")
                }
                if (read == 0) continue

                for (index in filled until filled + read) {
                    val sample = chunk[index].toInt()
                    sumSquares += sample.toDouble() * sample.toDouble()
                }
                counted += read
                filled += read

                val now = SystemClock.elapsedRealtime()
                if (now - lastLevelMs >= LEVEL_INTERVAL_MS) {
                    lastLevelMs = now
                    val rms = if (counted > 0) sqrt(sumSquares / counted) else 0.0
                    val level = ((rms / 32768.0) * 400.0).roundToInt().coerceIn(0, 100)
                    post { listener.onMicLevel(level) }
                    sumSquares = 0.0
                    counted = 0
                }

                if (filled == chunk.size) {
                    val inputPcm: ShortArray
                    if (SystemClock.elapsedRealtime() < suppressMicUntilMs) {
                        if (!micMutedLogged) {
                            micMutedLogged = true
                            Log.i(TAG, "mic input muted during reply playback")
                        }
                        inputPcm = silence
                    } else {
                        if (micMutedLogged) {
                            micMutedLogged = false
                            Log.i(TAG, "mic input restored after reply playback")
                        }
                        inputPcm = chunk
                    }
                    // Единственный microphone pipeline: при выключенном Enhance controller
                    // возвращает тот же массив PCM16 (byte-for-byte bypass); иначе —
                    // PCM16 -> FloatArray -> Processor -> FloatArray -> PCM16 на этом же потоке.
                    val processed = try {
                        controller.process(inputPcm, CHUNK_SAMPLES)
                    } catch (_: Throwable) {
                        inputPcm
                    }
                    NativeEngine.nativePushAudio(engineHandle, processed, processed.size)
                    filled = 0
                }
            }
        } catch (error: Exception) {
            if (running) {
                Log.e(TAG, "microphone loop failed", error)
                reportRuntimeError(error.message ?: error.javaClass.simpleName)
            }
        } finally {
            val controller = noiseController
            if (controller != null) {
                try {
                    controller.close()
                    Log.i(
                        TAG,
                        "Enhance processor closed: status=${controller.state.modelStatus}, " +
                            "fallback=${controller.state.fallbackReason?.wire ?: "none"}"
                    )
                } catch (error: Throwable) {
                    Log.w(TAG, "Enhance close failed: ${error.javaClass.simpleName}")
                }
                if (noiseController === controller) noiseController = null
            }
            try {
                record.stop()
            } catch (_: IllegalStateException) {
            }
            try {
                record.release()
            } catch (error: Exception) {
                Log.w(TAG, "AudioRecord.release failed: ${error.message}")
            }
            if (activeRecord === record) activeRecord = null
            Log.i(TAG, "AudioRecord released")
        }
    }

    private fun ttsLoop(engineHandle: Long) {
        var track: AudioTrack? = null
        var trackRate = 0
        var lastDataAt = 0L
        var playbackMs = 0.0

        try {
            while (running && handle == engineHandle) {
                val pcm = NativeEngine.nativePollTtsAudio(engineHandle, TTS_POLL_TIMEOUT_MS)
                if (pcm == null || pcm.isEmpty()) {
                    if (track != null && SystemClock.elapsedRealtime() - lastDataAt > TTS_IDLE_RELEASE_MS) {
                        releaseTrack(track)
                        track = null
                        trackRate = 0
                        suppressMicUntilMs = maxOf(
                            suppressMicUntilMs,
                            SystemClock.elapsedRealtime() + TTS_MIC_MUTE_GRACE_MS
                        )
                        if (playbackMs > 0.0) {
                            val durationMs = playbackMs
                            playbackMs = 0.0
                            post { listener.onTtsPlaybackCompleted(durationMs) }
                        }
                        post { listener.onTtsStopped() }
                    }
                    continue
                }

                val rate = NativeEngine.nativeGetTtsSampleRate(engineHandle)
                    .takeIf { it > 0 } ?: TTS_DEFAULT_RATE
                if (track == null || rate != trackRate) {
                    releaseTrack(track)
                    track = createTrack(rate)
                    trackRate = rate
                    if (track == null) {
                        throw IllegalStateException("не удалось инициализировать AudioTrack ($rate Гц, моно, PCM16)")
                    }
                    track.play()
                    Log.i(TAG, "AudioTrack started: $rate Hz, mono, PCM16")
                    post { listener.onTtsStarted(rate) }
                }

                val nowMs = SystemClock.elapsedRealtime()
                lastDataAt = nowMs
                suppressMicUntilMs = maxOf(suppressMicUntilMs, nowMs + TTS_MIC_MUTE_MS)
                var offset = 0
                while (offset < pcm.size && running && handle == engineHandle) {
                    val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) {
                        throw IllegalStateException("AudioTrack.write() вернул $written")
                    }
                    offset += written
                }
                if (rate > 0 && offset > 0) {
                    // Реальная длительность переданного в AudioTrack PCM этого хода (не задержка).
                    playbackMs += offset * 1000.0 / rate
                }
            }
        } catch (error: Exception) {
            if (running) {
                Log.e(TAG, "TTS playback failed", error)
                reportRuntimeError(error.message ?: error.javaClass.simpleName)
            }
        } finally {
            releaseTrack(track)
            if (track != null) {
                suppressMicUntilMs = maxOf(
                    suppressMicUntilMs,
                    SystemClock.elapsedRealtime() + TTS_MIC_MUTE_GRACE_MS
                )
                if (playbackMs > 0.0) {
                    val durationMs = playbackMs
                    playbackMs = 0.0
                    post { listener.onTtsPlaybackCompleted(durationMs) }
                }
                post { listener.onTtsStopped() }
            }
        }
    }

    private fun eventLoop(engineHandle: Long) {
        while (running && handle == engineHandle) {
            val event = try {
                NativeEngine.nativePollEvent(engineHandle)
            } catch (error: Exception) {
                Log.e(TAG, "nativePollEvent failed: ${error.message}")
                null
            }
            if (event == null) {
                try {
                    Thread.sleep(EVENT_POLL_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
                continue
            }

            val kind = event.getOrNull(0).orEmpty()
            val text = event.getOrNull(1).orEmpty()
            post {
                when (kind) {
                    "wake" -> listener.onWakeWord(text == "manual")
                    "query" -> listener.onTranscript(text)
                    "reply" -> listener.onReply(text)
                    "outcome" -> listener.onReplyOutcome(parseOutcome(text))
                    "diag" -> NativeDiagnosticParser.parse(text)?.let { listener.onDiagnosticEvent(it) }
                    "error" -> listener.onEngineError(text)
                    else -> Unit
                }
            }
        }
    }

    private fun reportRuntimeError(message: String) {
        running = false
        post { listener.onEngineError(message) }
    }

    /** Запрашивает одно manual_activation на следующем 50-мс тике (окно продолжения диалога). */
    fun requestManualActivation() {
        val current = handle
        if (current == 0L || state != State.RUNNING) return
        try {
            NativeEngine.nativeRequestManualActivation(current)
        } catch (error: Exception) {
            Log.w(TAG, "nativeRequestManualActivation failed: ${error.message}")
        }
    }

    /** Запрашивает cancel_session на следующем тике (истечение окна продолжения). */
    fun requestCancelSession() {
        val current = handle
        if (current == 0L || state != State.RUNNING) return
        try {
            NativeEngine.nativeRequestCancelSession(current)
        } catch (error: Exception) {
            Log.w(TAG, "nativeRequestCancelSession failed: ${error.message}")
        }
    }

    /** Глушит микрофон на время дополнительного звукового вывода (например, BEEP-сигнала). */
    fun suppressInputFor(durationMs: Long) {
        if (durationMs <= 0L) return
        suppressMicUntilMs = maxOf(
            suppressMicUntilMs,
            SystemClock.elapsedRealtime() + durationMs
        )
    }

    private fun parseOutcome(text: String): ReplyOutcome =
        runCatching { ReplyOutcome.valueOf(text) }.getOrDefault(ReplyOutcome.UNKNOWN)

    private fun openAudioRecord(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            RECORD_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            Log.e(TAG, "getMinBufferSize failed: $minBuffer")
            return null
        }
        val bufferBytes = max(minBuffer, RECORD_RATE / 5 * 2)
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RECORD_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        return try {
            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord not initialized: state=${record.state}")
                record.release()
                null
            } else {
                if (record.sampleRate != RECORD_RATE) {
                    Log.w(TAG, "AudioRecord actual rate is ${record.sampleRate}, expected $RECORD_RATE")
                }
                record
            }
        } catch (error: Exception) {
            Log.e(TAG, "AudioRecord init failed", error)
            null
        }
    }

    private fun createTrack(sampleRate: Int): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            Log.e(TAG, "AudioTrack.getMinBufferSize failed: $minBuffer")
            return null
        }
        val bufferBytes = max(minBuffer, sampleRate / 5 * 2)
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        return try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "AudioTrack not initialized: state=${track.state}")
                track.release()
                null
            } else {
                activeTrack = track
                track
            }
        } catch (error: Exception) {
            Log.e(TAG, "AudioTrack init failed", error)
            null
        }
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        try {
            track.stop()
        } catch (_: IllegalStateException) {
        }
        try {
            track.release()
        } catch (error: Exception) {
            Log.w(TAG, "AudioTrack.release failed: ${error.message}")
        }
        if (activeTrack === track) activeTrack = null
        Log.i(TAG, "AudioTrack released")
    }

    private fun releaseAudio() {
        activeRecord?.let { record ->
            try {
                record.release()
            } catch (_: Exception) {
            }
        }
        activeRecord = null
        releaseTrack(activeTrack)
    }

    private fun joinThread(thread: Thread?) {
        if (thread == null) return
        try {
            thread.join(THREAD_JOIN_TIMEOUT_MS)
            if (thread.isAlive) {
                thread.interrupt()
                thread.join(THREAD_INTERRUPT_JOIN_TIMEOUT_MS)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun post(block: () -> Unit) {
        if (!destroyed) {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "GigaEdgeRuntime"
        private const val RECORD_RATE = 16_000
        private const val CHUNK_SAMPLES = 800 // 50 мс
        private const val TTS_DEFAULT_RATE = 24_000
        private const val TTS_POLL_TIMEOUT_MS = 200
        private const val TTS_IDLE_RELEASE_MS = 400L
        private const val TTS_MIC_MUTE_MS = 700L
        private const val TTS_MIC_MUTE_GRACE_MS = 700L
        private const val EVENT_POLL_INTERVAL_MS = 50L
        private const val LEVEL_INTERVAL_MS = 100L
        private const val THREAD_JOIN_TIMEOUT_MS = 1_500L
        private const val THREAD_INTERRUPT_JOIN_TIMEOUT_MS = 500L
    }
}
