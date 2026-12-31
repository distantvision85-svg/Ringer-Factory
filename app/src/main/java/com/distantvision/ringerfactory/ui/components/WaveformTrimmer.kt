package com.distantvision.ringerfactory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.distantvision.ringerfactory.audio.TrimRange
import com.distantvision.ringerfactory.ui.theme.ForgedAmber
import com.distantvision.ringerfactory.ui.theme.SignalCyan
import com.distantvision.ringerfactory.ui.theme.StudioPanel
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.max

private enum class DragTarget { NONE, START, END }

@Composable
fun WaveformTrimmer(
    peaks: List<Float>,
    trimRange: TrimRange,
    fadeInFraction: Float,
    fadeOutFraction: Float,
    playProgressFlow: StateFlow<Float>,
    isPlaying: Boolean,
    onTrimChange: (TrimRange) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestTrim by rememberUpdatedState(trimRange)
    val latestOnTrimChange by rememberUpdatedState(onTrimChange)
    var dragTarget by remember { mutableStateOf(DragTarget.NONE) }

    // Collect playProgress locally so ticks only redraw this canvas, never the whole screen
    val playheadFraction by playProgressFlow.collectAsState()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(152.dp)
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
                            DragTarget.START -> latestTrim.withStart(frac)
                            DragTarget.END -> latestTrim.withEnd(frac)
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
            val selW = max(0f, endX - startX)

            // Selected active region highlight
            drawRect(
                color = ForgedAmber.copy(alpha = 0.14f),
                topLeft = Offset(startX, 0f),
                size = Size(selW, h)
            )

            // Translucent fade-in / fade-out envelope ramps inside selection
            val fadeInW = (selW * fadeInFraction.coerceIn(0f, 0.5f))
            if (fadeInW > 2f) {
                val path = Path().apply {
                    moveTo(startX, h)
                    lineTo(startX, 0f)
                    lineTo(startX + fadeInW, 0f)
                    close()
                }
                drawPath(path = path, color = Color.Black.copy(alpha = 0.30f))
            }
            val fadeOutW = (selW * fadeOutFraction.coerceIn(0f, 0.5f))
            if (fadeOutW > 2f) {
                val path = Path().apply {
                    moveTo(endX, h)
                    lineTo(endX, 0f)
                    lineTo(endX - fadeOutW, 0f)
                    close()
                }
                drawPath(path = path, color = Color.Black.copy(alpha = 0.30f))
            }

            // Waveform bars
            if (peaks.isNotEmpty()) {
                val barSpacing = w / peaks.size
                val barWidth = max(2.dp.toPx(), barSpacing * 0.62f)
                val midY = h / 2f
                val cornerPx = 2.dp.toPx()
                val minBarH = 4.dp.toPx()
                peaks.forEachIndexed { idx, amp ->
                    val x = idx * barSpacing + barSpacing * 0.19f
                    val inSelection = x >= startX && x <= endX
                    val barHeight = max(minBarH, amp * h * 0.82f)
                    drawRoundRect(
                        color = if (inSelection) ForgedAmber else Color(0xFF4B5563),
                        topLeft = Offset(x, midY - barHeight / 2f),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(cornerPx, cornerPx)
                    )
                }
            }

            // Live playhead inside selection
            if (isPlaying) {
                val playX = startX + selW * playheadFraction.coerceIn(0f, 1f)
                drawLine(
                    color = SignalCyan,
                    start = Offset(playX, 0f),
                    end = Offset(playX, h),
                    strokeWidth = 2.dp.toPx()
                )
            }

            // DPI-scaled Start & End trim handles
            val handleWidth = 3.dp.toPx()
            val handleRadius = 8.dp.toPx()
            val knobInset = 12.dp.toPx()

            drawRect(
                color = ForgedAmber,
                topLeft = Offset(startX - handleWidth / 2f, 0f),
                size = Size(handleWidth, h)
            )
            drawCircle(
                color = ForgedAmber,
                radius = handleRadius,
                center = Offset(startX, knobInset)
            )

            drawRect(
                color = ForgedAmber,
                topLeft = Offset(endX - handleWidth / 2f, 0f),
                size = Size(handleWidth, h)
            )
            drawCircle(
                color = ForgedAmber,
                radius = handleRadius,
                center = Offset(endX, h - knobInset)
            )
        }
    }
}
