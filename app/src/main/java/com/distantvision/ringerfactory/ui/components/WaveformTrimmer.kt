package com.distantvision.ringerfactory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.TrimRange
import com.distantvision.ringerfactory.ui.theme.ForgedAmber
import com.distantvision.ringerfactory.ui.theme.SignalCyan
import com.distantvision.ringerfactory.ui.theme.StudioPanel
import kotlin.math.abs
import kotlin.math.max

private enum class DragTarget { NONE, START, END }

@Composable
fun WaveformTrimmer(
    peaks: List<Float>,
    trimRange: TrimRange,
    playheadFraction: Float,
    isPlaying: Boolean,
    onTrimChange: (TrimRange) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestTrim by rememberUpdatedState(trimRange)
    val latestOnTrimChange by rememberUpdatedState(onTrimChange)
    var dragTarget by remember { mutableStateOf(DragTarget.NONE) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(StudioPanel)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val touchFrac = (offset.x / width).coerceIn(0f, 1f)
                        val distStart = abs(touchFrac - latestTrim.startFraction)
                        val distEnd = abs(touchFrac - latestTrim.endFraction)
                        dragTarget = if (distStart <= distEnd) DragTarget.START else DragTarget.END
                    },
                    onDragEnd = { dragTarget = DragTarget.NONE },
                    onDragCancel = { dragTarget = DragTarget.NONE },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val frac = (change.position.x / width).coerceIn(0f, 1f)
                        val updated = when (dragTarget) {
                            DragTarget.START -> latestTrim.copy(startFraction = frac).clamped()
                            DragTarget.END -> latestTrim.copy(endFraction = frac).clamped()
                            DragTarget.NONE -> latestTrim
                        }
                        latestOnTrimChange(updated)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val startX = latestTrim.startFraction * w
            val endX = latestTrim.endFraction * w

            // Selected active region highlight
            drawRect(
                color = ForgedAmber.copy(alpha = 0.14f),
                topLeft = Offset(startX, 0f),
                size = Size(max(0f, endX - startX), h)
            )

            // Waveform bars
            if (peaks.isNotEmpty()) {
                val barSpacing = w / peaks.size
                val barWidth = max(2f, barSpacing * 0.62f)
                val midY = h / 2f
                peaks.forEachIndexed { idx, amp ->
                    val x = idx * barSpacing + barSpacing * 0.19f
                    val inSelection = x >= startX && x <= endX
                    val barHeight = max(6f, amp * h * 0.82f)
                    drawRoundRect(
                        color = if (inSelection) ForgedAmber else Color(0xFF4B5563),
                        topLeft = Offset(x, midY - barHeight / 2f),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                }
            }

            // Live playhead inside selection
            if (isPlaying) {
                val playX = startX + (endX - startX) * playheadFraction.coerceIn(0f, 1f)
                drawLine(
                    color = SignalCyan,
                    start = Offset(playX, 0f),
                    end = Offset(playX, h),
                    strokeWidth = 4f
                )
            }

            // Start & End trim handles
            val handleWidth = 8f
            drawRect(
                color = ForgedAmber,
                topLeft = Offset(startX - handleWidth / 2f, 0f),
                size = Size(handleWidth, h)
            )
            drawCircle(
                color = ForgedAmber,
                radius = 16f,
                center = Offset(startX, 22f)
            )

            drawRect(
                color = ForgedAmber,
                topLeft = Offset(endX - handleWidth / 2f, 0f),
                size = Size(handleWidth, h)
            )
            drawCircle(
                color = ForgedAmber,
                radius = 16f,
                center = Offset(endX, h - 22f)
            )
        }
    }
}
