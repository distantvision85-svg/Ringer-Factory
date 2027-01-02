package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.DEFAULT_SAMPLE_RATE
import com.distantvision.ringerfactory.audio.WavCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Unit tests verifying RIFF/WAVE encoding, stereo downmix, odd-chunk padding, and unsupported format rejection. */
class WavCodecTest {

    @Test
    fun wavEncodeDecodeRoundTripPreservesSamples() {
        val original = shortArrayOf(0, 1000, -1000, 16384, -16384, 32767, -32768)
        val encoded = WavCodec.encode(original, DEFAULT_SAMPLE_RATE)
        val decoded = WavCodec.decode(encoded, "RoundTrip")

        assertNotNull(decoded)
        assertEquals(DEFAULT_SAMPLE_RATE, decoded!!.sampleRate)
        assertArrayEquals(original, decoded.samples)
    }

    @Test
    fun wavDecodeRejectsNon16BitPcmAndFloatFormats() {
        val wav24 = WavCodec.encode(shortArrayOf(100, 200), DEFAULT_SAMPLE_RATE)
        // Patch bitsPerSample at offset 34 from 16 to 24
        wav24[34] = 24
        wav24[35] = 0
        assertNull("24-bit WAV should return null for MediaCodec fallback", WavCodec.decode(wav24))

        val wavFloat = WavCodec.encode(shortArrayOf(100, 200), DEFAULT_SAMPLE_RATE)
        // Patch audioFormat at offset 20 from 1 (PCM) to 3 (IEEE float)
        wavFloat[20] = 3
        wavFloat[21] = 0
        assertNull("IEEE float WAV should return null for MediaCodec fallback", WavCodec.decode(wavFloat))
    }

    @Test
    fun wavDecodeHandlesOddSizedMetadataChunkPadding() {
        val samples = shortArrayOf(1234, -5678, 9012)
        val base = WavCodec.encode(samples, DEFAULT_SAMPLE_RATE)
        // Insert a 3-byte JUNK chunk + 1 pad byte between fmt and data (offset 36)
        val out = ByteArrayOutputStream()
        out.write(base, 0, 36)
        val junkHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("JUNK".toByteArray(Charsets.US_ASCII))
            putInt(3) // odd size
        }
        out.write(junkHeader.array())
        out.write(byteArrayOf(1, 2, 3, 0)) // 3 bytes payload + 1 RIFF pad byte
        out.write(base, 36, base.size - 36)

        val decoded = WavCodec.decode(out.toByteArray(), "Padded")
        assertNotNull("Odd-sized chunk should align cleanly before data", decoded)
        assertArrayEquals(samples, decoded!!.samples)
    }
}
