package com.gigaedge.android.enhance

import android.content.Context
import com.gigaedge.android.R
import java.util.Locale

/** Локализованные подписи для статуса/предупреждений Enhance (общие для Main/Settings/Diagnostics). */
object EnhanceTexts {
    fun fallbackReason(context: Context, state: EnhanceState): String = when (state.fallbackReason) {
        EnhanceFallbackReason.MODEL_MISSING -> context.getString(R.string.enhance_reason_model_missing)
        EnhanceFallbackReason.INIT_ERROR -> context.getString(
            R.string.enhance_reason_init_error,
            state.fallbackDetail ?: "?",
        )
        EnhanceFallbackReason.PROCESS_ERROR -> context.getString(
            R.string.enhance_reason_process_error,
            state.fallbackDetail ?: "?",
        )
        EnhanceFallbackReason.LOW_PERFORMANCE -> context.getString(
            R.string.enhance_reason_low_performance,
            String.format(Locale.US, "%.3f", state.lastLowPerformanceLatencySeconds ?: 0.0),
        )
        null -> "?"
    }

    fun warning(context: Context, state: EnhanceState): String =
        context.getString(R.string.enhance_warning_bypass, fallbackReason(context, state))
}
