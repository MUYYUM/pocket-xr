package com.hayeco.flipspaces.pcscreen

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A computer chosen for a PC screen is taken only from Pocket XR's own XR home, which holds the install's key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PcScreenChooseKeyTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun choiceFromTheXrHomeIsTaken() {
        val i = PcScreenChooseKey.put(app, Intent(), "192.168.1.20:47989")
        assertEquals("192.168.1.20:47989", PcScreenChooseKey.chosen(app, i))
    }

    @Test fun choiceWithoutTheKeyIsIgnored() {
        PcScreenChooseKey.getOrCreate(app)
        val i = Intent().putExtra(PcScreenSlots.EXTRA_CHOOSE, "203.0.113.5")
        assertNull(PcScreenChooseKey.chosen(app, i))
    }

    @Test fun choiceWithAWrongKeyIsIgnored() {
        PcScreenChooseKey.getOrCreate(app)
        val i = Intent().putExtra(PcScreenSlots.EXTRA_CHOOSE, "203.0.113.5")
            .putExtra(PcScreenChooseKey.EXTRA_KEY, "0".repeat(64))
        assertNull(PcScreenChooseKey.chosen(app, i))
    }

    @Test fun noKeyMadeYetTakesNothing() {
        assertNull(PcScreenChooseKey.read(app))
        val i = Intent().putExtra(PcScreenSlots.EXTRA_CHOOSE, "203.0.113.5").putExtra(PcScreenChooseKey.EXTRA_KEY, "")
        assertNull(PcScreenChooseKey.chosen(app, i))
    }

    @Test fun keyStaysTheSame() {
        val a = PcScreenChooseKey.getOrCreate(app)
        assertEquals(64, a.length)
        assertEquals(a, PcScreenChooseKey.getOrCreate(app))
        assertEquals(a, PcScreenChooseKey.read(app))
    }

    @Test fun matchesNeedsBoth() {
        assertFalse(PcScreenChooseKey.matches(null, "x"))
        assertFalse(PcScreenChooseKey.matches("x", null))
        assertFalse(PcScreenChooseKey.matches("ab", "ac"))
        assertTrue(PcScreenChooseKey.matches("ab", "ab"))
    }
}
