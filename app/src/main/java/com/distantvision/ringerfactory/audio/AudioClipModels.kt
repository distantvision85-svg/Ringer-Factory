package com.distantvision.ringerfactory.audio

import kotlin.math.max
import kotlin.math.min

const val DEFAULT_SAMPLE_RATE = 44100

enum class ToneTargetType(val label: String) {
    RINGTONE("Ringtone"),
    NOTIFICATION("Notification"),
    ALARM("Alarm"),
    CONTACT("Contact Ringtone")
}

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    WAV("WAV (Lossless)", "wav", "audio/wav"),
    M4A("M4A (Compact)", "m4a", "audio/mp4")
}

enum class SynthWaveform(val label: String) {
    SINE("Sine"),
    TRIANGLE("Triangle"),
    SAW("Saw"),
    SQUARE("Square"),
    FM_BELL("FM Bell")
}

data class AudioEffectsConfig(
    val fadeInMs: Int = 150,
    val fadeOutMs: Int = 350,
    val gainDb: Float = 0f,
    val speedFactor: Float = 1.0f,
    val pitchSemitones: Float = 0f,
    val normalize: Boolean = false
) {
    fun clamped(clipDurationMs: Long): AudioEffectsConfig {
        val maxFade = max(0L, clipDurationMs).toInt()
        return copy(
            fadeInMs = fadeInMs.coerceIn(0, maxFade),
            fadeOutMs = fadeOutMs.coerceIn(0, maxFade),
            gainDb = gainDb.coerceIn(-12f, 12f),
            speedFactor = speedFactor.coerceIn(0.5f, 2.0f),
            pitchSemitones = pitchSemitones.coerceIn(-12f, 12f)
        )
    }
}

data class TrimRange(
    val startFraction: Float = 0f,
    val endFraction: Float = 1f
) {
    fun clamped(minSpan: Float = 0.02f): TrimRange {
        val s = startFraction.coerceIn(0f, 1f - minSpan)
        val e = endFraction.coerceIn(s + minSpan, 1f)
        return TrimRange(s, e)
    }

    fun withStart(newStart: Float, minSpan: Float = 0.02f): TrimRange {
        val safeEnd = endFraction.coerceIn(minSpan, 1f)
        val safeStart = newStart.coerceIn(0f, (safeEnd - minSpan).coerceAtLeast(0f))
        return TrimRange(safeStart, safeEnd)
    }

    fun withEnd(newEnd: Float, minSpan: Float = 0.02f): TrimRange {
        val safeStart = startFraction.coerceIn(0f, 1f - minSpan)
        val safeEnd = newEnd.coerceIn((safeStart + minSpan).coerceAtMost(1f), 1f)
        return TrimRange(safeStart, safeEnd)
    }
}

data class PcmAudioClip(
    val title: String,
    val samples: ShortArray,
    val sampleRate: Int = DEFAULT_SAMPLE_RATE
) {
    val durationMs: Long
        get() = if (sampleRate <= 0) 0L else (samples.size.toLong() * 1000L) / sampleRate

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PcmAudioClip) return false
        return title == other.title &&
            sampleRate == other.sampleRate &&
            samples.contentEquals(other.samples)
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + sampleRate
        result = 31 * result + samples.contentHashCode()
        return result
    }
}

data class SynthPreset(
    val name: String,
    val waveform: SynthWaveform,
    val bpm: Int,
    /** 8 pitch rows (top = high C5, bottom = C4) x 16 step columns */
    val activeSteps: Set<Pair<Int, Int>>
)

object SynthScale {
    /** C Major pentatonic + octave (top-to-bottom row order for grid UI) */
    val noteNames: List<String> = listOf("C6", "A5", "G5", "E5", "D5", "C5", "A4", "G4")
    val frequenciesHz: List<Double> = listOf(
        1046.50, // C6
        880.00,  // A5
        783.99,  // G5
        659.25,  // E5
        587.33,  // D5
        523.25,  // C5
        440.00,  // A4
        392.00   // G4
    )

    val presets: List<SynthPreset> = listOf(
        SynthPreset(
            name = "Amber Chime",
            waveform = SynthWaveform.FM_BELL,
            bpm = 128,
            activeSteps = setOf(
                5 to 0, 3 to 2, 2 to 4, 0 to 6,
                2 to 8, 3 to 10, 5 to 12, 0 to 14
            )
        ),
        SynthPreset(
            name = "Cyber Pulse",
            waveform = SynthWaveform.SAW,
            bpm = 148,
            activeSteps = setOf(
                7 to 0, 5 to 1, 3 to 2, 2 to 3,
                7 to 4, 5 to 5, 1 to 6, 0 to 7,
                7 to 8, 5 to 9, 3 to 10, 2 to 11,
                1 to 12, 0 to 14
            )
        ),
        SynthPreset(
            name = "Morning Marimba",
            waveform = SynthWaveform.TRIANGLE,
            bpm = 116,
            activeSteps = setOf(
                5 to 0, 4 to 2, 3 to 3, 2 to 5,
                1 to 7, 2 to 9, 3 to 11, 5 to 13, 0 to 15
            )
        ),
        SynthPreset(
            name = "Retro Arcade",
            waveform = SynthWaveform.SQUARE,
            bpm = 160,
            activeSteps = setOf(
                5 to 0, 3 to 1, 2 to 2, 0 to 3,
                2 to 5, 0 to 6, 1 to 8, 2 to 9,
                3 to 10, 5 to 12, 0 to 14, 0 to 15
            )
        )
    )
}

fun formatTimeMs(ms: Long): String {
    val safeMs = max(0L, ms)
    val totalSeconds = safeMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val tenths = (safeMs % 1000L) / 100L
    return "%d:%02d.%d".format(min(99L, minutes), seconds, tenths)
}

/**
 * Pure-Kotlin viewport model for waveform zoom (1x..8x) and horizontal panning.
 */
data class WaveformViewport(
    val zoom: Float = 1f,
    val panFraction: Float = 0f
) {
    val clampedZoom: Float
        get() = zoom.coerceIn(1f, 8f)

    val visibleSpan: Float
        get() = 1f / clampedZoom

    val maxPan: Float
        get() = (1f - visibleSpan).coerceAtLeast(0f)

    val viewStart: Float
        get() = panFraction.coerceIn(0f, maxPan)

    val viewEnd: Float
        get() = (viewStart + visibleSpan).coerceIn(0f, 1f)

    fun clipToViewportX(clipFraction: Float): Float {
        return (clipFraction - viewStart) / visibleSpan
    }

    fun viewportXToClip(viewportFraction: Float): Float {
        return (viewStart + viewportFraction.coerceIn(0f, 1f) * visibleSpan).coerceIn(0f, 1f)
    }

    fun withPan(newPan: Float): WaveformViewport {
        return WaveformViewport(zoom = clampedZoom, panFraction = newPan.coerceIn(0f, maxPan))
    }

    fun zoomCentered(newZoom: Float, focusClipFraction: Float): WaveformViewport {
        val targetZoom = newZoom.coerceIn(1f, 8f)
        val span = 1f / targetZoom
        val maxP = (1f - span).coerceAtLeast(0f)
        val targetPan = (focusClipFraction.coerceIn(0f, 1f) - span / 2f).coerceIn(0f, maxP)
        return WaveformViewport(zoom = targetZoom, panFraction = targetPan)
    }
}
