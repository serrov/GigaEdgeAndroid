package com.gigaedge.android.diagnostics

import java.util.TreeMap

/** Снимок системных показателей процесса (одна выборка, не чаще 2–5 с и только при открытом экране диагностики). */
data class SystemMetrics(
    val timestampMs: Long,
    val pssKb: Long? = null,
    val javaHeapUsedBytes: Long? = null,
    val javaHeapMaxBytes: Long? = null,
    val nativeHeapAllocatedBytes: Long? = null,
    val cpuPercent: Double? = null,
    val cpuCores: Int,
    val thermalStatus: String,
    val batteryPercent: Int? = null,
    val batteryCurrentMicroAmp: Int? = null,
    val batteryDeltaPercent: Int? = null,
    val batteryIntervalSeconds: Long? = null,
    val processUptimeMs: Long? = null,
)

data class SystemMinuteAggregate(
    val minuteIndex: Long,
    val sampleCount: Int,
    val avgCpuPercent: Double?,
    val maxCpuPercent: Double?,
    val avgPssKb: Double?,
    val maxPssKb: Double?,
    val avgNativeHeapAllocatedBytes: Double?,
    val maxNativeHeapAllocatedBytes: Double?,
    val minBatteryPercent: Int?,
    val maxBatteryPercent: Int?,
)

data class SystemSummary(
    val sampleCount: Int,
    val windowSeconds: Double?,
    val avgCpuPercent: Double?,
    val minCpuPercent: Double?,
    val maxCpuPercent: Double?,
    val avgPssKb: Double?,
    val minPssKb: Double?,
    val maxPssKb: Double?,
    val avgNativeHeapAllocatedBytes: Double?,
    val maxNativeHeapAllocatedBytes: Double?,
    val minBatteryPercent: Int?,
    val maxBatteryPercent: Int?,
    val batteryDeltaPercent: Int?,
    val batteryIntervalSeconds: Long?,
)

object SystemMetricsMath {
    /**
     * CPU процесса в процентах, нормированный на число ядер:
     * `100 * (ΔCPU_ms / Δwall_ms) / cpuCores`.
     *
     * Process.getElapsedCpuTime() возвращает суммарное CPU-время всех потоков процесса и может расти
     * быстрее wall-clock на многоядерном устройстве; деление на число ядер даёт 0..100%.
     * Возвращает null, если дельта wall <= 0, CPU отрицательная или число ядер некорректно.
     */
    fun normalizedCpuPercent(
        prevCpuMs: Long,
        prevWallMs: Long,
        cpuMs: Long,
        wallMs: Long,
        cores: Int,
    ): Double? {
        if (cores <= 0) return null
        val wallDelta = wallMs - prevWallMs
        val cpuDelta = cpuMs - prevCpuMs
        if (wallDelta <= 0L || cpuDelta < 0L) return null
        val percent = 100.0 * cpuDelta.toDouble() / wallDelta.toDouble() / cores.toDouble()
        if (!percent.isFinite()) return null
        return percent.coerceIn(0.0, 100.0)
    }

    /**
     * Текстовые уровни PowerManager.currentThermalStatus (API 29+):
     * NONE=0, LIGHT=1, MODERATE=2, SEVERE=3, CRITICAL=4, EMERGENCY=5, SHUTDOWN=6.
     * Температура в градусах не выдумывается: API отдаёт только severity.
     */
    fun thermalStatusLabel(status: Int): String = when (status) {
        0 -> "Нормальная"
        1, 2 -> "Умеренная"
        3 -> "Высокая"
        4, 5, 6 -> "Критическая"
        else -> "Недоступно"
    }
}

/**
 * In-memory история системных выборок: кольцевой буфер минимум на 15 минут (при 2.5 с — 360 точек,
 * максимум 400) и агрегаты по минутам для долгой истории (до 720 минут).
 */
object SystemMetricsStore {
    const val WINDOW_MS = 15L * 60_000L
    const val MAX_SAMPLES = 400
    const val MAX_MINUTE_BUCKETS = 720

    private data class StatAccumulator(
        var count: Int = 0,
        var sum: Double = 0.0,
        var min: Double = Double.POSITIVE_INFINITY,
        var max: Double = Double.NEGATIVE_INFINITY,
    ) {
        fun add(value: Double) {
            count += 1
            sum += value
            if (value < min) min = value
            if (value > max) max = value
        }

        fun addNullable(value: Double?) {
            if (value != null && value.isFinite()) add(value)
        }

        fun avg(): Double? = if (count > 0) sum / count else null
        fun minOrNull(): Double? = if (count > 0) min else null
        fun maxOrNull(): Double? = if (count > 0) max else null
    }

    private class MinuteBucket {
        val samples = StatAccumulator()
        val cpu = StatAccumulator()
        val pss = StatAccumulator()
        val nativeHeap = StatAccumulator()
        var batteryCount = 0
        var minBattery: Int? = null
        var maxBattery: Int? = null

        fun add(sample: SystemMetrics) {
            samples.add(1.0)
            cpu.addNullable(sample.cpuPercent)
            pss.addNullable(sample.pssKb?.toDouble())
            nativeHeap.addNullable(sample.nativeHeapAllocatedBytes?.toDouble())
            val battery = sample.batteryPercent
            if (battery != null) {
                batteryCount += 1
                minBattery = minBattery?.let { minOf(it, battery) } ?: battery
                maxBattery = maxBattery?.let { maxOf(it, battery) } ?: battery
            }
        }
    }

