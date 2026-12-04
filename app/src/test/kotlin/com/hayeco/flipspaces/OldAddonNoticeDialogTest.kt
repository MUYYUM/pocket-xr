package com.hayeco.flipspaces

import android.app.Activity
import android.app.Application
import android.content.DialogInterface
import android.content.pm.PackageInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.platform.AddonLink
import com.hayeco.flipspaces.platform.OldAddonNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * Unreleased (Crr66): with the old add-on app installed, the Play build shows the dialog once and Remove opens the add-on's
 * App info; other builds never show it. One test, as the "asked in this run" flag lives for the whole process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OldAddonNoticeDialogTest {
    @Test fun offersOnceAndOpensAppInfo() {
        val app: Application = ApplicationProvider.getApplicationContext()
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = AddonLink.ADDON_PACKAGE })
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(android.R.style.Theme_DeviceDefault)

        OldAddonNotice.offer(activity)
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        if (!BuildConfig.PLAY_BUILD) {
            assertNull("only the Play build carries the add-on itself", dialog)
            return
        }
        dialog!!
        assertEquals(activity.getString(R.string.home_old_addon_title), shadowOf(dialog).title)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val opened = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package:${AddonLink.ADDON_PACKAGE}", opened.dataString)

        // Not again in the same run.
        ShadowAlertDialog.reset()
        OldAddonNotice.offer(activity)
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
    }
}
