package com.gigaedge.android.diagnostics

import kotlin.math.ceil
import kotlin.math.floor
import java.util.TreeMap

data class MetricAggregate(
    val name: String,
    val count: Int,
    val meanMs: Double,
    val minMs: Double,
    val maxMs: Double,
    val p50Ms: Double,
    val p95Ms: Double,
)

data class LatencyMinuteAggregate(
    val minuteIndex: Long,
    val metric: String,
    val count: Int,
    val sumMs: Double,
    val minMs: Double,
    val maxMs: Double,
)

data class RecordedDiagnosticEvent(
    val recordedAtMs: Long,
    val kind: DiagnosticEventKind,
    val name: String,
    val valueMs: Double?,
    val source: String,
    val meta: Map<String, String> = emptyMap(),
)

data class DiagnosticsSnapshot(
    val generatedAtMs: Long,
    val metrics: List<MetricAggregate>,
    val errorCounts: Map<String, Int>,
    val recentEvents: List<RecordedDiagnosticEvent>,
    val minuteAggregates: List<LatencyMinuteAggregate>,
) {
    fun metric(name: String): MetricAggregate? = metrics.firstOrNull { it.name == name }

    companion object {
        fun empty(nowMs: Long = 0L) = DiagnosticsSnapshot(
            generatedAtMs = nowMs,
            metrics = emptyList(),
            errorCounts = emptyMap(),
            recentEvents = emptyList(),
            minuteAggregates = emptyList(),
        )
    }
}

/**
 * Потокобезопасный in-memory recorder задержек, ошибок и последних событий.
 *
 * - последние события хранятся минимум 15 минут (окно [EVENT_WINDOW_MS]), не более MAX_EVENTS;
 * - агрегаты latency — по всем замерам сессии (p50/p95/mean/min/max/count), до MAX_VALUES_ON_RING
 *   последних значений на метрику для перцентилей;
 * - агрегаты по минутам (count/sum/min/max) хранятся отдельно, не более MAX_MINUTE_BUCKETS минут;
 * - запись O(1) под коротким lock, без I/O и без блокирующих операций.
 */
