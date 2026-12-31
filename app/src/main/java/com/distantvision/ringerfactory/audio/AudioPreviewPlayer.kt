package com.distantvision.ringerfactory.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Low-latency AudioTrack player for instant previewing of trimmed, synthesized, or recorded PCM clips.
 */
class AudioPreviewPlayer {

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private var playJob: Job? = null

    fun play(clip: PcmAudioClip, scope: CoroutineScope, loop: Boolean = false) {
        stop()
        if (clip.samples.isEmpty()) return

        _isPlaying.value = true
        _progress.value = 0f

        playJob = scope.launch(Dispatchers.IO) {
            val minBufBytes = AudioTrack.getMinBufferSize(
                clip.sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(clip.sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBufBytes * 2)
                .build()

            try {
                track.play()
                val chunkSize = 2048
                do {
                    var offset = 0
                    while (isActive && offset < clip.samples.size) {
                        val count = minOf(chunkSize, clip.samples.size - offset)
                        track.write(clip.samples, offset, count)
                        offset += count
                        _progress.value = (offset.toFloat() / clip.samples.size).coerceIn(0f, 1f)
                    }
                } while (isActive && loop)
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
                _isPlaying.value = false
                _progress.value = 0f
            }
        }
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        _isPlaying.value = false
        _progress.value = 0f
    }
}
