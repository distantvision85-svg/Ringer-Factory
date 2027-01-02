package com.distantvision.ringerfactory.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteOrder

/**
 * Encodes 16-bit mono PCM clips into compact AAC-LC M4A audio using Android's native
 * MediaCodec + MediaMuxer pipeline.
 */
object AudioEncoder {

    private const val BIT_RATE_BPS = 128_000
    private const val MAX_POST_EOS_IDLE = 250

    /**
     * Encodes [clip] into a 128 kbps mono AAC-LC M4A byte array via a temporary cache file.
     * Enforces strictly monotonic output PTS values to prevent OEM [MediaMuxer] failures on duplicate
     * timestamps, and always deletes the temporary file in `finally`.
     */
    fun encodeM4aBytes(context: Context, clip: PcmAudioClip): Result<ByteArray> = runCatching {
        require(clip.samples.isNotEmpty() && clip.sampleRate > 0) { "Empty audio clip." }
        val tempFile = File.createTempFile("rf_enc_", ".m4a", context.cacheDir)
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                clip.sampleRate,
                1
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val bufferInfo = MediaCodec.BufferInfo()
            var sampleOffset = 0
            var inputDone = false
            var outputDone = false
            var trackIndex = -1
            var postEosIdle = 0
            var lastPtsUs = -1L
            var wroteAnySample = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (sampleOffset >= clip.samples.size) {
                            val ptsUs = (sampleOffset.toLong() * 1_000_000L) / clip.sampleRate
                            codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val maxShorts = inBuf.capacity() / 2
                            val count = minOf(maxShorts, clip.samples.size - sampleOffset)
                            val ptsUs = (sampleOffset.toLong() * 1_000_000L) / clip.sampleRate
                            val shortView = inBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            shortView.put(clip.samples, sampleOffset, count)
                            sampleOffset += count
                            codec.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        postEosIdle = 0
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        postEosIdle = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (outBuf != null && bufferInfo.size > 0 && !isConfig && muxerStarted && trackIndex >= 0) {
                            if (lastPtsUs >= 0L && bufferInfo.presentationTimeUs <= lastPtsUs) {
                                bufferInfo.presentationTimeUs = lastPtsUs + 1L
                            }
                            lastPtsUs = bufferInfo.presentationTimeUs
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                            wroteAnySample = true
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    else -> {
                        if (inputDone) {
                            postEosIdle++
                            if (postEosIdle >= MAX_POST_EOS_IDLE) break
                        }
                    }
                }
            }

            require(muxerStarted && wroteAnySample) { "AAC encoder did not produce valid M4A frames." }
            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null

            val bytes = tempFile.readBytes()
            require(bytes.isNotEmpty()) { "Encoded M4A file was empty." }
            bytes
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { tempFile.delete() }
        }
    }
}
