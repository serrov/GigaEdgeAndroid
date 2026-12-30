package com.gigaedge.android.audio

import com.gigaedge.android.dialogue.ReplyOutcome
import com.gigaedge.android.settings.ReplyOutputMode
import java.io.Closeable

interface BeepSink : Closeable {
    fun play(outcome: ReplyOutcome): Long
}

/**
 * Маршрутизация звукового ответа по режиму:
 *  - VOICE: TTS и AudioTrack работают штатным путём (NativeRuntimeController.ttsLoop);
 *  - BEEP: TTS отключён в native, проигрывается короткий сигнал по ReplyOutcome,
 *          микрофон глушится на время сигнала + небольшой guard;
 *  - SILENT: никакого звука, только UI/история (позже).
 */
class ReplyOutputController(private val beepPlayer: BeepSink) : Closeable {
    @Volatile
    private var outputMode: ReplyOutputMode = ReplyOutputMode.VOICE

    fun setMode(newMode: ReplyOutputMode) {
        outputMode = newMode
    }

    /** Вызывается при получении структурированного outcome; возвращает длительность сигнала (мс, 0 если не было). */
    fun onReplyOutcome(outcome: ReplyOutcome, muteInputFor: (Long) -> Unit): Long {
        if (outputMode != ReplyOutputMode.BEEP) return 0L
        if (outcome == ReplyOutcome.UNKNOWN) return 0L
        val duration = beepPlayer.play(outcome)
        if (duration > 0L) {
            muteInputFor(duration + MIC_MUTE_GRACE_MS)
        }
        return duration
    }

    override fun close() {
        beepPlayer.close()
    }

    companion object {
        private const val MIC_MUTE_GRACE_MS = 50L
    }
}
