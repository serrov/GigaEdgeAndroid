package com.gigaedge.android.diagnostics

import org.json.JSONArray
import org.json.JSONObject

data class ExportAppInfo(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val debuggable: Boolean,
)

data class ExportDeviceInfo(
    val androidRelease: String,
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    val abis: List<String>,
)

data class ExportFeatureConfig(
    val replyOutputMode: String,
    val replyStyle: String,
    val wakeSensitivity: String,
    val wakeThresholdEffective: Double?,
    val conversationContinuationEnabled: Boolean,
    val conversationWindowSeconds: Int,
    val noiseSuppressionEnabled: Boolean,
    val mcpMode: String,
    val roomSelected: Boolean,
    val commandHistoryEnabled: Boolean,
    val commandHistoryRetentionDays: Int,
    val volumeNormalizationEnabled: Boolean = false,
)

data class ExportInput(
    val generatedAtUtc: String,
    val app: ExportAppInfo,
    val device: ExportDeviceInfo,
    val model: ModelManifestInfo,
    val feature: ExportFeatureConfig,
    val systemCurrent: SystemMetrics?,
    val systemSummary: SystemSummary,
    val systemMinutes: List<SystemMinuteAggregate>,
    val runtimeState: String,
    val serviceUptimeMs: Long?,
    val latency: DiagnosticsSnapshot,
)

/**
 * Собирает безопасный JSON-отчёт строго из allowlist полей.
 *
 * В отчёт не попадают: токены, заголовки, URL/endpoint, SSID/MAC/IP/serial, аудио, transcript/ответ,
 * MCP arguments/results. Все значения — только технические метрики, версии, счётчики и коды ошибок.
 */
object DiagnosticsExporter {
    const val SCHEMA_VERSION = 1

    fun buildJson(input: ExportInput): String {
        val root = JSONObject()
        root.put("schema_version", SCHEMA_VERSION)
        root.put("generated_at_utc", input.generatedAtUtc)
        root.put("app", appJson(input.app))
        root.put("device", deviceJson(input.device))
        root.put(
            "runtime",
            JSONObject().apply {
                put("state", input.runtimeState)
                putNullable("service_uptime_ms", input.serviceUptimeMs)
                put("model", modelJson(input.model))
            }
        )
        root.put("feature_config", featureJson(input.feature))
        root.put(
            "system",
            JSONObject().apply {
                put("current", input.systemCurrent?.let { systemCurrentJson(it) } ?: JSONObject.NULL)
                put("summary", systemSummaryJson(input.systemSummary))
                put("minute_aggregates", systemMinutesJson(input.systemMinutes))
                put("cpu_percent_normalization", "100 * delta_cpu_ms / delta_wall_ms / cpu_cores")
                put("battery_delta_note", "approximate system estimate for the sampling interval, not app-only drain")
            }
        )
        root.put("latency", latencyJson(input.latency))
        root.put(
            "errors",
            JSONObject().apply {
                for ((code, count) in input.latency.errorCounts) {
                    put(code, count)
                }
            }
        )
        root.put("recent_events", recentEventsJson(input.latency.recentEvents))
        return root.toString(2)
    }

    private fun appJson(app: ExportAppInfo): JSONObject = JSONObject().apply {
        put("package_name", app.packageName)
        put("version_name", app.versionName)
        put("version_code", app.versionCode)
        put("debuggable", app.debuggable)
    }

    private fun deviceJson(device: ExportDeviceInfo): JSONObject = JSONObject().apply {
        put("android_release", device.androidRelease)
        put("api_level", device.apiLevel)
        put("manufacturer", device.manufacturer)
        put("model", device.model)
        put("abis", JSONArray().apply { device.abis.forEach { put(it) } })
    }

    private fun modelJson(model: ModelManifestInfo): JSONObject = JSONObject().apply {
        putNullable("core_part", model.corePart)
        put(
            "parts",
            JSONObject().apply {
                for ((key, value) in model.parts.toSortedMap()) put(key, value)
            }
        )
        put("optional_parts", JSONArray().apply { model.optionalParts.forEach { put(it) } })
        putNullable("core_config_version", model.coreRuntimeVersion)
        putNullable("core_lib_version", model.coreLibVersion)
        putNullable("core_stage6_config_version", model.stage6RuntimeVersion)
        putNullable("core_stage6_lib_version", model.stage6LibVersion)
        put(
            "part_versions",
            JSONObject().apply {
                for ((partName, info) in model.partInfo.toSortedMap()) {
                    put(
                        partName,
                        JSONObject().apply {
                            putNullable("config_version", info.configVersion)
                            put(
                                "meta_versions",
                                JSONObject().apply {
                                    for ((key, value) in info.metaVersions.toSortedMap()) put(key, value)
                                }
                            )
                        }
                    )
                }
            }
        )
    }

    private fun featureJson(feature: ExportFeatureConfig): JSONObject = JSONObject().apply {
        put("reply_output_mode", feature.replyOutputMode)
        put("reply_style", feature.replyStyle)
        put("wake_sensitivity", feature.wakeSensitivity)
        putNullable("wake_threshold_effective", feature.wakeThresholdEffective)
        put("conversation_continuation_enabled", feature.conversationContinuationEnabled)
        put("conversation_window_seconds", feature.conversationWindowSeconds)
        put("noise_suppression_enabled", feature.noiseSuppressionEnabled)
        put("volume_normalization_enabled", feature.volumeNormalizationEnabled)
        put("mcp_mode", feature.mcpMode)
        put("room_selected", feature.roomSelected)
        put("command_history_enabled", feature.commandHistoryEnabled)
        put("command_history_retention_days", feature.commandHistoryRetentionDays)
    }

