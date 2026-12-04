package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * handjitter11 (4 December 2026): the second hand search's frames that found no second hand stay out of the hand
 * recognizers ([PalmSearch.feedsHands]), so their resized hand is no bad frame that blocks a press.
 */
class PalmSearchFeedTest {
    @Test
    fun onlySearchFramesWithOneHandAreLeftOut() {
        val s = PalmSearch()
        assertTrue(s.feedsHands(PalmSearch.Use.ONE, 1))
        assertFalse(s.feedsHands(PalmSearch.Use.TWO, 1))
        assertFalse(s.feedsHands(PalmSearch.Use.TWO, 0))
        assertTrue(s.feedsHands(PalmSearch.Use.TWO, 2))
        s.result(PalmSearch.Use.TWO, 2)
        // Following both: TWO is the only landmarker, so all its frames count, one hand or none.
        assertTrue(s.feedsHands(PalmSearch.Use.TWO, 1))
        assertTrue(s.feedsHands(PalmSearch.Use.TWO, 0))
    }

    /** A pinch held still, with every fourth frame's hand 43 % bigger (the search model's), as in Mike's log. */
    private fun pinch(filtered: Boolean): List<PointerSignal> {
        val r = HandGestureRecognizer(1920, 1080, AirBox(0f, 0f, 1f, 1f))
        val search = PalmSearch()
        val ext = listOf(true, false, false, false)
        val signals = mutableListOf<PointerSignal>()
        var t = 0L
        fun step(gap: Float) {
            val use = search.next()
            val size = if (use == PalmSearch.Use.TWO) 0.2f * 1.43f else 0.2f
            val hand = TestHands.hand(0.5f, 0.6f, size = size, extended = ext, thumbGap = gap, timestampMs = t)
            if (!filtered || search.feedsHands(use, 1)) signals += r.update(hand, t).signals
            search.result(use, 1)
            t += 33
        }
        repeat(10) { step(0.7f) }
        repeat(15) { step(0.05f) }
        return signals
    }

    @Test
    fun aPinchPressesWithTheSearchFramesLeftOut() {
        assertTrue(pinch(filtered = true).any { it is PointerSignal.Down })
    }

    @Test
    fun theSearchFramesAloneBlockedThePress() {
        // The cause, kept as a record: fed every search frame, the same pinch never presses.
        assertFalse(pinch(filtered = false).any { it is PointerSignal.Down })
    }
}
