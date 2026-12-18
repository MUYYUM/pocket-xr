package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.UiText
import com.hayeco.flipspaces.core.spatial.FlatBanner
import com.hayeco.flipspaces.core.spatial.FlatFix
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellWordingTest {
    @After fun reset() {
        ShellWording.builtIn = { false }
        UiText.lookup = null
    }

    @Test fun shizukuWordsByDefault() {
        assertFalse(ShellWording.helper())
        assertEquals("Shizuku is ready", ShizukuStatus.READY.label)
        assertEquals("Open Shizuku", FlatFix.OPEN_SHIZUKU.buttonLabel)
    }

    @Test fun helperWordsWhenBuiltIn() {
        ShellWording.builtIn = { true }
        assertEquals("The Pocket XR helper isn't running", ShizukuStatus.NOT_RUNNING.label)
        assertEquals("The Pocket XR helper isn't set up", ShizukuStatus.NOT_INSTALLED.label)
        assertEquals("Start helper", FlatFix.OPEN_SHIZUKU.buttonLabel)
        assertEquals("Set up helper", FlatFix.GET_SHIZUKU.buttonLabel)
    }

    @Test fun helperKeyIsLookedUp() {
        val asked = mutableListOf<String>()
        UiText.lookup = { key -> asked += key; null }
        ShellWording.builtIn = { true }
        ShizukuStatus.READY.label
        assertEquals(listOf("core_shizuku_ready_helper"), asked)
        asked.clear()
        ShellWording.builtIn = { false }
        ShizukuStatus.READY.label
        assertEquals(listOf("core_shizuku_ready"), asked)
    }

    @Test fun failingSwitchKeepsShizuku() {
        ShellWording.builtIn = { throw IllegalStateException("not started") }
        assertFalse(ShellWording.helper())
    }

    @Test fun flatBannerForHelper() {
        val stopped = FlatBanner.of(ShizukuStatus.NOT_RUNNING, helper = true)!!
        assertEquals(FlatFix.OPEN_SHIZUKU, stopped.fix)
        assertTrue(stopped.title.contains("Pocket XR helper"))
        assertTrue(stopped.reason.contains("Wireless debugging"))
        val unpaired = FlatBanner.of(ShizukuStatus.NOT_INSTALLED, helper = true)!!
        assertEquals(FlatFix.GET_SHIZUKU, unpaired.fix)
        assertFalse(unpaired.title.contains("Shizuku"))
        assertNull(FlatBanner.of(ShizukuStatus.READY, helper = true))
        // The Shizuku banner is as before.
        assertEquals("Flat mode: Shizuku is not running", FlatBanner.of(ShizukuStatus.NOT_RUNNING, helper = false)!!.title)
    }

    @Test fun startFailureFix() {
        assertEquals(HelperStartFix.NONE, HelperStartFailure.fixFor(null))
        assertEquals(HelperStartFix.NONE, HelperStartFailure.fixFor(""))
        assertEquals(
            HelperStartFix.WIRELESS_DEBUGGING,
            HelperStartFailure.fixFor("IllegalStateException: Wireless debugging was not found in 10 s. Is it on, and is the phone on Wi-Fi?"),
        )
        assertEquals(HelperStartFix.WIRELESS_DEBUGGING, HelperStartFailure.fixFor("IllegalStateException: ADB connection to port 37111 refused"))
        assertEquals(HelperStartFix.WIRELESS_DEBUGGING, HelperStartFailure.fixFor("ConnectException: Connection refused"))
        assertEquals(HelperStartFix.SET_UP, HelperStartFailure.fixFor("IllegalStateException: Pocket XR is not paired with Wireless debugging yet"))
        assertEquals(
            HelperStartFix.SET_UP,
            HelperStartFailure.fixFor("IllegalStateException: Wireless debugging does not know Pocket XR's key any more. Pair again."),
        )
        assertEquals(HelperStartFix.SET_UP, HelperStartFailure.fixFor("IllegalStateException: the helper started (pid 123) but did not answer in 10 s"))
    }
}
