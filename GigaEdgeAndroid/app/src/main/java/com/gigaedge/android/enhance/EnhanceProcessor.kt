package com.gigaedge.android.enhance

import android.content.Context
import com.gigaedge.enhance.Features
import com.gigaedge.enhance.LowPerformanceEvent
import com.gigaedge.enhance.Processor
import com.gigaedge.enhance.Telemetry

/**
 * Чистые Kotlin-обёртки над публичным API GigaEdge Enhance SDK v1.0.0
 * (`com.gigaedge.enhance.Processor`, `Features`, `Models`, `Telemetry`, `LowPerformanceEvent`).
 * Нужны, чтобы аудио-логика приложения (контроллер, буферизация, fallback) тестировалась на JVM
 * без загрузки native-библиотеки и Android Context.
 */
data class EnhanceTelemetry(
    val normalizationCounters: Map<Double, Int> = emptyMap(),
    val noiseSuppressionCounters: Map<Double, Int> = emptyMap(),
) {
    val normalizationMeanMs: Double?
        get() = weightedMean(normalizationCounters)

    val noiseSuppressionMeanMs: Double?
        get() = weightedMean(noiseSuppressionCounters)

    /** Дельта гистограмм `this - previous` (только положительные счётчики), как Telemetry.minus. */
    fun minus(previous: EnhanceTelemetry): EnhanceTelemetry = EnhanceTelemetry(
        normalizationCounters = subtract(normalizationCounters, previous.normalizationCounters),
        noiseSuppressionCounters = subtract(noiseSuppressionCounters, previous.noiseSuppressionCounters),
    )

    companion object {
        private fun subtract(current: Map<Double, Int>, previous: Map<Double, Int>): Map<Double, Int> {
            val result = LinkedHashMap<Double, Int>()
            for ((bucket, count) in current) {
                val delta = count - (previous[bucket] ?: 0)
                if (delta > 0) result[bucket] = delta
            }
            return result
        }

        private fun weightedMean(counters: Map<Double, Int>): Double? {
            var weighted = 0.0
            var count = 0L
            for ((bucket, samples) in counters) {
                if (samples <= 0) continue
                weighted += bucket * samples
                count += samples
            }
            if (count <= 0L) return null
            return weighted / count.toDouble()
        }
    }
}

data class EnhanceLowPerformanceEvent(
    val sampleRateHz: Int,
    val currentLatencySeconds: Double,
    val meanProcessingTimeMs: Double?,
    val refillCount: Int,
)

/** Тонкая абстракция над Processor: process() всегда вызывается только из mic-потока. */
interface EnhanceProcessor {
    var onLowPerformance: ((EnhanceLowPerformanceEvent) -> Unit)?

    fun setFeatures(normalization: Boolean, noiseSuppression: String?)

    fun process(input: FloatArray, output: FloatArray, numFrames: Int)

    fun reset()

    fun close()

    fun telemetry(): EnhanceTelemetry
}

fun interface EnhanceProcessorFactory {
    fun create(sampleRateHz: Int): EnhanceProcessor
}

/** Продакшн-адаптер официального SDK. Создаёт один Processor на audio session. */
class AndroidEnhanceProcessorFactory(context: Context) : EnhanceProcessorFactory {
    private val appContext = context.applicationContext

    override fun create(sampleRateHz: Int): EnhanceProcessor =
        AndroidEnhanceProcessor(appContext, sampleRateHz)
}

private class AndroidEnhanceProcessor(
    context: Context,
    sampleRateHz: Int,
) : EnhanceProcessor {
    private val processor = Processor(context, sampleRateHz)

    override var onLowPerformance: ((EnhanceLowPerformanceEvent) -> Unit)? = null
        set(value) {
            field = value
            val callback = value
            processor.onLowPerformance = if (callback == null) {
                null
            } else {
                { event: LowPerformanceEvent ->
                    callback(
                        EnhanceLowPerformanceEvent(
                            sampleRateHz = event.sampleRateHz,
                            currentLatencySeconds = event.currentLatencySeconds,
                            meanProcessingTimeMs = event.meanProcessingTimeMilliseconds,
                            refillCount = event.refillCount,
                        )
                    )
                }
            }
        }

    override fun setFeatures(normalization: Boolean, noiseSuppression: String?) {
        processor.setFeatures(Features(normalization = normalization, noiseSuppression = noiseSuppression))
    }

    override fun process(input: FloatArray, output: FloatArray, numFrames: Int) {
        processor.process(input, output, numFrames)
    }

    override fun reset() {
        processor.reset()
    }

    override fun close() {
        processor.close()
    }

    override fun telemetry(): EnhanceTelemetry {
        val current: Telemetry = processor.telemetry
        return EnhanceTelemetry(
            normalizationCounters = current.normalizationCounters,
            noiseSuppressionCounters = current.noiseSuppressionCounters,
        )
    }
}
