package com.distantvision.ringerfactory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.AudioDecoder
import com.distantvision.ringerfactory.audio.AudioEffectsConfig
import com.distantvision.ringerfactory.audio.TrimRange
import com.distantvision.ringerfactory.audio.formatTimeMs
import com.distantvision.ringerfactory.ui.RingerFactoryUiState
import com.distantvision.ringerfactory.ui.components.WaveformTrimmer
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val ZOOM_LEVELS = listOf(1f, 2f, 4f, 8f)

/**
 * Audio Editor tab combining SAF import, optional full-track pre-decode seek window (>90s tracks),
 * zoomed [WaveformTrimmer], fine `-0.1s`/`+0.1s` trim nudges, transport bar, and Studio FX Rack
 * with Undo/Redo and Reset FX controls.
 */
@Composable
fun TrimScreen(
    state: RingerFactoryUiState,
    isPlaying: Boolean,
    playProgressFlow: StateFlow<Float>,
    onPickAudio: () -> Unit,
    onTrimChange: (TrimRange) -> Unit,
    onNudgeStart: (Long) -> Unit,
    onNudgeEnd: (Long) -> Unit,
    onAutoTrimSilence: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onPanChange: (Float) -> Unit,
    onSeekTrackWindow: (Long) -> Unit,
    onEffectsChange: ((AudioEffectsConfig) -> AudioEffectsConfig) -> Unit,
    onResetEffects: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onTogglePreview: () -> Unit,
    onToggleLoop: () -> Unit,
    onSaveAndApply: () -> Unit
) {
    val clip = state.sourceClip
    val totalMs = clip?.durationMs ?: 0L
    val startMs = (state.trimRange.startFraction * totalMs).toLong()
    val endMs = (state.trimRange.endFraction * totalMs).toLong()
    val selMs = (endMs - startMs).coerceAtLeast(0L)
    val absStartMs = state.windowStartMs + startMs
    val absEndMs = state.windowStartMs + endMs

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clip header + Import action
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = clip?.title ?: "No Audio Loaded",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "Selection: ${formatTimeMs(absStartMs)} - ${formatTimeMs(absEndMs)} (${formatTimeMs(selMs)})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onPickAudio,
                enabled = !state.isBusy,
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.Filled.AudioFile, contentDescription = null)
                Spacer(modifier = Modifier.padding(4.dp))
                Text("Import")
            }
        }

        // Full-track pre-decode seek window (shown for imported tracks longer than 90s)
        val maxWindowMs = AudioDecoder.MAX_DECODE_SECONDS * 1000L
        if (state.importedSourceUri != null && state.fullTrackDurationMs > maxWindowMs) {
            val maxSeekStartMs = (state.fullTrackDurationMs - 15_000L).coerceAtLeast(1_000L)
            var pendingSeekMs by remember(state.windowStartMs, state.fullTrackDurationMs) {
                mutableFloatStateOf(state.windowStartMs.toFloat().coerceIn(0f, maxSeekStartMs.toFloat()))
            }
            val windowEndMs = minOf(state.fullTrackDurationMs, pendingSeekMs.roundToLong() + maxWindowMs)

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Track Window: ${formatTimeMs(pendingSeekMs.roundToLong())} - ${formatTimeMs(windowEndMs)} / ${formatTimeMs(state.fullTrackDurationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = pendingSeekMs,
                        onValueChange = { pendingSeekMs = it },
                        onValueChangeFinished = {
                            onSeekTrackWindow(pendingSeekMs.roundToLong())
                        },
                        valueRange = 0f..maxSeekStartMs.toFloat(),
                        enabled = !state.isBusy
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSeekTrackWindow((state.windowStartMs - 30_000L).coerceAtLeast(0L)) },
                            enabled = !state.isBusy && state.windowStartMs > 0L,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text("-30s", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                onSeekTrackWindow((state.windowStartMs + 30_000L).coerceAtMost(maxSeekStartMs))
                            },
                            enabled = !state.isBusy && state.windowStartMs < maxSeekStartMs,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text("+30s", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Interactive Waveform Trimmer with fade ramp overlays & zoom viewport
        val fadeInFrac = if (selMs > 0L) (state.effects.fadeInMs.toFloat() / selMs.toFloat()) else 0f
        val fadeOutFrac = if (selMs > 0L) (state.effects.fadeOutMs.toFloat() / selMs.toFloat()) else 0f
        WaveformTrimmer(
            peaks = state.waveformPeaks,
            trimRange = state.trimRange,
            fadeInFraction = fadeInFrac,
            fadeOutFraction = fadeOutFrac,
            playProgressFlow = playProgressFlow,
            isPlaying = isPlaying,
            viewport = state.waveformViewport,
            onTrimChange = onTrimChange
        )

        // Zoom level chips (1x / 2x / 4x / 8x) + one-tap Auto-Trim Silence
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Zoom",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ZOOM_LEVELS.forEach { level ->
                val isSelected = state.waveformViewport.clampedZoom == level
                FilterChip(
                    selected = isSelected,
                    onClick = { onZoomChange(level) },
                    enabled = clip != null,
                    label = { Text("${level.toInt()}x") }
                )
            }
            OutlinedButton(
                onClick = onAutoTrimSilence,
                enabled = clip != null && !state.isBusy,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Icon(Icons.Filled.ContentCut, contentDescription = null)
                Spacer(modifier = Modifier.padding(2.dp))
                Text("Auto-Trim", style = MaterialTheme.typography.labelMedium)
            }
        }
        if (state.waveformViewport.clampedZoom > 1f && state.waveformViewport.maxPan > 0f) {
            Slider(
                value = state.waveformViewport.viewStart,
                onValueChange = onPanChange,
                valueRange = 0f..state.waveformViewport.maxPan,
                enabled = clip != null
            )
        }

        // Fine-nudge Start / End controls (-0.1s / +0.1s)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NudgeGroup(
                label = "Start",
                enabled = clip != null,
                onMinus = { onNudgeStart(-100L) },
                onPlus = { onNudgeStart(100L) }
            )
            NudgeGroup(
                label = "End",
                enabled = clip != null,
                onMinus = { onNudgeEnd(-100L) },
                onPlus = { onNudgeEnd(100L) }
            )
        }

        // Transport bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = onTogglePreview,
                enabled = clip != null && !state.isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
            ) {
                Icon(if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(modifier = Modifier.padding(4.dp))
                Text(if (isPlaying) "Stop" else "Preview")
            }
            FilledTonalIconToggleButton(
                checked = state.loopPreview,
                onCheckedChange = { onToggleLoop() },
                modifier = Modifier.height(52.dp)
            ) {
                Icon(Icons.Filled.Loop, contentDescription = "Loop preview")
            }
            Button(
                onClick = onSaveAndApply,
                enabled = clip != null && !state.isBusy,
                modifier = Modifier
                    .weight(1.2f)
                    .height(52.dp)
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null)
                Spacer(modifier = Modifier.padding(4.dp))
                Text("Save & Apply")
            }
        }

        // FX Rack Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Studio FX Rack", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onUndo,
                            enabled = state.canUndo
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            onClick = onRedo,
                            enabled = state.canRedo
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                        }
                        TextButton(onClick = onResetEffects) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null)
                            Spacer(modifier = Modifier.padding(2.dp))
                            Text("Reset FX")
                        }
                    }
                }

                // Auto-Normalize toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Normalize (-1 dB)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Balances quiet recordings before volume boost",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.effects.normalize,
                        onCheckedChange = { checked -> onEffectsChange { it.copy(normalize = checked) } }
                    )
                }

                FxSliderRow(
                    label = "Fade In",
                    valueText = "${state.effects.fadeInMs} ms",
                    value = state.effects.fadeInMs.toFloat(),
                    valueRange = 0f..3000f,
                    onValueChange = { v -> onEffectsChange { it.copy(fadeInMs = v.roundToInt()) } }
                )
                FxSliderRow(
                    label = "Fade Out",
                    valueText = "${state.effects.fadeOutMs} ms",
                    value = state.effects.fadeOutMs.toFloat(),
                    valueRange = 0f..3000f,
                    onValueChange = { v -> onEffectsChange { it.copy(fadeOutMs = v.roundToInt()) } }
                )
                FxSliderRow(
                    label = "Volume Boost",
                    valueText = "%+.1f dB".format(state.effects.gainDb),
                    value = state.effects.gainDb,
                    valueRange = -12f..12f,
                    onValueChange = { v -> onEffectsChange { it.copy(gainDb = v) } }
                )
                FxSliderRow(
                    label = "Tape Speed (varispeed)",
                    valueText = "%.2fx".format(state.effects.speedFactor),
                    value = state.effects.speedFactor,
                    valueRange = 0.5f..2.0f,
                    onValueChange = { v -> onEffectsChange { it.copy(speedFactor = v) } }
                )
                FxSliderRow(
                    label = "Pitch Tune (varispeed)",
                    valueText = "%+.1f st".format(state.effects.pitchSemitones),
                    value = state.effects.pitchSemitones,
                    valueRange = -12f..12f,
                    onValueChange = { v -> onEffectsChange { it.copy(pitchSemitones = v) } }
                )
            }
        }
    }
}

@Composable
private fun NudgeGroup(
    label: String,
    enabled: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            onClick = onMinus,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.height(40.dp)
        ) {
            Text("-0.1s", style = MaterialTheme.typography.labelMedium)
        }
        OutlinedButton(
            onClick = onPlus,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.height(40.dp)
        ) {
            Text("+0.1s", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun FxSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange
        )
    }
}
