package com.hayeco.flipspaces.core

import com.hayeco.flipspaces.core.GlassesReady.From
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class AfterExitTest {
    @Test
    fun aProcessAndroidStartsAgainAfterExitStaysQuiet() {
        // Crr66's S20: the pointer service kept the process; Android may also start it again on its own.
        assertFalse(AfterExit.readyServiceStarts(exited = true, from = From.APP_START))
        assertFalse(AfterExit.cursorWindow(exited = true))
    }

    @Test
    fun pocketXrOpenedEndsTheExit() {
        assertTrue(AfterExit.clearedBy(From.PHONE_SCREEN))
        assertTrue(AfterExit.readyServiceStarts(exited = true, from = From.PHONE_SCREEN))
    }

    @Test
    fun anUpdateKeepsTheExit() {
        // Crr66 (Discussion #24): exited, then a Play auto-update brought back "Pocket XR is ready".
        assertFalse(AfterExit.clearedBy(From.UPDATE))
        assertFalse(AfterExit.readyServiceStarts(exited = true, from = From.UPDATE))
    }

    @Test
    fun withoutExitEverythingAsBefore() {
        for (from in From.entries) assertTrue(AfterExit.readyServiceStarts(exited = false, from = from))
        assertTrue(AfterExit.cursorWindow(exited = false))
    }
}
