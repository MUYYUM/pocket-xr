package com.hayeco.flipspaces.core.uvc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReuseShelfTest {
    private class Pic(val w: Int, val h: Int)

    @Test fun aGivenPictureIsTakenAgain() {
        val shelf = ReuseShelf<Pic>()
        assertNull(shelf.take { true })
        val p = Pic(960, 540)
        assertTrue(shelf.give(p))
        assertSame(p, shelf.take { it.w == 960 && it.h == 540 })
        assertEquals(1L, shelf.made)
        assertEquals(1L, shelf.reused)
    }

    @Test fun onlyAFittingPictureIsTaken() {
        val shelf = ReuseShelf<Pic>()
        shelf.give(Pic(640, 480))
        assertNull(shelf.take { it.w == 960 })
        assertEquals(1, shelf.size)
    }

    @Test fun keepsAtMostItsLimitAndNeverTheSameTwice() {
        val shelf = ReuseShelf<Pic>(maxKept = 2)
        val a = Pic(1, 1)
        assertTrue(shelf.give(a))
        assertFalse("the same picture twice", shelf.give(a))
        assertTrue(shelf.give(Pic(1, 1)))
        assertFalse(shelf.give(Pic(1, 1)))
        assertEquals(2, shelf.size)
    }

    @Test fun aPictureOnlyWhenNoFreshOneWaits() {
        assertTrue("none waiting", ReuseShelf.wantsPicture(null))
        assertFalse("one 20 ms old waits", ReuseShelf.wantsPicture(20))
        assertTrue("the waiting one is stale", ReuseShelf.wantsPicture(ReuseShelf.FRESH_MS))
    }

    @Test fun theMailboxSaysWhatItHolds() {
        val box = com.hayeco.flipspaces.core.hands.LatestFrameMailbox<Long>()
        assertFalse(box.holds { true })
        box.offer(100L)
        assertTrue(box.holds { it == 100L })
        assertFalse(box.holds { it == 5L })
        box.take(0)
        assertFalse(box.holds { true })
    }

    @Test fun inSteadyUseTheDecoderMakesOnlyAFew() {
        val shelf = ReuseShelf<Pic>()
        repeat(1000) {
            val p = shelf.take { true } ?: Pic(960, 540)
            shelf.give(p)
        }
        assertEquals(1L, shelf.made)
        assertEquals(999L, shelf.reused)
    }
}
