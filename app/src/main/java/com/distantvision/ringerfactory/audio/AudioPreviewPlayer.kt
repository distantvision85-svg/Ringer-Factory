package com.distantvision.ringerfactory.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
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
 * Low-latency AudioTrack player with Android AudioFocus management and instant-flush stop.
 */
class AudioPreviewPlayer {

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private val playbackGen = AtomicLong(0L)
    private var playJob: Job? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var activeAudioManager: AudioManager? = null

    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    /**
     * Streams [clip] through a mono 16-bit [AudioTrack] on [Dispatchers.IO] with transient audio focus.
     * Uses an [AtomicLong] generation token so overlapping [stop] or [play] calls never leak stale
     * state updates, and drains the hardware buffer tail on non-looping clips before firing [onNaturalComplete].
     */
    fun play(
        context: Context,
        clip: PcmAudioClip,
        scope: CoroutineScope,
        loop: Boolean = false,
        onNaturalComplete: (() -> Unit)? = null,
        onFocusLost: (() -> Unit)? = null
    ) {
        stop()
        if (clip.samples.isEmpty() || clip.sampleRate <= 0) return

        val gen = playbackGen.incrementAndGet()
        _isPlaying.value = true
        _progress.value = 0f

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(audioAttrs)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    stop()
                    onFocusLost?.invoke()
                }
            }
            .build()

        activeAudioManager = audioManager
        activeFocusRequest = focusRequest
        runCatching { audioManager?.requestAudioFocus(focusRequest) }

        playJob = scope.launch(Dispatchers.IO) {
            val minBufBytes = AudioTrack.getMinBufferSize(
                clip.sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufBytes <= 0) {
                if (playbackGen.get() == gen) {
                    abandonFocusIfCurrent(focusRequest)
                    _isPlaying.value = false
                    _progress.value = 0f
                }
                return@launch
            }

            val bufferBytes = maxOf(minBufBytes * 2, 4096)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(audioAttrs)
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
                    abandonFocusIfCurrent(focusRequest)
                    _isPlaying.value = false
                    _progress.value = 0f
                }
                return@launch
            }

            activeTrack = track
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
                if (activeTrack === track) {
                    activeTrack = null
                }
                runCatching { track.stop() }
                runCatching { track.release() }
                if (playbackGen.get() == gen) {
                    abandonFocusIfCurrent(focusRequest)
                    _isPlaying.value = false
                    _progress.value = 0f
                    if (completedNaturally) {
                        onNaturalComplete?.invoke()
                    }
                }
            }
        }
    }

    /** Immediately silences playback via `pause()` + `flush()`, cancels the writer coroutine, and abandons focus. */
    fun stop() {
        playbackGen.incrementAndGet()
        val track = activeTrack
        activeTrack = null
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        playJob?.cancel()
        playJob = null
        val req = activeFocusRequest
        if (req != null) {
            abandonFocusIfCurrent(req)
        }
        _isPlaying.value = false
        _progress.value = 0f
    }

    private fun abandonFocusIfCurrent(request: AudioFocusRequest) {
        if (activeFocusRequest === request) {
            runCatching { activeAudioManager?.abandonAudioFocusRequest(request) }
            activeFocusRequest = null
        }
    }
}
