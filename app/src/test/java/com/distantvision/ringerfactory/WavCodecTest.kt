package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.DEFAULT_SAMPLE_RATE
import com.distantvision.ringerfactory.audio.WavCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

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
}