class DiagnosticsRecorder(
    private val clockMs: () -> Long,
) {
    private data class RollingStats(
        var count: Int = 0,
        var sum: Double = 0.0,
        var min: Double = Double.POSITIVE_INFINITY,
        var max: Double = Double.NEGATIVE_INFINITY,
    )

    private data class MinuteStats(
        var count: Int = 0,
        var sum: Double = 0.0,
        var min: Double = Double.POSITIVE_INFINITY,
        var max: Double = Double.NEGATIVE_INFINITY,
    )

    private val lock = Any()
    private val events = ArrayDeque<RecordedDiagnosticEvent>()
    private val stats = LinkedHashMap<String, RollingStats>()
    private val samples = LinkedHashMap<String, ArrayDeque<Double>>()
    private val errorCounts = LinkedHashMap<String, Int>()
    private val minutes = TreeMap<Long, LinkedHashMap<String, MinuteStats>>()

    fun recordEvent(event: DiagnosticEvent) {
        when (event.kind) {
            DiagnosticEventKind.LATENCY -> {
                val value = event.valueMs ?: return
                recordLatency(event.name, value, event.source, event.meta)
            }
            DiagnosticEventKind.ERROR -> recordError(event.name, event.source, event.meta)
        }
    }

    fun recordLatency(
        name: String,
        valueMs: Double,
        source: String,
        meta: Map<String, String> = emptyMap(),
    ) {
        val metric = sanitizeToken(name) ?: return
        if (!valueMs.isFinite() || valueMs < 0.0) return
        val now = clockMs()
        synchronized(lock) {
            pruneLocked(now)
            appendEventLocked(
                RecordedDiagnosticEvent(
                    recordedAtMs = now,
                    kind = DiagnosticEventKind.LATENCY,
                    name = metric,
                    valueMs = valueMs,
                    source = source,
                    meta = sanitizeMeta(meta),
                )
            )
            val aggregate = stats.getOrPut(metric) { RollingStats() }
            aggregate.count += 1
            aggregate.sum += valueMs
            if (valueMs < aggregate.min) aggregate.min = valueMs
            if (valueMs > aggregate.max) aggregate.max = valueMs

            val ring = samples.getOrPut(metric) { ArrayDeque() }
            if (ring.size >= MAX_VALUES_ON_RING) ring.removeFirst()
            ring.addLast(valueMs)

            val minute = now / MINUTE_MS
            val byMetric = minutes.getOrPut(minute) { LinkedHashMap() }
            val bucket = byMetric.getOrPut(metric) { MinuteStats() }
            bucket.count += 1
            bucket.sum += valueMs
            if (valueMs < bucket.min) bucket.min = valueMs
            if (valueMs > bucket.max) bucket.max = valueMs
            pruneMinutesLocked()
        }
    }

    fun recordError(
        code: String,
        source: String,
        meta: Map<String, String> = emptyMap(),
    ) {
        val clean = sanitizeToken(code) ?: "error"
        val now = clockMs()
        synchronized(lock) {
            pruneLocked(now)
            errorCounts[clean] = (errorCounts[clean] ?: 0) + 1
            appendEventLocked(
                RecordedDiagnosticEvent(
                    recordedAtMs = now,
                    kind = DiagnosticEventKind.ERROR,
                    name = clean,
                    valueMs = null,
                    source = source,
                    meta = sanitizeMeta(meta),
                )
            )
        }
    }

    fun snapshot(): DiagnosticsSnapshot {
        val now = clockMs()
        synchronized(lock) {
            pruneLocked(now)
            val aggregates = ArrayList<MetricAggregate>()
            val names = LinkedHashSet<String>()
            names.addAll(DiagnosticMetrics.ORDERED)
            names.addAll(stats.keys.sorted())
            for (name in names) {
                val aggregate = stats[name] ?: continue
                val values = samples[name]?.toList().orEmpty().sorted()
                if (values.isEmpty()) continue
                aggregates.add(
                    MetricAggregate(
                        name = name,
                        count = aggregate.count,
                        meanMs = aggregate.sum / aggregate.count,
                        minMs = aggregate.min,
                        maxMs = aggregate.max,
                        p50Ms = percentile(values, 0.50),
                        p95Ms = percentile(values, 0.95),
                    )
                )
            }
            val minuteList = ArrayList<LatencyMinuteAggregate>()
            for ((minute, byMetric) in minutes) {
                for ((metric, bucket) in byMetric) {
                    minuteList.add(
                        LatencyMinuteAggregate(
                            minuteIndex = minute,
                            metric = metric,
                            count = bucket.count,
                            sumMs = bucket.sum,
                            minMs = bucket.min,
                            maxMs = bucket.max,
                        )
                    )
                }
            }
            return DiagnosticsSnapshot(
                generatedAtMs = now,
                metrics = aggregates,
                errorCounts = LinkedHashMap(errorCounts),
                recentEvents = events.toList(),
                minuteAggregates = minuteList,
            )
        }
    }

    fun clear() {
        synchronized(lock) {
            events.clear()
            stats.clear()
            samples.clear()
            errorCounts.clear()
            minutes.clear()
        }
    }

    private fun appendEventLocked(event: RecordedDiagnosticEvent) {
        events.addLast(event)
        while (events.size > MAX_EVENTS) events.removeFirst()
    }

    private fun pruneLocked(now: Long) {
        val cutoff = now - EVENT_WINDOW_MS
        while (events.isNotEmpty() && events.first().recordedAtMs < cutoff) {
            events.removeFirst()
        }
    }

    private fun pruneMinutesLocked() {
        while (minutes.size > MAX_MINUTE_BUCKETS) {
            minutes.remove(minutes.firstKey())
        }
    }

    private fun sanitizeToken(value: String): String? {
        val out = StringBuilder()
        for (ch in value.trim()) {
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.') {
                out.append(ch)
            }
            if (out.length >= 64) break
        }
        return out.toString().takeIf { it.isNotEmpty() }
    }

    private fun sanitizeMeta(meta: Map<String, String>): Map<String, String> {
        if (meta.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for ((key, value) in meta) {
            if (result.size >= 8) break
            val cleanKey = sanitizeToken(key) ?: continue
            val cleanValue = value.trim().take(96)
            result[cleanKey] = cleanValue
        }
        return result
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val EVENT_WINDOW_MS = 15L * MINUTE_MS
        const val MAX_EVENTS = 2_000
        const val MAX_VALUES_ON_RING = 4_096
        const val MAX_MINUTE_BUCKETS = 720 // 12 часов по минутам

        /** Линейная интерполяция по рангу (n-1)*p; значения уже отсортированы. */
        fun percentile(sortedValues: List<Double>, fraction: Double): Double {
            if (sortedValues.isEmpty()) return 0.0
            if (sortedValues.size == 1) return sortedValues[0]
            val rank = fraction.coerceIn(0.0, 1.0) * (sortedValues.size - 1)
            val lower = floor(rank).toInt()
            val upper = ceil(rank).toInt()
            if (lower == upper) return sortedValues[lower]
            val weight = rank - lower
            return sortedValues[lower] * (1.0 - weight) + sortedValues[upper] * weight
        }
    }
}
