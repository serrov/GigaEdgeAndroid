package com.gigaedge.android.enhance

import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

enum class EnhanceFallbackReason(val wire: String) {
    MODEL_MISSING("model_missing"),
    INIT_ERROR("init_error"),
    PROCESS_ERROR("process_error"),
    LOW_PERFORMANCE("low_performance"),
}

/**
 * Состояние Enhance для UI/диагностики. Без аудио/транскриптов; только статусы, счётчики и
 * средние задержки обработки.
 */
data class EnhanceState(
    val requestedNoiseSuppression: Boolean = false,
    val requestedNormalization: Boolean = false,
    val active: Boolean = false,
    val modelStatus: EnhanceModelStatus = EnhanceModelStatus.MISSING,
    val fallbackActive: Boolean = false,
    val fallbackReason: EnhanceFallbackReason? = null,
    val fallbackDetail: String? = null,
    val lowPerformanceCount: Int = 0,
    val lastLowPerformanceLatencySeconds: Double? = null,
    val lastLowPerformanceMeanProcessingMs: Double? = null,
    val processingMeanMs: Double? = null,
    val telemetrySequence: Long = 0L,
    val warmupRemainingChunks: Int = 0,
    val modelName: String = EnhanceModelInfo.MODEL_NAME,
    val modelSizeBytes: Long = EnhanceModelInfo.ASSET_SIZE_BYTES,
) {
    val requestedActive: Boolean
        get() = requestedNoiseSuppression || requestedNormalization
}

/**
 * Владелец Enhance Processor на одну audio session (micLoop в NativeRuntimeController).
 *
 * - При выключенных noise suppression и normalization не создаёт Processor и возвращает
 *   исходный PCM16 без изменений (byte-for-byte bypass).
 * - При включении лениво создаёт один Processor, переиспользует его при toggle-переключениях
 *   и закрывает при Stop/ошибке/перегрузке.
 * - process() вызывается только из mic-потока; конфигурация обновляется через volatile-флаги
 *   и применяется на границе следующего 50-мс чанка.
 * - Ошибка создания/setFeatures/process/telemetry или low-performance event переводят поток
 *   на raw PCM bypass без остановки ассистента; причина сохраняется в состоянии для UI.
 */
