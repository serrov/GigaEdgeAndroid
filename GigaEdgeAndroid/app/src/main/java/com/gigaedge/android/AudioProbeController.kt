package com.gigaedge.android

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Локальная проверка AudioRecord и AudioTrack для этапа 5.
 *
 * Не использует Giga Edge, JNI и сеть. Аудио не пишется на диск: сэмплы
 * обрабатываются в памяти только для отображения уровня/длительности.
 * Все публичные методы и callback-и выполняются на главном потоке.
 */
class AudioProbeController(private val listener: Listener) {

    interface Listener {
        fun onRecordingStarted(sampleRate: Int, usedFallbackRate: Boolean)
        fun onRecordingProgress(levelPercent: Int, rms: Int, peak: Int, durationSeconds: Double)
        fun onRecordingStopped()
        fun onRecordingError(message: String?)
        fun onToneStarted(sampleRate: Int)
        fun onToneCompleted(sampleRate: Int)
        fun onToneStopped()
        fun onToneError(message: String?)
    }

    private data class OpenedRecord(
        val record: AudioRecord,
        val sampleRate: Int,
        val bufferBytes: Int,
        val minBufferBytes: Int,
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var recording = false
    private var activeRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    private var recordingGeneration = 0

    @Volatile
    private var tonePlaying = false
    private var toneThread: Thread? = null
    private var toneGeneration = 0

    val isRecording: Boolean
        get() = recording

    val isTonePlaying: Boolean
        get() = tonePlaying

    @SuppressLint("MissingPermission") // RECORD_AUDIO проверяется в MainActivity до запуска.
    fun startRecording() {
        if (recording || tonePlaying) return

        val opened = openAudioRecord()
        if (opened == null) {
            listener.onRecordingError(null)
            return
        }

        try {
            opened.record.startRecording()
        } catch (error: Exception) {
            Log.e(TAG, "AudioRecord.startRecording failed", error)
            releaseRecord(opened.record)
            listener.onRecordingError(error.message ?: error.javaClass.simpleName)
            return
        }

        if (opened.record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            Log.e(TAG, "AudioRecord is not recording after start: state=${opened.record.recordingState}")
            releaseRecord(opened.record)
            listener.onRecordingError(null)
            return
        }

        recordingGeneration++
        val generation = recordingGeneration
        recording = true
        activeRecord = opened.record

        Log.i(
            TAG,
            "AudioRecord started: actualRate=${opened.sampleRate} Hz, channels=mono, encoding=PCM16, " +
                "bufferBytes=${opened.bufferBytes}, minBufferBytes=${opened.minBufferBytes}, " +
                "fallback=${opened.sampleRate != PREFERRED_RECORD_RATE}"
        )

        listener.onRecordingStarted(
            opened.sampleRate,
            usedFallbackRate = opened.sampleRate != PREFERRED_RECORD_RATE
        )

        recordingThread = Thread(
            { readLoop(generation, opened) },
            "GigaEdgeMicProbe"
        ).apply {
            isDaemon = true
            start()
        }
    }

    fun stopRecording() {
        if (!recording && activeRecord == null) return

        val wasRecording = recording
        recording = false
        recordingGeneration++

        val record = activeRecord
        activeRecord = null
        val thread = recordingThread
        recordingThread = null

        if (record != null) {
            try {
                record.stop()
            } catch (error: IllegalStateException) {
                Log.w(TAG, "AudioRecord.stop ignored: ${error.message}")
            }
        }

        joinThread(thread)
        record?.let { releaseRecord(it) }
        Log.i(TAG, "AudioRecord released (wasRecording=$wasRecording)")

        if (wasRecording) {
            listener.onRecordingStopped()
        }
    }

    fun playTestTone(): Boolean {
        if (recording || tonePlaying) return false

        toneGeneration++
        val generation = toneGeneration
        tonePlaying = true

        toneThread = Thread(
            { toneLoop(generation) },
            "GigaEdgeToneProbe"
        ).apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stopTone() {
        if (!tonePlaying && toneThread == null) return

        val wasPlaying = tonePlaying
        tonePlaying = false
        toneGeneration++

        val thread = toneThread
        toneThread = null
        joinThread(thread)
        Log.i(TAG, "Tone playback stopped (wasPlaying=$wasPlaying)")

        if (wasPlaying) {
            listener.onToneStopped()
        }
    }

    /** Останавливает и освобождает аудиоресурсы; вызывать из onStop(). */
    fun stopAll() {
        stopRecording()
        stopTone()
    }

    /** Полное завершение: останавливает аудио и снимает отложенные callback-и. */
    fun shutdown() {
        stopAll()
        mainHandler.removeCallbacksAndMessages(null)
    }

    @SuppressLint("MissingPermission")
    private fun openAudioRecord(): OpenedRecord? {
        for (requestedRate in RECORD_SAMPLE_RATES) {
            val minBuffer = AudioRecord.getMinBufferSize(
                requestedRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                Log.w(TAG, "AudioRecord.getMinBufferSize failed: rate=$requestedRate, code=$minBuffer")
                continue
            }

            // Около 100 мс буфера, но не меньше системного минимума.
            val bufferBytes = max(minBuffer, requestedRate / 5)
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(requestedRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            var record: AudioRecord? = null
            try {
                record = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()

                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    Log.w(TAG, "AudioRecord not initialized: requestedRate=$requestedRate, state=${record.state}")
                    releaseRecord(record)
                    continue
                }

                val actualRate = record.sampleRate.takeIf { it > 0 } ?: requestedRate
                return OpenedRecord(record, actualRate, bufferBytes, minBuffer)
            } catch (error: Exception) {
                Log.w(TAG, "AudioRecord init failed: requestedRate=$requestedRate, error=${error.message}")
                record?.let { releaseRecord(it) }
            }
        }
        return null
    }

    private fun readLoop(generation: Int, opened: OpenedRecord) {
        val record = opened.record
        val chunkSamples = max(MIN_CHUNK_SAMPLES, opened.sampleRate / 50) // ~20 мс
        val chunk = ShortArray(chunkSamples)
        var totalSamples = 0L
        var lastUiMs = 0L
        var readErrorCode: Int? = null
        var failure: String? = null

        while (recording && generation == recordingGeneration) {
            val read = try {
                record.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
                Log.e(TAG, "AudioRecord.read failed with exception", error)
                break
            }

            if (read < 0) {
                readErrorCode = read
                Log.e(TAG, "AudioRecord.read failed: code=$read")
                break
            }
            if (read == 0) {
                continue
            }

            totalSamples += read

            var sumSquares = 0.0
            var peak = 0
            for (index in 0 until read) {
                val sample = chunk[index].toInt()
                val magnitude = abs(sample)
                if (magnitude > peak) peak = magnitude
                sumSquares += sample.toDouble() * sample.toDouble()
            }

            val rms = sqrt(sumSquares / read)
            val rmsNormalized = rms / 32768.0
            val dbfs = if (rmsNormalized > 0.0) 20.0 * log10(rmsNormalized) else -120.0
            val levelPercent = (((dbfs + 60.0) / 60.0) * 100.0).coerceIn(0.0, 100.0).roundToInt()
            val durationSeconds = totalSamples.toDouble() / opened.sampleRate

            val now = SystemClock.elapsedRealtime()
            if (lastUiMs == 0L || now - lastUiMs >= UI_UPDATE_INTERVAL_MS) {
                lastUiMs = now
                postRecordingProgress(generation, levelPercent, rms.roundToInt(), peak, durationSeconds)
            }
        }

        val errorMessage = when {
            failure != null -> failure
            readErrorCode != null -> "код ошибки read(): $readErrorCode"
            else -> null
        }
        if (errorMessage != null) {
            mainHandler.post {
                if (generation == recordingGeneration && recording) {
                    listener.onRecordingError(errorMessage)
                }
            }
        }
    }

    private fun postRecordingProgress(
        generation: Int,
        levelPercent: Int,
        rms: Int,
        peak: Int,
        durationSeconds: Double,
    ) {
        mainHandler.post {
            if (generation == recordingGeneration && recording) {
                listener.onRecordingProgress(levelPercent, rms, peak, durationSeconds)
            }
        }
    }

    private fun toneLoop(generation: Int) {
        var track: AudioTrack? = null
        var sampleRate = 0
        var errorMessage: String? = null
        var failed = false
        var completed = false

        try {
            val opened = openAudioTrack()
            if (opened == null) {
                failed = true
            } else {
                track = opened.track
                sampleRate = opened.sampleRate
                if (!tonePlaying || generation != toneGeneration) return

                val tone = generateTone(sampleRate)
                val chunkSamples = (sampleRate / 50).coerceAtLeast(1)

                track.play()
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    failed = true
                    errorMessage = "AudioTrack не перешёл в состояние воспроизведения"
                } else {
                    Log.i(
                        TAG,
                        "AudioTrack started: rate=$sampleRate Hz, channels=mono, encoding=PCM16, " +
                            "durationMs=${TONE_DURATION_MS}, frequencyHz=$TONE_FREQUENCY_HZ, " +
                            "bufferBytes=${opened.bufferBytes}"
                    )
                    postToneStarted(generation, sampleRate)

                    var offset = 0
                    while (
                        offset < tone.size &&
                        tonePlaying &&
                        generation == toneGeneration
                    ) {
                        val chunkSize = min(chunkSamples, tone.size - offset)
                        val written = track.write(tone, offset, chunkSize, AudioTrack.WRITE_BLOCKING)
                        if (written < 0) {
                            failed = true
                            errorMessage = "AudioTrack.write вернул код ошибки $written"
                            break
                        }
                        if (written == 0) {
                            failed = true
                            errorMessage = "AudioTrack.write не принял данные (0 сэмплов)"
                            break
                        }
                        offset += written
                    }

                    if (!failed && tonePlaying && generation == toneGeneration) {
                        val startedAt = SystemClock.elapsedRealtime()
                        while (
                            tonePlaying &&
                            generation == toneGeneration &&
                            track.playState == AudioTrack.PLAYSTATE_PLAYING &&
                            track.playbackHeadPosition < tone.size &&
                            SystemClock.elapsedRealtime() - startedAt < TONE_TIMEOUT_MS
                        ) {
                            Thread.sleep(TONE_POLL_INTERVAL_MS)
                        }

                        if (tonePlaying && generation == toneGeneration) {
                            if (track.playbackHeadPosition >= tone.size) {
                                completed = true
                            } else if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                failed = true
                                errorMessage = "Воспроизведение остановилось на ${track.playbackHeadPosition} из ${tone.size} сэмплов"
                            } else {
                                failed = true
                                errorMessage = "Тестовый тон не завершился за $TONE_TIMEOUT_MS мс"
                            }
                        }
                    }
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            failed = true
            errorMessage = error.message ?: error.javaClass.simpleName
            Log.e(TAG, "AudioTrack playback failed", error)
        } finally {
            if (track != null) {
                try {
                    track.stop()
                } catch (_: IllegalStateException) {
                }
                releaseTrack(track)
                Log.i(TAG, "AudioTrack released (rate=$sampleRate)")
            }
        }

        if (failed) {
            postToneError(generation, errorMessage)
        } else if (completed) {
            postToneCompleted(generation, sampleRate)
        }
    }

    private data class OpenedTrack(
        val track: AudioTrack,
        val sampleRate: Int,
        val bufferBytes: Int,
    )

    private fun openAudioTrack(): OpenedTrack? {
        for (requestedRate in TONE_SAMPLE_RATES) {
            val minBuffer = AudioTrack.getMinBufferSize(
                requestedRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                Log.w(TAG, "AudioTrack.getMinBufferSize failed: rate=$requestedRate, code=$minBuffer")
                continue
            }

            // Около 100 мс буфера, но не меньше системного минимума.
            val bufferBytes = max(minBuffer, requestedRate / 10 * 2)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(requestedRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    Log.w(TAG, "AudioTrack not initialized: requestedRate=$requestedRate, state=${track.state}")
                    releaseTrack(track)
                    continue
                }
                return OpenedTrack(track, requestedRate, bufferBytes)
            } catch (error: Exception) {
                Log.w(TAG, "AudioTrack init failed: requestedRate=$requestedRate, error=${error.message}")
                track?.let { releaseTrack(it) }
            }
        }
        return null
    }

    private fun postToneStarted(generation: Int, sampleRate: Int) {
        mainHandler.post {
            if (generation == toneGeneration && tonePlaying) {
                listener.onToneStarted(sampleRate)
            }
        }
    }

    private fun postToneCompleted(generation: Int, sampleRate: Int) {
        mainHandler.post {
            if (generation != toneGeneration || !tonePlaying) return@post
            tonePlaying = false
            toneGeneration++
            val thread = toneThread
            toneThread = null
            joinThread(thread)
            listener.onToneCompleted(sampleRate)
        }
    }

    private fun postToneError(generation: Int, message: String?) {
        mainHandler.post {
            if (generation != toneGeneration || !tonePlaying) return@post
            tonePlaying = false
            toneGeneration++
            val thread = toneThread
            toneThread = null
            joinThread(thread)
            listener.onToneError(message)
        }
    }

    private fun generateTone(sampleRate: Int): ShortArray {
        val totalSamples = (sampleRate * TONE_DURATION_MS / 1000).coerceAtLeast(1)
        val fadeSamples = min(totalSamples / 4, sampleRate * TONE_FADE_MS / 1000).coerceAtLeast(1)
        val samples = ShortArray(totalSamples)
        for (index in 0 until totalSamples) {
            val envelope = when {
                index < fadeSamples -> index.toDouble() / fadeSamples
                index >= totalSamples - fadeSamples -> (totalSamples - 1 - index).toDouble() / fadeSamples
                else -> 1.0
            }
            val value = sin(2.0 * PI * TONE_FREQUENCY_HZ * index / sampleRate) *
                envelope * (TONE_AMPLITUDE * Short.MAX_VALUE)
            samples[index] = value.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return samples
    }

    private fun releaseRecord(record: AudioRecord) {
        try {
            record.release()
        } catch (error: Exception) {
            Log.w(TAG, "AudioRecord.release failed: ${error.message}")
        }
    }

    private fun releaseTrack(track: AudioTrack) {
        try {
            track.release()
        } catch (error: Exception) {
            Log.w(TAG, "AudioTrack.release failed: ${error.message}")
        }
    }

    private fun joinThread(thread: Thread?) {
        if (thread == null) return
        try {
            thread.join(THREAD_JOIN_TIMEOUT_MS)
            if (thread.isAlive) {
                thread.interrupt()
                thread.join(THREAD_INTERRUPT_JOIN_TIMEOUT_MS)
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        private const val TAG = "GigaEdgeAudio"

        private const val PREFERRED_RECORD_RATE = 16_000
        private val RECORD_SAMPLE_RATES = intArrayOf(16_000, 48_000, 44_100, 22_050, 8_000)
        private const val MIN_CHUNK_SAMPLES = 160
        private const val UI_UPDATE_INTERVAL_MS = 100L
        private const val THREAD_JOIN_TIMEOUT_MS = 1_000L
        private const val THREAD_INTERRUPT_JOIN_TIMEOUT_MS = 300L

        private val TONE_SAMPLE_RATES = intArrayOf(24_000, 48_000, 44_100)
        private const val TONE_FREQUENCY_HZ = 440.0
        private const val TONE_DURATION_MS = 600
        private const val TONE_FADE_MS = 20
        private const val TONE_AMPLITUDE = 0.25
        private const val TONE_POLL_INTERVAL_MS = 20L
        private const val TONE_TIMEOUT_MS = 5_000L
    }
}
