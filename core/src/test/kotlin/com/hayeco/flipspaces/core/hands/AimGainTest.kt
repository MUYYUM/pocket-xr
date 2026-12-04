package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.spatial.DEG
import com.hayeco.flipspaces.core.spatial.Vec3
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

class AimGainTest {
    private fun dir(yawDeg: Float, pitchDeg: Float): Vec3 {
        val y = yawDeg * DEG
        val p = pitchDeg * DEG
        return Vec3(sin(y) * cos(p), sin(p), -cos(y) * cos(p))
    }

    private fun pitchOf(v: Vec3) = asin(v.y.coerceIn(-1f, 1f)) / DEG

    @Test
    fun straightAheadStaysPut() {
        val g = AimGain(0.75f, 0.85f)
        val v = g.apply(dir(0f, 0f), 0f)
        assertEquals(0f, AimGain.yawOf(v), 1e-4f)
        assertEquals(0f, pitchOf(v), 1e-4f)
    }

    /** 10 cm of hand at 0.45 m: 12.5 degrees from the camera, about 9.4 on the cursor now. */
    @Test
    fun aHandMoveTurnsTheCursorLess() {
        val g = AimGain(0.75f, 0.85f)
        g.apply(dir(0f, 0f), 0f)
        assertEquals(12.5f * 0.75f, AimGain.yawOf(g.apply(dir(12.5f, 0f), 0f)), 1e-3f)
        assertEquals(-10f * 0.85f, pitchOf(g.apply(dir(0f, -10f), 0f)), 1e-3f)
    }

    @Test
    fun aStillHandsJitterShrinksByTheGain() {
        val g = AimGain(0.75f, 0.85f)
        val a = AimGain.yawOf(g.apply(dir(5f, 3f), 0f))
        val b = AimGain.yawOf(g.apply(dir(5.3f, 3f), 0f))
        assertEquals(0.3f * 0.75f, b - a, 1e-3f)
    }

    /**
     * Mike, 3 December 2026: "moving my head causes the cursor to move in a weird way". A hand held still in the room while
     * the head turns 20 degrees: the cursor does not move. A gain in the head frame would have moved it 5 degrees.
     */
    @Test
    fun turningTheHeadInsideTheDeadZoneLeavesTheCursorWhereTheHandPoints() {
        val g = AimGain(0.75f, 0.85f)
        val hand = dir(8f, 0f)
        val before = AimGain.yawOf(g.apply(hand, 0f))
        for (head in 1..20) assertEquals(before, AimGain.yawOf(g.apply(hand, head.toFloat())), 1e-3f)
    }

    @Test
    fun turningPastTheDeadZoneBringsTheBodyAlong() {
        val g = AimGain(0.75f, 0.85f)
        g.apply(dir(0f, 0f), 0f)
        g.apply(dir(60f, 0f), 60f)
        assertEquals(35f, g.bodyYawDeg!!, 1e-3f)
        // Pointing where the head looks gives the cursor there, less the gain on the 25 degrees from the body.
        assertEquals(35f + 25f * 0.75f, AimGain.yawOf(g.apply(dir(60f, 0f), 60f)), 1e-3f)
    }

    /** 3 December 2026: Mike's launcher presses landed beside the button; a press now maps like the drawn cursor. */
    @Test
    fun aPressMapsToWhereTheCursorIsDrawnAndLeavesTheBody() {
        val g = AimGain(0.75f, 0.85f)
        val hand = dir(12.7f, 3.9f)
        val cursor = g.apply(hand, 2f)
        val body = g.bodyYawDeg
        val press = g.map(hand)
        assertEquals(AimGain.yawOf(cursor), AimGain.yawOf(press), 1e-4f)
        assertEquals(pitchOf(cursor), pitchOf(press), 1e-4f)
        assertEquals(body, g.bodyYawDeg)
        assertEquals(hand, AimGain(0.75f, 0.85f).map(hand))
    }

    @Test
    fun theBodyWrapsAroundBehind() {
        assertEquals(-175f + 0f, AimGain.follow(170f, -150f, 25f), 1e-3f)
        assertEquals(170f, AimGain.follow(170f, -170f, 25f), 1e-3f)
    }

    @Test
    fun itStaysAUnitVectorAndOneIsUnchanged() {
        val g = AimGain(0.75f, 0.85f)
        assertEquals(1f, g.apply(dir(-30f, 20f), 0f).length, 1e-5f)
        val w = dir(-30f, 20f)
        assertEquals(w, AimGain(1f, 1f).apply(w, 0f))
    }

    /**
     * handjitter4's head test (3 December 2026): with a still hand the ray moved 1.78 degrees a degree of head turn. Scaled,
     * a 10 degree head turn and the ray's 17.8 degree move cancel in the room.
     */
    @Test
    fun theRayScaleKeepsAStillHandStillWhileTheHeadTurns() {
        val headTurn = 10f
        val ray = AimGain.scaleRay(dir(-headTurn * 1.78f, 0f))
        assertEquals(0f, headTurn + AimGain.yawOf(ray), 0.05f)
        assertEquals(-5f * AimGain.RAY_SCALE, pitchOf(AimGain.scaleRay(dir(0f, -5f))), 1e-3f)
        assertEquals(1f, AimGain.scaleRay(dir(20f, -10f)).length, 1e-5f)
    }
}
