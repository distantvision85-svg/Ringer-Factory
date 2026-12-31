package com.distantvision.ringerfactory.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal pure-Kotlin 16-bit mono PCM RIFF/WAV encoder & decoder.
 */
object WavCodec {

    private const val PCM_AUDIO_FORMAT = 1

    fun encode(samples: ShortArray, sampleRate: Int = DEFAULT_SAMPLE_RATE): ByteArray {
        val numChannels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * numChannels * bitsPerSample / 8
        val blockAlign = numChannels * bitsPerSample / 8
        val dataSize = samples.size * 2
        val chunkSize = 36 + dataSize

        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(PCM_AUDIO_FORMAT.toShort()) // PCM format
            putShort(numChannels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())

        val dataBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            dataBuf.putShort(s)
        }
        out.write(dataBuf.array())
        return out.toByteArray()
    }

    /**
     * Decodes standard uncompressed 16-bit PCM RIFF/WAV files into mono 16-bit PCM.
     * Returns null for non-16-bit, float, or compressed WAVs so MediaCodec can handle them.
     */
    fun decode(wavBytes: ByteArray, title: String = "Decoded WAV"): PcmAudioClip? {
        if (wavBytes.size < 44) return null
        val buf = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
        buf.int // chunk size
        val wave = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") return null

        var sawFmt = false
        var audioFormat = -1
        var sampleRate = 0
        var channels = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        while (buf.remaining() >= 8) {
            val id = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val size = buf.int
            if (size < 0 || size > buf.remaining()) break
            val chunkStart = buf.position()
            // RIFF chunks are padded to an even byte boundary when size is odd
            val paddedNextPos = minOf(buf.limit(), chunkStart + size + (size and 1))
            when (id) {
                "fmt " -> {
                    if (size < 16) return null
                    sawFmt = true
                    audioFormat = buf.short.toInt() and 0xFFFF
                    channels = buf.short.toInt() and 0xFFFF
                    sampleRate = buf.int
                    buf.int // byteRate
                    buf.short // blockAlign
                    bitsPerSample = buf.short.toInt() and 0xFFFF
                    buf.position(paddedNextPos)
                }
                "data" -> {
                    dataOffset = chunkStart
                    dataSize = size
                    break
                }
                else -> buf.position(paddedNextPos)
            }
        }

        if (!sawFmt || audioFormat != PCM_AUDIO_FORMAT || bitsPerSample != 16) return null
        if (channels <= 0 || sampleRate <= 0 || dataOffset < 0 || dataSize < channels * 2) return null

        buf.position(dataOffset)
        val totalShorts = dataSize / 2
        val frames = totalShorts / channels
        val mono = ShortArray(frames)
        for (f in 0 until frames) {
            var acc = 0
            for (c in 0 until channels) {
                acc += buf.short.toInt()
            }
            mono[f] = (acc / channels).toShort()
        }
        return PcmAudioClip(title = title, samples = mono, sampleRate = sampleRate)
    }
}
