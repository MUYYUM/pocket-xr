package com.hayeco.depthcore

import com.hayeco.flipspaces.core.spatial.Depth3d
import com.hayeco.flipspaces.spatial.PanelDepth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DepthAudit1664Test {

    @Test
    fun fastBalancedAndFineGpuModelsAreAllSupported() {
        assertTrue("196x112 (Fast) should be GPU supported", DepthLite.has(196, 112))
        assertTrue("224x126 (Balanced) should be GPU supported", DepthLite.has(224, 126))
        assertTrue("280x154 (Fine) should be GPU supported", DepthLite.has(280, 154))
    }

    @Test
    fun sceneCutUsesNormalizedZeroToOneScale() {
        val a = ByteArray(100) { 100 }
        // Noise of 5 / 255 (~0.02) must NOT be treated as a scene cut (CUT = 0.18).
        val smallNoise = ByteArray(100) { 105 }
        assertFalse(PanelDepth.isSceneCut(a, smallNoise))

        // Change of 60 / 255 (~0.235 > 0.18) MUST be treated as a scene cut.
        val bigCut = ByteArray(100) { 160.toByte() }
        assertTrue(PanelDepth.isSceneCut(a, bigCut))

        // Different sizes never count as a valid cut comparison.
        assertFalse(PanelDepth.isSceneCut(a, ByteArray(50) { 200.toByte() }))
    }

    @Test
    fun adaptiveConvergenceTracksP55AndClampsSafely() {
        // Very dark (all far) -> clamped at lower bound 0.35f
        val allFar = ByteArray(100) { 20 }
        assertEquals(0.35f, PanelDepth.estimateConvergence(allFar), 1e-4f)

        // Very bright (all near) -> clamped at upper bound 0.62f
        val allNear = ByteArray(100) { 240.toByte() }
        assertEquals(0.62f, PanelDepth.estimateConvergence(allNear), 1e-4f)

        // Mixed 50% at 60 (~0.235) and 50% at 128 (~0.502) -> p55 lands on 128 (~0.502)
        val mixed = ByteArray(100) { i -> if (i < 50) 60 else 128.toByte() }
        assertEquals(128f / 255f, PanelDepth.estimateConvergence(mixed), 0.01f)

        // Default strength is balanced 5 (2.2%) for POM + adaptive convergence
        assertEquals(5, Depth3d.DEFAULT_STRENGTH)
    }

    @Test
    fun letterboxAwareConvergenceIgnoresTopAndBottomCinemaBars() {
        val w = 40
        val h = 40
        // Top 15% and bottom 15% rows are pure black letterbox (0); center active frame is bright mid-near (140).
        val letterboxed = ByteArray(w * h) { idx ->
            val y = idx / w
            if (y < 6 || y >= 34) 0 else 140.toByte()
        }
        val conv = PanelDepth.estimateConvergence(letterboxed, w, h)
        assertEquals(140f / 255f, conv, 0.01f)
    }
}
