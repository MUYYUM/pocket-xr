package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.Look
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 1.6.64 (Mike did not like the look of the resize handle, two straight bars in an L since 0.5.20, and picked option A, the
 * "corner arc", from three mockups): the handle is one arc of light round the window's own rounded corner, a small gap
 * outside it, drawn on the window's surface (so on its curve when curved, and on Immersive's movie screen).
 *
 * - Pointer on the window: thin and dim.
 * - Pointer near the corner ([nearness]): brighter, a little thicker and further out, with short tails along both edges.
 * - Pointer on the handle: the accent, longer tails, a soft glow.
 * - Dragging: the lighter held blue and more glow.
 *
 * Every size is a share of the window's control height ([WindowControls.Layout.heightM]), which follows the window's
 * distance, so the arc is about the same size in the glasses near and far. On the see-through glasses black shows
 * nothing, so the arc and its glow are light only. Where it catches the pointer is unchanged ([PanelHitTester]): the arc
 * and its tails lie inside that catch area ([inCatch] in the tests).
 *
 * Geometry in metres along the window's surface, x right and y up from the centre of the circle that rounds the body's
 * bottom right corner (radius [WindowControls.cornerRadiusM]): the arc runs from straight right (0) to straight down,
 * then the tails run [Shape.tailM] up the right edge and left along the bottom edge.
 */
object CornerArc {
    /** The gap between the window's edge and the arc's middle line, shares of the control height. */
    const val OFF_SHARE = 0.28f
    const val NEAR_OFF_SHARE = 0.04f
    const val HELD_OFF_SHARE = 0.02f

    /** Half the stroke's width: at rest, near, and added on the handle and while dragging. */
    const val REST_HALF_SHARE = 0.034f
    const val NEAR_HALF_SHARE = 0.049f
    const val HOT_HALF_SHARE = 0.023f
    const val HELD_HALF_SHARE = 0.011f

    /** The tails along both edges: near, on the handle, dragging (none at rest). */
    const val NEAR_TAIL_SHARE = 0.10f
    const val HOT_TAIL_SHARE = 0.28f
    const val HELD_TAIL_SHARE = 0.08f

    /** The glow's fall-off distance and its strength on the handle and while dragging. */
    const val GLOW_SHARE = 0.085f
    const val HOT_GLOW = 0.22f
    const val HELD_GLOW = 0.30f

    /** The stroke's opacity at rest and near; on the handle it is whole. */
    const val REST_ALPHA = 0.55f
    const val NEAR_ALPHA = 0.92f

    /** The pointer counts as near within [NEAR_FULL_DEG] of the corner, fading to not near at [NEAR_DEG]. */
    const val NEAR_FULL_DEG = 2f
    const val NEAR_DEG = 7f

    /** The arc as drawn in one state. [argb] is opaque; [alpha] is the stroke's opacity before the window's fade. */
    data class Shape(
        val radiusM: Float,
        val halfWidthM: Float,
        val tailM: Float,
        val glowM: Float,
        val glow: Float,
        val alpha: Float,
        val argb: Int,
    )

    /**
     * The window's rectangle the arc is drawn on ([u0]..[u1] across, [v0]..[v1] down, as [PanelCurve.rect]), its size
     * along the surface, and the corner circle's centre from the rectangle's middle ([cxM] right, [cyM] up), metres.
     */
    data class Patch(
        val u0: Float, val v0: Float, val u1: Float, val v1: Float,
        val widthM: Float, val heightM: Float,
        val cxM: Float, val cyM: Float,
    )

    /** The arc for [near], [hot] (on the handle) and [held] (dragging), each eased 0..1 ([Ease]). */
    fun shape(p: SpacePanel, near: Float, hot: Float, held: Float): Shape {
        val c = WindowControls.layout(p).heightM
        val n = near.coerceIn(0f, 1f)
        val h = hot.coerceIn(0f, 1f)
        val g = held.coerceIn(0f, 1f)
        val off = c * (OFF_SHARE + NEAR_OFF_SHARE * n + HELD_OFF_SHARE * g)
        val half = c * (lerp(REST_HALF_SHARE, NEAR_HALF_SHARE, n) + HOT_HALF_SHARE * h + HELD_HALF_SHARE * g)
        val tail = c * (NEAR_TAIL_SHARE * n + HOT_TAIL_SHARE * h + HELD_TAIL_SHARE * g)
        val colour = Look.mix(Look.mix(Look.INK or OPAQUE, Look.ACCENT, h), Look.HELD, g) or OPAQUE
        val alpha = lerp(lerp(REST_ALPHA, NEAR_ALPHA, n), 1f, h)
        return Shape(
            radiusM = WindowControls.cornerRadiusM(p) + off,
            halfWidthM = half,
            tailM = tail,
            glowM = c * GLOW_SHARE,
            glow = HOT_GLOW * h + HELD_GLOW * g,
            alpha = alpha,
            argb = colour,
        )
    }

    /** The corner circle's centre from the window's centre, metres along the surface (x right, y up). */
    private fun centre(p: SpacePanel): Pair<Float, Float> {
        val r = WindowControls.cornerRadiusM(p)
        return (PanelCurve.arcWidthM(p) / 2f - r) to -(p.heightM / 2f - r)
    }

