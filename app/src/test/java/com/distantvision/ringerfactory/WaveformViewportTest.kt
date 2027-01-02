package com.distantvision.ringerfactory

import com.distantvision.ringerfactory.audio.WaveformViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests verifying 1x-8x waveform zoom centering, pan clamping, and viewport/clip coordinate transforms. */
class WaveformViewportTest {

    @Test
    fun defaultViewportIsFullClip() {
        val vp = WaveformViewport()
        assertEquals(1f, vp.clampedZoom, 1e-5f)
        assertEquals(0f, vp.viewStart, 1e-5f)
        assertEquals(1f, vp.viewEnd, 1e-5f)
        assertEquals(0.42f, vp.clipToViewportX(0.42f), 1e-5f)
        assertEquals(0.42f, vp.viewportXToClip(0.42f), 1e-5f)
    }

    @Test
    fun zoomAndPanRoundTripCoordinateMapping() {
        val vp = WaveformViewport(zoom = 4f, panFraction = 0.30f)
        assertEquals(0.25f, vp.visibleSpan, 1e-5f)
        assertEquals(0.30f, vp.viewStart, 1e-5f)
        assertEquals(0.55f, vp.viewEnd, 1e-5f)

        val clipFrac = 0.425f
        val viewX = vp.clipToViewportX(clipFrac)
        assertEquals(0.5f, viewX, 1e-5f)
        assertEquals(clipFrac, vp.viewportXToClip(viewX), 1e-5f)
    }

    @Test
    fun zoomCenteredKeepsFocusInMiddleAndClampsEdges() {
        val mid = WaveformViewport().zoomCentered(4f, 0.5f)
        assertEquals(4f, mid.clampedZoom, 1e-5f)
        assertEquals(0.5f, mid.clipToViewportX(0.5f), 1e-5f)

        val leftEdge = WaveformViewport().zoomCentered(8f, 0.01f)
        assertEquals(0f, leftEdge.viewStart, 1e-5f)
        assertEquals(0.125f, leftEdge.viewEnd, 1e-5f)

        val rightEdge = WaveformViewport().zoomCentered(8f, 0.99f)
        assertEquals(0.875f, rightEdge.viewStart, 1e-5f)
        assertEquals(1f, rightEdge.viewEnd, 1e-5f)
    }

    @Test
    fun outOfRangeZoomAndPanAreClampedSafely() {
        val extreme = WaveformViewport(zoom = 99f, panFraction = 5f)
        assertEquals(8f, extreme.clampedZoom, 1e-5f)
        assertTrue(extreme.viewStart in 0f..1f)
        assertTrue(extreme.viewEnd in 0f..1f)
        assertEquals(1f, extreme.viewEnd, 1e-5f)

        val under = WaveformViewport(zoom = 0.1f, panFraction = -2f)
        assertEquals(1f, under.clampedZoom, 1e-5f)
        assertEquals(0f, under.viewStart, 1e-5f)
    }
}
