package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.64: the resize corner is an arc of light round the window's rounded corner ([CornerArc]), Mike's pick (option A)
 * of three mockups. It must be caught wherever it is drawn, on flat, curved and Immersive windows, grow as the pointer
 * comes near and takes it, and ease between its states as the window's other controls do.
 */
class CornerArc1664Test {
    private val base = SpacePanel(1, "YouTube", "com.google.android.youtube", "a", yawDeg = 0f, pitchDeg = 0f)

    /** Flat, curved, Immersive's movie screen (curved at [ImmersiveMode.CINEMA_CURVE]), small, near, far, tall and narrow. */
    private val windows = listOf(
        base,
        base.copy(curve = 0.35f),
        base.copy(curve = 1f),
        base.copy(widthDeg = 48f, heightDeg = 27f, distanceM = 5f, curve = ImmersiveMode.CINEMA_CURVE),
        base.copy(widthDeg = 14f, heightDeg = 12f, distanceM = 0.6f),
        base.copy(distanceM = 3.5f),
        base.copy(widthDeg = 12f, heightDeg = 40f, distanceM = 1f),
        base.copy(widthDeg = 80f, heightDeg = 45f, curve = 0.6f),
    )

    private val states = listOf(
        Triple(0f, 0f, 0f), Triple(0.5f, 0f, 0f), Triple(1f, 0f, 0f), Triple(1f, 1f, 0f), Triple(1f, 1f, 1f),
    )

    private fun zoneAt(p: SpacePanel, u: Float, v: Float): PanelZone? =
        PanelHitTester.hit(Ray(Vec3.ZERO, PanelCurve.point(p, u - 0.5f, 0.5f - v).normalized()), p)?.zone

    @Test
    fun theArcIsCaughtAsTheCornerWhereverItIsDrawnInEveryState() {
        for (p in windows) for ((n, h, g) in states) {
            val s = CornerArc.shape(p, n, h, g)
            for (i in 0..20) {
                val (u, v) = CornerArc.pathPoint(p, s, i / 20f)
                assertTrue("$p $n $h $g at $i: $u, $v is outside the body", u > 1f || v > 1f)
                assertEquals("$p $n $h $g at $i: $u, $v", PanelZone.CORNER, zoneAt(p, u, v))
            }
        }
    }

    @Test
    fun theCatchAreaIsNeverSmallerThanBefore() {
        // 1.1.15 to 1.6.63 caught 8 % of the body outside its right and bottom edges and 12 % of its shorter side along them.
        for (p in windows) {
            val w = PanelCurve.arcWidthM(p)
            val side = 0.12f * minOf(w, p.heightM)
            val outU = 1f + 0.079f
            val outV = 1f + 0.079f
            assertEquals("$p below right", PanelZone.CORNER, zoneAt(p, outU, outV))
            assertEquals("$p along the bottom", PanelZone.CORNER, zoneAt(p, 1f - 0.99f * side / w, 1.01f))
            assertEquals("$p up the side", PanelZone.CORNER, zoneAt(p, 1.01f, 1f - 0.99f * side / p.heightM))
        }
    }

    @Test
    fun theArcGrowsAndBrightensAsThePointerComesNearAndTakesIt() {
        val shapes = states.map { (n, h, g) -> CornerArc.shape(base, n, h, g) }
        for (i in 1 until shapes.size) {
            val a = shapes[i - 1]
            val b = shapes[i]
            assertTrue("width at $i", b.halfWidthM >= a.halfWidthM)
            assertTrue("radius at $i", b.radiusM >= a.radiusM)
            assertTrue("tail at $i", b.tailM >= a.tailM)
            assertTrue("alpha at $i", b.alpha >= a.alpha)
            assertTrue("glow at $i", b.glow >= a.glow)
        }
        val rest = shapes.first()
        assertEquals(0f, rest.tailM, 0f)
        assertEquals(0f, rest.glow, 0f)
        assertEquals(CornerArc.REST_ALPHA, rest.alpha, 1e-6f)
        // White at rest, the accent on the handle, the held blue while dragging; opaque, its fade apart.
        assertEquals(Look.INK or 0xFF000000.toInt(), rest.argb)
        assertEquals(Look.ACCENT, shapes[3].argb)
        assertEquals(Look.HELD, shapes[4].argb)
        // Outside the window's own corner, a gap away.
        assertTrue(rest.radiusM - rest.halfWidthM > WindowControls.cornerRadiusM(base))
    }

    @Test
    fun theArcIsTheSameSizeInTheGlassesNearAndFar() {
        // Its sizes follow the control height, which follows the distance, so its angle hardly changes.
        val near = base.copy(distanceM = 1f)
        val far = base.copy(distanceM = 3f)
        val a = CornerArc.shape(near, 1f, 1f, 0f)
        val b = CornerArc.shape(far, 1f, 1f, 0f)
        assertEquals(a.halfWidthM / near.distanceM, b.halfWidthM / far.distanceM, 1e-5f)
        assertEquals(a.tailM / near.distanceM, b.tailM / far.distanceM, 1e-5f)
    }

