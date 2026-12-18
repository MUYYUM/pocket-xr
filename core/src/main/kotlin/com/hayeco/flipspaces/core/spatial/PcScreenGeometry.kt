package com.hayeco.flipspaces.core.spatial

/**
 * PC screens: where the stream's picture sits on its panel, and where the pointer on the panel lands in that picture.
 *
 * The Space draws the decoded picture over the panel's whole display, at the stream's own shape with black bars
 * ([fit], [uv]). The PC screen's window used to map the pointer over its own SurfaceView instead, which is the same only
 * while the window covers the whole display at the same moment. A window smaller than its display (a freeform window, a
 * system inset) or laid out late after the stream changed shape put the PC's cursor somewhere else than the Space's
 * pointer: in a window half the display's width, the PC's cursor reaches the desktop's right edge while the Space's
 * pointer is only half way across the picture, and the pointer then goes on out of the window. That is what a tester
 * saw on an S23 Ultra with a Mac (7 Dec 2026), not yet confirmed by a log. [onPicture] maps the pointer's place on the
 * display with the very fit the Space draws with.
 */
object PcScreenGeometry {
    /** The largest size of [srcW] x [srcH]'s shape inside [boxW] x [boxH], so a stream is never stretched. */
    fun fit(boxW: Int, boxH: Int, srcW: Int, srcH: Int): Pair<Int, Int> {
        if (boxW <= 0 || boxH <= 0 || srcW <= 0 || srcH <= 0) return boxW.coerceAtLeast(0) to boxH.coerceAtLeast(0)
        return if (boxW.toLong() * srcH > boxH.toLong() * srcW) {
            ((boxH.toLong() * srcW / srcH).toInt()) to boxH
        } else {
            boxW to ((boxW.toLong() * srcH / srcW).toInt())
        }
    }

    /** The same fit as [fit], as the picture's corners in the box: u0, v0, u1, v1, each 0..1. */
    fun uv(boxW: Int, boxH: Int, srcW: Int, srcH: Int): FloatArray {
        if (boxW <= 0 || boxH <= 0) return floatArrayOf(0f, 0f, 1f, 1f)
        val (w, h) = fit(boxW, boxH, srcW, srcH)
        val du = (1f - w.toFloat() / boxW) / 2f
        val dv = (1f - h.toFloat() / boxH) / 2f
        return floatArrayOf(du, dv, 1f - du, 1f - dv)
    }

    /** A pointer's place in the picture ([x], [y]) and the picture's size, as an absolute mouse position takes them. */
    data class PicturePoint(val x: Int, val y: Int, val width: Int, val height: Int)

    /**
     * The pointer at [x], [y] on a display of [displayW] x [displayH] pixels, in the picture of a [streamW] x [streamH]
     * stream drawn on it with [fit], centred: clamped to the picture's edges, so a pointer on the bars is at the nearest
     * edge. Null when a size is unknown.
     */
    fun onPicture(x: Float, y: Float, displayW: Int, displayH: Int, streamW: Int, streamH: Int): PicturePoint? {
        if (displayW <= 0 || displayH <= 0 || streamW <= 0 || streamH <= 0) return null
        val (w, h) = fit(displayW, displayH, streamW, streamH)
        if (w <= 0 || h <= 0) return null
        val left = (displayW - w) / 2f
        val top = (displayH - h) / 2f
        val px = (x - left).toInt().coerceIn(0, w - 1)
        val py = (y - top).toInt().coerceIn(0, h - 1)
        return PicturePoint(px, py, w, h)
    }
}
