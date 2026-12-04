package com.hayeco.flipspaces

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.XrHost
import com.hayeco.flipspaces.pcscreen.PcScreenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Unreleased (Woodboah, an Aura puck): the app's icon opens the XR home on an Android XR device ([XrHomeActivity]),
 * and the home reads each PC screen's computer from the PC screen's own settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class XrHomeTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        app.getSharedPreferences("xr_home", Context.MODE_PRIVATE).edit().clear().commit()
        for (slot in 0 until 6) app.getSharedPreferences(PcScreenStore.prefsName(slot), Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun aPhoneOpensTheTrackpad() {
        assertFalse(XrHomeActivity.isAndroidXr(app))
        assertEquals(XrHost.Home.TRACKPAD, XrHomeActivity.home(app))
    }

    @Test
    fun androidXrOpensTheXrHome() {
        shadowOf(app.packageManager).setSystemFeature(XrHost.FEATURE_SPATIAL, true)
        assertTrue(XrHomeActivity.isAndroidXr(app))
        assertEquals(XrHost.Home.XR_HOME, XrHomeActivity.home(app))
    }

    @Test
    fun phoneLayoutIsKeptUntilTheXrHomeOpensAgain() {
        shadowOf(app.packageManager).setSystemFeature(XrHost.FEATURE_OPENXR, true)
        XrHomeActivity.choosePhoneLayout(app, true)
        assertEquals(XrHost.Home.TRACKPAD, XrHomeActivity.home(app))
        XrHomeActivity.choosePhoneLayout(app, false)
        assertEquals(XrHost.Home.XR_HOME, XrHomeActivity.home(app))
    }

    @Test
    fun theHomeReadsEachPcScreensComputer() {
        app.getSharedPreferences(PcScreenStore.prefsName(0), Context.MODE_PRIVATE).edit()
            .putString("address", "192.168.1.9:50989").putInt("https_port", 50984).putString("server_cert", "AAAA")
            .putString("pc_name", "Studio Mac Pocket XR").commit()
        app.getSharedPreferences(PcScreenStore.prefsName(1), Context.MODE_PRIVATE).edit().putString("address", "pc.local").commit()
        assertEquals(XrHost.Slot.Ready("Studio Mac Pocket XR"), PcScreenStore.summary(app, 0))
        assertEquals(XrHost.Slot.Unpaired("pc.local"), PcScreenStore.summary(app, 1))
        assertEquals(XrHost.Slot.Empty, PcScreenStore.summary(app, 2))
    }

    @Test
    fun theSummaryAgreesWithTheStoreAboutPairing() {
        val store = PcScreenStore(app, 3)
        store.address = "10.0.0.5"
        assertEquals(store.paired, PcScreenStore.summary(app, 3) is XrHost.Slot.Ready)
        assertEquals(XrHost.Slot.Unpaired("10.0.0.5"), PcScreenStore.summary(app, 3))
    }
}
