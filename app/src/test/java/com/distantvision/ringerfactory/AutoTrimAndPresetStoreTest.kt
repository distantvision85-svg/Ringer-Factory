package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.AudioEffectsProcessor
import com.distantvision.ringerfactory.audio.DEFAULT_SAMPLE_RATE
import com.distantvision.ringerfactory.audio.SynthPreset
import com.distantvision.ringerfactory.audio.SynthWaveform
import com.distantvision.ringerfactory.system.CustomPresetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests verifying [AudioEffectsProcessor.detectTrimBounds] silence trimming and [CustomPresetStore] serialization. */
class AutoTrimAndPresetStoreTest {

    @Test
    fun detectTrimBoundsStripsLeadingAndTrailingSilence() {
        val sr = DEFAULT_SAMPLE_RATE
        // 2.0s total: 0.5s silence, 1.0s tone, 0.5s silence
        val samples = ShortArray(sr * 2) { i ->
            if (i in (sr / 2) until (sr * 3 / 2)) 16000.toShort() else 0.toShort()
        }
        val trim = AudioEffectsProcessor.detectTrimBounds(samples, sr, thresholdRatio = 0.02f, paddingMs = 50)
        assertTrue("Expected startFraction near 0.225, got ${trim.startFraction}", trim.startFraction in 0.20f..0.26f)
        assertTrue("Expected endFraction near 0.775, got ${trim.endFraction}", trim.endFraction in 0.74f..0.80f)
    }

    @Test
    fun detectTrimBoundsReturnsFullRangeForPureSilence() {
        val silent = ShortArray(DEFAULT_SAMPLE_RATE) { 0 }
        val trim = AudioEffectsProcessor.detectTrimBounds(silent, DEFAULT_SAMPLE_RATE)
        assertEquals(0f, trim.startFraction, 1e-4f)
        assertEquals(1f, trim.endFraction, 1e-4f)
    }

    @Test
    fun customPresetStoreRoundTripsCleanly() {
        val presets = listOf(
            SynthPreset(
                name = "Studio Bell",
                waveform = SynthWaveform.FM_BELL,
                bpm = 132,
                activeSteps = setOf(0 to 0, 2 to 4, 5 to 8)
            ),
            SynthPreset(
                name = "Bass Pulse",
                waveform = SynthWaveform.SAW,
                bpm = 150,
                activeSteps = setOf(7 to 0, 7 to 4, 6 to 8, 5 to 12)
            )
        )
        val encoded = CustomPresetStore.serialize(presets)
        val decoded = CustomPresetStore.deserialize(encoded)
        assertEquals(presets, decoded)
    }

    @Test
    fun customPresetStoreSanitizesDelimitersAndSkipsCorruptLines() {
        assertEquals("Clean Name", CustomPresetStore.sanitizeName("Clean|Name\n".replace("|", " ")))
        assertEquals("My Riff", CustomPresetStore.sanitizeName("|||"))
        val decoded = CustomPresetStore.deserialize("bad_line\nValid|SINE|120|1:2,3:4\nMissing|BAD_WF|120|0:0")
        assertEquals(1, decoded.size)
        assertEquals("Valid", decoded.first().name)
        assertEquals(setOf(1 to 2, 3 to 4), decoded.first().activeSteps)
    }
}
