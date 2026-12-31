package com.distantvision.ringerfactory.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency AudioTrack player for instant previewing of trimmed, synthesized, or recorded PCM clips.
 */
class AudioPreviewPlayer {

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private val playbackGen = AtomicLong(0L)
    private var playJob: Job? = null

    fun play(
        clip: PcmAudioClip,
        scope: CoroutineScope,
        loop: Boolean = false,
        onNaturalComplete: (() -> Unit)? = null
    ) {
        stop()
        if (clip.samples.isEmpty() || clip.sampleRate <= 0) return

        val gen = playbackGen.incrementAndGet()
        _isPlaying.value = true
        _progress.value = 0f

        playJob = scope.launch(Dispatchers.IO) {
            val minBufBytes = AudioTrack.getMinBufferSize(
                clip.sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufBytes <= 0) {
                if (playbackGen.get() == gen) {
                    _isPlaying.value = false
                    _progress.value = 0f
                }
                return@launch
            }

            val bufferBytes = maxOf(minBufBytes * 2, 4096)
            val track = runCatching {
                AudioTrack.Builder()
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
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
            }.getOrNull()

            if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { track?.release() }
                if (playbackGen.get() == gen) {
                    _isPlaying.value = false
                    _progress.value = 0f
                }
                return@launch
            }

            var completedNaturally = false
            try {
                track.play()
                val chunkSize = 2048
                do {
                    var offset = 0
                    while (isActive && playbackGen.get() == gen && offset < clip.samples.size) {
                        val count = minOf(chunkSize, clip.samples.size - offset)
                        val written = track.write(clip.samples, offset, count)
                        if (written <= 0) break
                        offset += written
                        if (playbackGen.get() == gen) {
                            _progress.value = (offset.toFloat() / clip.samples.size).coerceIn(0f, 1f)
                        }
                    }
                } while (isActive && playbackGen.get() == gen && loop)

                // Wait for buffered tail to finish playing out of the speaker on non-looping clips
                if (isActive && playbackGen.get() == gen && !loop) {
                    val tailMs = ((bufferBytes / 2).toLong() * 1000L / clip.sampleRate).coerceIn(50L, 600L)
                    var waited = 0L
                    while (isActive && playbackGen.get() == gen &&
                        track.playbackHeadPosition < clip.samples.size &&
                        waited < tailMs + 150L
                    ) {
                        delay(25L)
                        waited += 25L
                    }
                    completedNaturally = isActive && playbackGen.get() == gen
                }
            } catch (_: Throwable) {
                // Ignore AudioTrack runtime interruption during stop/release
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
                if (playbackGen.get() == gen) {
                    _isPlaying.value = false
                    _progress.value = 0f
                    if (completedNaturally) {
                        onNaturalComplete?.invoke()
                    }
                }
            }
        }
    }

    fun stop() {
        playbackGen.incrementAndGet()
        playJob?.cancel()
        playJob = null
        _isPlaying.value = false
        _progress.value = 0f
    }
}
