package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bridge test 11: the shell's full screen start for an app on the glasses' own display. */
class PanelDisplaysFullScreenTest {
    private val cmd = PanelDisplays.fullScreenCommand(75, "com.google.android.youtube", ".app.honeycomb.Shell\$HomeActivity")

    @Test
    fun startsOnTheGlassesDisplayFullScreenFromTheFirstFrame() {
        assertEquals("75", cmd[cmd.indexOf("--display") + 1])
        assertEquals("1", cmd[cmd.indexOf("--windowingMode") + 1])
        assertEquals("com.google.android.youtube/.app.honeycomb.Shell\$HomeActivity", cmd.last())
    }

    @Test
    fun reusesTheAppsTaskSoAWindowsAppMovesStillRunning() {
        val flags = cmd[cmd.indexOf("-f") + 1].removePrefix("0x").toInt(16)
        assertTrue(flags and 0x10000000 != 0) // NEW_TASK
        assertFalse(flags and 0x08000000 != 0) // no MULTIPLE_TASK: the window's task is reused, not a second copy
        assertFalse(flags and 0x00008000 != 0) // no CLEAR_TASK: the app is not started again
    }

    @Test
    fun refusesOddNames() {
        assertThrows(IllegalArgumentException::class.java) { PanelDisplays.fullScreenCommand(75, "a;rm", ".B") }
    }
}
