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
import kotlin.math.sqrt

/**
 * Live 44.1 kHz mono 16-bit PCM microphone recorder with real-time RMS metering.
 */
class MicRecorder {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private var recordJob: Job? = null
    private val captured = ArrayList<Short>()

    @SuppressLint("MissingPermission")
    fun start(context: Context, scope: CoroutineScope): Boolean {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm || _isRecording.value) return false

        val minBufBytes = AudioRecord.getMinBufferSize(
            DEFAULT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(DEFAULT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBufBytes * 2)
            .build()

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        synchronized(captured) { captured.clear() }
        _isRecording.value = true
        _elapsedMs.value = 0L
        _level.value = 0f

        recordJob = scope.launch(Dispatchers.IO) {
            val chunk = ShortArray(minBufBytes / 2)
            val maxSamples = DEFAULT_SAMPLE_RATE * 45 // 45s cap for ringtones
            try {
                recorder.startRecording()
                while (isActive && _isRecording.value) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        synchronized(captured) {
                            for (i in 0 until read) {
                                if (captured.size < maxSamples) {
                                    captured.add(chunk[i])
                                }
                                val norm = chunk[i] / 32768.0
                                sumSq += norm * norm
                            }
                            _elapsedMs.value = (captured.size.toLong() * 1000L) / DEFAULT_SAMPLE_RATE
                            if (captured.size >= maxSamples) {
                                _isRecording.value = false
                            }
                        }
                        val rms = sqrt(sumSq / read).toFloat()
                        _level.value = (rms * 3.5f).coerceIn(0f, 1f)
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                _isRecording.value = false
                _level.value = 0f
            }
        }
        return true
    }

    fun stop(title: String = "Voice Tone"): PcmAudioClip? {
        _isRecording.value = false
        recordJob?.cancel()
        recordJob = null
        val samples = synchronized(captured) {
            if (captured.isEmpty()) return null
            ShortArray(captured.size) { captured[it] }
        }
        return PcmAudioClip(title = title, samples = samples, sampleRate = DEFAULT_SAMPLE_RATE)
    }
}