class NoiseSuppressionController(
    private val processorFactory: EnhanceProcessorFactory,
    private val detectModelStatus: () -> EnhanceModelStatus,
    private val sampleRateHz: Int = AudioPreprocessor.DEFAULT_SAMPLE_RATE_HZ,
    private val chunkFrames: Int = AudioPreprocessor.DEFAULT_CHUNK_FRAMES,
    private val minLatencySeconds: Double = AudioPreprocessor.DEFAULT_MIN_LATENCY_SECONDS,
    initialNoiseSuppression: Boolean = false,
    initialNormalization: Boolean = false,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val telemetryIntervalMs: Long = DEFAULT_TELEMETRY_INTERVAL_MS,
    private val onStateChanged: (EnhanceState) -> Unit = {},
) {
    @Volatile
    private var desiredNoiseSuppression = initialNoiseSuppression

    @Volatile
    private var desiredNormalization = initialNormalization

    private val ioLock = Any()
    private val notifyLock = Any()

    private var closed = false
    private var processor: EnhanceProcessor? = null
    private var preprocessor: AudioPreprocessor? = null
    private var appliedNoiseSuppression: Boolean? = null
    private var appliedNormalization: Boolean? = null
    private var wasProcessingActive = false

    private var modelStatus: EnhanceModelStatus = detectStatusSafely()
    private var fallbackActive = false
    private var fallbackReason: EnhanceFallbackReason? = null
    private var fallbackDetail: String? = null
    private var failedNoiseSuppression: Boolean? = null
    private var failedNormalization: Boolean? = null
    private var lowPerformanceCount = 0
    private var lastLowPerformanceLatencySeconds: Double? = null
    private var lastLowPerformanceMeanProcessingMs: Double? = null
    private var processingMeanMs: Double? = null
    private var telemetrySequence = 0L
    private var lastTelemetry = EnhanceTelemetry()
    private var lastTelemetryAtMs: Long? = null

    // Заполняется синхронно из callback SDK во время process() на mic-потоке.
    private var lowPerformancePending = false
    private var pendingLowPerformanceEvent: EnhanceLowPerformanceEvent? = null

    private val stateRef = AtomicReference(EnhanceState())
    private var lastNotifiedState: EnhanceState = EnhanceState()

    init {
        val initial = buildStateLocked(active = false, warmup = 0)
        stateRef.set(initial)
        lastNotifiedState = initial
    }

    val state: EnhanceState
        get() = stateRef.get()

    /** Меняет желаемый режим; применяется на следующем чанке в mic-потоке. */
    fun setNoiseSuppressionEnabled(enabled: Boolean) {
        desiredNoiseSuppression = enabled
        stateRef.updateAndGet { it.copy(requestedNoiseSuppression = enabled) }
    }

    /** Отдельная опция нормализации громкости (Features.normalization). */
    fun setNormalizationEnabled(enabled: Boolean) {
        desiredNormalization = enabled
        stateRef.updateAndGet { it.copy(requestedNormalization = enabled) }
    }

    fun process(pcm16: ShortArray, frames: Int): ShortArray {
        var stateUpdate: EnhanceState? = null
        val result = synchronized(ioLock) {
            if (closed) {
                return pcm16
            }
            val (output, updated) = processLocked(pcm16, frames)
            stateUpdate = updated
            output
        }
        stateUpdate?.let { notifyIfChanged(it) }
        return result
    }

    fun close() {
        var stateUpdate: EnhanceState? = null
        synchronized(ioLock) {
            if (closed) return
            closed = true
            closeProcessorLocked()
            wasProcessingActive = false
            processingMeanMs = null
            stateUpdate = updateStateLocked(active = false, warmup = 0)
        }
        stateUpdate?.let { notifyIfChanged(it) }
    }

    private fun processLocked(pcm16: ShortArray, frames: Int): Pair<ShortArray, EnhanceState?> {
        val wantNoise = desiredNoiseSuppression
        val wantNorm = desiredNormalization
        val wantActive = wantNoise || wantNorm

        if (!wantActive) {
            return disableLocked(pcm16)
        }

        // После ошибки/перегрузки не пытаемся создать Processor на каждом чанке до изменения
        // настроек или нового запуска ассистента: работаем на raw PCM bypass.
        if (fallbackActive &&
            failedNoiseSuppression == wantNoise &&
            failedNormalization == wantNorm
        ) {
            return pcm16 to null
        }
        if (fallbackActive) {
            // Пользователь изменил конфигурацию (например, выключил/включил опцию) — retry.
            clearFallbackLocked()
        }

        if (processor == null) {
            modelStatus = detectStatusSafely()
            if (modelStatus == EnhanceModelStatus.MISSING) {
                markFallbackLocked(EnhanceFallbackReason.MODEL_MISSING, detail = null)
                return pcm16 to updateStateLocked(active = false, warmup = 0)
            }
            if (modelStatus == EnhanceModelStatus.ERROR) {
                markFallbackLocked(EnhanceFallbackReason.INIT_ERROR, detail = "model status unavailable")
                return pcm16 to updateStateLocked(active = false, warmup = 0)
            }
            try {
                val created = processorFactory.create(sampleRateHz)
                created.onLowPerformance = { event ->
                    lowPerformancePending = true
                    pendingLowPerformanceEvent = event
                }
                processor = created
                preprocessor = AudioPreprocessor(
                    processor = created,
                    sampleRateHz = sampleRateHz,
                    chunkFrames = chunkFrames,
                    minLatencySeconds = minLatencySeconds,
                )
                appliedNoiseSuppression = null
                appliedNormalization = null
                lastTelemetry = EnhanceTelemetry()
                lastTelemetryAtMs = null
            } catch (error: Throwable) {
                closeProcessorLocked()
                markFallbackLocked(EnhanceFallbackReason.INIT_ERROR, safeDetail(error))
                return pcm16 to updateStateLocked(active = false, warmup = 0)
            }
        }

        val activeProcessor = processor
        val activePreprocessor = preprocessor
        if (activeProcessor == null || activePreprocessor == null) {
            markFallbackLocked(EnhanceFallbackReason.INIT_ERROR, detail = "processor unavailable")
            return pcm16 to updateStateLocked(active = false, warmup = 0)
        }

        if (appliedNoiseSuppression != wantNoise || appliedNormalization != wantNorm) {
            try {
                activeProcessor.setFeatures(
                    normalization = wantNorm,
                    noiseSuppression = if (wantNoise) EnhanceModelInfo.MODEL_NAME else null,
                )
                appliedNoiseSuppression = wantNoise
                appliedNormalization = wantNorm
                activePreprocessor.resetWarmup()
                // setFeatures() очищает буферы и congestion state; телеметрия кумулятивная.
                lastTelemetry = activeProcessor.telemetry()
                lastTelemetryAtMs = clockMs()
            } catch (error: Throwable) {
                closeProcessorLocked()
                markFallbackLocked(EnhanceFallbackReason.INIT_ERROR, safeDetail(error))
                return pcm16 to updateStateLocked(active = false, warmup = 0)
            }
        }

        lowPerformancePending = false
        pendingLowPerformanceEvent = null

        val processed: ShortArray
        try {
            processed = activePreprocessor.process(pcm16, frames)
        } catch (error: Throwable) {
            closeProcessorLocked()
            markFallbackLocked(EnhanceFallbackReason.PROCESS_ERROR, safeDetail(error))
            return pcm16 to updateStateLocked(active = false, warmup = 0)
        }

        if (lowPerformancePending) {
            val event = pendingLowPerformanceEvent
            lowPerformancePending = false
            pendingLowPerformanceEvent = null
            closeProcessorLocked()
            lowPerformanceCount += 1
            lastLowPerformanceLatencySeconds = event?.currentLatencySeconds
            lastLowPerformanceMeanProcessingMs = event?.meanProcessingTimeMs
            markFallbackLocked(
                EnhanceFallbackReason.LOW_PERFORMANCE,
                detail = event?.let {
                    String.format(Locale.US, "latency=%.3fs refills=%d", it.currentLatencySeconds, it.refillCount)
                },
            )
            // Текущий чанк не отдаём как обработанный: сразу raw PCM bypass.
            return pcm16 to updateStateLocked(active = false, warmup = 0)
        }

        val telemetryOk = sampleTelemetryLocked(activeProcessor)
        if (!telemetryOk) {
            return pcm16 to updateStateLocked(active = false, warmup = 0)
        }

        wasProcessingActive = true
        return processed to updateStateLocked(
            active = true,
            warmup = activePreprocessor.warmupChunksRemaining,
        )
    }

    private fun disableLocked(pcm16: ShortArray): Pair<ShortArray, EnhanceState?> {
        val hadFallback = fallbackActive
        var changed = wasProcessingActive || hadFallback ||
            failedNoiseSuppression != null || failedNormalization != null
        val activeProcessor = processor
        if (activeProcessor != null &&
            (appliedNoiseSuppression == true || appliedNormalization == true)
        ) {
            try {
                activeProcessor.setFeatures(normalization = false, noiseSuppression = null)
            } catch (_: Throwable) {
                closeProcessorLocked()
            }
            appliedNoiseSuppression = false
            appliedNormalization = false
            preprocessor?.resetWarmup()
            processingMeanMs = null
            wasProcessingActive = false
            changed = true
        }
        wasProcessingActive = false
        clearFallbackLocked()
        if (hadFallback) changed = true
        if (changed) {
            // При выключении показываем фактическое состояние модели, а не старую ошибку сессии.
            modelStatus = detectStatusSafely()
        }
        val current = stateRef.get()
        if (changed ||
            current.requestedNoiseSuppression != desiredNoiseSuppression ||
            current.requestedNormalization != desiredNormalization ||
            current.active ||
            current.fallbackActive
        ) {
            return pcm16 to updateStateLocked(active = false, warmup = 0)
        }
        return pcm16 to null
    }

    private fun sampleTelemetryLocked(activeProcessor: EnhanceProcessor): Boolean {
        val now = clockMs()
        val lastAt = lastTelemetryAtMs
        if (lastAt == null) {
            lastTelemetryAtMs = now
            return true
        }
        if (now - lastAt < telemetryIntervalMs) return true
        return try {
            val current = activeProcessor.telemetry()
            val delta = current.minus(lastTelemetry)
            lastTelemetry = current
            lastTelemetryAtMs = now
            val intervalMean = delta.noiseSuppressionMeanMs ?: delta.normalizationMeanMs
            if (intervalMean != null) {
                processingMeanMs = intervalMean
                telemetrySequence += 1
            }
            true
        } catch (error: Throwable) {
            closeProcessorLocked()
            markFallbackLocked(EnhanceFallbackReason.PROCESS_ERROR, safeDetail(error))
            false
        }
    }

    private fun markFallbackLocked(reason: EnhanceFallbackReason, detail: String?) {
        fallbackActive = true
        fallbackReason = reason
        fallbackDetail = detail
        failedNoiseSuppression = desiredNoiseSuppression
        failedNormalization = desiredNormalization
        wasProcessingActive = false
        processingMeanMs = null
        when (reason) {
            EnhanceFallbackReason.MODEL_MISSING -> modelStatus = EnhanceModelStatus.MISSING
            EnhanceFallbackReason.INIT_ERROR,
            EnhanceFallbackReason.PROCESS_ERROR -> modelStatus = EnhanceModelStatus.ERROR
            EnhanceFallbackReason.LOW_PERFORMANCE -> Unit // модель исправна, проблема в нагрузке
        }
    }

    private fun clearFallbackLocked() {
        fallbackActive = false
        fallbackReason = null
        fallbackDetail = null
        failedNoiseSuppression = null
        failedNormalization = null
    }

    private fun closeProcessorLocked() {
        val current = processor
        processor = null
        preprocessor = null
        appliedNoiseSuppression = null
        appliedNormalization = null
        lowPerformancePending = false
        pendingLowPerformanceEvent = null
        lastTelemetry = EnhanceTelemetry()
        lastTelemetryAtMs = null
        if (current != null) {
            try {
                current.onLowPerformance = null
            } catch (_: Throwable) {
            }
            try {
                current.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun detectStatusSafely(): EnhanceModelStatus = try {
        detectModelStatus()
    } catch (_: Throwable) {
        EnhanceModelStatus.ERROR
    }

    private fun safeDetail(error: Throwable): String {
        val raw = buildString {
            append(error.javaClass.simpleName)
            val message = error.message?.trim()
            if (!message.isNullOrEmpty()) append(": ").append(message)
        }
        val singleLine = raw.replace(Regex("\\s+"), " ").take(MAX_DETAIL_LENGTH)
        return singleLine.ifEmpty { "unknown error" }
    }

    private fun buildStateLocked(active: Boolean, warmup: Int): EnhanceState = EnhanceState(
        requestedNoiseSuppression = desiredNoiseSuppression,
        requestedNormalization = desiredNormalization,
        active = active,
        modelStatus = modelStatus,
        fallbackActive = fallbackActive,
        fallbackReason = fallbackReason,
        fallbackDetail = fallbackDetail,
        lowPerformanceCount = lowPerformanceCount,
        lastLowPerformanceLatencySeconds = lastLowPerformanceLatencySeconds,
        lastLowPerformanceMeanProcessingMs = lastLowPerformanceMeanProcessingMs,
        processingMeanMs = processingMeanMs,
        telemetrySequence = telemetrySequence,
        warmupRemainingChunks = warmup,
    )

    private fun updateStateLocked(active: Boolean, warmup: Int): EnhanceState {
        val updated = buildStateLocked(active, warmup)
        stateRef.set(updated)
        return updated
    }

    private fun notifyIfChanged(newState: EnhanceState) {
        val shouldNotify: Boolean
        synchronized(notifyLock) {
            if (newState == lastNotifiedState) return
            lastNotifiedState = newState
            shouldNotify = true
        }
        if (shouldNotify) {
            onStateChanged(newState)
        }
    }

    companion object {
        const val DEFAULT_TELEMETRY_INTERVAL_MS = 1_000L
        private const val MAX_DETAIL_LENGTH = 120
    }
}
