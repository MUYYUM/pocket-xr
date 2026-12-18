package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.pointer.HandSide
import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 12 December 2026: finger touch (point, push to touch, drag, pull back), Mike's ask after Android XR on the Aura's puck. */
class PokeTouchTest {
    private fun pointing(t: Long, size: Float = 0.2f, cx: Float = 0.5f) =
        TestHands.hand(cx = cx, size = size, extended = listOf(true, false, false, false), thumbGap = 0.8f, timestampMs = t)

    private fun inner(s: PointerSignal) = (s as? PointerSignal.ForHand)?.signal ?: s

    @Test
    fun pointingPoseIsTheIndexAloneWithTheThumbClear() {
        assertTrue(PointingPose.isPointing(TestHands.pointing()))
        assertFalse(PointingPose.isPointing(TestHands.openPalm()))
        assertFalse(PointingPose.isPointing(TestHands.fist()))
        // The index straight but the thumb on it is a pinch, never a touch.
        assertFalse(PointingPose.isPointing(TestHands.pinching()))
    }

    @Test
    fun aStraightFingerStaysStraightSeenEndOn() {
        // The index pointing away from the camera: its joints bunch up in the picture but stay on one line.
        val h = TestHands.pointing()
        val p = h.landmarks.toMutableList()
        val mcp = p[HandFrame.INDEX_MCP]
        for (i in 1..3) p[HandFrame.INDEX_MCP + i] = Landmark(mcp.x, mcp.y - 0.01f * i)
        assertTrue(PointingPose.isPointing(h.copy(landmarks = p)))
    }

    @Test
    fun aStillHandNeverPresses() {
        val d = PokeDetector()
        for (i in 0..60) assertNull(d.update(0.2f + if (i % 2 == 0) 0.002f else -0.002f, i * 33L))
        assertFalse(d.pressed)
    }

    @Test
    fun aPushPressesAndAPullBackLetsGo() {
        val d = PokeDetector()
        var t = 0L
        repeat(15) { d.update(0.2f, t); t += 33 }
        var press: PokeDetector.Event? = null
        // 10 % bigger over about 200 ms: the hand 4 cm nearer at 45 cm.
        for (i in 1..6) {
            d.update(0.2f * (1f + 0.1f * i / 6f), t).let { if (it != null) press = it }
            t += 33
        }
        repeat(8) { d.update(0.22f, t).let { if (it != null) press = press ?: it }; t += 33 }
        assertTrue(press is PokeDetector.Event.Press)
        assertTrue(d.pressed)
        var release: PokeDetector.Event? = null
        repeat(10) { d.update(0.2f, t).let { if (it != null) release = it }; t += 33 }
        assertTrue(release is PokeDetector.Event.Release)
        assertFalse(d.pressed)
    }

    @Test
    fun aSlowDriftNearerIsNotAPush() {
        val d = PokeDetector()
        // 10 % nearer over 3 s: never 7 % within the half second the push is measured over.
        for (i in 0..90) assertNull(d.update(0.2f * (1f + 0.1f * i / 90f), i * 33L))
    }

    @Test
    fun pointPushDragAndPullBackInTheRecognizer() {
        val r = HandsRecognizer(HandGestureRecognizer(1920, 1080, AirBox()))
        r.fingerTouch = true
        val out = mutableListOf<PointerSignal>()
        var t = 0L
        repeat(15) { out += r.update(listOf(pointing(t)), t).signals; t += 33 }
        assertTrue("hovering moves the dot", out.any { it is PointerSignal.MoveTo })
        assertFalse(out.any { it is PointerSignal.Down })
        for (i in 1..6) { out += r.update(listOf(pointing(t, 0.2f * (1f + 0.1f * i / 6f))), t).signals; t += 33 }
        repeat(4) { out += r.update(listOf(pointing(t, 0.22f)), t).signals; t += 33 }
        assertEquals(1, out.count { it is PointerSignal.Down })
        assertTrue(r.pinched)
        out.clear()
        // A sideways move while pressed is a drag (a scroll in an app).
        for (i in 1..8) { out += r.update(listOf(pointing(t, 0.22f, 0.5f + 0.02f * i)), t).signals; t += 33 }
        assertTrue("a drag moves the touch", out.any { it is PointerSignal.MoveTo })
        assertFalse(out.any { it is PointerSignal.Up })
        out.clear()
        repeat(8) { out += r.update(listOf(pointing(t, 0.2f, 0.66f)), t).signals; t += 33 }
        assertEquals(1, out.count { it is PointerSignal.Up })
        assertFalse(r.pinched)
    }

    @Test
    fun offByDefaultAPushDoesNothing() {
        val r = HandsRecognizer(HandGestureRecognizer(1920, 1080, AirBox()))
        val out = mutableListOf<PointerSignal>()
        var t = 0L
        repeat(15) { out += r.update(listOf(pointing(t)), t).signals; t += 33 }
        for (i in 1..10) { out += r.update(listOf(pointing(t, 0.2f * (1f + 0.1f * i / 6f))), t).signals; t += 33 }
        assertFalse(out.any { it is PointerSignal.Down })
    }

    @Test
    fun twoHandsEachTouchWithTheirOwnRay() {
        val r = HandsRecognizer(HandGestureRecognizer(1920, 1080, AirBox()), second = HandGestureRecognizer(1920, 1080, AirBox()))
        r.fingerTouch = true
        val out = mutableListOf<PointerSignal>()
        var t = 0L
        fun right(size: Float) = pointing(t, size, 0.7f).copy(rightHand = false, score = 0.9f)
        repeat(15) { out += r.update(listOf(right(0.2f)), t).signals; t += 33 }
        for (i in 1..6) { out += r.update(listOf(right(0.2f * (1f + 0.1f * i / 6f))), t).signals; t += 33 }
        repeat(4) { out += r.update(listOf(right(0.22f)), t).signals; t += 33 }
        val down = out.filterIsInstance<PointerSignal.ForHand>().single { it.signal is PointerSignal.Down }
        assertEquals(HandSide.RIGHT, down.hand)
    }

    @Test
    fun touchTakingOverFromAHeldPinchEndsIt() {
        val r = HandsRecognizer(HandGestureRecognizer(1920, 1080, AirBox()))
        r.fingerTouch = true
        val out = mutableListOf<PointerSignal>()
        var t = 0L
        // An open hand, then a pinch held.
        repeat(20) { out += r.update(listOf(TestHands.openPalm(t = t)), t).signals; t += 33 }
        repeat(20) { out += r.update(listOf(TestHands.pinching(t = t)), t).signals; t += 33 }
        val pinchedBefore = r.primary.pinched
        out.clear()
        repeat(10) { out += r.update(listOf(pointing(t)), t).signals; t += 33 }
        // The pinch ends one way or the other: its fingers opening (an Up) before touch takes over, or a Cancel as it does.
        if (pinchedBefore) assertTrue(out.map(::inner).any { it == PointerSignal.Cancel || it is PointerSignal.Up })
        assertFalse(out.map(::inner).any { it is PointerSignal.Down })
        assertTrue(r.poke(null).active)
        assertFalse(r.primary.pinched)
    }
}
