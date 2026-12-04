package com.hayeco.flipspaces.core

import com.hayeco.flipspaces.core.UpdateAccess.Access
import com.hayeco.flipspaces.core.UpdateAccess.Way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.38 (Mike: "every time i update, it makes me re-enable notifications ... please check" the others too). */
class UpdateAccessTest {
    private val all = setOf(Access.NOTIFICATION_ACCESS, Access.POINTER, Access.OVERLAY, Access.USB_DEFAULT)

    @Test fun anUpdateThatTakesAccessIsSeen() {
        val now = setOf(Access.POINTER, Access.OVERLAY)
        assertEquals(setOf(Access.NOTIFICATION_ACCESS, Access.USB_DEFAULT), UpdateAccess.lost(all, now, versionChanged = true))
    }

    @Test fun theUsersOwnChangeIsKept() {
        // No update in between: they turned it off themselves, and nothing is put back.
        assertTrue(UpdateAccess.lost(all, setOf(Access.OVERLAY), versionChanged = false).isEmpty())
    }

    @Test fun neverPutsBackWhatWasNotGiven() {
        assertTrue(UpdateAccess.lost(setOf(Access.OVERLAY), emptySet(), versionChanged = true) == setOf(Access.OVERLAY))
        assertTrue(UpdateAccess.lost(emptySet(), emptySet(), versionChanged = true).isEmpty())
    }

    @Test fun howEachComesBack() {
        // Mike's choice: one tap on Play for what Google Play asks users to turn on themselves, silent elsewhere.
        assertEquals(Way.ONE_TAP, UpdateAccess.way(Access.NOTIFICATION_ACCESS, playBuild = true))
        assertEquals(Way.ONE_TAP, UpdateAccess.way(Access.POINTER, playBuild = true))
        assertEquals(Way.SILENT, UpdateAccess.way(Access.NOTIFICATION_ACCESS, playBuild = false))
        assertEquals(Way.SILENT, UpdateAccess.way(Access.OVERLAY, playBuild = true))
        assertEquals(Way.LOG_ONLY, UpdateAccess.way(Access.USB_DEFAULT, playBuild = false))
    }

    @Test fun aPutBackNotYetLandedIsTriedAgain() {
        val kept = UpdateAccess.keep(setOf(Access.OVERLAY), setOf(Access.NOTIFICATION_ACCESS))
        assertEquals(setOf(Access.OVERLAY, Access.NOTIFICATION_ACCESS), kept)
    }

    @Test fun savedAndReadBack() {
        assertEquals(all, UpdateAccess.decode(UpdateAccess.encode(all)))
        assertTrue(UpdateAccess.decode(null).isEmpty())
        assertEquals(setOf(Access.OVERLAY), UpdateAccess.decode("overlay,gone-in-a-later-version"))
    }

    @Test fun theLogSaysWhat() {
        val line = UpdateAccess.line("1.6.37", "1.6.38", all, setOf(Access.POINTER), setOf(Access.NOTIFICATION_ACCESS))
        assertTrue(line, line.contains("lost Notification access"))
        assertTrue(UpdateAccess.line("1.6.37", "1.6.38", all, all, emptySet()).contains("all kept"))
    }
}