    @Test
    fun thePatchHoldsTheWholeStroke() {
        for (p in windows) for ((n, h, g) in states) {
            val s = CornerArc.shape(p, n, h, g)
            val patch = CornerArc.patch(p, s)
            val du = s.halfWidthM / PanelCurve.arcWidthM(p)
            val dv = s.halfWidthM / p.heightM
            for (i in 0..20) {
                val (u, v) = CornerArc.pathPoint(p, s, i / 20f)
                assertTrue("$p u $u", u - du > patch.u0 && u + du < patch.u1)
                assertTrue("$p v $v", v - dv > patch.v0 && v + dv < patch.v1)
            }
            assertEquals((patch.u1 - patch.u0) * PanelCurve.arcWidthM(p), patch.widthM, 1e-4f)
            assertEquals((patch.v1 - patch.v0) * p.heightM, patch.heightM, 1e-4f)
            // The corner circle's centre, from the patch's middle, lands on the body's corner circle.
            val r0 = WindowControls.cornerRadiusM(p)
            val uc = (patch.u0 + patch.u1) / 2f + patch.cxM / PanelCurve.arcWidthM(p)
            val vc = (patch.v0 + patch.v1) / 2f - patch.cyM / p.heightM
            assertEquals(1f - r0 / PanelCurve.arcWidthM(p), uc, 1e-4f)
            assertEquals(1f - r0 / p.heightM, vc, 1e-4f)
        }
    }

    @Test
    fun nearIsWholeAtTheCornerAndNothingAcrossTheWindow() {
        assertEquals(1f, CornerArc.nearness(base, 1f, 1f), 0f)
        assertEquals(0f, CornerArc.nearness(base, 0.5f, 0.5f), 0f)
        val w = PanelCurve.arcWidthM(base)
        fun atDeg(deg: Float) = CornerArc.nearness(base, 1f - deg / 57.29578f * base.distanceM / w, 1f)
        assertEquals(1f, atDeg(CornerArc.NEAR_FULL_DEG - 0.1f), 0f)
        assertEquals(0f, atDeg(CornerArc.NEAR_DEG + 0.1f), 0f)
        var last = 1f
        for (d in 1..8) {
            val k = atDeg(d.toFloat())
            assertTrue("$d deg", k <= last)
            last = k
        }
        // The same angle from the corner is as near at any distance.
        val far = base.copy(distanceM = 4f)
        val wf = PanelCurve.arcWidthM(far)
        assertEquals(atDeg(4f), CornerArc.nearness(far, 1f - 4f / 57.29578f * far.distanceM / wf, 1f), 1e-4f)
    }

    @Test
    fun theStatesEaseInAndOutAtTheControlsSpeed() {
        val e = CornerArc.Ease()
        e.update(true, 0f, false, false, 0L)
        assertEquals(0f, e.shown, 0f)
        e.update(true, 0f, false, false, Look.HOVER_MS / 2)
        assertTrue(e.shown in 0.3f..0.99f)
        e.update(true, 0f, false, false, Look.HOVER_MS)
        assertEquals(1f, e.shown, 1e-6f)
        // Near follows how near, not just whether.
        e.update(true, 0.4f, false, false, Look.HOVER_MS + 200)
        assertEquals(Look.EASE_ENTER.at(0.4f), e.near, 1e-5f)
        // On the handle is near, and the accent comes in at the hover speed.
        e.update(true, 0.4f, true, false, Look.HOVER_MS + 400)
        e.update(true, 0.4f, true, false, Look.HOVER_MS + 400 + Look.HOVER_MS)
        assertEquals(1f, e.hot, 1e-6f)
        assertEquals(1f, e.near, 1e-6f)
        // Dragging, then let go: held fades out at the exit speed.
        e.update(true, 1f, true, true, 1_000L)
        e.update(true, 1f, true, true, 1_000L + Look.HOVER_MS)
        assertEquals(1f, e.held, 1e-6f)
        e.update(true, 1f, true, false, 1_000L + Look.HOVER_MS + Look.EXIT_MS / 2)
        assertTrue(e.held in 0.01f..0.99f)
        e.update(true, 1f, true, false, 1_000L + Look.HOVER_MS + Look.EXIT_MS)
        assertEquals(0f, e.held, 0f)
        // The pointer leaves the window: near stays put while the whole arc fades out.
        val before = e.near
        val left = 1_000L + Look.HOVER_MS + Look.EXIT_MS
        e.update(false, 0f, false, false, left)
        e.update(false, 0f, false, false, left + Look.EXIT_MS / 2)
        assertEquals(before, e.near, 1e-6f)
        assertTrue(e.shown in 0.01f..0.99f)
        e.update(false, 0f, false, false, left + Look.EXIT_MS)
        assertEquals(0f, e.shown, 0f)
    }
}
