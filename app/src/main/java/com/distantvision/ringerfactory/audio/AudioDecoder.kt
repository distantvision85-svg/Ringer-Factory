package com.distantvision.ringerfactory.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

/**
 * Result of decoding a bounded window from an imported audio file.
 *
 * @property clip Decoded mono 16-bit PCM segment (up to [AudioDecoder.MAX_DECODE_SECONDS]).
 * @property fullTrackDurationMs Total duration of the source track reported by container metadata.
 * @property windowStartMs Actual sync-aligned start offset (ms) of [clip] inside the source track.
 */
data class DecodedAudioWindow(
    val clip: PcmAudioClip,
    val fullTrackDurationMs: Long,
    val windowStartMs: Long
)

/**
 * Decodes local audio files (MP3, M4A, AAC, OGG, WAV) selected via SAF or MediaStore into mono 16-bit PCM.
 * Supports seeking into any 90-second window of longer tracks without exhausting device RAM.
 */
object AudioDecoder {

    const val MAX_DECODE_SECONDS = 90
    private const val MAX_WAV_FAST_PATH_BYTES = 24 * 1024 * 1024 // 24 MB cap to prevent OOM
    private const val MAX_POST_EOS_IDLE_ITERATIONS = 250

    /** Decodes up to [MAX_DECODE_SECONDS] from the beginning of [uri] on [Dispatchers.IO]. */
    suspend fun decodeUri(context: Context, uri: Uri): Result<PcmAudioClip> {
        return decodeUriWindow(context, uri, 0L).map { it.clip }
    }

    /**
     * Decodes a window starting near [startOffsetMs] from [uri] on [Dispatchers.IO].
     * Uses [WavCodec] as a fast path for uncompressed 16-bit WAVs (up to 24 MB) and falls back
     * to [MediaExtractor] + [MediaCodec] supporting 16-bit, 8-bit, and float PCM downmixed to mono.
     */
    suspend fun decodeUriWindow(
        context: Context,
        uri: Uri,
        startOffsetMs: Long = 0L
    ): Result<DecodedAudioWindow> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = queryDisplayName(context, uri)
            val title = displayName
                ?.substringBeforeLast('.')
                ?.ifBlank { "Imported Audio" }
                ?: "Imported Audio"

            val requestedStartMs = startOffsetMs.coerceAtLeast(0L)

