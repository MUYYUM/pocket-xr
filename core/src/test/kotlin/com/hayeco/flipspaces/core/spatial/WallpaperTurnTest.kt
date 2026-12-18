package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unreleased (Crr66: a cinema panorama with its middle on the room's left wall): the wallpaper turned around you. */
class WallpaperTurnTest {
    private fun seen(turn: Mat4, dir: Vec3): FloatArray = turn.transform(dir, 0f).copyOf(3)

    @Test fun noTurnIsNone() {
        assertNull(Wallpaper.turn(0))
    }

    @Test fun aPositiveTurnBringsWhatWasOnTheRightToTheFront() {
        // The view times the turn: a direction is seen where the turn puts it, and ahead is -z.
        assertArrayEquals(floatArrayOf(0f, 0f, -1f), seen(Wallpaper.turn(90)!!, Vec3(1f, 0f, 0f)), 1e-5f)
        assertArrayEquals(floatArrayOf(0f, 0f, -1f), seen(Wallpaper.turn(-90)!!, Vec3(-1f, 0f, 0f)), 1e-5f)
    }

    @Test fun halfWayRoundBringsWhatWasBehind() {
        assertArrayEquals(floatArrayOf(0f, 0f, -1f), seen(Wallpaper.turn(180)!!, Vec3(0f, 0f, 1f)), 1e-5f)
    }

    @Test fun upStaysUp() {
        assertArrayEquals(floatArrayOf(0f, 1f, 0f), seen(Wallpaper.turn(45)!!, Vec3(0f, 1f, 0f)), 1e-5f)
    }

    @Test fun turnsAreKeptWithinHalfACircle() {
        assertEquals(180, Wallpaper.turnDeg(400))
        assertEquals(-180, Wallpaper.turnDeg(-400))
    }

    @Test fun theLogLineSaysTheTurn() {
        val s = Wallpaper.Settings(Wallpaper.Scene.DUSK, turnDeg = 30)
        assertEquals(true, Wallpaper.line(s).endsWith(", turned 30 degrees"))
        assertEquals(false, Wallpaper.line(s.copy(turnDeg = 0)).contains("turned"))
    }
}
