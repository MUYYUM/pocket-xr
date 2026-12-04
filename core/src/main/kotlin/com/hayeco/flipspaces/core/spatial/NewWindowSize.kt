package com.hayeco.flipspaces.core.spatial

import java.util.Locale
import kotlin.math.roundToInt

/**
 * 1.6.61 (MrPopkorn, issue 12: "a setting for the default size and distance of new app windows, saved, so I don't have
 * to resize every new window"): the size and distance new windows open at, from two sliders in the trackpad's Menu
 * beside the new windows' curve. Size is a share of the built-in 40 by 22.5 degrees ([PanelLimits.DEFAULT_WIDTH_DEG]),
 * [MIN_PERCENT] to [MAX_PERCENT]; distance is [MIN_DISTANCE_M] to [MAX_DISTANCE_M]. A window keeps the angles it opened
 * at, so a bigger size looks bigger at any distance. Windows already open, presets and saved layouts are not changed.
 */
object NewWindowSize {
    const val DEFAULT_PERCENT = 100
    const val MIN_PERCENT = 50
    const val MAX_PERCENT = 200
    const val MIN_DISTANCE_M = 0.5f
    const val MAX_DISTANCE_M = 5f
    const val DEFAULT_DISTANCE_M = PanelLimits.DEFAULT_DISTANCE

    fun percent(p: Int): Int = p.coerceIn(MIN_PERCENT, MAX_PERCENT)

    fun distance(m: Float): Float = if (m.isFinite()) m.coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M) else DEFAULT_DISTANCE_M

    fun widthDeg(percent: Int): Float = PanelLimits.DEFAULT_WIDTH_DEG * percent(percent) / 100f

    fun heightDeg(percent: Int): Float = PanelLimits.DEFAULT_HEIGHT_DEG * percent(percent) / 100f

    /** The size slider's place, 0 to 100, for [percent]; and back, in steps of 5 %. */
    fun sizeSlider(percent: Int): Int = ((percent(percent) - MIN_PERCENT) * 100f / (MAX_PERCENT - MIN_PERCENT)).roundToInt()

    fun sizeFromSlider(pos: Int): Int {
        val raw = MIN_PERCENT + pos.coerceIn(0, 100) * (MAX_PERCENT - MIN_PERCENT) / 100f
        return percent((raw / 5f).roundToInt() * 5)
    }

    /** The distance slider's place, 0 to 100, for [m]; and back, in steps of 0.1 m. */
    fun distanceSlider(m: Float): Int = ((distance(m) - MIN_DISTANCE_M) * 100f / (MAX_DISTANCE_M - MIN_DISTANCE_M)).roundToInt()

    fun distanceFromSlider(pos: Int): Float {
        val raw = MIN_DISTANCE_M + pos.coerceIn(0, 100) * (MAX_DISTANCE_M - MIN_DISTANCE_M) / 100f
        return distance((raw * 10f).roundToInt() / 10f)
    }

    /** "1.4" for the slider's label. */
    fun distanceText(m: Float): String = String.format(Locale.ROOT, "%.1f", distance(m))
}