            // Fast-path 16-bit RIFF/WAV files directly via pure-Kotlin WavCodec so Library previews
            // and imported WAVs never fail on devices lacking an audio/raw MediaCodec.
            val mimeType = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val isWav = mimeType.contains("wav") || (displayName?.lowercase()?.endsWith(".wav") == true)
            if (isWav) {
                val rawBytes = readBoundedBytes(context, uri, MAX_WAV_FAST_PATH_BYTES)
                if (rawBytes != null) {
                    val decodedWav = WavCodec.decode(rawBytes, title = title)
                    if (decodedWav != null && decodedWav.samples.isNotEmpty()) {
                        val fullDurationMs = decodedWav.durationMs
                        val maxStartMs = (fullDurationMs - 5_000L).coerceAtLeast(0L)
                        val actualStartMs = requestedStartMs.coerceAtMost(maxStartMs)
                        val startSample = ((actualStartMs * decodedWav.sampleRate) / 1000L)
                            .toInt()
                            .coerceIn(0, decodedWav.samples.size - 1)
                        val maxSamples = decodedWav.sampleRate * MAX_DECODE_SECONDS
                        val endSample = minOf(decodedWav.samples.size, startSample + maxSamples)
                        val sliced = if (startSample == 0 && endSample == decodedWav.samples.size) {
                            decodedWav
                        } else {
                            decodedWav.copy(samples = decodedWav.samples.copyOfRange(startSample, endSample))
                        }
                        return@runCatching DecodedAudioWindow(
                            clip = sliced,
                            fullTrackDurationMs = fullDurationMs,
                            windowStartMs = actualStartMs
                        )
                    }
                }
            }

            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(context, uri, null)
                var audioTrackIndex = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val trackFormat = extractor.getTrackFormat(i)
                    val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        format = trackFormat
                        break
                    }
                }
                require(audioTrackIndex >= 0 && format != null) { "No audio track found in selected file." }
                extractor.selectTrack(audioTrackIndex)

                val fullDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
                } else {
                    0L
                }
                val fullDurationMs = fullDurationUs / 1000L
                val maxStartMs = if (fullDurationMs > 5_000L) fullDurationMs - 5_000L else 0L
                val seekTargetMs = if (fullDurationMs > 0L) {
                    requestedStartMs.coerceAtMost(maxStartMs)
                } else {
                    requestedStartMs
                }
                var actualStartMs = 0L
                if (seekTargetMs > 0L) {
                    extractor.seekTo(seekTargetMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    val sampleTimeUs = extractor.sampleTime
                    actualStartMs = if (sampleTimeUs >= 0L) sampleTimeUs / 1000L else seekTargetMs
                }

                val mime = format.getString(MediaFormat.KEY_MIME)!!
                var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                var pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else {
                    AudioFormat.ENCODING_PCM_16BIT
                }

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(format, null, null, 0)
                    start()
                }

                var maxMonoSamples = sampleRate * MAX_DECODE_SECONDS
                var pcmBuf = ShortArray(minOf(maxMonoSamples, sampleRate * 15).coerceAtLeast(4096))
                var pcmCount = 0
                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var postEosIdleCount = 0

                while (!sawOutputEos && pcmCount < maxMonoSamples) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx >= 0 -> {
                            postEosIdleCount = 0
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val slice = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                                when (pcmEncoding) {
                                    AudioFormat.ENCODING_PCM_FLOAT -> {
                                        val floatBuf = slice.asFloatBuffer()
                                        val frames = floatBuf.remaining() / channelCount
                                        val framesToTake = minOf(frames, maxMonoSamples - pcmCount)
                                        if (pcmCount + framesToTake > pcmBuf.size) {
                                            val newCap = minOf(maxMonoSamples, maxOf(pcmBuf.size * 2, pcmCount + framesToTake))
                                            pcmBuf = pcmBuf.copyOf(newCap)
                                        }
                                        for (f in 0 until framesToTake) {
                                            var sum = 0f
                                            for (c in 0 until channelCount) {
                                                sum += floatBuf.get()
                                            }
                                            val mono = (sum / channelCount).coerceIn(-1f, 1f)
                                            pcmBuf[pcmCount++] = (mono * 32767f).toInt()
                                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                                .toShort()
                                        }
                                    }
                                    AudioFormat.ENCODING_PCM_8BIT -> {
                                        val frames = slice.remaining() / channelCount
                                        val framesToTake = minOf(frames, maxMonoSamples - pcmCount)
                                        if (pcmCount + framesToTake > pcmBuf.size) {
                                            val newCap = minOf(maxMonoSamples, maxOf(pcmBuf.size * 2, pcmCount + framesToTake))
                                            pcmBuf = pcmBuf.copyOf(newCap)
                                        }
                                        for (f in 0 until framesToTake) {
                                            var sum = 0
                                            for (c in 0 until channelCount) {
                                                sum += ((slice.get().toInt() and 0xFF) - 128) shl 8
                                            }
                                            pcmBuf[pcmCount++] = (sum / channelCount).toShort()
                                        }
                                    }
                                    else -> {
                                        val shortBuf = slice.asShortBuffer()
                                        val frames = shortBuf.remaining() / channelCount
                                        val framesToTake = minOf(frames, maxMonoSamples - pcmCount)
                                        if (pcmCount + framesToTake > pcmBuf.size) {
                                            val newCap = minOf(maxMonoSamples, maxOf(pcmBuf.size * 2, pcmCount + framesToTake))
                                            pcmBuf = pcmBuf.copyOf(newCap)
                                        }
                                        for (f in 0 until framesToTake) {
                                            var sum = 0
                                            for (c in 0 until channelCount) {
                                                sum += shortBuf.get().toInt()
                                            }
                                            pcmBuf[pcmCount++] = (sum / channelCount).toShort()
                                        }
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            postEosIdleCount = 0
                            val outFormat = codec.outputFormat
                            if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                                maxMonoSamples = sampleRate * MAX_DECODE_SECONDS
                            }
                            if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channelCount = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            }
                            if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                pcmEncoding = outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                        }
                        else -> {
                            if (sawInputEos) {
                                postEosIdleCount++
                                if (postEosIdleCount >= MAX_POST_EOS_IDLE_ITERATIONS) {
                                    break
                                }
                            }
                        }
                    }
                }

                val samples = pcmBuf.copyOf(pcmCount)
                val clip = PcmAudioClip(title = title, samples = samples, sampleRate = sampleRate)
                val resolvedFullMs = maxOf(fullDurationMs, actualStartMs + clip.durationMs)
                DecodedAudioWindow(
                    clip = clip,
                    fullTrackDurationMs = resolvedFullMs,
                    windowStartMs = actualStartMs
                )
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor.release() }
            }
        }
    }

    private fun readBoundedBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray? {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(chunk, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }
}
