package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5 Dec 2026 (Mike): people's hands in a video on the monitor in front of the glasses moved and pinched the cursor. */
class ScreenHandsTest {
    private val ref = TestHands.hand(cx = 0.5f, cy = 0.8f, size = 0.2f)

    /** A hand at [cx] whose size puts it [metres] away. */
    private fun handAway(metres: Float, cx: Float = 0.5f, t: Long = 0): HandFrame {
        val refM = ScreenHands().distance(ref)
        return TestHands.hand(cx = cx, cy = 0.8f, size = 0.2f * refM / metres, timestampMs = t)
    }

    @Test
    fun theDistanceFollowsTheSize() {
        val s = ScreenHands()
        assertEquals(0.5f, s.distance(handAway(0.5f)), 0.01f)
        assertEquals(2.4f, s.distance(handAway(2.4f)), 0.03f)
    }

    @Test
    fun aHandWithinAnArmIsKept() {
        val s = ScreenHands()
        val near = handAway(0.4f)
        val stretched = handAway(0.55f, cx = 0.3f)
        assertEquals(listOf(near, stretched), s.keep(listOf(near, stretched)))
        assertEquals(0, s.droppedTotal)
    }

    @Test
    fun handsOnAScreenAreDropped() {
        val s = ScreenHands()
        val own = handAway(0.45f, cx = 0.7f)
        val onScreen = handAway(2.0f, cx = 0.3f)
        assertEquals(listOf(own), s.keep(listOf(onScreen, own)))
        assertTrue(s.keep(listOf(handAway(1.5f), handAway(3f, cx = 0.2f))).isEmpty())
        assertEquals(3, s.droppedTotal)
    }

    @Test
    fun aFollowedHandMayStretchALittleFurther() {
        val s = ScreenHands()
        // A new hand at 0.7 m is too far ...
        assertTrue(s.keep(listOf(handAway(0.7f))).isEmpty())
        // ... but the same hand followed out from 0.55 m to 0.7 m stays, up to the followed limit.
        val t = ScreenHands()
        assertEquals(1, t.keep(listOf(handAway(0.55f))).size)
        assertEquals(1, t.keep(listOf(handAway(0.7f, cx = 0.52f))).size)
        assertTrue(t.keep(listOf(handAway(0.9f, cx = 0.53f))).isEmpty())
        // Once lost, it starts again from the nearer limit.
        assertTrue(t.keep(emptyList()).isEmpty())
        assertTrue(t.keep(listOf(handAway(0.7f))).isEmpty())
    }

    @Test
    fun aFarHandElsewhereIsNotTakenForTheFollowedOne() {
        val s = ScreenHands()
        s.keep(listOf(handAway(0.5f, cx = 0.8f)))
        val far = handAway(0.7f, cx = 0.2f)
        val own = handAway(0.5f, cx = 0.8f)
        assertEquals(listOf(own), s.keep(listOf(far, own)))
    }

    @Test
    fun theLogSumsUpEveryTenSeconds() {
        val s = ScreenHands()
        assertNull(s.line(0))
        s.keep(listOf(handAway(0.5f, cx = 0.7f), handAway(2.5f, cx = 0.2f)))
        assertNull(s.line(5_000))
        val line = s.line(10_000)
        assertNotNull(line)
        assertTrue(line, line!!.startsWith("Hand distance by size: kept 1 frames, 0.50 / 0.50 / 0.50 m"))
        assertTrue(line, line.contains("ignored as too far for an arm (beyond 0.60 m, 0.80 m for a followed hand) 1 frames, 2.50"))
        assertTrue(line, line.endsWith("a hand on a screen?"))
        // Nothing seen since: no line.
        assertNull(s.line(20_000))
    }

    /**
     * Mike's 5 Dec 2026 test: a squashed false hand in a crowd shot on the monitor came with world landmarks of a tiny
     * hand, which put it near. Its size is taken as an adult's, so it stays far.
     */
    @Test
    fun aFalseHandThatClaimsToBeTinyIsStillFar() {
        val far = handAway(1.6f)
        // World landmarks of a hand with a 2 cm palm (an adult's is about 8.5).
        val k = 0.02f / far[HandFrame.WRIST].distanceTo(far[HandFrame.INDEX_MCP])
        val tinyWorld = far.landmarks.map { Landmark((it.x - 0.5f) * k, (it.y - 0.8f) * k, 0f) }
        val claimed = far.copy(world = tinyWorld)
        val s = ScreenHands()
        assertTrue("MediaPipe's size puts it near", CameraModel().depthOf(claimed, 0f, Float.MAX_VALUE) < 0.5f)
        assertEquals(1.6f, s.distance(claimed), 0.03f)
        assertTrue(s.keep(listOf(claimed)).isEmpty())
    }

    @Test
    fun handsSeenAreSampledTwiceASecond() {
        val s = ScreenHands()
        s.keep(listOf(handAway(0.5f, t = 0)))
        s.keep(listOf(handAway(0.5f, t = 100)))
        s.keep(listOf(handAway(2.0f, cx = 0.2f, t = 600)))
        val lines = s.sampleLines()
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].startsWith("Hand seen: kept, 0.50 m by an adult's size"))
        assertTrue(lines[1], lines[1].startsWith("Hand seen: ignored, 2.00 m"))
        assertTrue(s.sampleLines().isEmpty())
    }

    @Test
    fun noHandsPassAsTheyAre() {
        assertTrue(ScreenHands().keep(emptyList()).isEmpty())
    }
}
