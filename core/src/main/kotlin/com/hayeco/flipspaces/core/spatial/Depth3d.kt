package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText
import java.util.Locale

/**
 * 1.6.15: live 2D to 3D's settings, as steps the Control Center's AI 3D page moves through: how far each eye's view is
 * shifted by the window's depth ([strength]), how long a new depth map takes to fade in ([fadeMs]), how fine the
 * readback is ([longSide]) and how often a new map is asked for ([periodMs]).
 *
 * 1.6.20: a new map no longer replaces the last one in one step: the shader fades from the old map to the new one over
 * [fadeMs], so a few maps a second read as continuous depth, and a scene cut eases over a shorter fade instead of a
 * jump. A map is asked for 6 times a second by default, which leaves the phone's core free to draw.
 *
 * The defaults: 0.018 of the picture's width (about 0.8 degrees either way on a 45 degree window), a 180 ms fade, a
 * 448 pixel long side and one map every 167 ms (6 Hz).
 */
object Depth3d {
    /** Shift at full depth, as a share of the picture's width. Steps of about 0.8 to 1.5 millimetres of disparity. */
    /**
     * The warp's shift at full depth, in texture widths, per strength step.
     * 1.6.52: the top end raised from 0.037 to 0.055 — on the streamed host the depth read weak
     * ("no depth" reports), so the stronger steps are there to choose; the default moved to 6
     * (0.026 % of the width) for the same reason.
     * 2.7.0: recalibrated for noticeably stronger binocular relief across all 12 steps
     * (default level 5 = 3.2 %, user level 7 = 4.4 %, max level 11 = 7.5 %).
     */
    private val STRENGTH = floatArrayOf(0.010f, 0.014f, 0.018f, 0.022f, 0.027f, 0.032f, 0.038f, 0.044f, 0.051f, 0.059f, 0.067f, 0.075f)

    /** How much of the previous map is kept, 0 (none, flickers) to 0.88 (very smooth, lags behind motion). */
    private val SMOOTHING = floatArrayOf(0f, 0.2f, 0.4f, 0.6f, 0.75f, 0.88f)

    /** 1.6.20: the same steps as the time a new map takes to fade in, milliseconds: 0 steps at once. */
    private val FADE_MS = longArrayOf(0L, 60L, 120L, 180L, 240L, 300L)

    /** The readback's and the refined map's long side, pixels: coarser is faster, finer keeps small edges apart. */
    private val LONG_SIDE = intArrayOf(320, 448, 576)

    /**
     * 1.6.35: the model's own input per detail step, alongside [LONG_SIDE] (both sides are multiples of 14, so the map
     * comes back exactly this size). Measured on the test phone with fp32 on the GPU and the fast refine: 196x112 about
     * 19 ms a map (roughly 38 Hz), 224x126 about 27 ms (roughly 31 Hz), 280x154 about 36 ms (roughly 24 Hz); with the
     * readback and the refine that is about 8, 6 and 5 maps a second. Until now the step moved only the readback, so
     * "Fast" ran the same 322x182 model as "Fine".
     *
     * 1.6.40: the steps came down one size — the fp16 exports were tried and cost more than the fp32 ones (their graphs
     * carry a dequantise op per weight, 984 ops against 724), so the fp32 sizes decide: Fast is 196x112 and sustains
     * 30 Hz, Balanced is 224x126 and just about holds 30, Fine is 280x154 and gives the sharpest map at about 24 Hz.
     */
    private val MODEL = arrayOf(196 to 112, 224 to 126, 280 to 154)

    /**
     * One inference every this many ms: 6, 8, 12 Hz — and 1.6.38, 30 and 60 Hz, which the GPU depth path sustains (the
     * worker paces itself below a rate it cannot keep, so a CPU phone simply makes fewer maps than asked).
     */
    private val PERIOD_MS = longArrayOf(167L, 125L, 83L, 33L, 17L)

    const val DEFAULT_ON = true
    // 1.6.47: 5 (0.022 % of the width) instead of 4: the depth read weak on the glasses, and the 0.75 pop-out guard
    // (from 0.6) gives back part of the strength that the asymmetric clamp had taken.
    // 1.6.65: 5 (2.2 % max disparity factor) with 12-step GLSL POM + adaptive convergence + 1.25 contrast.
    const val DEFAULT_STRENGTH = 5
    const val DEFAULT_SMOOTHING = 3

    /** 1.6.42: 280x154 — the detail that does not read as blocks on the glasses (224's map does); about 20 maps a second. */
    const val DEFAULT_DETAIL = 2

    /** 1.6.20: 6 Hz (167 ms), the rate the phone sustains while it also draws; was 8 Hz. 1.6.38: 30 Hz, what the GPU path holds.
     * 1.6.42: the default detail is back at 280x154 — 224's map reads as blocks on the glasses — so the default rate is
     * the 20 Hz the 280 map holds; the 30 Hz steps are there for the Fast (196x112) map. */
    const val DEFAULT_RATE = 3

    fun strength(level: Int): Float = STRENGTH[level.coerceIn(0, STRENGTH.lastIndex)]
    fun smoothing(level: Int): Float = SMOOTHING[level.coerceIn(0, SMOOTHING.lastIndex)]
    fun fadeMs(level: Int): Long = FADE_MS[level.coerceIn(0, FADE_MS.lastIndex)]
    fun longSide(level: Int): Int = LONG_SIDE[level.coerceIn(0, LONG_SIDE.lastIndex)]
    /** 1.6.35: the model's input for a detail step ([MODEL]), the other half of what "Fast" costs. */
    fun modelW(level: Int): Int = MODEL[level.coerceIn(0, MODEL.lastIndex)].first
    fun modelH(level: Int): Int = MODEL[level.coerceIn(0, MODEL.lastIndex)].second
    fun periodMs(level: Int): Long = PERIOD_MS[level.coerceIn(0, PERIOD_MS.lastIndex)]
    /** 1.6.20: rounded, so 167 ms reads as 6 Hz rather than 5. */
    fun rateHz(level: Int): Int = ((1000L + periodMs(level) / 2) / periodMs(level)).toInt()

    fun strengthLevels(): IntRange = STRENGTH.indices
    fun smoothingLevels(): IntRange = SMOOTHING.indices
    fun detailLevels(): IntRange = LONG_SIDE.indices
    fun rateLevels(): IntRange = PERIOD_MS.indices

    fun strengthText(level: Int): String = String.format(Locale.ROOT, "%.1f %%", strength(level) * 100f)

    fun smoothingText(level: Int): String = if (fadeMs(level) <= 0L) {
        UiText.get("spatial_depth_off", "Off")
    } else {
        "${fadeMs(level)} ms"
    }

    fun detailText(level: Int): String = when (level.coerceIn(0, LONG_SIDE.lastIndex)) {
        0 -> UiText.get("spatial_depth_detail_fast", "Fast")
        1 -> UiText.get("spatial_depth_detail_balanced", "Balanced")
        else -> UiText.get("spatial_depth_detail_fine", "Fine")
    }

    fun rateText(level: Int): String = "${rateHz(level)} Hz"
}
