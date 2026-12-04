package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertTrue
import com.hayeco.flipspaces.core.Look
import org.junit.Test
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Crr66 (VITURE Luma XR, 1 Dec 2026: in 3D the cursor over the launcher floats well in front of its buttons,
 * while over a window it sits in the window's plane). Since 1.6.34 the launcher opens farther than 1 m so it fits the
 * glasses' view ([XrLauncher.openDistanceM]; 1.57 m on the Luma in Crr66's log), but the cursor was still put on a
 * sphere of [SpaceLauncher.DISTANCE_M], 1 m, so each eye saw it with the disparity of 1 m over a panel at 1.57 m.
 * The launcher is flat, so the cursor now goes where the ray meets the launcher's own plane.
 */
class CursorOnLauncherTest {
    private val ipdM = 0.063f
    private val eyes = listOf(Vec3(-ipdM / 2f, 0f, 0f), Vec3(ipdM / 2f, 0f, 0f))

    private fun opened(wDeg: Float, hDeg: Float) = XrLauncher().apply {
        fitViewWidthDeg = wDeg
        fitViewHeightDeg = hDeg
        open(10f, 4f, 0L)
    }

    /** The angle between [a] and [b], degrees, in doubles (a float acos near 1 cannot show less than about 0.02 degrees). */
    private fun degBetween(a: Vec3, b: Vec3): Double {
        val (ax, ay, az) = Triple(a.x.toDouble(), a.y.toDouble(), a.z.toDouble())
        val (bx, by, bz) = Triple(b.x.toDouble(), b.y.toDouble(), b.z.toDouble())
        val cx = ay * bz - az * by
        val cy = az * bx - ax * bz
        val cz = ax * by - ay * bx
        return Math.toDegrees(atan2(sqrt(cx * cx + cy * cy + cz * cz), ax * bx + ay * by + az * bz))
    }

    /** Each eye's angle between the cursor and the point it sits on: zero when both eyes see it on that point. */
    private fun worstEyeDeg(cursor: Vec3, target: Vec3): Double = eyes.maxOf { degBetween(cursor - it, target - it) }

    private fun check(name: String, wDeg: Float, hDeg: Float) {
        val l = opened(wDeg, hDeg)
        val s = l.scale(10_000)
        val lift = Look.DEPTH_CONTROLS + 0.004f
        val flat = CursorDepth.launcherFlat(l.placement, lift)
        // The panel's corners, its centre and every item on the home tray, at the hovered icons' lift.
        val points = listOf(0f to 0f, LauncherGrid.PANEL_W to 0f, 0f to LauncherGrid.PANEL_H, LauncherGrid.PANEL_W / 2f to LauncherGrid.PANEL_H / 2f) +
            l.placed().map { it.rect.cx to it.rect.cy }
        for ((x, y) in points) {
            val target = l.placement.toWorld(x, y, s) * (1f - lift)
            for (origin in listOf(Vec3.ZERO, Vec3(0.25f, -0.3f, -0.3f))) {
                val ray = Ray(origin, (target - origin).normalized())
                val p = CursorDepth.point(ray, null, SpaceLauncher.DISTANCE_M, SpaceLauncher.DISTANCE_M, emptyList(), ReticleAnim.DEFAULT_DISTANCE_M, flat)
                val old = CursorDepth.point(ray, null, SpaceLauncher.DISTANCE_M, SpaceLauncher.DISTANCE_M, emptyList(), ReticleAnim.DEFAULT_DISTANCE_M)
                if (x == LauncherGrid.PANEL_W / 2f && origin == Vec3.ZERO) println(
                    "%s, launcher at %.2f m: the cursor %.3f m from the eyes (1.6.57 %.3f m), off the button in either eye by %.3f degrees (1.6.57 %.3f)".format(
                        Locale.ROOT, name, l.placement.distanceM, p.length, old.length, worstEyeDeg(p, target), worstEyeDeg(old, target),
                    ),
                )
                // On the point it aims at, in each eye, and never behind the launcher.
                assertTrue("$name ($x, $y) from $origin: ${worstEyeDeg(p, target)} degrees", worstEyeDeg(p, target) < 0.02)
                assertTrue("$name ($x, $y): in front", p.length < target.length && target.length - p.length < 0.02f)
            }
        }
    }

    @Test fun onTheLumasLauncherTheCursorSitsOnTheButton() = check("Luma 44.2 x 25.8", 44.2f, 25.8f)

    @Test fun onTheAurasLauncherTheCursorSitsOnTheButton() = check("Aura 54.5 x 32.3", 54.5f, 32.3f)

    @Test fun atOneMetreTooTheFlatPanelsCornersAreMet() = check("wide view, 1 m", 90f, 60f)
}
