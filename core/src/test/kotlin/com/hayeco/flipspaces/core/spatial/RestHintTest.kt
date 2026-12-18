package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.RestHint.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RestHintTest {
    private var s = RestHint.State()

    private fun at(ms: Long, tracking: Boolean = true, learns: Boolean = true, known: Boolean = false, still: Boolean = false): Line {
        s = RestHint.next(s, ms, tracking, learns, known, still)
        return s.line
    }

    @Test fun showsAfterTheWaitAndGoesAfterTwentySeconds() {
        assertEquals(Line.NONE, at(0))
        assertEquals(Line.NONE, at(RestHint.WAIT_MS - 1))
        assertEquals(Line.HINT, at(RestHint.WAIT_MS))
        assertEquals(Line.HINT, at(RestHint.WAIT_MS + RestHint.SHOW_MS - 1))
        assertEquals(Line.NONE, at(RestHint.WAIT_MS + RestHint.SHOW_MS))
    }

    @Test fun comesBackAtMostOnce() {
        at(0); at(RestHint.WAIT_MS)
        val gone = RestHint.WAIT_MS + RestHint.SHOW_MS
        at(gone)
        assertEquals(Line.NONE, at(gone + RestHint.AGAIN_MS - 1))
        assertEquals(Line.HINT, at(gone + RestHint.AGAIN_MS))
        val goneAgain = gone + RestHint.AGAIN_MS + RestHint.SHOW_MS
        assertEquals(Line.NONE, at(goneAgain))
        assertEquals(Line.NONE, at(goneAgain + RestHint.AGAIN_MS * 10))
        assertEquals(RestHint.MAX_SHOWS, s.shows)
    }

    @Test fun neverShownWhenABiasIsAlreadySaved() {
        assertEquals(Line.NONE, at(0, known = true))
        assertEquals(Line.NONE, at(RestHint.WAIT_MS * 10, known = true))
        assertTrue(s.done)
    }

    @Test fun learnedWhileShownSaysCalibratedOncePickedUp() {
        at(0); assertEquals(Line.HINT, at(RestHint.WAIT_MS))
        // Laid on a table: learned, the hint goes at once and "Calibrated" waits while they lie still.
        assertEquals(Line.CALIBRATED, at(10_000, known = true, still = true))
        assertEquals(Line.CALIBRATED, at(60_000, known = true, still = true))
        assertEquals(Line.CALIBRATED, at(61_000, known = true))
        assertEquals(Line.CALIBRATED, at(61_000 + RestHint.CALIBRATED_MS - 1, known = true))
        assertEquals(Line.NONE, at(61_000 + RestHint.CALIBRATED_MS, known = true))
        // Done for the session, whatever the fusion says later (a reset forgets the bias).
        assertEquals(Line.NONE, at(1_000_000, known = false))
    }

    @Test fun learnedBeforeTheHintSaysNothing() {
        at(0)
        assertEquals(Line.NONE, at(2_000, known = true))
        assertEquals(Line.NONE, at(RestHint.WAIT_MS * 10))
    }

    @Test fun onlyWhileTrackingOnASourceThatLearnsIt() {
        assertEquals(Line.NONE, at(0, learns = false))
        assertEquals(Line.NONE, at(RestHint.WAIT_MS * 2, learns = false))
        assertEquals(Line.NONE, at(RestHint.WAIT_MS * 3, tracking = false))
        // The wait starts when tracking does.
        val start = RestHint.WAIT_MS * 4
        assertEquals(Line.NONE, at(start))
        assertEquals(Line.HINT, at(start + RestHint.WAIT_MS))
        // Tracking lost: gone, and it counts as shown.
        assertEquals(Line.NONE, at(start + RestHint.WAIT_MS + 1_000, tracking = false))
        assertEquals(1, s.shows)
    }
}
