package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unreleased (a tester): Ctrl+Alt+Left and Right cycle the focus through the windows, left to right by angle ([WindowCycle]). */
class WindowCycleTest {
    private fun window(id: Int, yaw: Float) = SpacePanel(id, "App $id", "com.app$id", "Main", yawDeg = yaw, pitchDeg = 0f)

    private fun next(panels: List<SpacePanel>, focused: Int?, gaze: Float = 0f) = WindowCycle.pick(panels, focused, gaze, +1)
    private fun previous(panels: List<SpacePanel>, focused: Int?, gaze: Float = 0f) = WindowCycle.pick(panels, focused, gaze, -1)

    // Opened in the order 3, 1, 2, but sitting left to right as 1, 2, 3.
    private val row = listOf(window(3, 40f), window(1, -40f), window(2, 0f))

    @Test
    fun rightGoesLeftToRightByAngleNotByOpeningOrder() {
        assertEquals(2, next(row, 1))
        assertEquals(3, next(row, 2))
    }

    @Test
    fun leftGoesRightToLeft() {
        assertEquals(2, previous(row, 3))
        assertEquals(1, previous(row, 2))
    }

    @Test
    fun theEndsWrapRound() {
        assertEquals(1, next(row, 3))
        assertEquals(3, previous(row, 1))
    }

    @Test
    fun aWholeTurnVisitsEveryWindowOnceAndComesBack() {
        val seen = mutableListOf<Int>()
        var at = 1
        repeat(3) { at = next(row, at)!!; seen += at }
        assertEquals(listOf(2, 3, 1), seen)
        repeat(3) { at = previous(row, at)!! }
        assertEquals(1, at)
    }

    @Test
    fun windowsRoundTheBackKeepGoingRoundTheHead() {
        // A Space that goes all the way round: 170 and -170 are 20 degrees apart behind the head.
        val round = listOf(window(1, 0f), window(2, 90f), window(3, 170f), window(4, -170f), window(5, -90f))
        assertEquals(4, next(round, 3))
        assertEquals(3, previous(round, 4))
        val seen = mutableListOf<Int>()
        var at = 1
        repeat(5) { at = next(round, at)!!; seen += at }
        assertEquals(listOf(2, 3, 4, 5, 1), seen)
    }

    @Test
    fun windowsAtTheSameAngleAreEachReached() {
        val stacked = listOf(window(7, 0f), window(5, 0f), window(6, 30f))
        assertEquals(7, next(stacked, 5))
        assertEquals(6, next(stacked, 7))
        assertEquals(5, next(stacked, 6))
        assertEquals(5, previous(stacked, 7))
        assertEquals(6, previous(stacked, 5))
    }

    @Test
    fun withNoFocusTheGazeIsTheStart() {
        // Looking at 10 degrees: the next is the nearest on the right, the previous the nearest on the left.
        assertEquals(3, next(row, null, gaze = 10f))
        assertEquals(2, previous(row, null, gaze = 10f))
        // Looking straight at a window: that window either way.
        assertEquals(2, next(row, null, gaze = 0f))
        assertEquals(2, previous(row, null, gaze = 0f))
        // A focused id no longer open counts as none.
        assertEquals(3, next(row, 99, gaze = 10f))
        // Past the right end, the next wraps to the left end.
        assertEquals(1, next(row, null, gaze = 60f))
    }

    @Test
    fun oneWindowStaysAndNoneIsNull() {
        assertEquals(4, next(listOf(window(4, 25f)), 4))
        assertEquals(4, previous(listOf(window(4, 25f)), 4))
        assertNull(next(emptyList(), null))
        assertNull(WindowCycle.pick(row, 1, 0f, 0))
    }

    @Test
    fun theViewTurnsTheShortWayToTheWindow() {
        assertEquals(40f, WindowCycle.turn(40f, 0f), 1e-4f)
        assertEquals(-50f, WindowCycle.turn(-40f, 10f), 1e-4f)
        // Across the back: 20 degrees, not 340.
        assertEquals(20f, WindowCycle.turn(-170f, 170f), 1e-4f)
    }
}
