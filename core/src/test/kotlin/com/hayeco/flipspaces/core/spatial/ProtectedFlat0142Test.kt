package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.42 (Mike's Aura in 3D: Netflix full screen across 3840x1080, a different half in each eye). */
class ProtectedFlat0142Test {
    private val twoD = listOf(Triple(1920, 1080, 120f))
    private val threeD = listOf(Triple(3840, 1080, 60f))

    @Test
    fun inThreeDXrealGlassesSwitchTo2dFirst() {
        val shown = ViewModeChoice.plan(GlassesView.SBS_3D, threeD)
        assertTrue(shown.eyesApart)
        assertEquals(ProtectedFlat.Step.SWITCH_TO_2D_FIRST, ProtectedFlat.onOpen(shown.draws == StereoMode.SIDE_BY_SIDE, switchable = true))
        // Glasses only their own menu switches: it opens as before, split, and says so.
        assertEquals(ProtectedFlat.Step.OPEN_SPLIT, ProtectedFlat.onOpen(true, switchable = false))
        // 2D already: at once, as before.
        val flat = ViewModeChoice.plan(GlassesView.FLAT_2D, twoD)
        assertEquals(ProtectedFlat.Step.OPEN_NOW, ProtectedFlat.onOpen(flat.draws == StereoMode.SIDE_BY_SIDE, switchable = true))
    }

    @Test
    fun theViewIs2dWhileHeldAndTheStoredOneAfter() {
        assertEquals(GlassesView.FLAT_2D, ProtectedFlat.view(GlassesView.SBS_3D, holding = true))
        assertEquals(GlassesView.SBS_3D, ProtectedFlat.view(GlassesView.SBS_3D, holding = false))
    }

    @Test
    fun itOpensOnceTheGlassesShow2dOrAfterTheWait() {
        // Still the 3D display: the 2D view draws the same picture in both halves, which the app cannot.
        val waiting = ViewModeChoice.plan(GlassesView.FLAT_2D, threeD)
        assertFalse(ProtectedFlat.flatShown(waiting))
        assertNull(ProtectedFlat.openNow(ProtectedFlat.flatShown(waiting), 3_000))
        // The display came back at 1920x1080.
        val flat = ViewModeChoice.plan(GlassesView.FLAT_2D, twoD)
        assertTrue(ProtectedFlat.flatShown(flat))
        assertNotNull(ProtectedFlat.openNow(true, 1_500))
        // Never switched: it opens anyway after the wait.
        assertNotNull(ProtectedFlat.openNow(false, ProtectedFlat.WAIT_MS))
    }
}
