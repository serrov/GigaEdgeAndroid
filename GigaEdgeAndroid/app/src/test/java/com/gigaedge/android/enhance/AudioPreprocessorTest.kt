package com.gigaedge.android.enhance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPreprocessorTest {

    private class FakeProcessor(
        private val body: (input: FloatArray, output: FloatArray, numFrames: Int) -> Unit,
    ) : EnhanceProcessor {
        override var onLowPerformance: ((EnhanceLowPerformanceEvent) -> Unit)? = null
        val processCalls = mutableListOf<Int>()
        val inputs = mutableListOf<FloatArray>()
        var lastInput: FloatArray? = null

        override fun setFeatures(normalization: Boolean, noiseSuppression: String?) = Unit
        override fun process(input: FloatArray, output: FloatArray, numFrames: Int) {
            processCalls += numFrames
            lastInput = input.copyOf(numFrames)
            inputs += lastInput!!
            body(input, output, numFrames)
        }
        override fun reset() = Unit
        override fun close() = Unit
        override fun telemetry(): EnhanceTelemetry = EnhanceTelemetry()
    }

    @Test
    fun warmupChunksFollowSdkMinLatencyContract() {
        assertEquals(2, AudioPreprocessor.computeWarmupChunks(0.064, 16_000, 800))
        assertEquals(0, AudioPreprocessor.computeWarmupChunks(0.0, 16_000, 800))
        assertEquals(1, AudioPreprocessor.computeWarmupChunks(0.032, 16_000, 800))

        val processor = FakeProcessor { input, output, n -> for (i in 0 until n) output[i] = input[i] }
        val preprocessor = AudioPreprocessor(processor)
        assertEquals(2, preprocessor.warmupChunksRemaining)
        val chunk = ShortArray(800)
        preprocessor.process(chunk, 800)
        assertEquals(1, preprocessor.warmupChunksRemaining)
        assertFalse(preprocessor.isWarmedUp)
        preprocessor.process(chunk, 800)
        assertEquals(0, preprocessor.warmupChunksRemaining)
        assertTrue(preprocessor.isWarmedUp)
        preprocessor.resetWarmup()
        assertEquals(2, preprocessor.warmupChunksRemaining)
    }

    @Test
    fun convertsPcm16ToFloatAndBackUsingOfficialContract() {
        val processor = FakeProcessor { input, output, n -> for (i in 0 until n) output[i] = input[i] }
        val preprocessor = AudioPreprocessor(processor, chunkFrames = 4, minLatencySeconds = 0.0)
        val pcm = shortArrayOf(0, 16_384, -16_384, 1_000)
        val out = preprocessor.process(pcm, 4)

        assertEquals(4, processor.processCalls.single())
        assertEquals(0.0f, processor.lastInput!![0], 0.0f)
        assertEquals(0.5f, processor.lastInput!![1], 0.0f)
        assertEquals(-0.5f, processor.lastInput!![2], 0.0f)
        assertEquals(0, out[0].toInt())
        assertEquals(16_384, out[1].toInt())
        // Официальный контракт SDK: (float * 32767.0f).roundToInt(); -0.5f -> -16383 (half-up).
        assertEquals(-16_383, out[2].toInt())
        assertEquals(1_000, out[3].toInt())
    }

    @Test
    fun clampsAndRoundsFloatOutputToPcm16Range() {
        val processor = FakeProcessor { _, output, n ->
            val values = floatArrayOf(0.0f, 0.5f, -0.5f, 2.0f)
            for (i in 0 until n) output[i] = values[i]
        }
        val preprocessor = AudioPreprocessor(processor, chunkFrames = 4, minLatencySeconds = 0.0)
        val out = preprocessor.process(ShortArray(4), 4)
        assertEquals(0, out[0].toInt())
        assertEquals(16_384, out[1].toInt())
        assertEquals(-16_383, out[2].toInt())
        assertEquals(32_767, out[3].toInt())

        AudioPreprocessor.floatToPcm16(floatArrayOf(-2.0f), out, 1)
        assertEquals(-32_768, out[0].toInt())
    }

    @Test
    fun preservesChunkOrderAndFrameCountAcrossWarmupAndSteadyState() {
        // Имитирует SDK: первые 2 вызова возвращают нули (warm-up), затем выход = вход + 0.25.
        var call = 0
        val processor = FakeProcessor { input, output, n ->
            val warmup = call < 2
            call++
            for (i in 0 until n) {
                output[i] = if (warmup) 0.0f else input[i] + 0.25f
            }
        }
        val preprocessor = AudioPreprocessor(processor, chunkFrames = 4, minLatencySeconds = 0.0)
        val first = preprocessor.process(shortArrayOf(0, 100, 200, 300), 4)
        assertTrue(first.all { it.toInt() == 0 })
        val second = preprocessor.process(shortArrayOf(400, 500, 600, 700), 4)
        assertTrue(second.all { it.toInt() == 0 })
        val third = preprocessor.process(shortArrayOf(8_192, 1_638, 3_277, 4_915), 4)
        // 8192 / 32768 = 0.25; +0.25 = 0.5 -> 16384.
        assertEquals(16_384, third[0].toInt())
        assertEquals(listOf(4, 4, 4), processor.processCalls)
        assertEquals(3, processor.inputs.size)
        assertEquals(0.0f, processor.inputs[0][0], 0.0f)
        assertEquals(400 / 32768.0f, processor.inputs[1][0], 0.0f)
        assertEquals(0.25f, processor.inputs[2][0], 0.0f)
        assertTrue(preprocessor.isWarmedUp)
    }

    @Test
    fun zeroFramesDoesNotCallProcessor() {
        val processor = FakeProcessor { _, _, _ -> }
        val preprocessor = AudioPreprocessor(processor, chunkFrames = 4, minLatencySeconds = 0.0)
        val input = shortArrayOf(1, 2, 3, 4)
        val out = preprocessor.process(input, 0)
        assertSame(out, out)
        assertTrue(processor.processCalls.isEmpty())
    }

    @Test
    fun propagatesProcessorExceptionForControllerFallback() {
        val processor = FakeProcessor { _, _, _ -> throw IllegalStateException("dsp failure") }
        val preprocessor = AudioPreprocessor(processor, chunkFrames = 4, minLatencySeconds = 0.0)
        assertThrows(IllegalStateException::class.java) {
            preprocessor.process(ShortArray(4), 4)
        }
    }

    @Test
    fun rejectsInvalidArguments() {
        val processor = FakeProcessor { _, _, _ -> }
        val preprocessor = AudioPreprocessor(processor, chunkFrames = 4, minLatencySeconds = 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            preprocessor.process(ShortArray(4), 5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            preprocessor.process(ShortArray(2), 4)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioPreprocessor(processor, sampleRateHz = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AudioPreprocessor(processor, minLatencySeconds = -0.1)
        }
    }
}
