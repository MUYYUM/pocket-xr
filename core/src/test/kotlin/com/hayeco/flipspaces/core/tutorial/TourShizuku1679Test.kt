package com.hayeco.flipspaces.core.tutorial

import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.tutorial.Tour.ShizukuHelp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.79: the tour's Shizuku row shows the pairing steps, and Shizuku as root is not Ready (issue #273). */
class TourShizuku1679Test {
    @Test
    fun `root blocks windows below Android 14 only, and only when Shizuku said it is root`() {
        assertTrue(Tour.shizukuRootBlocks(uid = 0, sdk = 33))
        assertTrue(Tour.shizukuRootBlocks(uid = 0, sdk = 29))
        assertFalse(Tour.shizukuRootBlocks(uid = 0, sdk = 34))
        assertFalse(Tour.shizukuRootBlocks(uid = 2000, sdk = 33))
        assertFalse(Tour.shizukuRootBlocks(uid = null, sdk = 33))
    }

    @Test
    fun `Shizuku as root is not ticked, stays on the last step, and sends the user back to Shizuku`() {
        assertFalse(Tour.shizukuReady(ShizukuStatus.READY, root = true))
        assertTrue(Tour.shizukuReady(ShizukuStatus.READY, root = false))
        assertEquals(listOf(Tour.Remaining.SHIZUKU), Tour.remaining(true, ShizukuStatus.READY, spaceUp = true, shizukuRoot = true))
        assertTrue(Tour.remaining(true, ShizukuStatus.READY, spaceUp = true, shizukuRoot = false).isEmpty())
        assertEquals(Tour.ShizukuAction.OPEN, Tour.shizukuAction(ShizukuStatus.READY, root = true))
        assertEquals(Tour.ShizukuAction.NONE, Tour.shizukuAction(ShizukuStatus.READY, root = false))
    }

    @Test
    fun `the row shows the steps it needs in each state`() {
        val pairing = listOf(ShizukuHelp.DEVELOPER_OPTIONS, ShizukuHelp.WIRELESS_DEBUGGING, ShizukuHelp.PAIR)
        assertEquals(listOf(ShizukuHelp.INSTALL) + pairing + ShizukuHelp.START, Tour.shizukuHelp(ShizukuStatus.NOT_INSTALLED))
        assertEquals(pairing + ShizukuHelp.START + ShizukuHelp.AFTER_REBOOT, Tour.shizukuHelp(ShizukuStatus.NOT_RUNNING))
        assertTrue(Tour.shizukuHelp(ShizukuStatus.NO_PERMISSION).isEmpty())
        // Ready keeps only the reminder that a restart stops it.
        assertEquals(listOf(ShizukuHelp.AFTER_REBOOT), Tour.shizukuHelp(ShizukuStatus.READY))
        assertEquals(pairing + ShizukuHelp.START_WIRELESS, Tour.shizukuHelp(ShizukuStatus.READY, root = true))
    }

    @Test
    fun `the home screen's numbers come off so the tour can number its own list`() {
        assertEquals("Turn on Developer options.", Tour.unnumbered("2. Turn on Developer options."))
        assertEquals("在 Shizuku 中轻触“启动”。", Tour.unnumbered("5. 在 Shizuku 中轻触“启动”。"))
        assertEquals("No number here.", Tour.unnumbered("No number here."))
        assertEquals("Tap Build number 7 times.", Tour.unnumbered("Tap Build number 7 times."))
    }
}