    private fun systemCurrentJson(sample: SystemMetrics): JSONObject = JSONObject().apply {
        put("timestamp_uptime_ms", sample.timestampMs)
        putNullable("pss_kb", sample.pssKb)
        putNullable("java_heap_used_bytes", sample.javaHeapUsedBytes)
        putNullable("java_heap_max_bytes", sample.javaHeapMaxBytes)
        putNullable("native_heap_allocated_bytes", sample.nativeHeapAllocatedBytes)
        putNullable("cpu_percent", sample.cpuPercent)
        put("cpu_cores", sample.cpuCores)
        put("thermal_status", sample.thermalStatus)
        putNullable("battery_percent", sample.batteryPercent)
        put("battery_current_available", sample.batteryCurrentMicroAmp != null)
        putNullable("battery_current_ua", sample.batteryCurrentMicroAmp)
        putNullable("battery_delta_percent", sample.batteryDeltaPercent)
        putNullable("battery_interval_seconds", sample.batteryIntervalSeconds)
        putNullable("process_uptime_ms", sample.processUptimeMs)
    }

    private fun systemSummaryJson(summary: SystemSummary): JSONObject = JSONObject().apply {
        put("sample_count", summary.sampleCount)
        putNullable("window_seconds", summary.windowSeconds)
        putNullable("cpu_percent_avg", summary.avgCpuPercent)
        putNullable("cpu_percent_min", summary.minCpuPercent)
        putNullable("cpu_percent_max", summary.maxCpuPercent)
        putNullable("pss_kb_avg", summary.avgPssKb)
        putNullable("pss_kb_min", summary.minPssKb)
        putNullable("pss_kb_max", summary.maxPssKb)
        putNullable("native_heap_allocated_bytes_avg", summary.avgNativeHeapAllocatedBytes)
        putNullable("native_heap_allocated_bytes_max", summary.maxNativeHeapAllocatedBytes)
        putNullable("battery_percent_min", summary.minBatteryPercent)
        putNullable("battery_percent_max", summary.maxBatteryPercent)
        putNullable("battery_delta_percent", summary.batteryDeltaPercent)
        putNullable("battery_interval_seconds", summary.batteryIntervalSeconds)
    }

    private fun systemMinutesJson(minutes: List<SystemMinuteAggregate>): JSONArray =
        JSONArray().apply {
            for (item in minutes) {
                put(
                    JSONObject().apply {
                        put("minute_uptime_index", item.minuteIndex)
                        put("sample_count", item.sampleCount)
                        putNullable("cpu_percent_avg", item.avgCpuPercent)
                        putNullable("cpu_percent_max", item.maxCpuPercent)
                        putNullable("pss_kb_avg", item.avgPssKb)
                        putNullable("pss_kb_max", item.maxPssKb)
                        putNullable("native_heap_allocated_bytes_avg", item.avgNativeHeapAllocatedBytes)
                        putNullable("native_heap_allocated_bytes_max", item.maxNativeHeapAllocatedBytes)
                        putNullable("battery_percent_min", item.minBatteryPercent)
                        putNullable("battery_percent_max", item.maxBatteryPercent)
                    }
                )
            }
        }

    private fun latencyJson(snapshot: DiagnosticsSnapshot): JSONObject = JSONObject().apply {
        val names = LinkedHashSet<String>()
        names.addAll(DiagnosticMetrics.ORDERED)
        names.addAll(snapshot.metrics.map { it.name }.sorted())
        for (name in names) {
            put(name, metricJson(name, snapshot.metric(name)))
        }
        put(
            "by_minute",
            JSONArray().apply {
                for (item in snapshot.minuteAggregates) {
                    put(
                        JSONObject().apply {
                            put("minute_uptime_index", item.minuteIndex)
                            put("metric", item.metric)
                            put("count", item.count)
                            put("sum_ms", item.sumMs)
                            put("min_ms", item.minMs)
                            put("max_ms", item.maxMs)
                        }
                    )
                }
            }
        )
    }

    private fun metricJson(name: String, aggregate: MetricAggregate?): JSONObject = JSONObject().apply {
        put("count", aggregate?.count ?: 0)
        putNullable("mean_ms", aggregate?.meanMs)
        putNullable("min_ms", aggregate?.minMs)
        putNullable("max_ms", aggregate?.maxMs)
        putNullable("p50_ms", aggregate?.p50Ms)
        putNullable("p95_ms", aggregate?.p95Ms)
        val note = DiagnosticMetrics.unavailableReason(name)
        if (note != null) put("note", note)
    }

    private fun recentEventsJson(events: List<RecordedDiagnosticEvent>): JSONArray =
        JSONArray().apply {
            for (event in events.takeLast(50)) {
                put(
                    JSONObject().apply {
                        put("timestamp_uptime_ms", event.recordedAtMs)
                        put("source", event.source)
                        put("type", event.kind.wire)
                        put("name", event.name)
                        putNullable("value_ms", event.valueMs)
                        if (event.meta.isNotEmpty()) {
                            put(
                                "meta",
                                JSONObject().apply {
                                    for ((key, value) in event.meta) put(key, value)
                                }
                            )
                        }
                    }
                )
            }
        }

    private fun JSONObject.putNullable(key: String, value: Any?) {
        when (value) {
            null -> put(key, JSONObject.NULL)
            is Double -> put(key, if (value.isFinite()) value else JSONObject.NULL)
            is Float -> put(key, if (value.isFinite()) value.toDouble() else JSONObject.NULL)
            else -> put(key, value)
        }
    }
}
