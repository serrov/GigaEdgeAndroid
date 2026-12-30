package com.gigaedge.android.enhance

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseSuppressionControllerTest {

    private class FakeProcessor(
        var failSetFeatures: Throwable? = null,
        var failProcess: Throwable? = null,
        var failTelemetry: Throwable? = null,
        var transform: (FakeProcessor, FloatArray, FloatArray, Int) -> Unit = { _, input, output, n ->
            for (i in 0 until n) output[i] = input[i]
        },
    ) : EnhanceProcessor {
        override var onLowPerformance: ((EnhanceLowPerformanceEvent) -> Unit)? = null
        var closedCount = 0
        val setFeaturesCalls = mutableListOf<Pair<Boolean, String?>>()
        val processCalls = mutableListOf<Int>()
        var lastInput: FloatArray? = null
        var telemetryValue = EnhanceTelemetry()

        override fun setFeatures(normalization: Boolean, noiseSuppression: String?) {
            failSetFeatures?.let { throw it }
            setFeaturesCalls += normalization to noiseSuppression
        }

        override fun process(input: FloatArray, output: FloatArray, numFrames: Int) {
            failProcess?.let { throw it }
            processCalls += numFrames
            lastInput = input.copyOf(numFrames)
            transform(this, input, output, numFrames)
        }

        override fun reset() = Unit

        override fun close() {
            closedCount++
        }

        override fun telemetry(): EnhanceTelemetry {
            failTelemetry?.let { throw it }
            return telemetryValue
        }
    }

    private class FakeFactory(
        var createError: Throwable? = null,
        val processorProvider: () -> FakeProcessor = { FakeProcessor() },
    ) : EnhanceProcessorFactory {
        var createdCount = 0
        val processors = mutableListOf<FakeProcessor>()

        override fun create(sampleRateHz: Int): EnhanceProcessor {
            createError?.let { throw it }
            createdCount++
            val p = processorProvider()
            processors += p
            return p
        }
    }

    private fun pcmChunk(vararg values: Short): ShortArray =
        ShortArray(800).also { chunk -> values.forEachIndexed { index, value -> chunk[index] = value } }

    @Test
    fun disabledByDefaultUsesByteForByteBypassAndCreatesNoProcessor() {
        val factory = FakeFactory()
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        val input = pcmChunk(1, -2, 32767, -32768, 12345)
        val output = controller.process(input, input.size)

        assertSame(input, output)
        assertArrayEquals(input, output)
        assertEquals(0, factory.createdCount)
        assertFalse(controller.state.requestedActive)
        assertFalse(controller.state.active)
        assertFalse(controller.state.fallbackActive)
        assertEquals(EnhanceModelStatus.INSTALLED, controller.state.modelStatus)
        assertEquals(EnhanceModelInfo.MODEL_NAME, controller.state.modelName)
        assertEquals(EnhanceModelInfo.ASSET_SIZE_BYTES, controller.state.modelSizeBytes)

        controller.close()
    }

    @Test
    fun enableCreatesSingleProcessorPerSessionAndUsesSdkFeatures() {
        val fake = FakeProcessor(transform = { _, _, output, n ->
            for (i in 0 until n) output[i] = 0.5f
        })
        val factory = FakeFactory(processorProvider = { fake })
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input1 = pcmChunk(100, 200)
        val out1 = controller.process(input1, input1.size)
        assertEquals(1, factory.createdCount)
        assertEquals(listOf(false to "quality48"), fake.setFeaturesCalls)
        assertEquals(listOf(800), fake.processCalls)
        assertEquals(100 / 32768.0f, fake.lastInput!![0], 0.0f)
        assertEquals(16_384, out1[0].toInt())
        assertTrue(controller.state.active)
        assertTrue(controller.state.requestedNoiseSuppression)
        assertFalse(controller.state.fallbackActive)

        val input2 = pcmChunk(300)
        controller.process(input2, input2.size)
        assertEquals(1, factory.createdCount)
        assertEquals(1, fake.setFeaturesCalls.size)
        assertEquals(listOf(800, 800), fake.processCalls)
        assertEquals(0, controller.state.warmupRemainingChunks)
        controller.close()
        assertEquals(1, fake.closedCount)
    }

    @Test
    fun toggleOffRestoresRawPcmAndReusesProcessor() {
        val fake = FakeProcessor(transform = { _, _, output, n ->
            for (i in 0 until n) output[i] = 0.0f
        })
        val factory = FakeFactory(processorProvider = { fake })
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        val input = pcmChunk(10, 20, 30)
        controller.setNoiseSuppressionEnabled(true)
        val processed = controller.process(input, input.size)
        assertEquals(0, processed[0].toInt())

        controller.setNoiseSuppressionEnabled(false)
        val bypassed = controller.process(input, input.size)
        assertSame(input, bypassed)
        assertArrayEquals(input, bypassed)
        assertFalse(controller.state.active)
        assertFalse(controller.state.requestedActive)
        assertEquals(0, fake.closedCount)
        assertEquals(listOf(false to "quality48", false to null), fake.setFeaturesCalls)

        controller.setNoiseSuppressionEnabled(true)
        val again = controller.process(input, input.size)
        assertEquals(0, again[0].toInt())
        assertEquals(1, factory.createdCount)
        assertSame(fake, factory.processors.single())
        assertTrue(controller.state.active)
        controller.close()
        assertEquals(1, fake.closedCount)
    }

    @Test
    fun closeIsIdempotentAndSubsequentProcessIsBypass() {
        val fake = FakeProcessor()
        val factory = FakeFactory(processorProvider = { fake })
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(123)
        controller.process(input, input.size)
        controller.close()
        controller.close()
        assertEquals(1, fake.closedCount)
        assertFalse(controller.state.active)
        val after = controller.process(input, input.size)
        assertSame(input, after)
    }

    @Test
    fun missingModelFallsBackToBypassWithoutStoppingAssistant() {
        val factory = FakeFactory()
        val states = mutableListOf<EnhanceState>()
        var status = EnhanceModelStatus.MISSING
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { status },
            onStateChanged = { states += it },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(42, -42)
        val output = controller.process(input, input.size)
        assertSame(input, output)
        assertEquals(0, factory.createdCount)
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.MODEL_MISSING, controller.state.fallbackReason)
        assertEquals(EnhanceModelStatus.MISSING, controller.state.modelStatus)
        assertFalse(controller.state.active)
        assertTrue(states.any { it.fallbackReason == EnhanceFallbackReason.MODEL_MISSING })

        // Повторные чанки не спамят попытками/событиями.
        val count = states.size
        controller.process(input, input.size)
        assertEquals(count, states.size)
        assertEquals(0, factory.createdCount)

        // Выключение снимает fallback; включение после появления модели снова пробует Processor.
        controller.setNoiseSuppressionEnabled(false)
        controller.process(input, input.size)
        assertFalse(controller.state.fallbackActive)
        status = EnhanceModelStatus.INSTALLED
        controller.setNoiseSuppressionEnabled(true)
        val fake = FakeProcessor()
        val workingFactory = FakeFactory(processorProvider = { fake })
        val controller2 = NoiseSuppressionController(
            processorFactory = workingFactory,
            detectModelStatus = { status },
        )
        controller2.setNoiseSuppressionEnabled(true)
        controller2.process(input, input.size)
        assertEquals(1, workingFactory.createdCount)
        assertTrue(controller2.state.active)
        controller.close()
        controller2.close()
    }

    @Test
    fun initErrorClosesProcessorAndFallsBackToBypass() {
        val fake = FakeProcessor(failSetFeatures = IllegalStateException("model load failed"))
        val factory = FakeFactory(processorProvider = { fake })
        val states = mutableListOf<EnhanceState>()
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
            onStateChanged = { states += it },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(7, 8, 9)
        val output = controller.process(input, input.size)
        assertSame(input, output)
        assertEquals(1, factory.createdCount)
        assertEquals(1, fake.closedCount)
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.INIT_ERROR, controller.state.fallbackReason)
        assertEquals(EnhanceModelStatus.ERROR, controller.state.modelStatus)
        assertTrue(controller.state.fallbackDetail!!.contains("model load failed"))
        assertTrue(states.isNotEmpty())

        controller.process(input, input.size)
        assertEquals(1, factory.createdCount)
        controller.close()
        assertEquals(1, fake.closedCount)
    }

    @Test
    fun factoryCreateErrorFallsBackToBypass() {
        val factory = FakeFactory(createError = UnsatisfiedLinkError("missing native library"))
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(1, 2, 3)
        assertSame(input, controller.process(input, input.size))
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.INIT_ERROR, controller.state.fallbackReason)
        assertTrue(controller.state.fallbackDetail!!.contains("UnsatisfiedLinkError"))
        controller.close()
    }

    @Test
    fun modelStatusErrorFallsBackToBypass() {
        val factory = FakeFactory()
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.ERROR },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(5)
        assertSame(input, controller.process(input, input.size))
        assertEquals(0, factory.createdCount)
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.INIT_ERROR, controller.state.fallbackReason)
        assertEquals(EnhanceModelStatus.ERROR, controller.state.modelStatus)
        controller.close()
    }

    @Test
    fun processErrorClosesProcessorAndSubsequentChunksBypass() {
        val fake = FakeProcessor(failProcess = RuntimeException("dsp crashed"))
        val factory = FakeFactory(processorProvider = { fake })
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(11, 12, 13)
        val output = controller.process(input, input.size)
        assertSame(input, output)
        assertEquals(1, fake.closedCount)
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.PROCESS_ERROR, controller.state.fallbackReason)
        assertEquals(EnhanceModelStatus.ERROR, controller.state.modelStatus)
        assertFalse(controller.state.active)

        val again = controller.process(input, input.size)
        assertSame(input, again)
        assertEquals(1, factory.createdCount)
        controller.close()
        assertEquals(1, fake.closedCount)
    }

    @Test
    fun lowPerformanceEventSwitchesCurrentChunkToBypassAndCountsEvent() {
        val fake = FakeProcessor(transform = { processor, _, output, n ->
            for (i in 0 until n) output[i] = 0.25f
            processor.onLowPerformance?.invoke(
                EnhanceLowPerformanceEvent(
                    sampleRateHz = 16_000,
                    currentLatencySeconds = 0.128,
                    meanProcessingTimeMs = 51.5,
                    refillCount = 4,
                )
            )
        })
        val factory = FakeFactory(processorProvider = { fake })
        val states = mutableListOf<EnhanceState>()
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
            onStateChanged = { states += it },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(100, 200, 300)
        val output = controller.process(input, input.size)
        // Текущий чанк не отдаём как обработанный: сразу raw PCM.
        assertSame(input, output)
        assertEquals(1, fake.closedCount)
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.LOW_PERFORMANCE, controller.state.fallbackReason)
        assertFalse(controller.state.active)
        assertEquals(1, controller.state.lowPerformanceCount)
        assertEquals(0.128, controller.state.lastLowPerformanceLatencySeconds!!, 1e-9)
        assertEquals(51.5, controller.state.lastLowPerformanceMeanProcessingMs!!, 1e-9)
        assertEquals(EnhanceModelStatus.INSTALLED, controller.state.modelStatus)
        assertTrue(states.any { it.fallbackReason == EnhanceFallbackReason.LOW_PERFORMANCE })

        // Перегрузка не приводит к повторным попыткам до изменения настроек.
        assertSame(input, controller.process(input, input.size))
        assertEquals(1, factory.createdCount)
        controller.close()
    }

    @Test
    fun telemetryDeltasProduceProcessingMeanSamplesOnInterval() {
        var now = 0L
        val fake = FakeProcessor()
        val factory = FakeFactory(processorProvider = { fake })
        val states = mutableListOf<EnhanceState>()
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
            clockMs = { now },
            telemetryIntervalMs = 1_000L,
            onStateChanged = { states += it },
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(1)

        // t=0: setFeatures baseline, интервал ещё не прошёл.
        controller.process(input, input.size)
        assertNull(controller.state.processingMeanMs)
        assertEquals(0L, controller.state.telemetrySequence)

        fake.telemetryValue = EnhanceTelemetry(
            noiseSuppressionCounters = mapOf(2.0 to 1, 4.0 to 1),
        )
        now = 1_000L
        controller.process(input, input.size)
        assertEquals(3.0, controller.state.processingMeanMs!!, 1e-9)
        assertEquals(1L, controller.state.telemetrySequence)

        fake.telemetryValue = EnhanceTelemetry(
            noiseSuppressionCounters = mapOf(2.0 to 4, 4.0 to 1),
        )
        now = 2_000L
        controller.process(input, input.size)
        // Дельта: 3 отсчёта по 2.0 мс => mean 2.0, а не 2.4 (кумулятивное среднее).
        assertEquals(2.0, controller.state.processingMeanMs!!, 1e-9)
        assertEquals(2L, controller.state.telemetrySequence)
        assertTrue(states.any { it.telemetrySequence == 2L && it.processingMeanMs == 2.0 })
        controller.close()
    }

    @Test
    fun normalizationOnlyRunsEnhanceWithoutNoiseModel() {
        val fake = FakeProcessor(transform = { _, _, output, n ->
            for (i in 0 until n) output[i] = 0.0f
        })
        val factory = FakeFactory(processorProvider = { fake })
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
        )
        controller.setNormalizationEnabled(true)
        assertFalse(controller.state.requestedNoiseSuppression)
        assertTrue(controller.state.requestedNormalization)
        val input = pcmChunk(1000)
        val output = controller.process(input, input.size)
        assertEquals(1, factory.createdCount)
        assertEquals(listOf(true to null), fake.setFeaturesCalls)
        assertEquals(0, output[0].toInt())
        assertTrue(controller.state.active)
        controller.close()
    }

    @Test
    fun telemetryFailureFallsBackAndBypassesCurrentChunk() {
        var now = 0L
        val fake = FakeProcessor()
        fake.telemetryValue = EnhanceTelemetry(noiseSuppressionCounters = mapOf(1.0 to 1))
        val factory = FakeFactory(processorProvider = { fake })
        val controller = NoiseSuppressionController(
            processorFactory = factory,
            detectModelStatus = { EnhanceModelStatus.INSTALLED },
            clockMs = { now },
            telemetryIntervalMs = 0L,
        )
        controller.setNoiseSuppressionEnabled(true)
        val input = pcmChunk(100)
        val first = controller.process(input, input.size)
        assertTrue(controller.state.active)
        assertNotNull(first)

        fake.telemetryValue = EnhanceTelemetry(noiseSuppressionCounters = mapOf(1.0 to 2))
        now = 1_000L
        controller.process(input, input.size)
        assertEquals(1.0, controller.state.processingMeanMs!!, 1e-9)

        fake.failTelemetry = IllegalStateException("telemetry broken")
        now = 2_000L
        val second = pcmChunk(200, 300)
        val output = controller.process(second, second.size)
        // При ошибке телеметрии текущий чанк заменяется raw PCM.
        assertSame(second, output)
        assertEquals(1, fake.closedCount)
        assertTrue(controller.state.fallbackActive)
        assertEquals(EnhanceFallbackReason.PROCESS_ERROR, controller.state.fallbackReason)
        controller.close()
    }
}
