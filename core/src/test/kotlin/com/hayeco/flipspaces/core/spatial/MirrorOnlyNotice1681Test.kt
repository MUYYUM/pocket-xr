package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.HostingAssessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.81: the Flip 6 (no DeX) log, where the shell was refused on the mirrored glasses display too. */
class MirrorOnlyNotice1681Test {
    // Word for word from the 1.6.80 log, SM-F741U, 10 Dec 2026.
    private val spaceRefused = """
        Starting: Intent { flg=0x10000000 cmp=com.hayeco.flipspaces/.spatial.SpaceActivity }

        Exception occurred while executing 'start':
        java.lang.SecurityException: Permission Denial: starting Intent { flg=0x10000000 xflg=0x4 cmp=com.hayeco.flipspaces/.spatial.SpaceActivity } from null (pid=10953, uid=2000) with launchDisplayId=6
    """.trimIndent()
    private val entryRefused = """
        Starting: Intent { flg=0x10000000 cmp=com.hayeco.flipspaces/.GlassesEntryActivity }

        Exception occurred while executing 'start':
        java.lang.SecurityException: Permission Denial: starting Intent { flg=0x10000000 xflg=0x5 cmp=com.hayeco.flipspaces/.GlassesEntryActivity } from null (pid=10985, uid=2000) with launchDisplayId=6
    """.trimIndent()

    @Test fun theFlip6ShellRefusalCountsAsMirrorOnly() {
        assertTrue(MirrorOnlyNotice.displayRefused(spaceRefused))
        assertTrue(MirrorOnlyNotice.shellRefused(spaceRefused, entryRefused))
    }

    @Test fun otherShellFailuresDoNot() {
        assertFalse(MirrorOnlyNotice.displayRefused(""))
        assertFalse(MirrorOnlyNotice.displayRefused("Error: Activity class {com.hayeco.flipspaces/.X} does not exist."))
        assertFalse(MirrorOnlyNotice.displayRefused("java.lang.SecurityException: Permission Denial: not allowed to start activity"))
        // The entry started, so the display can host it: not mirror only.
        assertFalse(MirrorOnlyNotice.shellRefused(spaceRefused, "Starting: Intent { cmp=com.hayeco.flipspaces/.GlassesEntryActivity }"))
    }

    @Test fun onlyTheSameDisplayIsSkipped() {
        assertTrue(MirrorOnlyNotice.skip(6, 6, dexInstalled = false))
        assertFalse("a replug gets a new display id", MirrorOnlyNotice.skip(6, 7, dexInstalled = false))
        assertFalse(MirrorOnlyNotice.skip(null, 6, dexInstalled = false))
        assertFalse("turning DeX on keeps the display id", MirrorOnlyNotice.skip(6, 6, dexInstalled = true))
    }

    @Test fun dexPhonesKeepTheTurnOnDexAdvice() {
        assertEquals(HostingAssessor.MIRROR_MESSAGE, MirrorOnlyNotice.message(dexInstalled = true))
        assertTrue(MirrorOnlyNotice.message(dexInstalled = false).contains("only mirrors"))
    }
}
