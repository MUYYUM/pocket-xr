package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.64 (Josh, 4 Dec 2026, Galaxy S23+ with an XREAL Aura). Times are from his log, in ms since 14:15:00.
 */
class StereoNotShownJosh0164Test {
    @Test
    fun noDisplayAfterThe3dAskWithTheLinkOpenGivesUpAfterEightSeconds() {
        val w = StereoNotShown()
        // 14:15:33.268 10274 = 1 sent; 33.428 display 6 (1920x1080) removed for the 3D re-plug.
        w.sent(33_268)
        assertEquals(StereoNotShown.Verdict.NONE, w.displayGone(33_428))
        // The link stayed open (43.29 it still read back "state 1") and nothing came on the glasses until he pulled the
        // cable at 53.425. Now 2D goes back at 41.428, while the link can still carry it.
        assertEquals(StereoNotShown.Verdict.NONE, w.tick(41_000, linkOpen = true))
        assertEquals(StereoNotShown.Verdict.GIVE_UP, w.tick(41_428, linkOpen = true))
        assertFalse(w.watching)
        // A retry of the same ask sent after that starts a new watch, which the app does not send once it gave up.
        w.sent(43_290)
        assertTrue(w.watching)
    }

    @Test
    fun withTheLinkClosedItWaitsForTheNextDisplay() {
        val w = StereoNotShown()
        w.sent(33_268)
        w.displayGone(33_428)
        // No link, so 2D cannot be sent back: nothing is decided until a display comes.
        assertEquals(StereoNotShown.Verdict.NONE, w.tick(50_000, linkOpen = false))
        assertTrue(w.watching)
    }

    @Test
    fun aPulledCableAndA3dFlashCountAsDropsAndTheThirdGivesUp() {
        val w = StereoNotShown()
        // When the link is not up to carry 2D back (or the cable is pulled before the 8 s), the drops decide.
        // 14:15:33.268 sent, 33.428 gone; he pulled the cable at 53.425 (the link closed with it).
        w.sent(33_268)
        w.displayGone(33_428)
        // 53.715 display 7 at 3840x1080, removed 54.119; 59.258 display 8 back at 1920x1080.
        assertEquals(StereoNotShown.Verdict.NONE, w.displayUp(53_715, sbs = true))
        assertEquals(StereoNotShown.Verdict.NONE, w.displayGone(54_119))
        assertEquals(StereoNotShown.Verdict.DROPPED, w.displayUp(59_258, sbs = false))
        // 14:16:19.489 asked again, then the same: 28.356 3D for 0.4 s, 33.144 2D.
        w.sent(79_500)
        w.displayGone(82_471)
        w.displayUp(88_356, sbs = true)
        w.displayGone(88_756)
        assertEquals(StereoNotShown.Verdict.DROPPED, w.displayUp(93_144, sbs = false))
        // 14:16:33.186 asked again: 38.722 cable, 39.131 3D, 39.339 gone, 44.332 2D: the third drop gives up.
        w.sent(93_190)
        w.displayGone(96_168)
        w.displayUp(99_131, sbs = true)
        w.displayGone(99_339)
        assertEquals(StereoNotShown.Verdict.GIVE_UP, w.displayUp(104_332, sbs = false))
    }

    @Test
    fun aKept3dDisplayEndsTheWatchAndClearsTheDrops() {
        val w = StereoNotShown()
        w.sent(0)
        w.displayGone(200)
        assertEquals(StereoNotShown.Verdict.DROPPED, w.displayUp(5_000, sbs = false))
        assertEquals(1, w.drops)
        // Mike's Aura on the Flip 7: the 3D display about 2.2 s after the 2D one went, and it stays.
        w.sent(10_000)
        w.displayGone(10_200)
        w.displayUp(12_400, sbs = true)
        assertEquals(StereoNotShown.Verdict.NONE, w.tick(15_000, linkOpen = true))
        assertEquals(StereoNotShown.Verdict.KEPT, w.tick(15_400, linkOpen = true))
        assertEquals(0, w.drops)
        assertFalse(w.watching)
        // A later 2D display (the user's own 2D, a re-plug) is not a drop: nothing is watched.
        assertEquals(StereoNotShown.Verdict.NONE, w.displayUp(60_000, sbs = false))
    }

    @Test
    fun a3dDisplayThatGoesAfterThreeSecondsWasKept() {
        val w = StereoNotShown()
        w.sent(0)
        w.displayGone(200)
        w.displayUp(2_400, sbs = true)
        assertEquals(StereoNotShown.Verdict.KEPT, w.displayGone(6_000))
    }

    @Test
    fun theUsersOwn3dPressStartsOver() {
        val w = StereoNotShown()
        repeat(2) {
            w.sent(it * 10_000L)
            w.displayGone(it * 10_000L + 100)
            w.displayUp(it * 10_000L + 5_000, sbs = false)
        }
        assertEquals(2, w.drops)
        w.userAsked()
        assertEquals(0, w.drops)
        assertFalse(w.watching)
        // Nothing sent: displays are not watched.
        assertEquals(StereoNotShown.Verdict.NONE, w.displayUp(30_000, sbs = false))
        assertEquals(StereoNotShown.Verdict.NONE, w.tick(60_000, linkOpen = true))
    }
}
