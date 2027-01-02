package com.distantvision.ringerfactory.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * Pure Kotlin 16-bit PCM DSP pipeline:
 * 1) Trim to [TrimRange]
 * 2) Resample for combined speed + pitch shift (varispeed)
 * 3) Optional peak normalization to -1 dB (~0.891 full scale)
 * 4) Apply cosine fade-in / fade-out
 * 5) Apply gain boost (dB) with soft-clipping tanh limiter
 */
object AudioEffectsProcessor {

    private const val NORMALIZE_TARGET_PEAK = 0.89125 // -1.0 dBFS
    private const val SOFT_CLIP_THRESHOLD = 0.92

    /**
     * Continuous soft-clipping transfer function: linear for |x| <= 0.92,
     * smoothly saturating toward +-1.0 above 0.92 with matching slope (no step discontinuity).
     */
    fun softClip(sample: Double): Double {
        val absVal = abs(sample)
        if (absVal <= SOFT_CLIP_THRESHOLD) return sample
        val headroom = 1.0 - SOFT_CLIP_THRESHOLD
        val shaped = SOFT_CLIP_THRESHOLD + headroom * tanh((absVal - SOFT_CLIP_THRESHOLD) / headroom)
        return if (sample >= 0.0) shaped else -shaped
    }

    /**
     * Runs the full non-destructive DSP chain on [clip] and returns a new [PcmAudioClip].
     * Safe to invoke off the main thread (typically on `Dispatchers.Default`).
     */
    fun process(
        clip: PcmAudioClip,
        trimRange: TrimRange,
        effects: AudioEffectsConfig
    ): PcmAudioClip {
        if (clip.samples.isEmpty() || clip.sampleRate <= 0) {
            return clip.copy(samples = ShortArray(0))
        }

        val safeTrim = trimRange.clamped()
        val total = clip.samples.size
        val startIdx = (safeTrim.startFraction * total).roundToInt().coerceIn(0, max(0, total - 1))
        val endIdx = (safeTrim.endFraction * total).roundToInt().coerceIn(startIdx + 1, total)
        val trimmed = clip.samples.copyOfRange(startIdx, endIdx)

        val trimmedDurationMs = (trimmed.size.toLong() * 1000L) / clip.sampleRate
        val safeFx = effects.clamped(trimmedDurationMs)

        // Combined varispeed playback rate from speed factor and semitone pitch shift
        val pitchRatio = 2.0.pow(safeFx.pitchSemitones / 12.0)
        val rate = (safeFx.speedFactor.toDouble() * pitchRatio).coerceIn(0.25, 4.0)

        val resampled = resampleLinear(trimmed, rate)
        val normScale = if (safeFx.normalize) {
            var peak = 0
            for (s in resampled) {
                val a = abs(s.toInt())
                if (a > peak) peak = a
            }
            if (peak > 0) (NORMALIZE_TARGET_PEAK * 32768.0) / peak else 1.0
        } else {
            1.0
        }

        val fadeInSamples = ((safeFx.fadeInMs.toLong() * clip.sampleRate) / 1000L)
            .toInt()
            .coerceIn(0, resampled.size)
        val fadeOutSamples = ((safeFx.fadeOutMs.toLong() * clip.sampleRate) / 1000L)
            .toInt()
            .coerceIn(0, resampled.size)
        val linearGain = 10.0.pow(safeFx.gainDb / 20.0) * normScale

        val output = ShortArray(resampled.size)
        for (i in resampled.indices) {
            var sample = resampled[i] / 32768.0

            if (fadeInSamples > 0 && i < fadeInSamples) {
                val t = i.toDouble() / fadeInSamples
                val env = 0.5 * (1.0 - cos(PI * t))
                sample *= env
            }
            val fromEnd = resampled.size - 1 - i
            if (fadeOutSamples > 0 && fromEnd < fadeOutSamples) {
                val t = fromEnd.toDouble() / fadeOutSamples
                val env = 0.5 * (1.0 - cos(PI * t))
                sample *= env
            }

            sample *= linearGain
            // Continuous C1 soft-clipping limiter keeps boosted tones musical and within [-1, 1]
            val limited = softClip(sample)
            val quantized = (limited * 32767.0).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output[i] = quantized.toShort()
        }

        return PcmAudioClip(
            title = clip.title,
            samples = output,
            sampleRate = clip.sampleRate
        )
    }

