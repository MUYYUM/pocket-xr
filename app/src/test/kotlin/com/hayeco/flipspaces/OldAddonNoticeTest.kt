package com.hayeco.flipspaces

import com.hayeco.flipspaces.platform.OldAddonNotice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (Crr66): when the Play build offers to remove the old add-on app. */
class OldAddonNoticeTest {
    @Test fun asksOnPlayWithTheOldAddonInstalled() {
        assertTrue(OldAddonNotice.shouldAsk(builtIn = true, addonInstalled = true, declined = false, shownThisRun = false))
    }

    @Test fun neverOutsidePlay() {
        // GitHub and debug builds use the add-on app, so it is never "old" there.
        assertFalse(OldAddonNotice.shouldAsk(builtIn = false, addonInstalled = true, declined = false, shownThisRun = false))
    }

    @Test fun notWithoutTheAddon() {
        assertFalse(OldAddonNotice.shouldAsk(builtIn = true, addonInstalled = false, declined = false, shownThisRun = false))
    }

    @Test fun notAfterNotNowOrTwiceInOneRun() {
        assertFalse(OldAddonNotice.shouldAsk(builtIn = true, addonInstalled = true, declined = true, shownThisRun = false))
        assertFalse(OldAddonNotice.shouldAsk(builtIn = true, addonInstalled = true, declined = false, shownThisRun = true))
    }
}
