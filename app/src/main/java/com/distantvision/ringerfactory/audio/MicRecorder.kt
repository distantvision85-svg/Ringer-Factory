package com.distantvision.ringerfactory.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/**
 * Live 44.1 kHz mono 16-bit PCM microphone recorder with real-time RMS metering.
 */
class MicRecorder {

    companion object {
        const val MAX_RECORD_SECONDS = 45
    }

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val recordGen = AtomicLong(0L)
    private var recordJob: Job? = null
    private val lock = Any()
    private val maxSamples = DEFAULT_SAMPLE_RATE * MAX_RECORD_SECONDS
    private var captured = ShortArray(DEFAULT_SAMPLE_RATE * 5)
    private var capturedCount = 0

    /**
     * Starts capturing 44.1 kHz mono 16-bit PCM on [Dispatchers.IO] after verifying `RECORD_AUDIO`.
     * Automatically stops at [MAX_RECORD_SECONDS] and invokes [onAutoStopped] with the captured clip.
     *
     * @return `true` if the [AudioRecord] instance initialized and started cleanly.
     */
    @SuppressLint("MissingPermission")
    fun start(
        context: Context,
        scope: CoroutineScope,
        onAutoStopped: ((PcmAudioClip) -> Unit)? = null
    ): Boolean {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm || _isRecording.value) return false

        val minBufBytes = AudioRecord.getMinBufferSize(
            DEFAULT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) return false
        val bufferBytes = maxOf(minBufBytes * 2, 4096)

        val recorder = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(DEFAULT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .build()
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return false
        }

        val gen = recordGen.incrementAndGet()
        synchronized(lock) {
            captured = ShortArray(DEFAULT_SAMPLE_RATE * 5)
            capturedCount = 0
        }
        _isRecording.value = true
        _elapsedMs.value = 0L
        _level.value = 0f

        recordJob = scope.launch(Dispatchers.IO) {
            val chunk = ShortArray(maxOf(minBufBytes / 2, 1024))
            var hitCap = false
            try {
                recorder.startRecording()
                while (isActive && recordGen.get() == gen && _isRecording.value) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        synchronized(lock) {
                            val canTake = minOf(read, maxSamples - capturedCount)
                            if (capturedCount + canTake > captured.size) {
                                val nextCap = minOf(maxSamples, maxOf(captured.size * 2, capturedCount + canTake))
                                captured = captured.copyOf(nextCap)
                            }
                            for (i in 0 until canTake) {
                                captured[capturedCount++] = chunk[i]
                            }
                            for (i in 0 until read) {
                                val norm = chunk[i] / 32768.0
                                sumSq += norm * norm
                            }
                            _elapsedMs.value = (capturedCount.toLong() * 1000L) / DEFAULT_SAMPLE_RATE
                            if (capturedCount >= maxSamples) {
                                hitCap = true
                                _isRecording.value = false
                            }
                        }
                        val rms = sqrt(sumSq / read).toFloat()
                        if (recordGen.get() == gen) {
                            _level.value = (rms * 3.5f).coerceIn(0f, 1f)
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } catch (_: Throwable) {
                // Gracefully exit on AudioRecord interruption
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                if (recordGen.get() == gen) {
                    _isRecording.value = false
                    _level.value = 0f
                    if (hitCap && onAutoStopped != null) {
                        val clip = snapshotLocked("Voice Tone")
                        if (clip != null) {
                            onAutoStopped(clip)
                        }
                    }
                }
            }
        }
        return true
    }

    /** Stops recording, releases the capture loop, and returns a snapshot of recorded samples (or `null` if empty). */
    fun stop(title: String = "Voice Tone"): PcmAudioClip? {
        recordGen.incrementAndGet()
        _isRecording.value = false
        _level.value = 0f
        recordJob?.cancel()
        recordJob = null
        return snapshotLocked(title)
    }

    private fun snapshotLocked(title: String): PcmAudioClip? {
        val samples = synchronized(lock) {
            if (capturedCount <= 0) return null
            captured.copyOf(capturedCount)
        }
        return PcmAudioClip(title = title, samples = samples, sampleRate = DEFAULT_SAMPLE_RATE)
    }
}
