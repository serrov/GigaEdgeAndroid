package com.gigaedge.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import com.gigaedge.android.dialogue.ReplyOutcome
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.roundToInt

/**
 * Проигрывает короткие тональные сигналы BEEP-режима на фоновом потоке.
 * Не использует TTS/AudioTrack-поток TTS; учитывает системную громкость и DND через
 * AudioAttributes USAGE_ASSISTANCE_SONIFICATION.
 */
class BeepPlayer : BeepSink {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeBeep").apply { isDaemon = true }
    }

    @Volatile
    private var closed = false

    @Volatile
    private var activeTrack: AudioTrack? = null

    /** Диагностика: фактическая длительность воспроизведённого сигнала (вызывается из потока beep). */
    @Volatile
    var onPlaybackFinished: ((ReplyOutcome, Double) -> Unit)? = null

    /** Планирует сигнал; возвращает его длительность в мс (0 — для UNKNOWN/ошибки запуска). */
    override fun play(outcome: ReplyOutcome): Long {
        if (closed) return 0L
        val pattern = BeepPatterns.forOutcome(outcome) ?: return 0L
        val duration = pattern.totalDurationMs.toLong()
        return try {
            executor.execute { playPattern(pattern, outcome) }
            duration
        } catch (_: RejectedExecutionException) {
            0L
        }
    }

    private fun playPattern(pattern: BeepPattern, outcome: ReplyOutcome) {
        if (closed) return
        var track: AudioTrack? = null
        var startedNs = 0L
        var completed = false
        try {
            val minBuffer = AudioTrack.getMinBufferSize(
                OUTPUT_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) {
                Log.w(TAG, "beep skipped: AudioTrack min buffer failed ($minBuffer)")
                return
            }
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(OUTPUT_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val bufferBytes = maxOf(minBuffer, OUTPUT_RATE / 5 * 2)
            track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "beep skipped: AudioTrack state=${track.state}")
                return
            }
            activeTrack = track
            startedNs = SystemClock.elapsedRealtimeNanos()
            track.play()
            for ((index, tone) in pattern.tones.withIndex()) {
                writeBlocking(track, toneSamples(tone))
                if (index < pattern.tones.lastIndex && pattern.gapMs > 0) {
                    writeBlocking(track, ShortArray(samplesForMs(pattern.gapMs)))
                }
            }
            completed = !closed
        } catch (error: Exception) {
            Log.w(TAG, "beep playback failed: ${error.javaClass.simpleName}")
        } finally {
            if (track != null) {
                try {
                    track.stop()
                } catch (_: IllegalStateException) {
                }
                try {
                    track.release()
                } catch (_: Exception) {
                }
            }
            if (activeTrack === track) activeTrack = null
            if (completed && startedNs > 0L) {
                val durationMs = (SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000.0
                onPlaybackFinished?.invoke(outcome, durationMs.coerceAtLeast(0.0))
            }
        }
    }

    private fun writeBlocking(track: AudioTrack, samples: ShortArray) {
        var offset = 0
        while (offset < samples.size && !closed) {
            val written = track.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) {
                throw IllegalStateException("AudioTrack.write() вернул $written")
            }
            offset += written
        }
    }

    private fun toneSamples(tone: BeepTone): ShortArray {
        val count = samplesForMs(tone.durationMs)
        val fade = minOf(samplesForMs(FADE_MS), count / 2).coerceAtLeast(1)
        val out = ShortArray(count)
        for (i in 0 until count) {
            val angle = 2.0 * PI * tone.frequencyHz * i / OUTPUT_RATE
            val fadeFactor = when {
                i < fade -> i.toDouble() / fade
                i >= count - fade -> (count - 1 - i).toDouble() / fade
                else -> 1.0
            }.coerceIn(0.0, 1.0)
            out[i] = (sin(angle) * fadeFactor * SHORT_MAX * TONE_AMPLITUDE).roundToInt().toShort()
        }
        return out
    }

    private fun samplesForMs(ms: Int): Int = (OUTPUT_RATE * ms / 1000).coerceAtLeast(1)

    override fun close() {
        closed = true
        executor.shutdownNow()
        activeTrack?.let { track ->
            try {
                track.stop()
            } catch (_: Exception) {
            }
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
        activeTrack = null
    }

    companion object {
        private const val TAG = "GigaEdgeBeep"
        private const val OUTPUT_RATE = 16_000
        private const val FADE_MS = 5
        private const val TONE_AMPLITUDE = 0.35
        private const val SHORT_MAX = 32767.0
    }
}
