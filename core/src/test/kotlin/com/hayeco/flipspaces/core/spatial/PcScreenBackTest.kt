package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC screens: a window closed by Back closes its panel, with no App closed card (a tester's S23 Ultra, 7 Dec 2026). */
class PcScreenBackTest {
    @Test
    fun aWindowGoneSoonAfterBackClosesItsPanel() {
        assertTrue(PcScreenBack.closesPanel(10_000L, 13_000L))
        assertTrue(PcScreenBack.closesPanel(10_000L, 10_000L + PcScreenBack.WINDOW_MS))
    }

    @Test
    fun aWindowGoneWithoutBackKeepsTheCard() {
        assertFalse(PcScreenBack.closesPanel(null, 13_000L))
        // A Back long before (it disconnected a stream): a later crash or close still says so.
        assertFalse(PcScreenBack.closesPanel(10_000L, 10_001L + PcScreenBack.WINDOW_MS))
        assertFalse(PcScreenBack.closesPanel(10_000L, 9_000L))
    }
}
