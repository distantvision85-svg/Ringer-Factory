package com.distantvision.ringerfactory.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Standard PCM sample rate (Hz) used by the synthesizer, mic recorder, and WAV defaults. */
const val DEFAULT_SAMPLE_RATE = 44100

/** Destination category when exporting or applying a tone through Android MediaStore / Settings. */
enum class ToneTargetType(val label: String) {
    RINGTONE("Ringtone"),
    NOTIFICATION("Notification"),
    ALARM("Alarm"),
    CONTACT("Contact Ringtone")
}

/** Supported audio container formats for MediaStore export (M4A falls back to WAV if encoding fails). */
enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    WAV("WAV (Lossless)", "wav", "audio/wav"),
    M4A("M4A (Compact)", "m4a", "audio/mp4")
}

/** Oscillator topologies available in [ToneSynthesizer]. */
enum class SynthWaveform(val label: String) {
    SINE("Sine"),
    TRIANGLE("Triangle"),
    SAW("Saw"),
    SQUARE("Square"),
    FM_BELL("FM Bell")
}

/** Musical scales mapped to the 8 pitch rows of the step sequencer. */
enum class SynthScaleType(val label: String) {
    PENTATONIC("Pentatonic"),
    MAJOR("Major"),
    MINOR("Minor")
}

/**
 * Non-destructive DSP parameters consumed by [AudioEffectsProcessor.process].
 * Call [clamped] before processing so fade durations never exceed the trimmed clip length.
 */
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

/**
 * Normalized [0f..1f] start and end markers defining the active selection within a loaded clip.
 * Enforces a minimum span (default 2%) so start and end handles cannot cross or collapse to zero.
 */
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

/**
 * Snapshot of non-destructive editor parameters for bounded Undo/Redo history.
 */
data class EditorSnapshot(
    val trimRange: TrimRange,
    val effects: AudioEffectsConfig
)

/**
 * Immutable bounded undo/redo history stack for the Editor tab.
 */
data class EditorHistory(
    val undoStack: List<EditorSnapshot> = emptyList(),
    val redoStack: List<EditorSnapshot> = emptyList(),
    val maxEntries: Int = 30
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun record(previous: EditorSnapshot, next: EditorSnapshot): EditorHistory {
        if (previous == next) return this
        val limit = maxEntries.coerceAtLeast(1)
        val updatedUndo = (undoStack + previous).takeLast(limit)
        return copy(undoStack = updatedUndo, redoStack = emptyList())
    }

    fun undo(current: EditorSnapshot): Pair<EditorSnapshot, EditorHistory>? {
        val prev = undoStack.lastOrNull() ?: return null
        val limit = maxEntries.coerceAtLeast(1)
        val nextHistory = copy(
            undoStack = undoStack.dropLast(1),
            redoStack = (redoStack + current).takeLast(limit)
        )
        return prev to nextHistory
    }

    fun redo(current: EditorSnapshot): Pair<EditorSnapshot, EditorHistory>? {
        val restored = redoStack.lastOrNull() ?: return null
        val limit = maxEntries.coerceAtLeast(1)
        val nextHistory = copy(
            undoStack = (undoStack + current).takeLast(limit),
            redoStack = redoStack.dropLast(1)
        )
        return restored to nextHistory
    }

    fun clear(): EditorHistory = copy(undoStack = emptyList(), redoStack = emptyList())
}

/**
 * In-memory 16-bit mono PCM audio buffer shared across decoding, synthesis, recording, DSP, and export.
 * Overrides [equals] and [hashCode] using content equality so DSP memoization keys compare sample data.
 */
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
    /** 8 pitch rows (top = highest note, bottom = lowest note) x 16 step columns */
    val activeSteps: Set<Pair<Int, Int>>
)

/**
 * Pitch tables, octave transposition helpers, and factory presets for the 8-row step sequencer.
 * Row 0 corresponds to the highest pitch and row 7 to the lowest pitch to match the top-to-bottom grid UI.
 */
object SynthScale {
    val supportedOctaves: List<Int> = listOf(3, 4, 5)

    private val pentatonicBaseNotes: List<Pair<String, Int>> = listOf(
        "C" to 6, "A" to 5, "G" to 5, "E" to 5, "D" to 5, "C" to 5, "A" to 4, "G" to 4
    )
    private val pentatonicBaseFreqs: List<Double> = listOf(
        1046.50, 880.00, 783.99, 659.25, 587.33, 523.25, 440.00, 392.00
    )

    private val majorBaseNotes: List<Pair<String, Int>> = listOf(
        "C" to 6, "B" to 5, "A" to 5, "G" to 5, "F" to 5, "E" to 5, "D" to 5, "C" to 5
    )
    private val majorBaseFreqs: List<Double> = listOf(
        1046.50, 987.77, 880.00, 783.99, 698.46, 659.25, 587.33, 523.25
    )

    private val minorBaseNotes: List<Pair<String, Int>> = listOf(
        "A" to 5, "G" to 5, "F" to 5, "E" to 5, "D" to 5, "C" to 5, "B" to 4, "A" to 4
    )
    private val minorBaseFreqs: List<Double> = listOf(
        880.00, 783.99, 698.46, 659.25, 587.33, 523.25, 493.88, 440.00
    )

    /** Default C Major pentatonic + octave (top-to-bottom row order for grid UI) */
    val noteNames: List<String> = noteNamesFor(SynthScaleType.PENTATONIC, 4)
    val frequenciesHz: List<Double> = frequenciesFor(SynthScaleType.PENTATONIC, 4)

    fun noteNamesFor(
        scaleType: SynthScaleType = SynthScaleType.PENTATONIC,
        octave: Int = 4
    ): List<String> {
        val delta = octave.coerceIn(3, 5) - 4
        val base = when (scaleType) {
            SynthScaleType.PENTATONIC -> pentatonicBaseNotes
            SynthScaleType.MAJOR -> majorBaseNotes
            SynthScaleType.MINOR -> minorBaseNotes
        }
        return base.map { (letter, oct) -> "$letter${oct + delta}" }
    }

    fun frequenciesFor(
        scaleType: SynthScaleType = SynthScaleType.PENTATONIC,
        octave: Int = 4
    ): List<Double> {
        val delta = octave.coerceIn(3, 5) - 4
        val multiplier = 2.0.pow(delta)
        val base = when (scaleType) {
            SynthScaleType.PENTATONIC -> pentatonicBaseFreqs
            SynthScaleType.MAJOR -> majorBaseFreqs
            SynthScaleType.MINOR -> minorBaseFreqs
        }
        return base.map { it * multiplier }
    }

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

/** Formats a duration in milliseconds as `M:SS.d` (clamped at 99 minutes) for timeline displays. */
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
