package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.SynthScale
import com.distantvision.ringerfactory.audio.SynthWaveform
import com.distantvision.ringerfactory.audio.ToneSynthesizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Unit tests verifying 16-step synthesizer rendering, BPM timing, and playhead column mapping. */
class ToneSynthesizerTest {

    @Test
    fun emptyGridProducesSilence() {
        val clip = ToneSynthesizer.renderPattern("Silent", emptySet(), SynthWaveform.SINE, bpm = 120)
        assertTrue(clip.samples.isNotEmpty())
        assertTrue(clip.samples.all { it == 0.toShort() })
    }

    @Test
    fun allBuiltInPresetsRenderNonSilentBoundedAudio() {
        SynthScale.presets.forEach { preset ->
            val clip = ToneSynthesizer.renderPattern(
                title = preset.name,
                activeSteps = preset.activeSteps,
                waveform = preset.waveform,
                bpm = preset.bpm
            )
            assertTrue("Preset ${preset.name} should not be empty", clip.samples.isNotEmpty())
            val maxAmp = clip.samples.maxOf { abs(it.toInt()) }
            assertTrue("Preset ${preset.name} should have audible signal", maxAmp > 1000)
        }
    }

    @Test
    fun stepPlayheadIndexStaysWithinGridBounds() {
        assertEquals(0, ToneSynthesizer.stepPlayheadIndex(0f, bpm = 180))
        assertEquals(ToneSynthesizer.NUM_STEPS - 1, ToneSynthesizer.stepPlayheadIndex(1f, bpm = 180))
    }
}