    /**
     * Resamples [input] by [rate] (>1.0 speeds up / raises pitch, <1.0 slows down / lowers pitch).
     * Applies [antiAliasFilter] when `rate > 1.05` to suppress high-frequency foldover distortion.
     */
    fun resampleLinear(input: ShortArray, rate: Double): ShortArray {
        if (input.isEmpty()) return ShortArray(0)
        if (abs(rate - 1.0) < 1e-4) return input.copyOf()

        // Apply a lightweight triangular anti-aliasing filter before downsampling (rate > 1.05)
        val source = if (rate > 1.05) antiAliasFilter(input, rate) else input

        val outLen = max(1, (source.size / rate).roundToInt())
        val out = ShortArray(outLen)
        val lastIdx = source.size - 1
        for (i in 0 until outLen) {
            val srcPos = i * rate
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = min(lastIdx, idx0 + 1)
            val frac = srcPos - idx0
            val interpolated = source[idx0] * (1.0 - frac) + source[idx1] * frac
            out[i] = interpolated.roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }

    /** Fast triangular-window low-pass filter to suppress high-frequency aliasing on speed-up. */
    private fun antiAliasFilter(input: ShortArray, rate: Double): ShortArray {
        val radius = rate.roundToInt().coerceIn(1, 4)
        val out = ShortArray(input.size)
        val lastIdx = input.size - 1
        for (i in input.indices) {
            var acc = 0.0
            var weightSum = 0.0
            val start = max(0, i - radius)
            val end = min(lastIdx, i + radius)
            for (k in start..end) {
                val w = (radius + 1 - abs(k - i)).toDouble()
                acc += input[k] * w
                weightSum += w
            }
            out[i] = (acc / weightSum).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }

    /**
     * Extracts normalized [0f..1f] peak amplitudes for the Compose waveform canvas.
     * Keeps default [bucketCount] at 96 for unit-test compatibility; the ViewModel requests 256 buckets
     * so zoomed-in (up to 8x) waveform views retain crisp visual resolution.
     */
    fun extractPeaks(samples: ShortArray, bucketCount: Int = 96): List<Float> {
        if (bucketCount <= 0) return emptyList()
        if (samples.isEmpty()) return List(bucketCount) { 0f }

        val peaks = FloatArray(bucketCount)
        val samplesPerBucket = max(1f, samples.size.toFloat() / bucketCount)
        for (b in 0 until bucketCount) {
            val start = (b * samplesPerBucket).toInt().coerceIn(0, samples.size - 1)
            val end = ((b + 1) * samplesPerBucket).toInt().coerceIn(start + 1, samples.size)
            var peak = 0
            for (i in start until end) {
                val amp = abs(samples[i].toInt())
                if (amp > peak) peak = amp
            }
            peaks[b] = (peak / 32768f).coerceIn(0f, 1f)
        }
        return peaks.toList()
    }

    /**
     * Scans inward from both ends of [samples] to detect non-silent trim bounds.
     * Retains [paddingMs] of breathing room on each side and returns the full range if the clip is silent.
     */
    fun detectTrimBounds(
        samples: ShortArray,
        sampleRate: Int,
        thresholdRatio: Float = 0.02f,
        paddingMs: Int = 80
    ): TrimRange {
        if (samples.isEmpty() || sampleRate <= 0) return TrimRange()
        var peak = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        if (peak == 0) return TrimRange()

        val threshold = max(1, (peak * thresholdRatio.coerceIn(0.001f, 0.5f)).roundToInt())
        var firstActive = -1
        for (i in samples.indices) {
            if (abs(samples[i].toInt()) >= threshold) {
                firstActive = i
                break
            }
        }
        if (firstActive < 0) return TrimRange()

        var lastActive = firstActive
        for (i in samples.lastIndex downTo firstActive) {
            if (abs(samples[i].toInt()) >= threshold) {
                lastActive = i
                break
            }
        }

        val padSamples = ((paddingMs.coerceAtLeast(0).toLong() * sampleRate) / 1000L).toInt()
        val startIdx = (firstActive - padSamples).coerceAtLeast(0)
        val endIdx = (lastActive + 1 + padSamples).coerceAtMost(samples.size)
        return TrimRange(
            startFraction = startIdx.toFloat() / samples.size.toFloat(),
            endFraction = endIdx.toFloat() / samples.size.toFloat()
        ).clamped()
    }
}
