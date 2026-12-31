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
 * Decodes local audio files (MP3, M4A, AAC, OGG, WAV) selected via SAF or MediaStore into mono 16-bit PCM.
 */
object AudioDecoder {

    private const val MAX_DECODE_SECONDS = 90
    private const val MAX_WAV_FAST_PATH_BYTES = 24 * 1024 * 1024 // 24 MB cap to prevent OOM
    private const val MAX_POST_EOS_IDLE_ITERATIONS = 250

    suspend fun decodeUri(context: Context, uri: Uri): Result<PcmAudioClip> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = queryDisplayName(context, uri)
            val title = displayName
                ?.substringBeforeLast('.')
                ?.ifBlank { "Imported Audio" }
                ?: "Imported Audio"

            // Fast-path 16-bit RIFF/WAV files directly via pure-Kotlin WavCodec so Library previews
            // and imported WAVs never fail on devices lacking an audio/raw MediaCodec.
            val mimeType = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val isWav = mimeType.contains("wav") || (displayName?.lowercase()?.endsWith(".wav") == true)
            if (isWav) {
                val rawBytes = readBoundedBytes(context, uri, MAX_WAV_FAST_PATH_BYTES)
                if (rawBytes != null) {
                    val decodedWav = WavCodec.decode(rawBytes, title = title)
                    if (decodedWav != null && decodedWav.samples.isNotEmpty()) {
                        val maxSamples = decodedWav.sampleRate * MAX_DECODE_SECONDS
                        val capped = if (decodedWav.samples.size > maxSamples) {
                            decodedWav.copy(samples = decodedWav.samples.copyOf(maxSamples))
                        } else {
                            decodedWav
                        }
                        return@runCatching capped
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
                PcmAudioClip(title = title, samples = samples, sampleRate = sampleRate)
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
