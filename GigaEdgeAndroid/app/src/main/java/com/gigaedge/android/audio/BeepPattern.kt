package com.gigaedge.android.audio

import com.gigaedge.android.dialogue.ReplyOutcome

data class BeepTone(val frequencyHz: Int, val durationMs: Int)

data class BeepPattern(val tones: List<BeepTone>, val gapMs: Int = 0) {
    val totalDurationMs: Int
        get() = tones.sumOf { it.durationMs } + gapMs * (tones.size - 1).coerceAtLeast(0)
}

/**
 * Централизованные короткие сигналы BEEP-режима.
 * Все паттерны укладываются в 200 мс — тот же tail_ms, за которым graph завершает reply_played
 * для tts_stub, поэтому сигнал и последующий follow-up не рассинхронизируются.
 */
object BeepPatterns {
    private val SUCCESS = BeepPattern(listOf(BeepTone(frequencyHz = 880, durationMs = 100)))
    private val ERROR = BeepPattern(
        tones = listOf(BeepTone(440, 60), BeepTone(330, 60)),
        gapMs = 30,
    )
    private val CLARIFICATION = BeepPattern(
        tones = listOf(BeepTone(660, 60), BeepTone(880, 60)),
        gapMs = 25,
    )

    fun forOutcome(outcome: ReplyOutcome): BeepPattern? = when (outcome) {
        ReplyOutcome.SUCCESS -> SUCCESS
        ReplyOutcome.ERROR -> ERROR
        ReplyOutcome.CLARIFICATION -> CLARIFICATION
        ReplyOutcome.UNKNOWN -> null
    }
}
