package com.hayeco.flipspaces.core.pointer

/**
 * 1.6.38 (Mike, 28 Nov 2026: "a helpful visual guide on their trackpad screen just showing what each button does"): the
 * open phone's trackpad dims itself once, the first time it is used with the Space up, and puts a short label over each
 * of its buttons (Back, Lock, Keyboard, Curve, Recentre, Home) saying what it does on the glasses. The Menu shows it again.
 * Not on the cover screen, which has its own buttons and no room.
 *
 * Here: when it shows by itself, and where its labels go, so they never cover a button or each other, and the line from
 * each label to its button crosses no other button or label.
 */
object ButtonGuide {
    /** A box in the trackpad's pixels. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centreX: Float get() = (left + right) / 2f

        fun overlaps(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
        fun grown(by: Float) = Box(left - by, top - by, right + by, bottom + by)
    }

    /** A label's box, and the x of the straight line from it to its button (the label over the button when [above]). */
    data class Placed(val label: Box, val lineX: Float, val above: Boolean)

    /**
     * The guide opens by itself: not [seen] before, on the open phone (not the [cover] screen), with the Space up, and no
     * tour card, dialog, Menu or typing ([busy]) in front.
     */
    fun showsByItself(seen: Boolean, cover: Boolean, spaceUp: Boolean, busy: Boolean): Boolean = !seen && !cover && spaceUp && !busy

    /** A label's width for a button [buttonWidth] wide: a little narrower than a wide bar segment, never under [min]. */
    fun labelWidth(buttonWidth: Float, min: Float, max: Float, gap: Float): Float = (buttonWidth - gap).coerceIn(min, max)

    /**
     * Where each label goes, for [buttons] on a screen [screenWidth] by [screenHeight]. Each label is [preferred] wide
     * (narrower, down to [minWidth], only where nothing else fits) and [heightFor] tall at a width; it sits [gap] over its
     * button, or under it when there is no room over it (above [minTop]), as near its middle as it fits, [margin] from
     * the sides.
     *
     * Each button's line runs straight up (or down) from it where it crosses no other button (between two keys of a row,
     * when another row is in the way), and no label is put across a line that is still to be drawn, so a button under a
     * row keeps a way through for its line. Buttons higher on the screen are placed first.
     */
    fun place(
        buttons: List<Box>,
        preferred: List<Float>,
        minWidth: Float,
        heightFor: (Int, Float) -> Float,
        screenWidth: Float,
        screenHeight: Float,
        minTop: Float,
        gap: Float,
        margin: Float,
    ): List<Placed> {
        require(buttons.size == preferred.size)
        val n = buttons.size
        val half = gap / 2f
        val above = BooleanArray(n) { i -> buttons[i].top - gap - heightFor(i, preferred[i]) >= minTop }
        val lineX = FloatArray(n) { i -> lineX(i, buttons, above[i], screenHeight, gap / 4f) }
        val labels = arrayOfNulls<Box>(n)
        val order = (0 until n).sortedWith(compareBy({ buttons[it].top }, { buttons[it].left }))
        for (i in order) {
            // What a label must keep clear of: every button and label, and every line, drawn (to its label) or to come.
            val lines = (0 until n).filter { it != i }.map { j ->
                val b = buttons[j]
                val l = labels[j]
                val (top, bottom) = when {
                    l == null -> if (above[j]) 0f to b.top else b.bottom to screenHeight
                    above[j] -> l.bottom to b.top
                    else -> b.bottom to l.top
                }
                Box(lineX[j] - half, top, lineX[j] + half, bottom)
            }
            val solid = buttons.map { it.grown(half) } + labels.filterNotNull().map { it.grown(half) }
            val obstacles = solid + lines
            labels[i] = fit(i, buttons[i], above[i], lineX[i], preferred[i], minWidth, heightFor, obstacles, labels.filterNotNull(), screenWidth, screenHeight, minTop, gap, margin)
        }
        return (0 until n).map { i -> Placed(labels[i]!!, lineX[i], above[i]) }
    }

    /** The first box that fits for button [i]: its preferred width at the nearest height, then narrower ones. */
    private fun fit(
        i: Int, b: Box, above: Boolean, x: Float, preferred: Float, minWidth: Float, heightFor: (Int, Float) -> Float,
        obstacles: List<Box>, placedLabels: List<Box>, screenWidth: Float, screenHeight: Float, minTop: Float, gap: Float, margin: Float,
    ): Box {
        val reach = 6f
        val widths = generateSequence(preferred) { (it - 8f).takeIf { w -> w >= minWidth } }.toList().ifEmpty { listOf(preferred) }
        var fallback: Box? = null
        for (w in widths) {
            val h = heightFor(i, w)
            // Heights: next to the button, then just past each thing in the way.
            val edges = if (above) {
                (listOf(b.top - gap) + obstacles.map { it.top }).filter { it <= b.top - gap && it - h >= minTop }.distinct().sortedDescending()
            } else {
                (listOf(b.bottom + gap) + obstacles.map { it.bottom }).filter { it >= b.bottom + gap && it + h <= screenHeight }.distinct().sorted()
            }
            val lo = maxOf(margin, x + reach - w)
            val hi = minOf(screenWidth - margin - w, x - reach)
            if (lo > hi) continue
            val centred = (x - w / 2f).coerceIn(lo, hi)
            val lefts = (listOf(centred) + obstacles.flatMap { listOf(it.right, it.left - w) })
                .filter { it in lo..hi }.distinct().sortedBy { kotlin.math.abs(it - centred) }
            for (edge in edges) {
                val top = if (above) edge - h else edge
                for (left in lefts) {
                    val box = Box(left, top, left + w, top + h)
                    if (obstacles.any { it.overlaps(box) }) continue
                    // Its own line, from the label to the button, crosses no label.
                    val line = if (above) Box(x - 2f, box.bottom, x + 2f, b.top) else Box(x - 2f, b.bottom, x + 2f, box.top)
                    if (placedLabels.any { it.overlaps(line) }) continue
                    return box
                }
            }
            if (fallback == null) fallback = Box(centred, if (above) b.top - gap - h else b.bottom + gap, centred + w, if (above) b.top - gap else b.bottom + gap + h)
        }
        return fallback ?: Box(x - preferred / 2f, b.top - gap - heightFor(i, preferred), x + preferred / 2f, b.top - gap)
    }

    /**
     * The x of button [i]'s line: nearest its middle, within it, where a line straight up from it (down, for a label under
     * it) crosses no other button.
     */
    private fun lineX(i: Int, buttons: List<Box>, above: Boolean, screenHeight: Float, clearance: Float): Float {
        val b = buttons[i]
        val from = b.left + clearance
        val to = b.right - clearance
        val mid = b.centreX
        if (from > to) return mid
        val top = if (above) 0f else b.bottom
        val bottom = if (above) b.top else screenHeight
        val others = buttons.filterIndexed { j, _ -> j != i }
        fun clear(x: Float) = others.none { o -> x > o.left - clearance && x < o.right + clearance && top < o.bottom && o.top < bottom }
        var d = 0f
        while (mid - d >= from || mid + d <= to) {
            if (mid + d <= to && clear(mid + d)) return mid + d
            if (mid - d >= from && clear(mid - d)) return mid - d
            d += 1f
        }
        return mid
    }
}
