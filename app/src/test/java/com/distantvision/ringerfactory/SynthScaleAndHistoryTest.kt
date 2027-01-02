package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.AudioEffectsConfig
import com.distantvision.ringerfactory.audio.EditorHistory
import com.distantvision.ringerfactory.audio.EditorSnapshot
import com.distantvision.ringerfactory.audio.SynthScale
import com.distantvision.ringerfactory.audio.SynthScaleType
import com.distantvision.ringerfactory.audio.SynthWaveform
import com.distantvision.ringerfactory.audio.ToneSynthesizer
import com.distantvision.ringerfactory.audio.TrimRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests verifying musical scale/octave frequency invariants and bounded [EditorHistory] Undo/Redo behavior. */
class SynthScaleAndHistoryTest {

    @Test
    fun synthScalesReturnEightOrderedNotesAndFrequencies() {
        for (scale in SynthScaleType.entries) {
            for (octave in SynthScale.supportedOctaves) {
                val names = SynthScale.noteNamesFor(scale, octave)
                val freqs = SynthScale.frequenciesFor(scale, octave)
                assertEquals(ToneSynthesizer.NUM_ROWS, names.size)
                assertEquals(ToneSynthesizer.NUM_ROWS, freqs.size)
                // Top row is highest pitch, bottom row is lowest pitch
                for (i in 0 until freqs.size - 1) {
                    assertTrue(
                        "Scale $scale oct $octave row $i should be > row ${i + 1}",
                        freqs[i] > freqs[i + 1]
                    )
                }
            }
        }
    }

    @Test
    fun synthOctaveShiftHalvesAndDoublesFrequencies() {
        val oct3 = SynthScale.frequenciesFor(SynthScaleType.MAJOR, 3)
        val oct4 = SynthScale.frequenciesFor(SynthScaleType.MAJOR, 4)
        val oct5 = SynthScale.frequenciesFor(SynthScaleType.MAJOR, 5)
        for (i in oct4.indices) {
            assertEquals(oct4[i] / 2.0, oct3[i], 0.01)
            assertEquals(oct4[i] * 2.0, oct5[i], 0.01)
        }
    }

    @Test
    fun toneSynthesizerRendersWithAlternateScaleAndOctave() {
        val clip = ToneSynthesizer.renderPattern(
            title = "Minor Riff",
            activeSteps = setOf(0 to 0, 3 to 4, 7 to 8),
            waveform = SynthWaveform.FM_BELL,
            bpm = 120,
            scaleType = SynthScaleType.MINOR,
            octave = 3
        )
        assertTrue(clip.samples.isNotEmpty())
        assertTrue(clip.samples.any { it != 0.toShort() })
    }

    @Test
    fun editorHistorySupportsUndoRedoAndBranchClear() {
        val s0 = EditorSnapshot(TrimRange(0f, 1f), AudioEffectsConfig())
        val s1 = EditorSnapshot(TrimRange(0.1f, 0.9f), AudioEffectsConfig())
        val s2 = EditorSnapshot(TrimRange(0.1f, 0.9f), AudioEffectsConfig(gainDb = 4f))

        var history = EditorHistory(maxEntries = 30)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo(s0))

        history = history.record(s0, s1)
        history = history.record(s1, s2)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        val undo1 = history.undo(s2)
        assertNotNull(undo1)
        assertEquals(s1, undo1!!.first)
        history = undo1.second
        assertTrue(history.canRedo)

        val redo1 = history.redo(s1)
        assertNotNull(redo1)
        assertEquals(s2, redo1!!.first)
        history = redo1.second
        assertFalse(history.canRedo)

        // New edit after undo clears redo stack
        val undo2 = history.undo(s2)!!
        history = undo2.second
        val s3 = EditorSnapshot(TrimRange(0.2f, 0.8f), AudioEffectsConfig(normalize = true))
        history = history.record(s1, s3)
        assertFalse(history.canRedo)
    }

    @Test
    fun editorHistoryRespectsMaxEntriesBound() {
        var history = EditorHistory(maxEntries = 5)
        var prev = EditorSnapshot(TrimRange(0f, 1f), AudioEffectsConfig(fadeInMs = 0))
        for (i in 1..12) {
            val next = EditorSnapshot(TrimRange(0f, 1f), AudioEffectsConfig(fadeInMs = i * 50))
            history = history.record(prev, next)
            prev = next
        }
        assertEquals(5, history.undoStack.size)
    }
}
