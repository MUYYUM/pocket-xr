package com.hayeco.flipspaces.core

import com.hayeco.flipspaces.core.GlassesReady.From
import com.hayeco.flipspaces.core.spatial.PlugInBranch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenOnPlugInTest {
    @Test
    fun onByDefaultSoNothingChanges() {
        assertTrue(OpenOnPlugIn.DEFAULT)
        for (from in From.entries) {
            assertEquals(from.name, AfterExit.readyServiceStarts(false, from), OpenOnPlugIn.readyServiceStarts(on = true, exited = false, from = from))
            assertEquals(from.name, AfterExit.readyServiceStarts(true, from), OpenOnPlugIn.readyServiceStarts(on = true, exited = true, from = from))
        }
        for (branch in PlugInBranch.entries) assertTrue(branch.name, OpenOnPlugIn.checkGoesAhead(on = true, branch = branch))
        assertTrue(OpenOnPlugIn.mainScreenOpens(on = true))
        assertTrue(OpenOnPlugIn.readyServiceKeeps(on = true))
    }

    @Test
    fun offTheReadyServiceNeverStarts() {
        // The Beam Pro tester: boot, an update, the app's start and a phone screen all started it before.
        for (from in From.entries) {
            assertFalse(from.name, OpenOnPlugIn.readyServiceStarts(on = false, exited = false, from = from))
            assertFalse(from.name, OpenOnPlugIn.readyServiceStarts(on = false, exited = true, from = from))
        }
        assertFalse(OpenOnPlugIn.readyServiceKeeps(on = false))
    }

    @Test
    fun offAPlugInOpensNothing() {
        for (branch in OpenOnPlugIn.OPENING) assertFalse(branch.name, OpenOnPlugIn.checkGoesAhead(on = false, branch = branch))
        assertFalse(OpenOnPlugIn.mainScreenOpens(on = false))
    }

    @Test
    fun offTheRestOfTheCheckIsUnchanged() {
        // Closing the Space on unplug, keeping one that is up, and the branches that open nothing go ahead as before.
        for (branch in PlugInBranch.entries - OpenOnPlugIn.OPENING) assertTrue(branch.name, OpenOnPlugIn.checkGoesAhead(on = false, branch = branch))
        assertTrue(PlugInBranch.UNPLUGGED_CLOSE_SPACE !in OpenOnPlugIn.OPENING)
    }

    @Test
    fun offASpaceOpenedByHandThatSlippedGoesBack() {
        for (branch in OpenOnPlugIn.OPENING) assertTrue(branch.name, OpenOnPlugIn.checkGoesAhead(on = false, branch = branch, slippedBack = true))
    }

    @Test
    fun theLinesSayWhy() {
        assertTrue(OpenOnPlugIn.notStartedLine(From.UPDATE).contains("UPDATE"))
        assertTrue(OpenOnPlugIn.notStartedLine(From.UPDATE).contains("is off"))
        assertTrue(OpenOnPlugIn.notOpenedLine(12).contains("display 12"))
        assertTrue(OpenOnPlugIn.chosenLine(false).contains("off"))
    }

    @Test
    fun aSpaceClosedByARePlugComesBack() {
        // Vladyslav's VITURE Pro: display 172 removed at 16:48:18.861, display 175 added at 16:48:20.670.
        val closed = 1_000_000L
        assertTrue(OpenOnPlugIn.replugBack(closed, closed + 1_809))
        assertTrue(OpenOnPlugIn.replugBack(closed, closed + OpenOnPlugIn.REPLUG_BACK_MS))
        assertFalse(OpenOnPlugIn.replugBack(closed, closed + OpenOnPlugIn.REPLUG_BACK_MS + 1))
        assertFalse(OpenOnPlugIn.replugBack(null, closed))
        assertFalse(OpenOnPlugIn.replugBack(closed, closed - 1))
        // With the switch off it goes ahead as a Space that slipped off does.
        for (branch in OpenOnPlugIn.OPENING) {
            assertTrue(branch.name, OpenOnPlugIn.checkGoesAhead(on = false, branch = branch, slippedBack = OpenOnPlugIn.replugBack(closed, closed + 1_809)))
        }
        assertTrue(OpenOnPlugIn.replugLine(175, 1_809).contains("display 175"))
    }
}
