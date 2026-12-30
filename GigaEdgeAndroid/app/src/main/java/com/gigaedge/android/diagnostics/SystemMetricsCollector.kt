package com.gigaedge.android.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import kotlin.math.roundToInt

/**
 * Малочастотный сборщик системных показателей. Вызывать только из фонового потока диагностики
 * (или синхронизированно): никаких аудио-чанков и блокировки голосового pipeline.
 *
 * Все недоступные значения возвращаются как null / "Недоступно", а не как 0.
 */
class SystemMetricsCollector(context: Context) {
    private val appContext = context.applicationContext

    private var prevCpuMs: Long? = null
    private var prevWallMs: Long? = null
    private var baselineBatteryPercent: Int? = null
    private var baselineWallMs: Long? = null
    private var baselineCaptured = false

    @Synchronized
    fun resetBaseline() {
        prevCpuMs = null
        prevWallMs = null
        baselineBatteryPercent = null
        baselineWallMs = null
        baselineCaptured = false
    }

    @Synchronized
    fun sample(): SystemMetrics {
        val nowWallMs = SystemClock.elapsedRealtime()
        val nowUptimeMs = SystemClock.uptimeMillis()
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val cpuMs = try {
            Process.getElapsedCpuTime()
        } catch (_: Throwable) {
            null
        }
        val cpuPercent = if (cpuMs != null && prevCpuMs != null && prevWallMs != null) {
            SystemMetricsMath.normalizedCpuPercent(prevCpuMs!!, prevWallMs!!, cpuMs, nowWallMs, cores)
        } else {
            null
        }
        if (cpuMs != null) {
            prevCpuMs = cpuMs
            prevWallMs = nowWallMs
        }

        val pssKb = try {
            val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val infos = activityManager?.getProcessMemoryInfo(intArrayOf(Process.myPid()))
            infos?.firstOrNull()?.totalPss?.toLong()
        } catch (_: Throwable) {
            null
        }

        val (javaHeapUsed, javaHeapMax) = try {
            val runtime = Runtime.getRuntime()
            val used = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
            val max = runtime.maxMemory().takeIf { it > 0L }
            used to max
        } catch (_: Throwable) {
            null to null
        }

        val nativeHeapBytes = try {
            Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)
        } catch (_: Throwable) {
            null
        }

        val thermalLabel = try {
            val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (powerManager != null) {
                SystemMetricsMath.thermalStatusLabel(powerManager.currentThermalStatus)
            } else {
                "Недоступно"
            }
        } catch (_: Throwable) {
            "Недоступно"
        }

        val (batteryPercent, batteryCurrentUa) = readBattery()
        if (!baselineCaptured && batteryPercent != null) {
            baselineBatteryPercent = batteryPercent
            baselineWallMs = nowWallMs
            baselineCaptured = true
        }
        val batteryDelta = if (baselineBatteryPercent != null && batteryPercent != null) {
            batteryPercent - baselineBatteryPercent!!
        } else {
            null
        }
        val batteryInterval = if (baselineWallMs != null && batteryPercent != null) {
            ((nowWallMs - baselineWallMs!!).coerceAtLeast(0L)) / 1000L
        } else {
            null
        }

        val processUptimeMs = try {
            (nowUptimeMs - Process.getStartUptimeMillis()).coerceAtLeast(0L)
        } catch (_: Throwable) {
            null
        }

        return SystemMetrics(
            timestampMs = nowWallMs,
            pssKb = pssKb,
            javaHeapUsedBytes = javaHeapUsed,
            javaHeapMaxBytes = javaHeapMax,
            nativeHeapAllocatedBytes = nativeHeapBytes,
            cpuPercent = cpuPercent,
            cpuCores = cores,
            thermalStatus = thermalLabel,
            batteryPercent = batteryPercent,
            batteryCurrentMicroAmp = batteryCurrentUa,
            batteryDeltaPercent = batteryDelta,
            batteryIntervalSeconds = batteryInterval,
            processUptimeMs = processUptimeMs,
        )
    }

    private fun readBattery(): Pair<Int?, Int?> {
        var percent: Int? = null
        var currentUa: Int? = null
        val batteryManager = try {
            appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        } catch (_: Throwable) {
            null
        }
        if (batteryManager != null) {
            try {
                val capacity = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (capacity in 0..100) percent = capacity
            } catch (_: Throwable) {
            }
            try {
                val raw = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                // Драйверы без датчика возвращают Integer.MIN_VALUE или 0; отсекаем и физически
                // неправдоподобные значения (более ±15 А), чтобы не показывать выдуманный ток.
                if (raw != Int.MIN_VALUE && raw != 0 && raw in -15_000_000..15_000_000) {
                    currentUa = raw
                }
            } catch (_: Throwable) {
            }
        }
        if (percent == null) {
            try {
                val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) {
                    percent = (level * 100f / scale).roundToInt().coerceIn(0, 100)
                }
            } catch (_: Throwable) {
            }
        }
        return percent to currentUa
    }
}
