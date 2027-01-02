package com.distantvision.ringerfactory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.SynthPreset
import com.distantvision.ringerfactory.audio.SynthScale
import com.distantvision.ringerfactory.audio.SynthScaleType
import com.distantvision.ringerfactory.audio.SynthWaveform
import com.distantvision.ringerfactory.audio.ToneSynthesizer
import com.distantvision.ringerfactory.ui.RingerFactoryUiState
import com.distantvision.ringerfactory.ui.theme.ForgedAmber
import com.distantvision.ringerfactory.ui.theme.SignalCyan
import com.distantvision.ringerfactory.ui.theme.StudioOutline
import com.distantvision.ringerfactory.ui.theme.StudioPanel
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Polyphonic 8x16 step-sequencer synthesizer tab with preset, waveform, scale, octave, and BPM
 * controls. Isolates playhead observation inside [SynthStepGrid] to minimize recomposition scope.
 */
@Composable
fun SynthScreen(
    state: RingerFactoryUiState,
    isPlaying: Boolean,
    playProgressFlow: StateFlow<Float>,
    onToggleStep: (row: Int, col: Int) -> Unit,
    onWaveformSelect: (SynthWaveform) -> Unit,
    onScaleSelect: (SynthScaleType) -> Unit,
    onOctaveSelect: (Int) -> Unit,
    onBpmChange: (Int) -> Unit,
    onPresetSelect: (SynthPreset) -> Unit,
    onSaveCustomPreset: (String) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onRandomizeGrid: () -> Unit,
    onClearGrid: () -> Unit,
    onPreview: () -> Unit,
    onSendToEditor: () -> Unit
) {
    val noteNames = SynthScale.noteNamesFor(state.synthScaleType, state.synthOctave)
    var showSaveDialog by remember { mutableStateOf(false) }
    var presetNameInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Tone Synthesizer", style = MaterialTheme.typography.titleLarge)

        // Presets row (factory presets + locally saved custom presets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SynthScale.presets.forEach { preset ->
                FilterChip(
                    selected = state.synthName == preset.name,
                    onClick = { onPresetSelect(preset) },
                    label = { Text(preset.name) }
                )
            }
            state.customPresets.forEach { preset ->
                FilterChip(
                    selected = state.synthName == preset.name,
                    onClick = { onPresetSelect(preset) },
                    label = { Text(preset.name) },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Delete preset ${preset.name}",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { onDeleteCustomPreset(preset.name) }
                        )
                    }
                )
            }
        }

        // Waveform selector row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SynthWaveform.entries.forEach { wf ->
                FilterChip(
                    selected = state.synthWaveform == wf,
                    onClick = { onWaveformSelect(wf) },
                    label = { Text(wf.label) }
                )
            }
        }

        // Scale & Octave selector row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SynthScaleType.entries.forEach { scale ->
                FilterChip(
                    selected = state.synthScaleType == scale,
                    onClick = { onScaleSelect(scale) },
                    label = { Text(scale.label) }
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            SynthScale.supportedOctaves.forEach { oct ->
                FilterChip(
                    selected = state.synthOctave == oct,
                    onClick = { onOctaveSelect(oct) },
                    label = { Text("Oct $oct") }
                )
            }
        }

        // BPM slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Tempo", style = MaterialTheme.typography.bodyMedium)
            Text(
                "${state.synthBpm} BPM",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = state.synthBpm.toFloat(),
            onValueChange = { onBpmChange(it.roundToInt()) },
            valueRange = 60f..200f
        )

        // Isolated grid composable so playhead ticks only recompose the grid
        SynthStepGrid(
            noteNames = noteNames,
            activeSteps = state.synthSteps,
            bpm = state.synthBpm,
            isPlaying = isPlaying,
            playProgressFlow = playProgressFlow,
            onToggleStep = onToggleStep
        )

        // Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = onPreview,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
            ) {
                Icon(if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(modifier = Modifier.padding(3.dp))
                Text(if (isPlaying) "Stop" else "Play")
            }
            OutlinedButton(
                onClick = onRandomizeGrid,
                modifier = Modifier.height(50.dp)
            ) {
                Icon(Icons.Filled.Casino, contentDescription = "Randomize melody")
            }
            OutlinedButton(
                onClick = {
                    presetNameInput = if (state.synthName in SynthScale.presets.map { it.name }) "My Riff" else state.synthName
                    showSaveDialog = true
                },
                modifier = Modifier.height(50.dp)
            ) {
                Icon(Icons.Filled.BookmarkAdd, contentDescription = "Save preset")
            }
            OutlinedButton(
                onClick = onClearGrid,
                modifier = Modifier.height(50.dp)
            ) {
                Icon(Icons.Filled.ClearAll, contentDescription = "Clear grid")
            }
            Button(
                onClick = onSendToEditor,
                modifier = Modifier
                    .weight(1.25f)
                    .height(50.dp)
            ) {
                Icon(Icons.Filled.Edit, contentDescription = null)
                Spacer(modifier = Modifier.padding(3.dp))
                Text("Edit")
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save Custom Preset") },
            text = {
                OutlinedTextField(
                    value = presetNameInput,
                    onValueChange = { presetNameInput = it },
                    label = { Text("Preset Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSaveDialog = false
                        onSaveCustomPreset(presetNameInput)
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SynthStepGrid(
    noteNames: List<String>,
    activeSteps: Set<Pair<Int, Int>>,
    bpm: Int,
    isPlaying: Boolean,
    playProgressFlow: StateFlow<Float>,
    onToggleStep: (row: Int, col: Int) -> Unit
) {
    val playProgress by playProgressFlow.collectAsState()
    val activeStepCol = if (isPlaying) {
        ToneSynthesizer.stepPlayheadIndex(playProgress, bpm)
    } else {
        -1
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Beat ruler header (1..4 on downbeats, dots on subdivisions)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Spacer(modifier = Modifier.width(28.dp))
                for (col in 0 until ToneSynthesizer.NUM_STEPS) {
                    val label = if (col % 4 == 0) "${(col / 4) + 1}" else "·"
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (col == activeStepCol) SignalCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(40.dp)
                    )
                }
            }

            for (row in 0 until ToneSynthesizer.NUM_ROWS) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = noteNames.getOrElse(row) { "" },
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.width(28.dp)
                    )
                    for (col in 0 until ToneSynthesizer.NUM_STEPS) {
                        val active = (row to col) in activeSteps
                        val isPlayhead = col == activeStepCol
                        val isBeatMarker = col % 4 == 0
                        val cellBg = when {
                            active && isPlayhead -> SignalCyan
                            active -> ForgedAmber
                            isPlayhead -> SignalCyan.copy(alpha = 0.22f)
                            else -> StudioPanel
                        }
                        val borderColor = when {
                            isPlayhead -> SignalCyan
                            active -> ForgedAmber
                            else -> StudioOutline
                        }
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(cellBg)
                                .border(
                                    width = if (isPlayhead || isBeatMarker) 1.5.dp else 1.dp,
                                    color = borderColor,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { onToggleStep(row, col) }
                        )
                    }
                }
            }
        }
    }
}