    /** The rectangle that holds [s] with its stroke and three glow lengths round it. */
    fun patch(p: SpacePanel, s: Shape): Patch {
        val w = PanelCurve.arcWidthM(p).coerceAtLeast(1e-4f)
        val hM = p.heightM.coerceAtLeast(1e-4f)
        val (cx, cy) = centre(p)
        val m = s.halfWidthM + 3f * s.glowM
        val x0 = cx - s.tailM - m
        val x1 = cx + s.radiusM + m
        val y0 = cy - s.radiusM - m
        val y1 = cy + s.tailM + m
        return Patch(
            u0 = 0.5f + x0 / w, v0 = 0.5f - y1 / hM, u1 = 0.5f + x1 / w, v1 = 0.5f - y0 / hM,
            widthM = x1 - x0, heightM = y1 - y0,
            cxM = cx - (x0 + x1) / 2f, cyM = cy - (y0 + y1) / 2f,
        )
    }

    /**
     * A point on [s]'s middle line as body fractions (u across, v down, as [PanelHit]): [t] 0 is the end of the bottom
     * tail, 1 the end of the right one, the arc between.
     */
    fun pathPoint(p: SpacePanel, s: Shape, t: Float): Pair<Float, Float> {
        val (cx, cy) = centre(p)
        val arc = s.radiusM * HALF_PI
        val total = 2f * s.tailM + arc
        val at = t.coerceIn(0f, 1f) * total
        val (x, y) = when {
            at < s.tailM -> (cx - (s.tailM - at)) to (cy - s.radiusM)
            at <= s.tailM + arc -> {
                // From straight down (-90 degrees) round to straight right (0).
                val a = -HALF_PI + (at - s.tailM) / s.radiusM
                (cx + s.radiusM * cos(a)) to (cy + s.radiusM * sin(a))
            }
            else -> (cx + s.radiusM) to (cy + (at - s.tailM - arc))
        }
        return (0.5f + x / PanelCurve.arcWidthM(p)) to (0.5f - y / p.heightM)
    }

    /** The catch area's margin round the arc at its largest, degrees seen from the window's distance. */
    const val CATCH_MARGIN_DEG = 0.3f

    /**
     * How far the handle must catch the pointer, metres along the surface: [Reach.outM] past the body's right and bottom
     * edges, [Reach.alongM] along them in from the corner. The arc at its largest (dragging) with its stroke, plus
     * [CATCH_MARGIN_DEG]. [PanelHitTester] catches at least this far, more where its own reach is larger.
     */
    data class Reach(val outM: Float, val alongM: Float)

    fun reach(p: SpacePanel): Reach {
        val s = shape(p, 1f, 1f, 1f)
        val m = s.halfWidthM + CATCH_MARGIN_DEG / RAD_TO_DEG * p.distanceM
        val r0 = WindowControls.cornerRadiusM(p)
        return Reach(outM = s.radiusM - r0 + m, alongM = r0 + s.tailM + m)
    }

    /**
     * How near the pointer at body fractions [u], [v] ([PanelHit.u], [PanelHit.v]) is to the bottom right corner: 1
     * within [NEAR_FULL_DEG], easing to 0 at [NEAR_DEG], by its distance along the surface seen from the window's distance.
     */
    fun nearness(p: SpacePanel, u: Float, v: Float): Float {
        val dx = (u - 1f) * PanelCurve.arcWidthM(p)
        val dy = (v - 1f) * p.heightM
        val deg = hypot(dx, dy) / p.distanceM.coerceAtLeast(1e-3f) * RAD_TO_DEG
        val k = ((deg - NEAR_FULL_DEG) / (NEAR_DEG - NEAR_FULL_DEG)).coerceIn(0f, 1f)
        return 1f - k * k * (3f - 2f * k)
    }

    /**
     * The handle's four eased states, stepped by the frame clock: shown (a pointer on the window, or a resize), near,
     * on the handle, dragging. Each moves toward its target at [Look.HOVER_MS] in and [Look.EXIT_MS] out, as the window's
     * other controls do, and is read through [Look.EASE_ENTER]; near follows its target's own value, so it brightens
     * smoothly as the pointer comes closer.
     */
    class Ease(private val inMs: Long = Look.HOVER_MS, private val outMs: Long = Look.EXIT_MS) {
        private val raw = FloatArray(4)
        private var lastMs = Long.MIN_VALUE

        fun update(shown: Boolean, near: Float, hot: Boolean, held: Boolean, nowMs: Long) {
            val dt = if (lastMs == Long.MIN_VALUE) 0L else (nowMs - lastMs).coerceIn(0L, 250L)
            lastMs = nowMs
            val targets = floatArrayOf(
                if (shown) 1f else 0f,
                // On the handle or dragging is always near; with no pointer on the window, near holds while it fades.
                if (hot || held) 1f else if (shown) near.coerceIn(0f, 1f) else raw[1],
                if (hot || held) 1f else 0f,
                if (held) 1f else 0f,
            )
            for (i in raw.indices) {
                val t = targets[i]
                raw[i] = if (t > raw[i]) minOf(t, raw[i] + dt.toFloat() / inMs) else maxOf(t, raw[i] - dt.toFloat() / outMs)
            }
        }

        val shown: Float get() = Look.EASE_ENTER.at(raw[0])
        val near: Float get() = Look.EASE_ENTER.at(raw[1])
        val hot: Float get() = Look.EASE_ENTER.at(raw[2])
        val held: Float get() = Look.EASE_ENTER.at(raw[3])
    }

    private const val OPAQUE = 0xFF000000.toInt()
    private const val HALF_PI = 1.5707964f
    private const val RAD_TO_DEG = 57.29578f

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
