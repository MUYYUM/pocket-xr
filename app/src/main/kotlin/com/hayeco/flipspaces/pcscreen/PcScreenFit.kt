package com.hayeco.flipspaces.pcscreen

import com.hayeco.flipspaces.core.spatial.PcScreenGeometry

/**
 * PC screens: the largest size of [srcW] x [srcH]'s shape inside [boxW] x [boxH], so a stream is never stretched. The
 * fit itself is [PcScreenGeometry]'s, which the PC screen's pointer mapping uses too.
 */
object PcScreenFit {
    fun fit(boxW: Int, boxH: Int, srcW: Int, srcH: Int): Pair<Int, Int> = PcScreenGeometry.fit(boxW, boxH, srcW, srcH)

    /** The same fit as [fit], as the picture's corners in the box: u0, v0, u1, v1, each 0..1. */
    fun uv(boxW: Int, boxH: Int, srcW: Int, srcH: Int): FloatArray = PcScreenGeometry.uv(boxW, boxH, srcW, srcH)
}
