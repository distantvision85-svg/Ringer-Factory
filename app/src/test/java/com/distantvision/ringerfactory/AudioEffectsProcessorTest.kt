package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.AudioEffectsConfig
import com.distantvision.ringerfactory.audio.AudioEffectsProcessor
import com.distantvision.ringerfactory.audio.DEFAULT_SAMPLE_RATE
import com.distantvision.ringerfactory.audio.PcmAudioClip
import com.distantvision.ringerfactory.audio.TrimRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Unit tests verifying DSP trimming, cosine fades, C1 soft-clipping, normalization, varispeed, and peak extraction. */
class AudioEffectsProcessorTest {

    @Test
    fun trimRangeClampsInvalidAndInvertedBounds() {
        val clamped = TrimRange(startFraction = 0.9f, endFraction = 0.2f).clamped(minSpan = 0.05f)
        assertTrue(clamped.startFraction in 0f..0.95f)
        assertTrue(clamped.endFraction - clamped.startFraction >= 0.05f - 1e-5f)
    }

    @Test
    fun gainBoostAppliesSoftLimiterWithoutOverflow() {
        val loudSamples = ShortArray(4410) { 28000.toShort() }
        val clip = PcmAudioClip("Loud", loudSamples, DEFAULT_SAMPLE_RATE)
        val processed = AudioEffectsProcessor.process(
            clip = clip,
            trimRange = TrimRange(0f, 1f),
            effects = AudioEffectsConfig(fadeInMs = 0, fadeOutMs = 0, gainDb = 12f)
        )
        assertEquals(loudSamples.size, processed.samples.size)
        assertTrue(processed.samples.all { it <= Short.MAX_VALUE && it >= Short.MIN_VALUE })
    }

    @Test
    fun fadeInStartsAtZeroAndFadeOutEndsAtZero() {
        val constant = ShortArray(4410) { 10000.toShort() }
        val clip = PcmAudioClip("Const", constant, DEFAULT_SAMPLE_RATE)
        val processed = AudioEffectsProcessor.process(
            clip = clip,
            trimRange = TrimRange(0f, 1f),
            effects = AudioEffectsConfig(fadeInMs = 50, fadeOutMs = 50, gainDb = 0f)
        )
        assertEquals(0, processed.samples.first().toInt())
        assertEquals(0, processed.samples.last().toInt())
        assertTrue(abs(processed.samples[processed.samples.size / 2].toInt()) > 9000)
    }

    @Test
    fun speedFactorDoublesPlaybackRateAndHalvesLength() {
        val samples = ShortArray(4410) { (it % 1000).toShort() }
        val clip = PcmAudioClip("Speed", samples, DEFAULT_SAMPLE_RATE)
        val processed = AudioEffectsProcessor.process(
            clip = clip,
            trimRange = TrimRange(0f, 1f),
            effects = AudioEffectsConfig(fadeInMs = 0, fadeOutMs = 0, speedFactor = 2.0f)
        )
        assertEquals(2205, processed.samples.size)
    }

    @Test
    fun extractPeaksHandlesEmptyAndSingleSample() {
        val emptyPeaks = AudioEffectsProcessor.extractPeaks(ShortArray(0), bucketCount = 16)
        assertEquals(16, emptyPeaks.size)
        assertTrue(emptyPeaks.all { it == 0f })

        val singlePeaks = AudioEffectsProcessor.extractPeaks(shortArrayOf(16384), bucketCount = 8)
        assertEquals(8, singlePeaks.size)
        assertTrue(singlePeaks.all { it in 0f..1f })
    }

    @Test
    fun normalizeBoostsQuietAudioWithoutClipping() {
        val quiet = ShortArray(4410) { 2000.toShort() }
        val clip = PcmAudioClip("Quiet", quiet, DEFAULT_SAMPLE_RATE)
        val processed = AudioEffectsProcessor.process(
            clip = clip,
            trimRange = TrimRange(0f, 1f),
            effects = AudioEffectsConfig(fadeInMs = 0, fadeOutMs = 0, gainDb = 0f, normalize = true)
        )
        val peak = processed.samples.maxOf { abs(it.toInt()) }
        assertTrue("Normalized peak should be near -1 dBFS (~29200), got $peak", peak in 27000..32000)
    }

    @Test
    fun normalizeHandlesPureSilenceSafely() {
        val silence = ShortArray(1000) { 0 }
        val clip = PcmAudioClip("Silent", silence, DEFAULT_SAMPLE_RATE)
        val processed = AudioEffectsProcessor.process(
            clip = clip,
            trimRange = TrimRange(0f, 1f),
            effects = AudioEffectsConfig(fadeInMs = 0, fadeOutMs = 0, gainDb = 6f, normalize = true)
        )
        assertTrue(processed.samples.all { it == 0.toShort() })
    }

    @Test
    fun softClipIsContinuousAndMonotonicAcrossThreshold() {
        val below = AudioEffectsProcessor.softClip(0.919)
        val at = AudioEffectsProcessor.softClip(0.92)
        val above = AudioEffectsProcessor.softClip(0.921)
        val loud = AudioEffectsProcessor.softClip(2.5)
        assertTrue("Expected monotonic increase below->at->above", below < at && at < above)
        assertTrue("No step jump across 0.92 threshold", abs(above - below) < 0.005)
        assertTrue("Bounded within (-1, 1)", loud in 0.92..1.0)
        assertEquals(-loud, AudioEffectsProcessor.softClip(-2.5), 1e-9)
    }

    @Test
    fun trimRangeWithStartDoesNotPushEndForward() {
        val initial = TrimRange(startFraction = 0.2f, endFraction = 0.5f)
        val updated = initial.withStart(0.9f, minSpan = 0.05f)
        assertEquals(0.5f, updated.endFraction, 1e-5f)
        assertEquals(0.45f, updated.startFraction, 1e-5f)
    }

    @Test
    fun antiAliasedSpeedUpPreservesConstantSignalWithoutOverflow() {
        val constant = ShortArray(4410) { 12000.toShort() }
        val resampled = AudioEffectsProcessor.resampleLinear(constant, rate = 2.0)
        assertEquals(2205, resampled.size)
        assertTrue(resampled.all { abs(it.toInt() - 12000) <= 2 })
    }
}
