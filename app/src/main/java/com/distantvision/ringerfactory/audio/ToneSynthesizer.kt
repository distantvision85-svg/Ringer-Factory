package com.distantvision.ringerfactory.audio

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure Kotlin polyphonic 16-step synthesizer rendering 44.1 kHz 16-bit mono PCM.
 */
object ToneSynthesizer {

    const val NUM_STEPS = 16
    const val NUM_ROWS = 8
    private const val RELEASE_TAIL_SEC = 0.22

    /** Maps normalized playback progress [0..1] to the active 16-step column, accounting for the release tail. */
    fun stepPlayheadIndex(playProgress: Float, bpm: Int, sampleRate: Int = DEFAULT_SAMPLE_RATE): Int {
        val safeBpm = bpm.coerceIn(60, 200)
        val stepSamples = max(1, ((60.0 / safeBpm / 4.0) * sampleRate).roundToInt())
        val totalSamples = stepSamples * NUM_STEPS + (sampleRate * RELEASE_TAIL_SEC).roundToInt()
        val currentSample = (playProgress.coerceIn(0f, 1f) * totalSamples).toInt()
        return (currentSample / stepSamples).coerceIn(0, NUM_STEPS - 1)
    }

    /**
     * Renders the active 8x16 grid cells into a 16-bit mono [PcmAudioClip] with tanh soft-limiting.
     * Each column represents a 16th note at [bpm], mapped through [SynthScale.frequenciesFor].
     */
    fun renderPattern(
        title: String,
        activeSteps: Set<Pair<Int, Int>>,
        waveform: SynthWaveform,
        bpm: Int,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        scaleType: SynthScaleType = SynthScaleType.PENTATONIC,
        octave: Int = 4
    ): PcmAudioClip {
        val safeBpm = bpm.coerceIn(60, 200)
        // Each step is a 16th note (1/4 of a beat)
        val stepDurationSec = 60.0 / safeBpm / 4.0
        val stepSamples = max(1, (stepDurationSec * sampleRate).roundToInt())
        val releaseTailSamples = (sampleRate * RELEASE_TAIL_SEC).roundToInt()
        val totalSamples = stepSamples * NUM_STEPS + releaseTailSamples

        val mixBuffer = DoubleArray(totalSamples)
        val freqs = SynthScale.frequenciesFor(scaleType, octave)

        for ((row, col) in activeSteps) {
            if (row !in 0 until NUM_ROWS || col !in 0 until NUM_STEPS) continue
            val freq = freqs[row]
            val startSample = col * stepSamples
            val noteLength = (stepSamples * 1.45).roundToInt()
            val attack = max(1, (sampleRate * 0.008).roundToInt())
            val decay = max(1, noteLength - attack)

            for (n in 0 until noteLength) {
                val idx = startSample + n
                if (idx >= totalSamples) break
                val t = n.toDouble() / sampleRate
                val env = if (n < attack) {
                    n.toDouble() / attack
                } else {
                    val progress = (n - attack).toDouble() / decay
                    (1.0 - progress) * (1.0 - progress)
                }
                val osc = sampleOscillator(waveform, freq, t)
                mixBuffer[idx] += osc * env * 0.36
            }
        }

        val pcm = ShortArray(totalSamples) { i ->
            val limited = tanh(mixBuffer[i])
            (limited * 32767.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return PcmAudioClip(title = title, samples = pcm, sampleRate = sampleRate)
    }

    private fun sampleOscillator(waveform: SynthWaveform, freqHz: Double, timeSec: Double): Double {
        val phase = freqHz * timeSec
        val frac = phase - floor(phase)
        return when (waveform) {
            SynthWaveform.SINE -> sin(2.0 * PI * phase)
            SynthWaveform.TRIANGLE -> 4.0 * kotlin.math.abs(frac - 0.5) - 1.0
            SynthWaveform.SAW -> 2.0 * frac - 1.0
            SynthWaveform.SQUARE -> if (frac < 0.5) 0.8 else -0.8
            SynthWaveform.FM_BELL -> {
                val modulator = sin(2.0 * PI * freqHz * 2.0 * timeSec) * 1.8
                sin(2.0 * PI * phase + modulator)
            }
        }
    }
}
