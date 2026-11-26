package com.hayeco.flipspaces

import com.hayeco.depthcore.DepthRefine
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.6.20: the refine reuses its buffers; that must not change a map, nor carry the last picture into the next one. */
class DepthRefine1620Test {
    private val w = 96
    private val h = 54
    private val mw = 24
    private val mh = 14

    private fun rgb(shift: Int): IntArray = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val edge = if ((x + y + shift) % 23 < 2) 255 else 40
        (0xFF shl 24) or (edge shl 16) or (((x * 2 + shift) % 256) shl 8) or ((y * 4) % 256)
    }

    private fun disp(tilt: Float): FloatArray = FloatArray(mw * mh) { i ->
        val x = (i % mw).toFloat() / (mw - 1)
        val y = (i / mw).toFloat() / (mh - 1)
        x * tilt + (1f - tilt) * y
    }

    @Test
    fun aReusedScratchGivesTheSameMapAsAFreshOne() {
        val src = rgb(0)
        val d = disp(0.6f)
        val fresh = DepthRefine.refine(src, w, h, d, mw, mh).copyOf()
        val reused = DepthRefine.refine(src, w, h, d, mw, mh, DepthRefine.Scratch()).copyOf()
        assertEquals(fresh.size, reused.size)
        for (i in fresh.indices) assertEquals("pixel $i", fresh[i], reused[i], 1e-6f)
    }

    @Test
    fun theNextPictureThroughTheSameScratchKeepsNothingOfTheLast() {
        val scratch = DepthRefine.Scratch()
        DepthRefine.refine(rgb(0), w, h, disp(0.6f), mw, mh, scratch)
        // 1.6.28: the 2 %/98 % points are eased from map to map, so a different picture starts them over (PanelDepth does
        // the same for a new window or a cut).
        scratch.resetBounds()
        val second = DepthRefine.refine(rgb(7), w, h, disp(0.2f), mw, mh, scratch).copyOf()
        val fresh = DepthRefine.refine(rgb(7), w, h, disp(0.2f), mw, mh).copyOf()
        for (i in fresh.indices) assertEquals("pixel $i", fresh[i], second[i], 1e-6f)
    }

    /** 1.6.28: a still picture keeps one pair of contrast points, so its depth (and parallax) does not pump. */
    @Test
    fun aStillPictureKeepsOnePairOfContrastPoints() {
        val scratch = DepthRefine.Scratch()
        val first = DepthRefine.refine(rgb(0), w, h, disp(0.6f), mw, mh, scratch).copyOf()
        val again = DepthRefine.refine(rgb(0), w, h, disp(0.6f), mw, mh, scratch).copyOf()
        for (i in first.indices) assertEquals("pixel $i", first[i], again[i], 1e-6f)
    }

    @Test
    fun theEightBitMapIsOneByteAPixel() {
        val d = DepthRefine.refine(rgb(3), w, h, disp(0.5f), mw, mh)
        assertEquals(w * h, DepthRefine.toLuma8(d).size)
    }
}
