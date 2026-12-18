package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (a tester with a Dell mouse): the wheel's click, or Ctrl+Alt+A, holds every window or lets go of them. */
class MouseAdjustAllTest {
    private val left = SpacePanel(1, "Mail", "a", "A", yawDeg = 25f, pitchDeg = 0f, distanceM = 1.4f, widthDeg = 36f, heightDeg = 22f)
    private val right = SpacePanel(2, "Web", "b", "B", yawDeg = -15f, pitchDeg = 5f, distanceM = 1.6f, widthDeg = 40f, heightDeg = 24f)
    private val layout = SpaceLayout(listOf(left, right))
    private val pixels = { _: Int -> Pair(1280, 720) }

    @Test
    fun theWheelsClickHoldsEveryWindowThenLetsGoWhereTheyAre() {
        val p = SpatialPointer(ViewFrustum(1920, 1080, 70f))
        val held = p.handle(PointerSignal.ToggleAllWindows, Quat.IDENTITY, layout, pixels)
        assertTrue(p.allWindowsHeld)
        assertTrue(held.any { it is SpaceAction.Notice })
        val let = p.handle(PointerSignal.ToggleAllWindows, Quat.IDENTITY, layout, pixels)
        assertFalse(p.allWindowsHeld)
        // Let go where they are (one saved layout), not put back, and nothing clicked in an app.
        val saved = let.filterIsInstance<SpaceAction.Layout>().single()
        assertTrue(saved.commit)
        for ((a, b) in layout.panels.zip(saved.layout.panels)) {
            assertEquals(a.yawDeg, b.yawDeg, 1e-4f)
            assertEquals(a.pitchDeg, b.pitchDeg, 1e-4f)
            assertEquals(a.distanceM, b.distanceM, 1e-4f)
            assertEquals(a.widthDeg, b.widthDeg, 1e-4f)
        }
        assertTrue(let.none { it is SpaceAction.Touch })
    }

    @Test
    fun itAlsoLetsGoOfAHoldFromTheMenu() {
        val p = SpatialPointer(ViewFrustum(1920, 1080, 70f))
        p.arrange(ArrangeKind.ADJUST_ALL, layout, null)
        assertTrue(p.allWindowsHeld)
        p.handle(PointerSignal.ToggleAllWindows, Quat.IDENTITY, layout, pixels)
        assertFalse(p.allWindowsHeld)
    }

    @Test
    fun withNoWindowItSaysSoAndHoldsNothing() {
        val p = SpatialPointer(ViewFrustum(1920, 1080, 70f))
        val out = p.handle(PointerSignal.ToggleAllWindows, Quat.IDENTITY, SpaceLayout(emptyList()), pixels)
        assertFalse(p.allWindowsHeld)
        assertTrue(out.any { it is SpaceAction.Notice })
    }
}
