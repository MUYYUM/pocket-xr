package com.hayeco.depthcore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.22: the text-flattening pass is skipped when the picture has nothing text-like in it (most video). The mask
 * multiplies it in, so skipping it must leave the map as it was, and a skipped pass must not keep the last picture's
 * flattened buffer in use.
 */
class DepthRefine1622Test {
    private val w = 64
    private val h = 36
    private val mw = 16
    private val mh = 9

    /** A smooth left-to-right ramp: no edges at all, so nothing for the text mask to find. */
    private fun flat(): IntArray = IntArray(w * h) { i ->
        val g = (i % w) * 255 / (w - 1)
        (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }

    /** A one-pixel checkerboard: as much high-frequency energy as a picture can have. */
    private fun text(): IntArray = IntArray(w * h) { i ->
        val g = if ((i % w + i / w) % 2 == 0) 255 else 0
        (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }

    private fun disp(): FloatArray = FloatArray(mw * mh) { 0.5f }

    @Test
    fun aSmoothPictureLeavesNothingForTheMask() {
        val s = DepthRefine.Scratch()
        val out = DepthRefine.refine(flat(), w, h, disp(), mw, mh, s)
        assertTrue("mask max ${s.maskMax}", s.maskMax < 0.02f)
        assertEquals(w * h, out.size)
    }

    @Test
    fun aPictureFullOfTextStillFlattens() {
        val s = DepthRefine.Scratch()
        DepthRefine.refine(text(), w, h, disp(), mw, mh, s)
        assertTrue("mask max ${s.maskMax}", s.maskMax > 0.5f)
    }

    @Test
    fun aSkippedPassKeepsNothingOfTheLastPicturesFlattenedBuffer() {
        // The checkerboard fills the scratch's flattened buffer; the smooth picture after it must not see it.
        val scratch = DepthRefine.Scratch()
        DepthRefine.refine(text(), w, h, disp(), mw, mh, scratch)
        val after = DepthRefine.refine(flat(), w, h, disp(), mw, mh, scratch).copyOf()
        val fresh = DepthRefine.refine(flat(), w, h, disp(), mw, mh).copyOf()
        for (i in fresh.indices) assertEquals("pixel $i", fresh[i], after[i], 1e-6f)
    }
}
