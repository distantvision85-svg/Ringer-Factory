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
import com.distantvision.ringerfactory.audio.WaveformViewport
import com.distantvision.ringerfactory.ui.theme.ForgedAmber
import com.distantvision.ringerfactory.ui.theme.SignalCyan
import com.distantvision.ringerfactory.ui.theme.StudioPanel
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private enum class DragTarget { NONE, START, END }

/**
 * Interactive Compose waveform canvas with draggable Start/End handles, fade-in/out ramp overlays,
 * 1x-8x zoom/pan viewport mapping via [WaveformViewport], and a live cyan playhead.
 *
 * Collects [playProgressFlow] locally so playback ticks invalidate only this canvas.
 */
@Composable
fun WaveformTrimmer(
    peaks: List<Float>,
    trimRange: TrimRange,
    fadeInFraction: Float,
    fadeOutFraction: Float,
    playProgressFlow: StateFlow<Float>,
    isPlaying: Boolean,
    onTrimChange: (TrimRange) -> Unit,
    viewport: WaveformViewport = WaveformViewport(),
    modifier: Modifier = Modifier
) {
    val latestTrim by rememberUpdatedState(trimRange)
    val latestViewport by rememberUpdatedState(viewport)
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
                        val touchViewFrac = (offset.x / width).coerceIn(0f, 1f)
                        val touchClipFrac = latestViewport.viewportXToClip(touchViewFrac)
                        val distStart = abs(touchClipFrac - latestTrim.startFraction)
                        val distEnd = abs(touchClipFrac - latestTrim.endFraction)
                        dragTarget = if (distStart <= distEnd) DragTarget.START else DragTarget.END
                    },
                    onDragEnd = { dragTarget = DragTarget.NONE },
                    onDragCancel = { dragTarget = DragTarget.NONE },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val viewFrac = (change.position.x / width).coerceIn(0f, 1f)
                        val clipFrac = latestViewport.viewportXToClip(viewFrac)
                        val updated = when (dragTarget) {
                            DragTarget.START -> latestTrim.withStart(clipFrac)
                            DragTarget.END -> latestTrim.withEnd(clipFrac)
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
            val vp = latestViewport

            val startX = vp.clipToViewportX(latestTrim.startFraction) * w
            val endX = vp.clipToViewportX(latestTrim.endFraction) * w
            val selW = max(0f, endX - startX)

            // Selected active region highlight (clamped to canvas)
            val visSelStart = startX.coerceIn(0f, w)
            val visSelEnd = endX.coerceIn(0f, w)
            if (visSelEnd > visSelStart) {
                drawRect(
                    color = ForgedAmber.copy(alpha = 0.14f),
                    topLeft = Offset(visSelStart, 0f),
                    size = Size(visSelEnd - visSelStart, h)
                )
            }

            // Translucent fade-in / fade-out envelope ramps inside selection
            val fadeInW = selW * fadeInFraction.coerceIn(0f, 0.5f)
            if (fadeInW > 2f && startX + fadeInW > 0f && startX < w) {
                val path = Path().apply {
                    moveTo(startX, h)
                    lineTo(startX, 0f)
                    lineTo(startX + fadeInW, 0f)
                    close()
                }
                drawPath(path = path, color = Color.Black.copy(alpha = 0.30f))
            }
            val fadeOutW = selW * fadeOutFraction.coerceIn(0f, 0.5f)
            if (fadeOutW > 2f && endX > 0f && endX - fadeOutW < w) {
                val path = Path().apply {
                    moveTo(endX, h)
                    lineTo(endX, 0f)
                    lineTo(endX - fadeOutW, 0f)
                    close()
                }
                drawPath(path = path, color = Color.Black.copy(alpha = 0.30f))
            }

            // Waveform bars sliced to current viewport window
            if (peaks.isNotEmpty()) {
                val firstIdx = floor(vp.viewStart * peaks.size).toInt().coerceIn(0, peaks.size - 1)
                val lastIdx = ceil(vp.viewEnd * peaks.size).toInt().coerceIn(firstIdx + 1, peaks.size)
                val visibleCount = (lastIdx - firstIdx).coerceAtLeast(1)
                val barSpacing = w / visibleCount
                val barWidth = max(2.dp.toPx(), barSpacing * 0.62f)
                val midY = h / 2f
                val cornerPx = 2.dp.toPx()
                val minBarH = 4.dp.toPx()

                for (i in firstIdx until lastIdx) {
                    val clipFrac = (i + 0.5f) / peaks.size.toFloat()
                    val x = vp.clipToViewportX(clipFrac) * w - barWidth / 2f
                    if (x + barWidth < 0f || x > w) continue
                    val inSelection = clipFrac >= latestTrim.startFraction && clipFrac <= latestTrim.endFraction
                    val barHeight = max(minBarH, peaks[i] * h * 0.82f)
                    drawRoundRect(
                        color = if (inSelection) ForgedAmber else Color(0xFF4B5563),
                        topLeft = Offset(x, midY - barHeight / 2f),
                        size = Size(min(barWidth, w), barHeight),
                        cornerRadius = CornerRadius(cornerPx, cornerPx)
                    )
                }
            }

            // Live playhead inside selection
            if (isPlaying) {
                val playClipFrac = latestTrim.startFraction +
                    (latestTrim.endFraction - latestTrim.startFraction) * playheadFraction.coerceIn(0f, 1f)
                val playX = vp.clipToViewportX(playClipFrac) * w
                if (playX in 0f..w) {
                    drawLine(
                        color = SignalCyan,
                        start = Offset(playX, 0f),
                        end = Offset(playX, h),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }

            // DPI-scaled Start & End trim handles (drawn when inside visible window)
            val handleWidth = 3.dp.toPx()
            val handleRadius = 8.dp.toPx()
            val knobInset = 12.dp.toPx()

            if (startX in -handleRadius..(w + handleRadius)) {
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
            }

            if (endX in -handleRadius..(w + handleRadius)) {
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
}
