package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.ProtectedBack.Route
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.6.63 (Matas, Pixel 10 Pro, 1.6.59): a Back sent on to Chrome came back to the Space 778 times. */
class ProtectedBackTest {
    @Test fun withNoAppOverTheSpaceBackIsTheSpaces() {
        assertEquals(Route.SPACE, ProtectedBack.route(null, reachedSpaceWindow = true))
        assertEquals(Route.SPACE, ProtectedBack.route(null, reachedSpaceWindow = false))
    }

    @Test fun aBackThatReachedTheSpaceIsNotSentOnToTheApp() {
        // 14:05:35: Chrome noted over the Space, the Space in front with focus, its own Back callback.
        assertEquals(Route.SPACE_APP_BEHIND, ProtectedBack.route("com.android.chrome", reachedSpaceWindow = true))
    }

    @Test fun aBackFromElsewhereStillGoesToTheApp() {
        assertEquals(Route.TO_APP, ProtectedBack.route("com.netflix.mediaclient", reachedSpaceWindow = false))
    }
}