    private val lock = Any()
    private val samples = ArrayDeque<SystemMetrics>()
    private val minutes = TreeMap<Long, MinuteBucket>()

    fun add(sample: SystemMetrics) {
        synchronized(lock) {
            samples.addLast(sample)
            val newest = samples.last().timestampMs
            while (samples.isNotEmpty() && samples.first().timestampMs < newest - WINDOW_MS) {
                samples.removeFirst()
            }
            while (samples.size > MAX_SAMPLES) {
                samples.removeFirst()
            }
            val minuteIndex = sample.timestampMs / DiagnosticsRecorder.MINUTE_MS
            minutes.getOrPut(minuteIndex) { MinuteBucket() }.add(sample)
            while (minutes.size > MAX_MINUTE_BUCKETS) {
                minutes.remove(minutes.firstKey())
            }
        }
    }

    fun latest(): SystemMetrics? = synchronized(lock) { samples.lastOrNull() }

    fun history(): List<SystemMetrics> = synchronized(lock) { samples.toList() }

    fun minuteAggregates(limit: Int = 60): List<SystemMinuteAggregate> {
        if (limit <= 0) return emptyList()
        synchronized(lock) {
            val recent = minutes.entries.toList().takeLast(limit)
            return recent.map { (minute, bucket) ->
                SystemMinuteAggregate(
                    minuteIndex = minute,
                    sampleCount = bucket.samples.count,
                    avgCpuPercent = bucket.cpu.avg(),
                    maxCpuPercent = bucket.cpu.maxOrNull(),
                    avgPssKb = bucket.pss.avg(),
                    maxPssKb = bucket.pss.maxOrNull(),
                    avgNativeHeapAllocatedBytes = bucket.nativeHeap.avg(),
                    maxNativeHeapAllocatedBytes = bucket.nativeHeap.maxOrNull(),
                    minBatteryPercent = bucket.minBattery,
                    maxBatteryPercent = bucket.maxBattery,
                )
            }
        }
    }

    fun summary(): SystemSummary {
        synchronized(lock) {
            val snapshot = samples.toList()
            if (snapshot.isEmpty()) {
                return SystemSummary(
                    sampleCount = 0,
                    windowSeconds = null,
                    avgCpuPercent = null,
                    minCpuPercent = null,
                    maxCpuPercent = null,
                    avgPssKb = null,
                    minPssKb = null,
                    maxPssKb = null,
                    avgNativeHeapAllocatedBytes = null,
                    maxNativeHeapAllocatedBytes = null,
                    minBatteryPercent = null,
                    maxBatteryPercent = null,
                    batteryDeltaPercent = null,
                    batteryIntervalSeconds = null,
                )
            }
            val cpu = StatAccumulator()
            val pss = StatAccumulator()
            val nativeHeap = StatAccumulator()
            var minBattery: Int? = null
            var maxBattery: Int? = null
            var firstBattery: Pair<Long, Int>? = null
            var lastBattery: Pair<Long, Int>? = null
            for (sample in snapshot) {
                cpu.addNullable(sample.cpuPercent)
                pss.addNullable(sample.pssKb?.toDouble())
                nativeHeap.addNullable(sample.nativeHeapAllocatedBytes?.toDouble())
                val battery = sample.batteryPercent
                if (battery != null) {
                    minBattery = minBattery?.let { minOf(it, battery) } ?: battery
                    maxBattery = maxBattery?.let { maxOf(it, battery) } ?: battery
                    if (firstBattery == null) firstBattery = sample.timestampMs to battery
                    lastBattery = sample.timestampMs to battery
                }
            }
            val windowSeconds = if (snapshot.size >= 2) {
                (snapshot.last().timestampMs - snapshot.first().timestampMs).coerceAtLeast(0L) / 1000.0
            } else {
                0.0
            }
            val batteryDelta = if (firstBattery != null && lastBattery != null) {
                lastBattery!!.second - firstBattery!!.second
            } else {
                null
            }
            val batteryInterval = if (firstBattery != null && lastBattery != null) {
                ((lastBattery!!.first - firstBattery!!.first).coerceAtLeast(0L)) / 1000L
            } else {
                null
            }
            return SystemSummary(
                sampleCount = snapshot.size,
                windowSeconds = windowSeconds,
                avgCpuPercent = cpu.avg(),
                minCpuPercent = cpu.minOrNull(),
                maxCpuPercent = cpu.maxOrNull(),
                avgPssKb = pss.avg(),
                minPssKb = pss.minOrNull(),
                maxPssKb = pss.maxOrNull(),
                avgNativeHeapAllocatedBytes = nativeHeap.avg(),
                maxNativeHeapAllocatedBytes = nativeHeap.maxOrNull(),
                minBatteryPercent = minBattery,
                maxBatteryPercent = maxBattery,
                batteryDeltaPercent = batteryDelta,
                batteryIntervalSeconds = batteryInterval,
            )
        }
    }

    fun clear() {
        synchronized(lock) {
            samples.clear()
            minutes.clear()
        }
    }
}
