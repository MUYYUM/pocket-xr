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

        // Default strength is balanced 5 (3.2%) and max is 7.5% for 20-step POM + adaptive convergence
        assertEquals(5, Depth3d.DEFAULT_STRENGTH)
        assertEquals(0.032f, Depth3d.strength(Depth3d.DEFAULT_STRENGTH), 1e-4f)
        assertEquals(0.075f, Depth3d.strength(Depth3d.strengthLevels().last), 1e-4f)
    }

    @Test
    fun portraitFitInsideCropAndActiveRegionNormaliseKeepFullSubjectRelief() {
        // 1. Portrait video (1080x1920) inside 280x154 landscape model -> centered horizontal active band [0.345..0.655]
        val portraitCrop = PanelDepth.fitInsideCrop(1080, 1920, 280, 154)
        assertEquals(0f, portraitCrop[1], 1e-4f)
        assertEquals(1f, portraitCrop[3], 1e-4f)
        assertTrue("Expected horizontal inset > 0.25, got ${portraitCrop[0]}", portraitCrop[0] > 0.25f && portraitCrop[0] < 0.45f)
        assertEquals(1f, portraitCrop[0] + portraitCrop[2], 1e-4f)

        // Exact model aspect (2800x1540) -> full [0..1]; slightly narrower 16:9 (1920x1080) -> tiny ~1.1% X inset; ultrawide (2520x1080) -> full X & Y inset
        val exactCrop = PanelDepth.fitInsideCrop(2800, 1540, 280, 154)
        assertEquals(0f, exactCrop[0], 1e-4f)
        assertEquals(1f, exactCrop[2], 1e-4f)
        val landscape169 = PanelDepth.fitInsideCrop(1920, 1080, 280, 154)
        assertTrue("Expected ~1.1% horizontal inset for 16:9 inside 280x154, got ${landscape169[0]}", landscape169[0] in 0.005f..0.02f)
        val ultrawide = PanelDepth.fitInsideCrop(2520, 1080, 280, 154)
        assertEquals(0f, ultrawide[0], 1e-4f)
        assertEquals(1f, ultrawide[2], 1e-4f)
        assertTrue("Expected vertical inset > 0.05 for 21:9, got ${ultrawide[1]}", ultrawide[1] > 0.05f)

        // 2. Sidebars (outside portrait crop) with extreme outliers must NOT flatten active center portrait relief
        val mw = 56
        val mh = 28
        val disp = FloatArray(mw * mh)
        val rgb = IntArray(mw * mh)
        for (y in 0 until mh) {
            for (x in 0 until mw) {
                val u = (x + 0.5f) / mw
                val inCenter = u in portraitCrop[0]..portraitCrop[2]
                // Outer fit-inside margin has extreme outliers (0.0 and 100.0); active portrait body is subtly gradient 10..12
                val dVal = when {
                    u < portraitCrop[0] -> 0f
                    u > portraitCrop[2] -> 100f
                    else -> if (y < mh / 2) 10.0f else 12.0f
                }
                disp[y * mw + x] = dVal
                val lum = if (inCenter && y >= mh / 2) 220 else 60
                rgb[y * mw + x] = (0xFF shl 24) or (lum shl 16) or (lum shl 8) or lum
            }
        }
        val scratch = DepthRefine.Scratch()
        val out = DepthRefine.refineLow(rgb, mw, mh, disp, mw, mh, portraitCrop, scratch)
        val topCenter = out[(mh / 4) * mw + mw / 2]
        val botCenter = out[((3 * mh) / 4) * mw + mw / 2]
        assertTrue(
            "Expected strong separation inside portrait crop despite outlier borders, top=$topCenter bot=$botCenter",
            botCenter - topCenter > 0.55f,
        )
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
