package com.hayeco.flipspaces.pcscreen

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 1.6.51: Screen, "Its own": a PC screen can show the computer's own main screen, each PC screen on its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PcScreenOwnScreenTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        for (slot in 0 until 6) app.getSharedPreferences(PcScreenStore.prefsName(slot), Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun aNewScreenUntilChosen() {
        assertFalse(PcScreenStore(app, 0).ownScreen)
    }

    @Test fun keptForThatPcScreenOnly() {
        PcScreenStore(app, 0).ownScreen = true
        assertTrue(PcScreenStore(app, 0).ownScreen)
        assertFalse(PcScreenStore(app, 1).ownScreen)
        // The size choice is kept for when a new screen is chosen again.
        PcScreenStore(app, 0).screenSize = "1920x1200"
        assertEquals("1920x1200", PcScreenStore(app, 0).screenSize)
    }
}
