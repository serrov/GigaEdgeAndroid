package com.gigaedge.android.diagnostics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.gigaedge.android.R

/** Простой live-график без сторонних библиотек: CPU % (0..100) и PSS (масштаб по максимуму). */
class DiagnosticsChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE2E8F0.toInt()
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val cpuPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2563EB.toInt()
        strokeWidth = 2.5f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pssPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF15803D.toInt()
        strokeWidth = 2.5f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF58657A.toInt()
        textSize = 13f * density
    }

    private var cpuValues: List<Double?> = emptyList()
    private var pssValues: List<Double?> = emptyList()

    fun setSeries(cpu: List<Double?>, pss: List<Double?>) {
        cpuValues = cpu
        pssValues = pss
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        val height = height.toFloat()
        val padding = 8f * density
        val contentHeight = (height - padding * 2f).coerceAtLeast(1f)
        val contentWidth = (width - padding * 2f).coerceAtLeast(1f)

        for (i in 0..4) {
            val y = padding + contentHeight * i / 4f
            canvas.drawLine(padding, y, width - padding, y, gridPaint)
        }

        val points = maxOf(cpuValues.size, pssValues.size)
        if (points < 2) {
            val message = context.getString(R.string.diagnostics_chart_empty)
            val textWidth = textPaint.measureText(message)
            canvas.drawText(
                message,
                ((width - textWidth) / 2f).coerceAtLeast(padding),
                height / 2f + textPaint.textSize / 3f,
                textPaint
            )
            return
        }

        val maxPss = pssValues.filterNotNull().filter { it.isFinite() && it > 0.0 }.maxOrNull() ?: 1.0
        drawSeries(canvas, cpuValues, 100.0, padding, contentWidth, contentHeight, cpuPaint)
        drawSeries(canvas, pssValues, maxPss, padding, contentWidth, contentHeight, pssPaint)
    }

    private fun drawSeries(
        canvas: Canvas,
        values: List<Double?>,
        scale: Double,
        pad: Float,
        contentWidth: Float,
        contentHeight: Float,
        paint: Paint,
    ) {
        if (values.size < 2 || scale <= 0.0) return
        val path = Path()
        var started = false
        for (index in values.indices) {
            val value = values[index]
            if (value == null || !value.isFinite()) {
                started = false
                continue
            }
            val x = pad + contentWidth * index / (values.size - 1).toFloat()
            val normalized = (value / scale).coerceIn(0.0, 1.0).toFloat()
            val y = pad + contentHeight * (1f - normalized)
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
        }
        canvas.drawPath(path, paint)
    }
}
