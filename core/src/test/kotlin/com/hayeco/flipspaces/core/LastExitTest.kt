package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LastExitTest {
    @Test fun aSystemRestartWithoutAReboot() {
        val said = LastExit.compare(LastExit.System(12, 1), LastExit.System(12, 2))
        assertTrue(said, said.startsWith("Android's system restarted without a reboot"))
    }

    @Test fun aRebootWinsOverTheServerCount() {
        val said = LastExit.compare(LastExit.System(12, 3), LastExit.System(13, 1))
        assertTrue(said, said.startsWith("the phone restarted"))
    }

    @Test fun theSameSystem() {
        assertTrue(LastExit.compare(LastExit.System(12, 1), LastExit.System(12, 1)).startsWith("same system"))
    }

    @Test fun anUnreadableServerCountIsSaidSo() {
        assertTrue(LastExit.compare(LastExit.System(12, null), LastExit.System(12, null)).contains("not readable"))
    }

    @Test fun theFirstStart() {
        assertTrue(LastExit.compare(null, LastExit.System(12, 1)).startsWith("first start seen"))
    }

    @Test fun reasonsInWords() {
        assertEquals("crashed (native)", LastExit.reason(5))
        assertEquals("stopped by the user", LastExit.reason(10))
        assertEquals("reason 99", LastExit.reason(99))
    }
}
