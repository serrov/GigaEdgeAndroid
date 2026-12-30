package com.gigaedge.android.diagnostics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemMetricsTest {

    @After
    fun tearDown() {
        SystemMetricsStore.clear()
    }

    @Test
    fun cpuPercentIsNormalizedByCoreCount() {
        // ΔCPU = 500 ms за Δwall = 1000 ms на 4 ядрах => 500/1000/4*100 = 12.5%.
        val value = SystemMetricsMath.normalizedCpuPercent(
            prevCpuMs = 1000L,
            prevWallMs = 5000L,
            cpuMs = 1500L,
            wallMs = 6000L,
            cores = 4,
        )
        assertEquals(12.5, value!!, 1e-6)
        // Один поток на одном ядре может дать до 100%.
        assertEquals(
            100.0,
            SystemMetricsMath.normalizedCpuPercent(0L, 0L, 1000L, 1000L, 1)!!,
            1e-6,
        )
        // Значение ограничивается 100% даже при аномальной дельте.
        assertEquals(
            100.0,
            SystemMetricsMath.normalizedCpuPercent(0L, 0L, 5000L, 1000L, 2)!!,
            1e-6,
        )
    }

    @Test
    fun cpuPercentIsNullForInvalidDeltas() {
        assertNull(SystemMetricsMath.normalizedCpuPercent(0L, 1000L, 10L, 1000L, 4))
        assertNull(SystemMetricsMath.normalizedCpuPercent(100L, 500L, 50L, 1000L, 4))
        assertNull(SystemMetricsMath.normalizedCpuPercent(0L, 0L, 10L, 1000L, 0))
    }

    @Test
    fun thermalLabelsFollowSeverityNotDegrees() {
        assertEquals("Нормальная", SystemMetricsMath.thermalStatusLabel(0))
        assertEquals("Умеренная", SystemMetricsMath.thermalStatusLabel(1))
        assertEquals("Умеренная", SystemMetricsMath.thermalStatusLabel(2))
        assertEquals("Высокая", SystemMetricsMath.thermalStatusLabel(3))
        assertEquals("Критическая", SystemMetricsMath.thermalStatusLabel(4))
        assertEquals("Критическая", SystemMetricsMath.thermalStatusLabel(6))
        assertEquals("Недоступно", SystemMetricsMath.thermalStatusLabel(99))
    }

    @Test
    fun storeKeepsFifteenMinuteWindowAndSummarizes() {
        SystemMetricsStore.add(sample(t = 0L, cpu = 10.0, pss = 100_000L, battery = 80))
        SystemMetricsStore.add(sample(t = 2_500L, cpu = 20.0, pss = 120_000L, battery = 79))
        SystemMetricsStore.add(sample(t = 5_000L, cpu = null, pss = 110_000L, battery = 79))
        val summary = SystemMetricsStore.summary()
        assertEquals(3, summary.sampleCount)
        assertEquals(5.0, summary.windowSeconds!!, 1e-6)
        assertEquals(15.0, summary.avgCpuPercent!!, 1e-6)
        assertEquals(10.0, summary.minCpuPercent!!, 1e-6)
        assertEquals(20.0, summary.maxCpuPercent!!, 1e-6)
        assertEquals(110_000.0, summary.avgPssKb!!, 1e-6)
        assertEquals(100_000.0, summary.minPssKb!!, 1e-6)
        assertEquals(120_000.0, summary.maxPssKb!!, 1e-6)
        assertEquals(-1, summary.batteryDeltaPercent)
        assertEquals(5L, summary.batteryIntervalSeconds)

        // Выборка старше 15 минут от последней отбрасывается.
        SystemMetricsStore.add(sample(t = 15L * 60_000L + 6_000L, cpu = 30.0, pss = 130_000L, battery = 78))
        assertEquals(1, SystemMetricsStore.history().size)
        // Минутные агрегаты — долгосрочная история: старая минута сохраняется после вытеснения из 15-мин окна.
        assertEquals(2, SystemMetricsStore.minuteAggregates().size)
    }

    @Test
    fun emptyStoreReturnsNaValues() {
        val summary = SystemMetricsStore.summary()
        assertEquals(0, summary.sampleCount)
        assertNull(summary.windowSeconds)
        assertNull(summary.avgCpuPercent)
        assertNull(summary.avgPssKb)
        assertNull(summary.batteryDeltaPercent)
    }

    @Test
    fun formatterUsesNaForMissingValues() {
        assertEquals("N/A", DiagnosticsFormatter.formatKbAsMb(null))
        assertEquals("N/A", DiagnosticsFormatter.formatBytesAsMb(null))
        assertEquals("N/A", DiagnosticsFormatter.formatMs(null))
        assertEquals("N/A", DiagnosticsFormatter.formatUptime(null))
        assertEquals("1024.0 МБ", DiagnosticsFormatter.formatKbAsMb(1024L * 1024L))
        assertEquals("2 мин 05 с", DiagnosticsFormatter.formatUptime(125_000L))
        assertTrue(DiagnosticsFormatter.formatMs(12.34).contains("12.3"))
    }

    private fun sample(t: Long, cpu: Double?, pss: Long?, battery: Int?): SystemMetrics =
        SystemMetrics(
            timestampMs = t,
            pssKb = pss,
            javaHeapUsedBytes = 1_000_000L,
            javaHeapMaxBytes = 2_000_000L,
            nativeHeapAllocatedBytes = 500_000L,
            cpuPercent = cpu,
            cpuCores = 4,
            thermalStatus = "Нормальная",
            batteryPercent = battery,
            batteryCurrentMicroAmp = null,
            batteryDeltaPercent = null,
            batteryIntervalSeconds = null,
            processUptimeMs = t,
        )
}
