package com.distantvision.ringerfactory.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.formatTimeMs
import com.distantvision.ringerfactory.ui.theme.ForgedAmber
import com.distantvision.ringerfactory.ui.theme.RecordCoral
import com.distantvision.ringerfactory.ui.theme.StudioPanel
import kotlinx.coroutines.flow.StateFlow

/**
 * Live microphone recording tab displaying elapsed duration and an isolated RMS VU meter.
 * Stopping a capture automatically opens the recorded clip in the Editor with Auto-Normalize enabled.
 */
@Composable
fun RecordScreen(
    isRecording: Boolean,
    micLevelFlow: StateFlow<Float>,
    elapsedMsFlow: StateFlow<Long>,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = if (isRecording) "Recording Live Audio..." else "Voice & Sound Recorder",
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(8.dp))
        RecordTimerText(isRecording = isRecording, elapsedMsFlow = elapsedMsFlow)
        Spacer(modifier = Modifier.height(24.dp))

        LiveVuMeter(micLevelFlow = micLevelFlow)

        Spacer(modifier = Modifier.height(36.dp))

        Button(
            onClick = if (isRecording) onStopRecord else onStartRecord,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRecording) RecordCoral else ForgedAmber
            ),
            modifier = Modifier.size(92.dp)
        ) {
            Icon(
                imageVector = if (isRecording) Icons.Filled.Stop else Icons.Filled.Mic,
                contentDescription = if (isRecording) "Stop recording" else "Start recording",
                modifier = Modifier.size(40.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (isRecording) {
                "Tap stop to open your recording in the trimmer & FX rack."
            } else {
                "Record up to 45 seconds of voice or ambient audio at 44.1 kHz."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RecordTimerText(
    isRecording: Boolean,
    elapsedMsFlow: StateFlow<Long>
) {
    val elapsedMs by elapsedMsFlow.collectAsState()
    Text(
        text = formatTimeMs(elapsedMs),
        style = MaterialTheme.typography.displaySmall,
        color = if (isRecording) RecordCoral else MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun LiveVuMeter(micLevelFlow: StateFlow<Float>) {
    val micLevel by micLevelFlow.collectAsState()
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(StudioPanel)
    ) {
        val fillWidth = size.width * micLevel.coerceIn(0f, 1f)
        val cornerPx = 10.dp.toPx()
        drawRoundRect(
            color = if (micLevel > 0.8f) RecordCoral else ForgedAmber,
            topLeft = Offset.Zero,
            size = Size(fillWidth, size.height),
            cornerRadius = CornerRadius(cornerPx, cornerPx)
        )
    }
}
