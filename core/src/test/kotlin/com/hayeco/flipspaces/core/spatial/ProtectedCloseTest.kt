package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.pointer.HomeEvent
import com.hayeco.flipspaces.core.pointer.PadSignal
import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedCloseTest {
    private val netflix = "com.netflix.mediaclient"

    @Test fun homeClickClosesTheProtectedApp() {
        assertTrue(ProtectedClose.closes(PadSignal.Home(HomeEvent.CLICK), netflix))
    }

    @Test fun homeClickWithNoProtectedAppIsLeftAlone() {
        assertFalse(ProtectedClose.closes(PadSignal.Home(HomeEvent.CLICK), null))
    }

    @Test fun theRestOfHomeDoesNotClose() {
        // The long press recentres; press and release drop a held window.
        for (e in listOf(HomeEvent.PRESS, HomeEvent.RELEASE, HomeEvent.LONG_PRESS)) {
            assertFalse(e.name, ProtectedClose.closes(PadSignal.Home(e), netflix))
        }
    }

    @Test fun backAndTheDockStillGoToTheApp() {
        assertFalse(ProtectedClose.closes(PointerSignal.Back, netflix))
        assertFalse(ProtectedClose.closes(PointerSignal.ShowDock, netflix))
    }
}
