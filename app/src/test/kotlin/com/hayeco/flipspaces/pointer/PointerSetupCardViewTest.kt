package com.hayeco.flipspaces.pointer

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageInfo
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.TrackpadActivity
import com.hayeco.flipspaces.core.pointer.PointerSetupCard.Kind
import com.hayeco.flipspaces.platform.AddonLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Unreleased (Crr66, 1 Dec 2026: Netflix full screen on the glasses, the phone showed only the trackpad, and the
 * notification with Set up was missed): when the trackpad's pointer card shows, what its buttons do, and that the
 * protected app's prompt puts it on the phone's screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PointerSetupCardViewTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private var cover = false

    @Before fun reset() {
        PointerSetupNeed.protectedDone("test reset")
        PointerSetupNeed.trackpadInFront = false
        app.getSharedPreferences("pointer_setup_card", Context.MODE_PRIVATE).edit().clear().commit()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        // The add-on is there (as it always is in the Google Play build), so the button is Set up, not Install add-on.
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = AddonLink.PACKAGE })
        cover = false
    }

    private fun card(): Pair<Activity, PointerSetupCardView> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val view = PointerSetupCardView(activity) { cover }
        activity.setContentView(view)
        return activity to view
    }

    private fun texts(v: View): List<String> =
        if (v is TextView) listOf(v.text.toString())
        else if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else emptyList()

    @Test fun thePointerOffShowsTheOffCardWithSetUpAndNotNowPutsItAway() {
        val (_, view) = card()
        view.refresh()
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(Kind.OFF, view.shown?.kind)
        val words = texts(view)
        assertTrue(words.toString(), words.contains(app.getString(R.string.pointer_card_off_title)))
        assertTrue(words.toString(), words.contains(app.getString(R.string.sys_pointer_prompt_action)))

        view.press(setUp = false)
        assertEquals(View.GONE, view.visibility)
        view.refresh()
        assertEquals("Not now keeps it away", View.GONE, view.visibility)

        // Android turned the pointer off again in an update: the card is back.
        PointerSetupNeed.pointerLost(app)
        view.refresh()
        assertEquals(View.VISIBLE, view.visibility)
    }

    @Test fun theOffCardIsNotOnTheCover() {
        cover = true
        val (_, view) = card()
        view.refresh()
        assertEquals(View.GONE, view.visibility)
    }

    @Test fun nothingWhileThePointerIsOnInSettings() {
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, AddonLink.POINTER.flattenToString())
        PointerSetupNeed.protectedOpened("Netflix")
        val (_, view) = card()
        view.refresh()
        assertEquals(View.GONE, view.visibility)
        assertNull(view.shown)
    }

    @Test fun aProtectedAppShowsItsCardEvenAfterNotNowAndOnTheCoverAndSetUpOpensThePointersSetup() {
        val (activity, view) = card()
        view.refresh()
        view.press(setUp = false) // the off card put away
        cover = true

        PointerSetupNeed.protectedOpened("Netflix")
        view.refresh()
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(Kind.PROTECTED, view.shown?.kind)
        val words = texts(view)
        assertTrue(words.toString(), words.contains(app.getString(R.string.pointer_card_protected_title, "Netflix")))
        assertTrue(words.toString(), words.contains(app.getString(R.string.pointer_card_protected_text, "Netflix")))

        view.press(setUp = true)
        val opened = shadowOf(activity).nextStartedActivity
        assertNotNull("Set up opens the pointer's setup", opened)
        val wanted = AccessibilityPrompt.settingsIntent(app)
        assertEquals(wanted.component, opened.component)
        assertEquals(wanted.action, opened.action)
        assertNull(PointerSetupNeed.protectedApp)
        assertEquals(View.GONE, view.visibility)
    }

    @Test fun theProtectedAppClosingPutsItsCardAway() {
        val (_, view) = card()
        PointerSetupNeed.dismissOff(app)
        PointerSetupNeed.protectedOpened("Netflix")
        view.refresh()
        assertEquals(View.VISIBLE, view.visibility)
        PointerSetupNeed.protectedDone("com.netflix.mediaclient closed")
        view.refresh()
        assertEquals(View.GONE, view.visibility)
    }

    @Test fun theProtectedPromptBringsTheTrackpadWhenItIsNotInFront() {
        val (activity, _) = card()
        ProtectedAddonPrompt.show(activity, "Netflix")
        assertEquals("Netflix", PointerSetupNeed.protectedApp)
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("the trackpad is brought to the front", started)
        assertEquals(TrackpadActivity::class.java.name, started.component?.className)
        // The notification is still posted as before.
        val posted = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertTrue(posted.isNotEmpty())
    }

    /**
     * Crr66 (Galaxy S20, Android 13, the Play kind from a GitHub APK): installed from a file, the card and the notification
     * give the restricted settings steps, and App info opens the page of the package that holds the pointer.
     */
    @Test fun installedFromAFileTheCardAndNotificationGiveTheStepsAndAppInfo() {
        shadowOf(app.packageManager).setInstallSourceInfo(AddonLink.PACKAGE, "com.google.android.packageinstaller", "com.google.android.packageinstaller")
        assertTrue(PointerSetupNeed.restricted(app))
        val (activity, view) = card()
        PointerSetupNeed.protectedOpened("Netflix")
        view.refresh()
        assertEquals(true, view.shown?.restricted)
        assertTrue(view.appInfoShown)
        val steps = PointerSetupCardView.restrictedSteps(app)
        assertTrue(texts(view).contains(steps))
        assertTrue(steps, steps.contains(app.getString(R.string.pointer_card_service_name)))

        view.pressAppInfoForTest()
        val opened = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package:${AddonLink.PACKAGE}", opened.dataString)

        PointerSetupNeed.trackpadInFront = true
        ProtectedAddonPrompt.show(activity, "Netflix")
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last()
        val big = n.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.contains(steps))
        val actions = n.actions.map { it.title.toString() }
        assertTrue(actions.toString(), actions.contains(app.getString(R.string.sys_addon_app_info)))
    }

    @Test fun installedFromGooglePlayThereAreNoSteps() {
        shadowOf(app.packageManager).setInstallSourceInfo(AddonLink.PACKAGE, "com.android.vending", "com.android.vending")
        val (activity, view) = card()
        PointerSetupNeed.protectedOpened("Netflix")
        view.refresh()
        assertEquals(false, view.shown?.restricted)
        assertTrue(!view.appInfoShown)

        PointerSetupNeed.trackpadInFront = true
        ProtectedAddonPrompt.show(activity, "Netflix")
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last()
        val actions = n.actions.map { it.title.toString() }
        assertTrue(actions.toString(), !actions.contains(app.getString(R.string.sys_addon_app_info)))
    }

    @Test fun theProtectedPromptLeavesATrackpadInFrontWhereItIs() {
        PointerSetupNeed.trackpadInFront = true
        val (activity, _) = card()
        ProtectedAddonPrompt.show(activity, "Netflix")
        assertEquals("Netflix", PointerSetupNeed.protectedApp)
        assertNull(shadowOf(activity).nextStartedActivity)
    }
}
