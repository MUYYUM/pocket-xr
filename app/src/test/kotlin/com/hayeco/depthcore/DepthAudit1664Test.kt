package com.hayeco.depthcore

import com.hayeco.flipspaces.spatial.PanelDepth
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
}
