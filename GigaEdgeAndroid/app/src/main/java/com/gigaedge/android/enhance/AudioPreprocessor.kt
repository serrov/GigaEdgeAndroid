package com.gigaedge.android.enhance

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Адаптер PCM16 <-> FloatArray вокруг Enhance Processor (официальный контракт SDK):
 *
 *   AudioRecord PCM16 -> FloatArray (sample / 32768f) -> Processor.process()
 *   -> FloatArray -> PCM16 ((sample * 32767f).roundToInt().coerceIn(-32768, 32767))
 *
 * Официальный SDK асинхронен: `process()` не блокируется на DSP и дополняет ещё не
 * обработанный output нулями. При chunk 50 мс (800 сэмплов 16 кГц) и default Settings
 * (minLatency 64 мс, worker chunk 16 мс) первые 2 чанка — штатный warm-up (нули), далее
 * каждый вызов возвращает полный обработанный чанк в порядке исходных сэмплов. Здесь
 * фиксируется warm-up счётчик и строгая 1:1 последовательность кадров; при ошибке/перегрузке
 * контроллер выше переключает поток на исходный PCM16 (byte-for-byte bypass).
 */
class AudioPreprocessor(
    private val processor: EnhanceProcessor,
    private val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    private val chunkFrames: Int = DEFAULT_CHUNK_FRAMES,
    minLatencySeconds: Double = DEFAULT_MIN_LATENCY_SECONDS,
) {
    private val inputFloat = FloatArray(chunkFrames)
    private val outputFloat = FloatArray(chunkFrames)
    private val outputPcm = ShortArray(chunkFrames)

    private val warmupChunksTotal: Int = computeWarmupChunks(
        minLatencySeconds = minLatencySeconds,
        sampleRateHz = sampleRateHz,
        chunkFrames = chunkFrames,
    )

    var warmupChunksRemaining: Int = warmupChunksTotal
        private set

    val isWarmedUp: Boolean
        get() = warmupChunksRemaining == 0

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be > 0" }
        require(chunkFrames > 0) { "chunkFrames must be > 0" }
        require(minLatencySeconds.isFinite() && minLatencySeconds >= 0.0) {
            "minLatencySeconds must be finite and >= 0"
        }
    }

    /**
     * Обрабатывает до `frames` сэмплов PCM16 (frames <= chunkFrames). Возвращает внутренний
     * буфер PCM16; вызывающий код обязан использовать его до следующего вызова process().
     * Processor.process() вызывается на текущем (mic) потоке, не на UI thread.
     */
    fun process(pcm16: ShortArray, frames: Int): ShortArray {
        require(frames in 0..chunkFrames) { "frames out of range: $frames" }
        require(pcm16.size >= frames) { "pcm16 buffer is smaller than frames" }
        if (frames == 0) return outputPcm

        pcm16ToFloat(pcm16, inputFloat, frames)
        processor.process(inputFloat, outputFloat, frames)
        floatToPcm16(outputFloat, outputPcm, frames)
        if (warmupChunksRemaining > 0) {
            warmupChunksRemaining--
        }
        return outputPcm
    }

    /** Сбрасывает warm-up после setFeatures()/reset(): SDK заново очищает кольцевые буферы. */
    fun resetWarmup() {
        warmupChunksRemaining = warmupChunksTotal
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 16_000
        const val DEFAULT_CHUNK_FRAMES = 800 // 50 мс
        const val DEFAULT_MIN_LATENCY_SECONDS = 0.064 // Settings.minLatency по умолчанию

        fun computeWarmupChunks(
            minLatencySeconds: Double,
            sampleRateHz: Int,
            chunkFrames: Int,
        ): Int {
            if (sampleRateHz <= 0 || chunkFrames <= 0 || minLatencySeconds <= 0.0) return 0
            return ceil(minLatencySeconds * sampleRateHz / chunkFrames.toDouble())
                .toInt()
                .coerceAtLeast(0)
        }

        internal fun pcm16ToFloat(input: ShortArray, output: FloatArray, frames: Int) {
            for (index in 0 until frames) {
                output[index] = input[index] / 32768.0f
            }
        }

        internal fun floatToPcm16(input: FloatArray, output: ShortArray, frames: Int) {
            for (index in 0 until frames) {
                val sample = (input[index] * 32767.0f).roundToInt().coerceIn(-32768, 32767)
                output[index] = sample.toShort()
            }
        }
    }
}
