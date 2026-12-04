package com.hayeco.flipspaces.pointer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.pointer.PointerSetupCard
import com.hayeco.flipspaces.core.pointer.RestrictedSettings
import com.hayeco.flipspaces.platform.AddonLink
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Unreleased (Crr66, 1 Dec 2026: the phone showed only the trackpad, and the notification with Set up was missed): what
 * the trackpad's pointer card ([PointerSetupCardView]) reads. The protected app that has just gone full screen on the
 * glasses without the pointer ([ProtectedAddonPrompt.show]), and whether Not now was pressed on the card that says the
 * pointer is off. The choice itself is [PointerSetupCard.decide].
 */
object PointerSetupNeed {
    private const val TAG = "FlipSpaces/Panel"
    private const val PREFS = "pointer_setup_card"
    private const val KEY_OFF_DISMISSED = "off_dismissed"

    /** The protected app full screen on the glasses whose card is still up, else null. */
    @Volatile var protectedApp: String? = null
        private set

    /** Told on any change, on the thread that made it. */
    val listeners = CopyOnWriteArraySet<() -> Unit>()

    /** The trackpad is resumed (on the main screen or the cover). */
    @Volatile var trackpadInFront = false

    /** [label] went full screen on the glasses while the pointer is off. */
    fun protectedOpened(label: String) {
        protectedApp = label
        changed()
    }

    /** The protected app's card is put away: Not now, Set up pressed, or the app closed ([why]). */
    fun protectedDone(why: String) {
        if (protectedApp == null) return
        Log.i(TAG, "the trackpad's pointer card for $protectedApp put away: $why")
        protectedApp = null
        changed()
    }

    fun offDismissed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OFF_DISMISSED, false)

    /** Not now on the card that says the pointer is off. */
    fun dismissOff(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_OFF_DISMISSED, true).apply()
        Log.i(TAG, "the trackpad's pointer-off card put away (Not now) until Android turns the pointer off again")
        changed()
    }

    /** Android turned the pointer off in an update ([com.hayeco.flipspaces.platform.AccessKeeper]): the card comes back. */
    fun pointerLost(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_OFF_DISMISSED, false).apply()
        changed()
    }

    /** The card for now, read from the pointer service and the add-on. */
    fun current(context: Context, cover: Boolean): PointerSetupCard.Show? = PointerSetupCard.decide(
        pointerOn = PointerHub.connected.value || PointerHub.enabledInSettings(context),
        addonInstalled = AddonLink.isInstalled(context),
        protectedLabel = protectedApp,
        offDismissed = offDismissed(context),
        cover = cover,
        restricted = restricted(context),
    )

    /**
     * Unreleased (Crr66: the Play kind installed from a GitHub APK, its pointer greyed out in Bedienungshilfen until Allow
     * restricted settings): whether Android restricts the package that holds the pointer service ([AddonLink.PACKAGE]:
     * Pocket XR itself in the Play kind, the add-on otherwise), from how it was installed ([RestrictedSettings]).
     */
    fun restricted(context: Context): Boolean =
        RestrictedSettings.applies(Build.VERSION.SDK_INT, installerOf(context, AddonLink.PACKAGE))

    /** The package that installed [pkg], or null when it is not known (adb, preinstalled, or not installed). */
    fun installerOf(context: Context, pkg: String): String? =
        runCatching { context.packageManager.getInstallSourceInfo(pkg).installingPackageName }.getOrNull()

    /** Android's App info page for the package that holds the pointer service, where the ⋮ menu has Allow restricted settings. */
    fun appInfoIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", AddonLink.PACKAGE, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun changed() = listeners.forEach { it() }
}
