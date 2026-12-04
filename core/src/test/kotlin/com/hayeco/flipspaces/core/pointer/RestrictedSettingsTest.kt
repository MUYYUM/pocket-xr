package com.hayeco.flipspaces.core.pointer

import com.hayeco.flipspaces.core.pointer.PointerSetupCard.Kind
import com.hayeco.flipspaces.core.pointer.PointerSetupCard.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (Crr66, Galaxy S20 on Android 13, the Play kind from a GitHub APK): restricted settings by install source. */
class RestrictedSettingsTest {
    @Test fun aFileInstallOnAndroid13OrLaterIsRestricted() {
        // Samsung's and Google's package installers, as a tap on a downloaded APK uses them.
        assertTrue(RestrictedSettings.applies(33, "com.google.android.packageinstaller"))
        assertTrue(RestrictedSettings.applies(34, "com.android.packageinstaller"))
        assertTrue(RestrictedSettings.applies(36, "com.sec.android.app.myfiles"))
        // A browser or another app that installed it.
        assertTrue(RestrictedSettings.applies(33, "com.android.chrome"))
    }

    @Test fun beforeAndroid13NothingIsRestricted() {
        assertFalse(RestrictedSettings.applies(32, "com.google.android.packageinstaller"))
        assertFalse(RestrictedSettings.applies(30, "com.android.chrome"))
    }

    @Test fun appStoresAreNotRestricted() {
        assertFalse(RestrictedSettings.applies(33, "com.android.vending"))
        assertFalse(RestrictedSettings.applies(35, "com.sec.android.app.samsungapps"))
    }

    @Test fun adbAndAnUnknownInstallerAreNotRestricted() {
        assertFalse(RestrictedSettings.applies(35, "com.android.shell"))
        assertFalse(RestrictedSettings.applies(35, null))
    }

    @Test fun theCardCarriesTheStepsOnlyWhenTheAddOnIsThere() {
        assertEquals(Show(Kind.PROTECTED, "Netflix", install = false, restricted = true),
            PointerSetupCard.decide(false, true, "Netflix", offDismissed = false, cover = false, restricted = true))
        assertEquals(Show(Kind.OFF, null, install = false, restricted = true),
            PointerSetupCard.decide(false, true, null, offDismissed = false, cover = false, restricted = true))
        assertEquals(Show(Kind.PROTECTED, "Netflix", install = true, restricted = false),
            PointerSetupCard.decide(false, false, "Netflix", offDismissed = false, cover = false, restricted = true))
    }
}
