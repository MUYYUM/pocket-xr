package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.80 (a Play review from a vivo X300 Ultra in Russian, 5 Dec 2026: "the font is broken and goes past the frames' edges";
 * Pocket XR's Russian Control Center labels measured wider than their tiles with the bundled Inter, TextFitLocalesTest):
 * a label drawn on a canvas into a box of fixed width. It keeps its size when it fits; otherwise it is drawn smaller, down
 * to [MIN_SCALE] of its size; only if it is still too wide is its end cut with an ellipsis. It never draws past [maxWidth].
 */
object TextFit {
    /** The smallest a label is drawn, as a share of its size: 26 px text no smaller than about 17.7 px. */
    const val MIN_SCALE = 0.68f

    const val ELLIPSIS = "…"

    /** The line to draw and the size to draw it at. */
    data class Fit(val text: String, val size: Float) {
        val cut: Boolean get() = text.endsWith(ELLIPSIS)
    }

    /**
     * [text] fitted into [maxWidth] from [size]. [measure] is the line's width at a size (a Paint's measureText with that
     * text size); widths are taken as growing with size, which is how a font scales.
     */
    fun fit(text: String, size: Float, maxWidth: Float, measure: (String, Float) -> Float): Fit {
        if (text.isEmpty() || maxWidth <= 0f) return Fit(if (maxWidth <= 0f) "" else text, size)
        val full = measure(text, size)
        if (full <= maxWidth) return Fit(text, size)
        val floor = size * MIN_SCALE
        // A font scales in steps (hinting), so the size that should fit is checked and stepped down until it does.
        var s = (size * maxWidth / full).coerceAtLeast(floor)
        while (s > floor && measure(text, s) > maxWidth) s = (s - size * 0.01f).coerceAtLeast(floor)
        if (measure(text, s) <= maxWidth) return Fit(text, s)
        return Fit(ellipsize(text, s, maxWidth, measure), s)
    }

    /** [text] cut at its end, with an ellipsis, to fit [maxWidth] at [size]; just the ellipsis when nothing else fits. */
    fun ellipsize(text: String, size: Float, maxWidth: Float, measure: (String, Float) -> Float): String {
        if (measure(text, size) <= maxWidth) return text
        var lo = 0
        var hi = text.length
        // The longest start of the text that fits with the ellipsis after it.
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (measure(text.take(mid).trimEnd() + ELLIPSIS, size) <= maxWidth) lo = mid else hi = mid - 1
        }
        return text.take(lo).trimEnd() + ELLIPSIS
    }
}
